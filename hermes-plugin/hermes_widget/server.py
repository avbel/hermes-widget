"""FastAPI HTTP + SSE server for Apple widget clients."""

from __future__ import annotations

import asyncio
import hmac
import json
import time
from typing import Any, AsyncIterator

from fastapi import Depends, FastAPI, Header, HTTPException, Request, Response, status
from fastapi.responses import StreamingResponse
from pydantic import BaseModel, Field

from .apns import APNsClient
from .store import DeviceRecord, WidgetStore, WidgetStoreError
from .version import API_VERSION, PLUGIN_NAME, PLUGIN_VERSION

_LOOPBACK_HOSTS = frozenset({"127.0.0.1", "::1", "localhost", "testclient"})


class PairDeviceRequest(BaseModel):
    pairing_token: str = Field(min_length=8)
    device_name: str = Field(min_length=1, max_length=120)
    platform: str = Field(min_length=1, max_length=32)
    os_version: str = Field(default="", max_length=32)
    apns_environment: str = Field(default="sandbox")
    push_mode: str = Field(default="none")
    apns_token: str | None = None
    active_slots: list[str] = Field(default_factory=list)


class PushTokenRequest(BaseModel):
    apns_token: str | None = None
    apns_environment: str = "sandbox"
    push_mode: str = "none"
    os_version: str | None = None
    active_slots: list[str] | None = None


class InternalNotifyRequest(BaseModel):
    event: str = Field(min_length=1, max_length=64)
    widget_id: str = Field(min_length=1, max_length=64)
    device_id: str | None = None
    scope: str | None = None
    revision: int | None = None
    etag: str | None = None
    updated_at: float | None = None
    deleted: int | None = None


class SSEHub:
    """In-process fan-out hub for connected /v1/events SSE subscribers."""

    def __init__(self) -> None:
        self._subscribers: set[tuple[str, asyncio.Queue[dict[str, Any]]]] = set()

    def subscribe(self, device_id: str) -> tuple[str, asyncio.Queue[dict[str, Any]]]:
        queue: asyncio.Queue[dict[str, Any]] = asyncio.Queue(maxsize=64)
        sub = (device_id, queue)
        self._subscribers.add(sub)
        return sub

    def unsubscribe(self, sub: tuple[str, asyncio.Queue[dict[str, Any]]]) -> None:
        self._subscribers.discard(sub)

    def broadcast(self, event: dict[str, Any]) -> int:
        target_device = event.get("device_id")
        sent = 0
        for device_id, queue in list(self._subscribers):
            if target_device is not None and device_id != target_device:
                continue
            try:
                queue.put_nowait(event)
                sent += 1
            except asyncio.QueueFull:
                try:
                    queue.get_nowait()
                except asyncio.QueueEmpty:
                    pass
                try:
                    queue.put_nowait(event)
                    sent += 1
                except asyncio.QueueFull:
                    pass
        return sent


def _extract_bearer(authorization: str | None) -> str | None:
    if not authorization:
        return None
    parts = authorization.split(" ", 1)
    if len(parts) != 2 or parts[0].lower() != "bearer":
        return None
    return parts[1].strip()


def format_sse(event_name: str, data: dict[str, Any]) -> str:
    return f"event: {event_name}\ndata: {json.dumps(data, separators=(',', ':'))}\n\n"


