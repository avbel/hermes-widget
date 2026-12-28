"""Coordinates store writes, APNs pushes, and loopback SSE daemon notifications."""

from __future__ import annotations

import asyncio
import logging
import os
from typing import Any

import httpx

from .apns import APNsClient, APNsConfig, APNsResult
from .store import WidgetRecord, WidgetStore

logger = logging.getLogger(__name__)


def default_notify_url() -> str:
    return os.environ.get("HERMES_WIDGET_NOTIFY_URL", "http://127.0.0.1:8787/internal/notify")


class WidgetDispatcher:
    def __init__(
        self,
        store: WidgetStore,
        *,
        apns_client: APNsClient | None = None,
        notify_url: str | None = None,
        internal_token: str | None = None,
        notify_transport: httpx.AsyncBaseTransport | None = None,
    ) -> None:
        self.store = store
        if apns_client is None:
            cfg = APNsConfig.from_env()
            apns_client = APNsClient(cfg) if cfg is not None else None
        self.apns_client = apns_client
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
    ) -> list[APNsResult]:
        if self.apns_client is None:
            return []
        targets = self.store.get_push_targets(widget_id, device_id=device_id)
        if not targets:
            return []
        tasks = [
            self.apns_client.send_update(dev, widget_id=widget_id, revision=revision)
            for dev in targets
        ]
        results = await asyncio.gather(*tasks, return_exceptions=True)
        outcomes: list[APNsResult] = []
        for dev, result in zip(targets, results):
            if isinstance(result, Exception):
                logger.warning("APNs push error for device %s: %s", dev.device_id, result)
                continue
            if result.ok:
                logger.info(
                    "APNs push ok: device=%s widget=%s env=%s mode=%s status=%d",
                    result.device_id,
                    widget_id,
                    result.environment,
                    result.push_mode,
                    result.status_code,
                )
            else:
                logger.warning(
                    "APNs push failed: device=%s widget=%s env=%s mode=%s status=%d reason=%s",
                    result.device_id,
                    widget_id,
                    result.environment,
                    result.push_mode,
                    result.status_code,
                    result.reason,
                )
            if result.ok and result.environment != dev.apns_environment:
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
    ) -> tuple[WidgetRecord, list[APNsResult], bool]:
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
                record.widget_id, device_id=record.device_id, revision=record.revision
            ),
        )
        return record, push_results, notified

    async def publish_clear(
        self,
        widget_id: str,
        *,
        device_id: str | None = None,
    ) -> tuple[int, list[APNsResult], bool]:
        deleted = self.store.clear_widget(widget_id, device_id=device_id)
        event = {
            "event": "widget_cleared",
            "widget_id": widget_id,
            "device_id": device_id,
            "deleted": deleted,
        }
        notified, push_results = await asyncio.gather(
            self.notify_event(event),
            self.dispatch_pushes(widget_id, device_id=device_id),
        )
        return deleted, push_results, notified
