"""FCM HTTP v1 client for waking Android widgets via high-priority data messages."""

from __future__ import annotations

import json
import logging
import os
import time
from dataclasses import dataclass
from pathlib import Path
from typing import Any

import httpx
import jwt

from .apns import _load_env_file
from .store import DeviceRecord

logger = logging.getLogger(__name__)

FCM_SCOPE = "https://www.googleapis.com/auth/firebase.messaging"
DEFAULT_TOKEN_URI = "https://oauth2.googleapis.com/token"
_TOKEN_REFRESH_MARGIN_SECONDS = 300
_DELETE_TOKEN_ERROR_CODES = frozenset({"UNREGISTERED"})


def default_fcm_env_file() -> Path:
    hermes_home = Path(os.environ.get("HERMES_HOME", str(Path.home() / ".hermes"))).expanduser()
    return hermes_home / "widget" / "fcm.env"


def default_fcm_service_account_file() -> Path:
    hermes_home = Path(os.environ.get("HERMES_HOME", str(Path.home() / ".hermes"))).expanduser()
    return hermes_home / "widget" / "fcm-service-account.json"


@dataclass(frozen=True)
class FCMConfig:
    project_id: str
    client_email: str
    private_key_pem: str
    token_uri: str = DEFAULT_TOKEN_URI

    @classmethod
    def from_service_account_file(
        cls,
        path: str | Path,
        *,
        project_id: str | None = None,
    ) -> "FCMConfig":
        raw = json.loads(Path(path).expanduser().read_text(encoding="utf-8"))
        resolved_project = (project_id or raw.get("project_id") or "").strip()
        client_email = str(raw.get("client_email") or "").strip()
        private_key_pem = str(raw.get("private_key") or "").strip()
        token_uri = str(raw.get("token_uri") or DEFAULT_TOKEN_URI).strip()
        if not (resolved_project and client_email and private_key_pem):
            raise ValueError(
                "FCM service account JSON must contain project_id, client_email, and private_key."
            )
        return cls(
            project_id=resolved_project,
            client_email=client_email,
            private_key_pem=private_key_pem,
            token_uri=token_uri,
        )

    @classmethod
    def from_env(cls, env_file: str | Path | None = None) -> "FCMConfig | None":
        target = Path(env_file).expanduser() if env_file is not None else default_fcm_env_file()
        file_values = _load_env_file(target)

        def _get(key: str) -> str:
            return os.environ.get(key, file_values.get(key, "")).strip()

        sa_path_raw = _get("HERMES_FCM_SERVICE_ACCOUNT_PATH")
        project_id = _get("HERMES_FCM_PROJECT_ID") or None
        if sa_path_raw:
            sa_path = Path(sa_path_raw).expanduser()
            if not sa_path.is_file():
                logger.warning("FCM service account path does not exist: %s", sa_path)
                return None
            return cls.from_service_account_file(sa_path, project_id=project_id)

        default_sa = default_fcm_service_account_file()
        if default_sa.is_file():
            return cls.from_service_account_file(default_sa, project_id=project_id)
        return None


@dataclass(frozen=True)
class FCMResult:
    device_id: str
    token: str
    environment: str
    push_mode: str
    status_code: int
    ok: bool
    reason: str | None = None
    should_delete_token: bool = False


def _extract_fcm_error(resp: httpx.Response) -> tuple[str | None, bool]:
    if not resp.content:
        return (None, resp.status_code == 404)
    error_code: str | None = None
    message: str | None = None
    try:
        payload = resp.json()
        err = payload.get("error") if isinstance(payload, dict) else None
        if isinstance(err, dict):
            message = err.get("message")
            for detail in err.get("details") or []:
                if isinstance(detail, dict) and detail.get("errorCode"):
                    error_code = str(detail["errorCode"])
                    break
            if error_code is None and err.get("status"):
                error_code = str(err["status"])
    except ValueError:
        message = resp.text[:120]

    reason = error_code or message
    should_delete = resp.status_code == 404 or (error_code in _DELETE_TOKEN_ERROR_CODES)
    if (
        error_code == "INVALID_ARGUMENT"
        and message
        and "registration token" in message.lower()
    ):
        should_delete = True
    return reason, should_delete


