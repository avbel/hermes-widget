"""HTTP/2 APNs client supporting OS 26+ WidgetPushHandler and iOS 18 silent pushes."""

from __future__ import annotations

import logging
import os
import time
from dataclasses import dataclass, replace
from pathlib import Path
from typing import Any

import httpx
import jwt

from .store import DeviceRecord

logger = logging.getLogger(__name__)

def default_apns_env_file() -> Path:
    hermes_home = Path(os.environ.get("HERMES_HOME", str(Path.home() / ".hermes"))).expanduser()
    return hermes_home / "widget" / "apns.env"


DEFAULT_APNS_ENV_FILE = default_apns_env_file()
APNS_SANDBOX_HOST = "https://api.sandbox.push.apple.com"
APNS_PRODUCTION_HOST = "https://api.push.apple.com"
_JWT_TTL_SECONDS = 3000  # 50 minutes (Apple allows up to 60 minutes)
_DELETE_TOKEN_REASONS = frozenset({"Unregistered", "BadDeviceToken", "DeviceTokenNotForTopic"})


def _load_env_file(path: Path) -> dict[str, str]:
    values: dict[str, str] = {}
    if not path.is_file():
        return values
    for raw_line in path.read_text(encoding="utf-8").splitlines():
        line = raw_line.strip()
        if not line or line.startswith("#") or "=" not in line:
            continue
        key, val = line.split("=", 1)
        key = key.strip()
        val = val.strip().strip('"').strip("'")
        if key:
            values[key] = val
    return values


@dataclass(frozen=True)
class APNsConfig:
    team_id: str
    key_id: str
    bundle_id: str
    private_key_pem: str

    @classmethod
    def from_file(
        cls,
        *,
        team_id: str,
        key_id: str,
        bundle_id: str,
        key_path: str | Path,
    ) -> "APNsConfig":
        pem = Path(key_path).expanduser().read_text(encoding="utf-8")
        return cls(team_id=team_id, key_id=key_id, bundle_id=bundle_id, private_key_pem=pem)

    @classmethod
    def from_env(cls, env_file: str | Path | None = None) -> "APNsConfig | None":
        target = Path(env_file).expanduser() if env_file is not None else default_apns_env_file()
        file_values = _load_env_file(target)

        def _get(key: str) -> str:
            return os.environ.get(key, file_values.get(key, "")).strip()

        team_id = _get("HERMES_APNS_TEAM_ID")
        key_id = _get("HERMES_APNS_KEY_ID")
        bundle_id = _get("HERMES_APNS_BUNDLE_ID")
        key_path = _get("HERMES_APNS_KEY_PATH")
        if not (team_id and key_id and bundle_id and key_path):
            return None
        path = Path(key_path).expanduser()
        if not path.is_file():
            logger.warning("APNs key path does not exist: %s", path)
            return None
        return cls.from_file(team_id=team_id, key_id=key_id, bundle_id=bundle_id, key_path=path)


@dataclass(frozen=True)
class APNsResult:
    device_id: str
    token: str
    environment: str
    push_mode: str
    status_code: int
    ok: bool
    reason: str | None = None
    should_delete_token: bool = False


class APNsClient:
    """Sends widget push pings (OS 26+) or background silent pushes (iOS 18)."""

    def __init__(
        self,
        config: APNsConfig,
        *,
        transport: httpx.AsyncBaseTransport | None = None,
        timeout: float = 10.0,
    ) -> None:
        self.config = config
        self._transport = transport
        self._timeout = timeout
        self._cached_jwt: str | None = None
        self._cached_jwt_at: float = 0.0

    def _get_auth_token(self, now: float | None = None) -> str:
        ts = time.time() if now is None else now
        if self._cached_jwt is not None and (ts - self._cached_jwt_at) < _JWT_TTL_SECONDS:
            return self._cached_jwt
        token = jwt.encode(
            {"iss": self.config.team_id, "iat": int(ts)},
            self.config.private_key_pem,
            algorithm="ES256",
            headers={"kid": self.config.key_id},
        )
        self._cached_jwt = token
        self._cached_jwt_at = ts
        return token

    def build_request(
        self,
        *,
        token: str,
        environment: str,
        push_mode: str,
        widget_id: str,
        revision: int | None = None,
    ) -> tuple[str, dict[str, str], dict[str, Any]]:
        host = APNS_PRODUCTION_HOST if environment == "production" else APNS_SANDBOX_HOST
        url = f"{host}/3/device/{token}"
        headers = {
            "authorization": f"bearer {self._get_auth_token()}",
        }
        if push_mode == "widget":
            headers["apns-push-type"] = "widgets"
            headers["apns-topic"] = f"{self.config.bundle_id}.push-type.widgets"
            headers["apns-priority"] = "10"
            body: dict[str, Any] = {"aps": {"content-changed": True}}
        elif push_mode == "background":
            headers["apns-push-type"] = "background"
            headers["apns-topic"] = self.config.bundle_id
            headers["apns-priority"] = "5"
            body = {"aps": {"content-available": 1}, "widget_id": widget_id}
            if revision is not None:
                body["revision"] = revision
        else:
            raise ValueError(f"Unsupported push_mode for APNs send: {push_mode!r}")
        return url, headers, body

    async def send_update(
        self,
        device: DeviceRecord,
        *,
        widget_id: str,
        revision: int | None = None,
    ) -> APNsResult:
        """Push to the device; ``result.environment`` is the APNs environment that answered.

        The app reports its environment from the build type, which does not always match the token
        WidgetKit issued, so a BadDeviceToken is retried against the other environment.
        """
        result = await self._send(device, widget_id=widget_id, revision=revision)
        if result.reason != "BadDeviceToken":
            return result
        other = "sandbox" if device.apns_environment == "production" else "production"
        retried = await self._send(
            replace(device, apns_environment=other), widget_id=widget_id, revision=revision
        )
        return result if retried.should_delete_token else retried

    async def _send(
        self,
        device: DeviceRecord,
        *,
        widget_id: str,
        revision: int | None = None,
    ) -> APNsResult:
        if not device.apns_token or device.push_mode not in ("widget", "background"):
            return APNsResult(
                device_id=device.device_id,
                token=device.apns_token or "",
                environment=device.apns_environment,
                push_mode=device.push_mode,
                status_code=0,
                ok=False,
                reason="NoPushToken",
            )

        url, headers, body = self.build_request(
            token=device.apns_token,
            environment=device.apns_environment,
            push_mode=device.push_mode,
            widget_id=widget_id,
            revision=revision,
        )

        client_kwargs: dict[str, Any] = {"http2": True, "timeout": self._timeout}
        if self._transport is not None:
            client_kwargs["transport"] = self._transport

        async with httpx.AsyncClient(**client_kwargs) as client:
            resp = await client.post(url, headers=headers, json=body)

        reason: str | None = None
        if resp.content:
            try:
                reason = resp.json().get("reason")
            except ValueError:
                reason = resp.text[:120]

        should_delete = resp.status_code == 410 or (reason in _DELETE_TOKEN_REASONS)
        return APNsResult(
            device_id=device.device_id,
            token=device.apns_token,
            environment=device.apns_environment,
            push_mode=device.push_mode,
            status_code=resp.status_code,
            ok=200 <= resp.status_code < 300,
            reason=reason,
            should_delete_token=should_delete,
        )
