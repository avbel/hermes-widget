"""Coordinates store writes, APNs/FCM pushes, and loopback SSE daemon notifications."""

from __future__ import annotations

import asyncio
import logging
import os
from typing import Any

import httpx

from .apns import APNsClient, APNsConfig, APNsResult
from .fcm import FCMClient, FCMConfig, FCMResult
from .store import WidgetRecord, WidgetStore

logger = logging.getLogger(__name__)

PushResult = APNsResult | FCMResult


def default_notify_url() -> str:
    return os.environ.get("HERMES_WIDGET_NOTIFY_URL", "http://127.0.0.1:8787/internal/notify")


class WidgetDispatcher:
    def __init__(
        self,
        store: WidgetStore,
        *,
        apns_client: APNsClient | None = None,
        fcm_client: FCMClient | None = None,
        notify_url: str | None = None,
        internal_token: str | None = None,
        notify_transport: httpx.AsyncBaseTransport | None = None,
    ) -> None:
        self.store = store
        if apns_client is None:
            cfg = APNsConfig.from_env()
            apns_client = APNsClient(cfg) if cfg is not None else None
        self.apns_client = apns_client
        if fcm_client is None:
            fcm_cfg = FCMConfig.from_env()
            fcm_client = FCMClient(fcm_cfg) if fcm_cfg is not None else None
        self.fcm_client = fcm_client
        self.notify_url = notify_url if notify_url is not None else default_notify_url()
        self.internal_token = (
            internal_token
            if internal_token is not None
            else os.environ.get("HERMES_WIDGET_INTERNAL_TOKEN")
        )
        self._notify_transport = notify_transport

    async def notify_event(self, event: dict[str, Any]) -> bool:
        if not self.notify_url:
            return False
        headers: dict[str, str] = {}
        if self.internal_token:
            headers["X-Internal-Token"] = self.internal_token
        kwargs: dict[str, Any] = {"timeout": 2.0}
        if self._notify_transport is not None:
            kwargs["transport"] = self._notify_transport
        try:
            async with httpx.AsyncClient(**kwargs) as client:
                resp = await client.post(self.notify_url, json=event, headers=headers)
            return 200 <= resp.status_code < 300
        except httpx.HTTPError as exc:
            logger.debug("Loopback SSE notify skipped (%s): %s", self.notify_url, exc)
            return False

    async def dispatch_pushes(
        self,
        widget_id: str,
        *,
        device_id: str | None = None,
        revision: int | None = None,
        event: str = "widget_updated",
    ) -> list[PushResult]:
        if self.apns_client is None and self.fcm_client is None:
            return []
        targets = self.store.get_push_targets(widget_id, device_id=device_id)
        if not targets:
            return []
        selected: list[tuple[Any, Any]] = []
        for dev in targets:
            if dev.push_mode == "fcm":
                if self.fcm_client is not None:
                    selected.append(
                        (
                            dev,
                            self.fcm_client.send_update(
                                dev, widget_id=widget_id, revision=revision, event=event
                            ),
                        )
                    )
            elif self.apns_client is not None:
                selected.append(
                    (
                        dev,
                        self.apns_client.send_update(
                            dev, widget_id=widget_id, revision=revision
                        ),
                    )
                )
        if not selected:
            return []
        devs = [d for d, _ in selected]
        coros = [c for _, c in selected]
        results = await asyncio.gather(*coros, return_exceptions=True)
        outcomes: list[PushResult] = []
        for dev, result in zip(devs, results):
            if isinstance(result, Exception):
                logger.warning("Push error for device %s (%s): %s", dev.device_id, dev.push_mode, result)
                continue
            label = "FCM" if result.push_mode == "fcm" else "APNs"
            if result.ok:
                logger.info(
                    "%s push ok: device=%s widget=%s env=%s mode=%s status=%d",
                    label,
                    result.device_id,
                    widget_id,
                    result.environment,
                    result.push_mode,
                    result.status_code,
                )
            else:
                logger.warning(
                    "%s push failed: device=%s widget=%s env=%s mode=%s status=%d reason=%s",
                    label,
                    result.device_id,
                    widget_id,
                    result.environment,
                    result.push_mode,
                    result.status_code,
                    result.reason,
                )
            if (
                result.push_mode != "fcm"
                and result.ok
                and result.environment != dev.apns_environment
            ):
                self.store.set_apns_environment(dev.device_id, result.environment)
            if result.should_delete_token and result.token:
                self.store.clear_apns_token(result.token)
            outcomes.append(result)
        return outcomes

    async def publish_update(
        self,
        widget_id: str,
        payload: dict[str, Any] | None = None,
        *,
        params: dict[str, Any] | None = None,
        device_id: str | None = None,
    ) -> tuple[WidgetRecord, list[PushResult], bool]:
        record = self.store.upsert_widget(
            widget_id, payload, params=params, device_id=device_id
        )
        event = {
            "event": "widget_updated",
            "widget_id": record.widget_id,
            "device_id": record.device_id,
            "scope": record.scope,
            "revision": record.revision,
            "etag": record.etag,
            "updated_at": record.updated_at,
        }
        notified, push_results = await asyncio.gather(
            self.notify_event(event),
            self.dispatch_pushes(
                record.widget_id,
                device_id=record.device_id,
                revision=record.revision,
                event="widget_updated",
            ),
        )
        return record, push_results, notified

    async def publish_clear(
        self,
        widget_id: str,
        *,
        device_id: str | None = None,
    ) -> tuple[int, list[PushResult], bool]:
        deleted = self.store.clear_widget(widget_id, device_id=device_id)
        event = {
            "event": "widget_cleared",
            "widget_id": widget_id,
            "device_id": device_id,
            "deleted": deleted,
        }
        notified, push_results = await asyncio.gather(
            self.notify_event(event),
            self.dispatch_pushes(
                widget_id, device_id=device_id, event="widget_cleared"
            ),
        )
        return deleted, push_results, notified
