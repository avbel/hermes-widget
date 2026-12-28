from __future__ import annotations

import asyncio
import json
from pathlib import Path

from fastapi.testclient import TestClient

from hermes_widget.server import create_app
from hermes_widget.store import WidgetStore
from hermes_widget.version import API_VERSION, PLUGIN_NAME, PLUGIN_VERSION


def _payload(title: str) -> dict:
    return {
        "schema_version": 1,
        "title": title,
        "body": {"type": "text", "text": title},
    }


def test_server_pair_auth_etag_override_and_notify(tmp_path: Path) -> None:
    store = WidgetStore(tmp_path / "state.db")
    app = create_app(store, internal_token="secret-internal")
    try:
        with TestClient(app) as client:
            health = client.get("/health").json()
            assert health["status"] == "ok"
            assert health["plugin"] == PLUGIN_NAME
            assert health["plugin_version"] == PLUGIN_VERSION
            assert health["api_version"] == API_VERSION

            pair_tok, _ = store.create_pairing_token()
            pair_resp = client.post(
                "/v1/devices/pair",
                json={
                    "pairing_token": pair_tok,
                    "device_name": "MacBook",
                    "platform": "macos",
                    "os_version": "26.0",
                    "apns_environment": "sandbox",
                    "push_mode": "widget",
                },
            )
            assert pair_resp.status_code == 200
            assert pair_resp.json()["plugin"] == PLUGIN_NAME
            assert pair_resp.json()["plugin_version"] == PLUGIN_VERSION
            assert pair_resp.json()["api_version"] == API_VERSION
            device_id = pair_resp.json()["device"]["device_id"]
            bearer = pair_resp.json()["bearer_token"]
            headers = {"Authorization": f"Bearer {bearer}"}

            # Unauthenticated fails
            assert client.get("/v1/widgets").status_code == 401

            # Push token registration rejects another device's id
            assert (
                client.post(
                    "/v1/devices/dev_other/push-token",
                    headers=headers,
                    json={"apns_token": "tok", "apns_environment": "sandbox", "push_mode": "widget"},
                ).status_code
                == 403
            )
            ok_push = client.post(
                f"/v1/devices/{device_id}/push-token",
                headers=headers,
                json={
                    "apns_token": "tok123",
                    "apns_environment": "sandbox",
                    "push_mode": "widget",
                    "active_slots": ["daily-brief"],
                },
            )
            assert ok_push.status_code == 200
            assert ok_push.json()["device"]["has_push_token"] is True

            # Publish widget and test ETag -> 304
            rec = store.upsert_widget("daily-brief", _payload("Morning"))
            r1 = client.get("/v1/widgets/daily-brief", headers=headers)
            assert r1.status_code == 200
            assert r1.headers["ETag"] == rec.etag
            assert r1.json()["payload"]["title"] == "Morning"

            r304 = client.get(
                "/v1/widgets/daily-brief",
                headers={**headers, "If-None-Match": rec.etag},
            )
            assert r304.status_code == 304

            # List slots
            lst = client.get("/v1/widgets", headers=headers)
            assert lst.status_code == 200
            assert lst.json()["widgets"][0]["widget_id"] == "daily-brief"

            # Internal notify enforces secret
            assert (
                client.post(
                    "/internal/notify",
                    json={"event": "widget_updated", "widget_id": "daily-brief"},
                ).status_code
                == 401
            )

            sub = app.state.hub.subscribe(device_id)
            notify_resp = client.post(
                "/internal/notify",
                headers={"X-Internal-Token": "secret-internal"},
                json={"event": "widget_updated", "widget_id": "daily-brief", "revision": rec.revision},
            )
            assert notify_resp.status_code == 200
            assert notify_resp.json()["subscribers_notified"] == 1
            ev = sub[1].get_nowait()
            assert ev["widget_id"] == "daily-brief"
            app.state.hub.unsubscribe(sub)
    finally:
        store.close()


def _large_payload() -> dict:
    return {
        "schema_version": 1,
        "title": "Large Widget",
        "body": {
            "type": "vstack",
            "children": [
                {"type": "text", "text": f"Row {i}: repeated status telemetry payload data."}
                for i in range(80)
            ][:40],
        },
        "families": {
            "large": {
                "type": "vstack",
                "children": [
                    {"type": "text", "text": f"Large row {i}: repeated status telemetry payload data."}
                    for i in range(40)
                ],
            }
        },
    }