def create_app(
    store: WidgetStore,
    *,
    apns_client: APNsClient | None = None,
    internal_token: str | None = None,
    sse_keepalive_seconds: float = 25.0,
) -> FastAPI:
    app = FastAPI(title="Hermes Widget API", version=PLUGIN_VERSION)
    hub = SSEHub()
    app.state.store = store
    app.state.hub = hub
    app.state.apns_client = apns_client

    async def require_device(
        authorization: str | None = Header(default=None),
    ) -> DeviceRecord:
        raw = _extract_bearer(authorization)
        if not raw:
            raise HTTPException(
                status_code=status.HTTP_401_UNAUTHORIZED,
                detail="Missing Bearer token.",
            )
        device = store.authenticate_device(raw)
        if device is None:
            raise HTTPException(
                status_code=status.HTTP_401_UNAUTHORIZED,
                detail="Invalid device token.",
            )
        return device

    @app.get("/health")
    async def health() -> dict[str, Any]:
        return {
            "status": "ok",
            "plugin": PLUGIN_NAME,
            "plugin_version": PLUGIN_VERSION,
            "api_version": API_VERSION,
            "apns_configured": apns_client is not None,
            "timestamp": time.time(),
        }

    @app.post("/v1/devices/pair")
    async def pair_device(body: PairDeviceRequest) -> dict[str, Any]:
        try:
            result = store.pair_device(
                pairing_token=body.pairing_token,
                device_name=body.device_name,
                platform=body.platform,
                os_version=body.os_version,
                apns_environment=body.apns_environment,
                push_mode=body.push_mode,
                apns_token=body.apns_token,
                active_slots=body.active_slots,
            )
        except WidgetStoreError as exc:
            raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail=str(exc)) from exc
        return {
            "device": result.device.to_public_dict(),
            "bearer_token": result.bearer_token,
            "plugin": PLUGIN_NAME,
            "plugin_version": PLUGIN_VERSION,
            "api_version": API_VERSION,
        }

    @app.post("/v1/devices/{device_id}/push-token")
    async def register_push_token(
        device_id: str,
        body: PushTokenRequest,
        device: DeviceRecord = Depends(require_device),
    ) -> dict[str, Any]:
        if device.device_id != device_id:
            raise HTTPException(
                status_code=status.HTTP_403_FORBIDDEN,
                detail="Device token may only update its own push registration.",
            )
        try:
            updated = store.update_device_push(
                device_id,
                apns_token=body.apns_token,
                apns_environment=body.apns_environment,
                push_mode=body.push_mode,
                os_version=body.os_version,
                active_slots=body.active_slots,
            )
        except WidgetStoreError as exc:
            raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail=str(exc)) from exc
        return {"device": updated.to_public_dict()}

    @app.get("/v1/widgets")
    async def list_widgets(device: DeviceRecord = Depends(require_device)) -> dict[str, Any]:
        return {"widgets": store.list_widgets(device_id=device.device_id)}

    @app.get("/v1/widgets/{widget_id}")
    async def get_widget(
        widget_id: str,
        response: Response,
        if_none_match: str | None = Header(default=None),
        device: DeviceRecord = Depends(require_device),
    ) -> Any:
        record = store.get_widget(widget_id, device_id=device.device_id)
        if record is None:
            raise HTTPException(
                status_code=status.HTTP_404_NOT_FOUND,
                detail=f"Widget slot {widget_id!r} not found.",
            )
        if if_none_match and if_none_match.strip() == record.etag:
            return Response(status_code=status.HTTP_304_NOT_MODIFIED, headers={"ETag": record.etag})
        response.headers["ETag"] = record.etag
        response.headers["Cache-Control"] = "no-store"
        return record.to_envelope()

    @app.get("/v1/events")
    async def event_stream(
        request: Request,
        device: DeviceRecord = Depends(require_device),
    ) -> StreamingResponse:
        sub = hub.subscribe(device.device_id)
        _, queue = sub

        async def _generate() -> AsyncIterator[str]:
            try:
                yield format_sse("connected", {"device_id": device.device_id})
                while True:
                    if await request.is_disconnected():
                        break
                    try:
                        event = await asyncio.wait_for(queue.get(), timeout=sse_keepalive_seconds)
                        event_name = str(event.get("event", "widget_updated"))
                        yield format_sse(event_name, event)
                    except asyncio.TimeoutError:
                        yield ": keepalive\n\n"
            finally:
                hub.unsubscribe(sub)

        return StreamingResponse(
            _generate(),
            media_type="text/event-stream",
            headers={
                "Cache-Control": "no-cache",
                "Connection": "keep-alive",
                "X-Accel-Buffering": "no",
            },
        )

    @app.post("/internal/notify")
    async def internal_notify(
        request: Request,
        body: InternalNotifyRequest,
        x_internal_token: str | None = Header(default=None),
    ) -> dict[str, Any]:
        client_host = request.client.host if request.client else ""
        if client_host not in _LOOPBACK_HOSTS:
            raise HTTPException(
                status_code=status.HTTP_403_FORBIDDEN,
                detail="Internal notify endpoint accepts loopback requests only.",
            )
        if internal_token is not None:
            if not x_internal_token or not hmac.compare_digest(x_internal_token, internal_token):
                raise HTTPException(
                    status_code=status.HTTP_401_UNAUTHORIZED,
                    detail="Invalid internal notify token.",
                )
        payload = body.model_dump(exclude_none=True)
        delivered = hub.broadcast(payload)
        return {"ok": True, "subscribers_notified": delivered}

    return app
