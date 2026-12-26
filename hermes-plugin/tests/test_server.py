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