def test_optional_gzip_threshold_headers_and_304(tmp_path: Path) -> None:
    import gzip as gzip_mod

    store = WidgetStore(tmp_path / "state.db")
    app = create_app(store)
    try:
        with TestClient(app) as client:
            pair_tok, _ = store.create_pairing_token()
            pair_resp = client.post(
                "/v1/devices/pair",
                json={"pairing_token": pair_tok, "device_name": "iPhone", "platform": "ios"},
            )
            headers = {"Authorization": f"Bearer {pair_resp.json()['bearer_token']}"}

            # Small payload (< 2 KB) is NOT compressed
            store.upsert_widget("small", _payload("Tiny"))
            small_resp = client.get(
                "/v1/widgets/small", headers={**headers, "Accept-Encoding": "gzip"}
            )
            assert small_resp.status_code == 200
            assert small_resp.headers.get("content-encoding") is None
            assert small_resp.headers.get("vary") == "Accept-Encoding"

            # Large payload (>= 2 KB) IS compressed when client accepts gzip
            large_rec = store.upsert_widget("large", _large_payload())
            assert len(json.dumps(large_rec.to_envelope()).encode("utf-8")) > 2048

            with client.stream(
                "GET",
                "/v1/widgets/large",
                headers={**headers, "Accept-Encoding": "gzip"},
            ) as large_resp:
                assert large_resp.status_code == 200
                assert large_resp.headers.get("content-encoding") == "gzip"
                assert large_resp.headers.get("vary") == "Accept-Encoding"
                assert large_resp.headers["etag"] == large_rec.etag
                raw_wire = b"".join(large_resp.iter_raw())
                uncompressed = gzip_mod.decompress(raw_wire)
                assert len(raw_wire) < len(uncompressed)
                assert json.loads(uncompressed)["payload"]["title"] == "Large Widget"

            # identity or gzip;q=0 does NOT compress
            for enc in ("identity", "gzip;q=0", "gzip; q=0.0"):
                plain = client.get(
                    "/v1/widgets/large", headers={**headers, "Accept-Encoding": enc}
                )
                assert plain.status_code == 200
                assert plain.headers.get("content-encoding") is None

            # ETag 304 still returns empty body with no Content-Encoding
            r304 = client.get(
                "/v1/widgets/large",
                headers={**headers, "If-None-Match": large_rec.etag, "Accept-Encoding": "gzip"},
            )
            assert r304.status_code == 304
            assert r304.content == b""
            assert r304.headers.get("content-encoding") is None
    finally:
        store.close()


def test_gzip_disabled_when_min_bytes_zero_and_sse_never_compressed(tmp_path: Path) -> None:
    store = WidgetStore(tmp_path / "state.db")
    app = create_app(store, gzip_min_bytes=0)
    try:
        with TestClient(app) as client:
            pair_tok, _ = store.create_pairing_token()
            pair_resp = client.post(
                "/v1/devices/pair",
                json={"pairing_token": pair_tok, "device_name": "Mac", "platform": "macos"},
            )
            headers = {"Authorization": f"Bearer {pair_resp.json()['bearer_token']}"}
            store.upsert_widget("large", _large_payload())

            resp = client.get(
                "/v1/widgets/large", headers={**headers, "Accept-Encoding": "gzip"}
            )
            assert resp.status_code == 200
            assert resp.headers.get("content-encoding") is None
            assert resp.headers.get("vary") is None

            # /v1/events SSE must never be gzip-compressed
            with client.stream(
                "GET",
                "/v1/events",
                headers={**headers, "Accept-Encoding": "gzip"},
            ) as sse_resp:
                assert sse_resp.status_code == 200
                assert sse_resp.headers["content-type"].startswith("text/event-stream")
                assert sse_resp.headers.get("content-encoding") is None
                first_line = next(sse_resp.iter_lines())
                assert first_line == "event: connected"
    finally:
        store.close()


def test_device_reports_widget_sizes(tmp_path: Path) -> None:
    store = WidgetStore(tmp_path / "state.db")
    try:
        with TestClient(create_app(store, internal_token="secret-internal")) as client:
            token, _ = store.create_pairing_token()
            paired = store.pair_device(pairing_token=token, device_name="iPhone", platform="ios")
            url = f"/v1/devices/{paired.device.device_id}/widget-sizes"
            headers = {"Authorization": f"Bearer {paired.bearer_token}"}
            body = {"widget_sizes": {"medium": {"width": 308, "height": 132}}}

            assert paired.device.to_public_dict()["widget_sizes"] == {}
            assert client.post(url, json=body).status_code == 401
            assert (
                client.post("/v1/devices/dev_other/widget-sizes", headers=headers, json=body).status_code
                == 403
            )
            for bad in ({"huge": {"width": 1, "height": 1}}, {"small": {"width": 0, "height": 10}}):
                assert client.post(url, headers=headers, json={"widget_sizes": bad}).status_code == 422

            assert client.post(url, headers=headers, json=body).status_code == 200
            assert store.list_devices()[0].to_public_dict()["widget_sizes"] == body["widget_sizes"]
    finally:
        store.close()
