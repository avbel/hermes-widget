"""Hermes Agent LLM tool schemas and handlers for hermes-widget."""

from __future__ import annotations

import asyncio
import json
from typing import Any

from .dispatcher import WidgetDispatcher
from .store import WidgetStore, WidgetStoreError

_DSL_GUIDE = (
    "Payload must match widget-payload.v1 JSON: "
    "{schema_version: 1, title?, subtitle?, updated_at?, refresh_interval_seconds?, accent_color?, "
    "overflow?: 'auto'|'fit'|'truncate', body: WidgetNode, families?: {small?, medium?, large?, extraLarge?}}. "
    "overflow controls height handling (default 'auto': scales down to 0.80x then clips with bottom fade; "
    "'fit': scales down to 0.50x for dense diagrams/canvases; 'truncate': keeps 1.0x and clips). "
    "Target family point budgets so content fits cleanly: "
    "small ~150x150pt (1-2 focal metrics/gauge, 2-4 short lines), "
    "medium ~320x150pt (2-col HStack or compact chart + 2-3 rows), "
    "large ~320x340pt (header + gauges/chart + 4-6 rows), "
    "extraLarge ~500x340pt (multi-column dashboard). "
    "WidgetNode types: vstack, hstack, grid, text (supports inline markdown: true), symbol (SF Symbol name), "
    "metric (label, value, delta?), progress (value, total?), chart (line|area|bar, points: [{label,value}]), "
    "badge, divider, spacer, canvas (view_box: [w,h], height?, ops: [rect|roundedRect|circle|arc|line|polyline|text|symbol|linearGradient]). "
    "Use semantic colors (primary, secondary, tertiary, accent, surface, positive, warning, danger, blue, cyan, teal, mint, green, orange, red, purple, pink, yellow, indigo or #RRGGBB) "
    "and accented: true on focal nodes/canvas ops for native Liquid Glass tinting. "
    "Limits: <=64KB, depth<=6, <=80 nodes, <=120 canvas ops."
)

WIDGET_UPDATE_SCHEMA: dict[str, Any] = {
    "name": "widget_update",
    "description": (
        "Update a Hermes AI Widget slot on all paired Apple devices displaying that widget_id, "
        "or set a device-specific override when device_id is provided. "
        "Triggers immediate APNs widget push (OS 26+), silent background push (iOS 18), "
        "and live SSE reload (macOS). Load skill_view('hermes-widget:hermes-widget') for layout recipes, "
        "sizing, overflow control, and Liquid Glass best practices. " + _DSL_GUIDE
    ),
    "parameters": {
        "type": "object",
        "properties": {
            "widget_id": {
                "type": "string",
                "description": "Slot ID/name (1-64 chars: letters, digits, '.', '_', '-'), e.g. 'daily-brief'.",
            },
            "payload": {
                "type": "object",
                "description": "widget-payload.v1 JSON object describing the widget layout.",
            },
            "device_id": {
                "type": "string",
                "description": "Optional target device_id for a per-device override. Omit to broadcast to all devices.",
            },
        },
        "required": ["widget_id", "payload"],
    },
}

WIDGET_LIST_SCHEMA: dict[str, Any] = {
    "name": "widget_list",
    "description": "List existing widget slots, titles, revisions, and override counts.",
    "parameters": {
        "type": "object",
        "properties": {},
    },
}

WIDGET_LIST_DEVICES_SCHEMA: dict[str, Any] = {
    "name": "widget_list_devices",
    "description": "List paired Apple devices with platform, OS version, push mode, APNs status, and active widget slots.",
    "parameters": {
        "type": "object",
        "properties": {},
    },
}

WIDGET_CLEAR_SCHEMA: dict[str, Any] = {
    "name": "widget_clear",
    "description": "Clear a widget slot across all devices, or remove a single device's override when device_id is provided.",
    "parameters": {
        "type": "object",
        "properties": {
            "widget_id": {
                "type": "string",
                "description": "Widget slot ID to clear.",
            },
            "device_id": {
                "type": "string",
                "description": "Optional device_id to clear only that device's override.",
            },
        },
        "required": ["widget_id"],
    },
}


def _run_coro(coro: Any) -> Any:
    try:
        asyncio.get_running_loop()
    except RuntimeError:
        return asyncio.run(coro)
    import concurrent.futures

    with concurrent.futures.ThreadPoolExecutor(max_workers=1) as pool:
        return pool.submit(asyncio.run, coro).result()


def make_handlers(store: WidgetStore | None = None, dispatcher: WidgetDispatcher | None = None) -> dict[str, Any]:
    def _get_store_and_dispatcher() -> tuple[WidgetStore, WidgetDispatcher]:
        s = store if store is not None else WidgetStore()
        d = dispatcher if dispatcher is not None else WidgetDispatcher(s)
        return s, d

    def handle_widget_update(args: dict[str, Any]) -> str:
        widget_id = str(args.get("widget_id", "")).strip()
        payload = args.get("payload")
        device_id = args.get("device_id")
        if device_id is not None:
            device_id = str(device_id).strip() or None
        if not isinstance(payload, dict):
            return json.dumps({"ok": False, "error": "payload must be a JSON object."})

        _, disp = _get_store_and_dispatcher()
        try:
            record, pushes, sse_notified = _run_coro(
                disp.publish_update(widget_id, payload, device_id=device_id)
            )
        except WidgetStoreError as exc:
            return json.dumps({"ok": False, "error": str(exc)})

        return json.dumps(
            {
                "ok": True,
                "widget_id": record.widget_id,
                "scope": record.scope,
                "device_id": record.device_id,
                "revision": record.revision,
                "etag": record.etag,
                "sse_notified": sse_notified,
                "apns_sent": sum(1 for r in pushes if r.ok),
                "apns_failed": sum(1 for r in pushes if not r.ok),
            }
        )

    def handle_widget_list(args: dict[str, Any]) -> str:
        s, _ = _get_store_and_dispatcher()
        return json.dumps({"ok": True, "widgets": s.list_widgets()})

    def handle_widget_list_devices(args: dict[str, Any]) -> str:
        s, _ = _get_store_and_dispatcher()
        return json.dumps({"ok": True, "devices": [d.to_public_dict() for d in s.list_devices()]})

    def handle_widget_clear(args: dict[str, Any]) -> str:
        widget_id = str(args.get("widget_id", "")).strip()
        device_id = args.get("device_id")
        if device_id is not None:
            device_id = str(device_id).strip() or None
        _, disp = _get_store_and_dispatcher()
        deleted, pushes, sse_notified = _run_coro(
            disp.publish_clear(widget_id, device_id=device_id)
        )
        return json.dumps(
            {
                "ok": True,
                "widget_id": widget_id,
                "device_id": device_id,
                "deleted": deleted,
                "sse_notified": sse_notified,
                "apns_sent": sum(1 for r in pushes if r.ok),
            }
        )

    return {
        "widget_update": handle_widget_update,
        "widget_list": handle_widget_list,
        "widget_list_devices": handle_widget_list_devices,
        "widget_clear": handle_widget_clear,
    }


TOOL_SPECS = (
    ("widget_update", WIDGET_UPDATE_SCHEMA, "📲"),
    ("widget_list", WIDGET_LIST_SCHEMA, "📋"),
    ("widget_list_devices", WIDGET_LIST_DEVICES_SCHEMA, "📱"),
    ("widget_clear", WIDGET_CLEAR_SCHEMA, "🧹"),
)