class FCMClient:
    """Sends high-priority data-only FCM HTTP v1 messages to Android devices."""

    def __init__(
        self,
        config: FCMConfig,
        *,
        transport: httpx.AsyncBaseTransport | None = None,
        timeout: float = 10.0,
    ) -> None:
        self.config = config
        self._transport = transport
        self._timeout = timeout
        self._access_token: str | None = None
        self._access_token_expires_at: float = 0.0

    def build_assertion_jwt(self, now: float | None = None) -> str:
        ts = int(time.time() if now is None else now)
        claims = {
            "iss": self.config.client_email,
            "sub": self.config.client_email,
            "aud": self.config.token_uri,
            "scope": FCM_SCOPE,
            "iat": ts,
            "exp": ts + 3600,
        }
        return jwt.encode(claims, self.config.private_key_pem, algorithm="RS256")

    def build_message(
        self,
        *,
        token: str,
        widget_id: str,
        revision: int | None = None,
        event: str = "widget_updated",
    ) -> dict[str, Any]:
        data: dict[str, str] = {
            "event": event,
            "widget_id": widget_id,
        }
        if revision is not None:
            data["revision"] = str(revision)
        return {
            "message": {
                "token": token,
                "data": data,
                "android": {
                    "priority": "HIGH",
                    "collapse_key": f"hermes_widget_{widget_id}",
                },
            }
        }

    def _client_kwargs(self) -> dict[str, Any]:
        kwargs: dict[str, Any] = {"timeout": self._timeout}
        if self._transport is not None:
            kwargs["transport"] = self._transport
        return kwargs

    async def _get_access_token(self, now: float | None = None) -> str:
        ts = time.time() if now is None else now
        if (
            self._access_token is not None
            and ts < (self._access_token_expires_at - _TOKEN_REFRESH_MARGIN_SECONDS)
        ):
            return self._access_token

        assertion = self.build_assertion_jwt(now=ts)
        async with httpx.AsyncClient(**self._client_kwargs()) as client:
            resp = await client.post(
                self.config.token_uri,
                data={
                    "grant_type": "urn:ietf:params:oauth:grant-type:jwt-bearer",
                    "assertion": assertion,
                },
            )
        resp.raise_for_status()
        body = resp.json()
        access_token = str(body["access_token"])
        expires_in = float(body.get("expires_in", 3600))
        self._access_token = access_token
        self._access_token_expires_at = ts + expires_in
        return access_token

    async def send_update(
        self,
        device: DeviceRecord,
        *,
        widget_id: str,
        revision: int | None = None,
        event: str = "widget_updated",
    ) -> FCMResult:
        if not device.apns_token or device.push_mode != "fcm":
            return FCMResult(
                device_id=device.device_id,
                token=device.apns_token or "",
                environment="fcm",
                push_mode=device.push_mode,
                status_code=0,
                ok=False,
                reason="NoPushToken",
            )

        access_token = await self._get_access_token()
        url = f"https://fcm.googleapis.com/v1/projects/{self.config.project_id}/messages:send"
        headers = {
            "authorization": f"Bearer {access_token}",
        }
        body = self.build_message(
            token=device.apns_token,
            widget_id=widget_id,
            revision=revision,
            event=event,
        )

        async with httpx.AsyncClient(**self._client_kwargs()) as client:
            resp = await client.post(url, headers=headers, json=body)

        ok = 200 <= resp.status_code < 300
        reason: str | None = None
        should_delete = False
        if not ok:
            reason, should_delete = _extract_fcm_error(resp)

        return FCMResult(
            device_id=device.device_id,
            token=device.apns_token,
            environment="fcm",
            push_mode="fcm",
            status_code=resp.status_code,
            ok=ok,
            reason=reason,
            should_delete_token=should_delete,
        )
