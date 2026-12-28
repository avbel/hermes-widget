from __future__ import annotations

from pathlib import Path

import pytest

from hermes_widget.store import WidgetStore, WidgetStoreError


def _sample_payload(title: str) -> dict:
    return {
        "schema_version": 1,
        "title": title,
        "body": {"type": "text", "text": title},
    }


def test_pairing_and_auth(tmp_path: Path) -> None:
    store = WidgetStore(tmp_path / "state.db")
    try:
        pair_tok, _ = store.create_pairing_token(label="iPhone")
        res = store.pair_device(
            pairing_token=pair_tok,
            device_name="Alex iPhone",
            platform="ios",
            os_version="26.1",
            apns_environment="sandbox",
            push_mode="widget",
            apns_token="abc123",
            active_slots=["daily-brief"],
        )
        assert res.device.device_name == "Alex iPhone"
        assert store.authenticate_device(res.bearer_token) is not None
        assert store.authenticate_device("wrong-token") is None

        # Single-use token cannot be reused
        with pytest.raises(WidgetStoreError, match="already been used"):
            store.pair_device(
                pairing_token=pair_tok,
                device_name="Duplicate",
                platform="ios",
            )
    finally:
        store.close()


def test_shared_vs_override_and_push_targets(tmp_path: Path) -> None:
    store = WidgetStore(tmp_path / "state.db")
    try:
        t1, _ = store.create_pairing_token()
        d1 = store.pair_device(
            pairing_token=t1,
            device_name="iPhone 26",
            platform="ios",
            os_version="26.0",
            apns_environment="production",
            push_mode="widget",
            apns_token="tok_d1",
            active_slots=["daily-brief"],
        ).device

        t2, _ = store.create_pairing_token()
        d2 = store.pair_device(
            pairing_token=t2,
            device_name="iPhone 18",
            platform="ios",
            os_version="18.6",
            apns_environment="sandbox",
            push_mode="background",
            apns_token="tok_d2",
            active_slots=["daily-brief"],
        ).device

        t3, _ = store.create_pairing_token()
        d3 = store.pair_device(
            pairing_token=t3,
            device_name="Mac Mini",
            platform="macos",
            os_version="15.5",
            push_mode="none",
            active_slots=["other-slot"],
        ).device

        shared = store.upsert_widget("daily-brief", _sample_payload("Shared v1"))
        assert shared.revision == 1
        assert shared.scope == "shared"
        assert store.get_widget("daily-brief", device_id=d1.device_id).payload["title"] == "Shared v1"

        override = store.upsert_widget(
            "daily-brief", _sample_payload("Override d1"), device_id=d1.device_id
        )
        assert override.revision == 2
        assert override.scope == "override"
        assert store.get_widget("daily-brief", device_id=d1.device_id).payload["title"] == "Override d1"
        assert store.get_widget("daily-brief", device_id=d2.device_id).payload["title"] == "Shared v1"

        # Broadcast push targets d2 only (d1 has an override, d3 has push_mode=none and different slot)
        broadcast_targets = store.get_push_targets("daily-brief")
        assert [d.device_id for d in broadcast_targets] == [d2.device_id]

        # Targeted override push targets d1
        override_targets = store.get_push_targets("daily-brief", device_id=d1.device_id)
        assert [d.device_id for d in override_targets] == [d1.device_id]

        # Clear override falls back to shared
        assert store.clear_widget("daily-brief", device_id=d1.device_id) == 1
        assert store.get_widget("daily-brief", device_id=d1.device_id).payload["title"] == "Shared v1"

        # Clear APNs token removes it
        assert store.clear_apns_token("tok_d2") == 1
        assert store.get_device(d2.device_id).apns_token is None

        # Ensure d3 exists
        assert store.get_device(d3.device_id) is not None
    finally:
        store.close()


def test_revision_monotonic_across_clear_and_recreate(tmp_path: Path) -> None:
    store = WidgetStore(tmp_path / "state.db")
    try:
        r1 = store.upsert_widget("daily-brief", _sample_payload("v1"))
        assert r1.revision == 1
        assert store.clear_widget("daily-brief") == 1
        assert store.get_widget("daily-brief") is None
        r2 = store.upsert_widget("daily-brief", _sample_payload("v2"))
        assert r2.revision > r1.revision
    finally:
        store.close()


def test_templated_slot_merge_override_clone_and_static_clear(tmp_path: Path) -> None:
    store = WidgetStore(tmp_path / "state.db")
    try:
        tok, _ = store.create_pairing_token()
        dev = store.pair_device(
            pairing_token=tok,
            device_name="iPhone",
            platform="ios",
            os_version="26.0",
        ).device

        tpl = {
            "schema_version": 1,
            "title": "{{ title }}",
            "accent_color": "{{ 'positive' if ok else 'danger' }}",
            "body": {
                "type": "metric",
                "label": "CPU",
                "value": "{{ cpu | round(1) }}%",
                "color": "{{ 'positive' if ok else 'danger' }}",
            },
        }
        rec1 = store.upsert_widget(
            "sys-health", tpl, params={"title": "NAS", "cpu": 25.0, "ok": True}
        )
        assert rec1.has_template is True
        assert rec1.template_vars == ("cpu", "ok", "title")
        assert rec1.payload["body"]["value"] == "25.0%"
        assert rec1.payload["accent_color"] == "positive"

        # Partial params-only update merges into stored params
        rec2 = store.upsert_widget("sys-health", params={"cpu": 82.4, "ok": False})
        assert rec2.revision > rec1.revision
        assert rec2.etag != rec1.etag
        assert rec2.payload["title"] == "NAS"
        assert rec2.payload["body"]["value"] == "82.4%"
        assert rec2.payload["accent_color"] == "danger"
        assert rec2.params == {"title": "NAS", "cpu": 82.4, "ok": False}

        # list_widgets exposes metadata for LLM (device_id=None), omits it for devices
        admin_list = store.list_widgets()
        assert admin_list[0]["has_template"] is True
        assert admin_list[0]["template_vars"] == ["cpu", "ok", "title"]
        assert admin_list[0]["params"] == {"title": "NAS", "cpu": 82.4, "ok": False}

        dev_list = store.list_widgets(device_id=dev.device_id)
        assert "has_template" not in dev_list[0]
        assert "template_vars" not in dev_list[0]
        assert "params" not in dev_list[0]

        # Per-device params-only override clones shared template without mutating shared slot
        ov = store.upsert_widget("sys-health", params={"title": "Mac", "cpu": 12.0, "ok": True}, device_id=dev.device_id)
        assert ov.scope == "override"
        assert ov.has_template is True
        assert ov.payload["title"] == "Mac"
        assert store.get_widget("sys-health").payload["title"] == "NAS"
        assert store.get_widget("sys-health", device_id=dev.device_id).payload["title"] == "Mac"

        # Sending a new payload + params replaces stored params
        tpl2 = {
            "schema_version": 1,
            "body": {"type": "text", "text": "Host: {{ host }}"},
        }
        rec3 = store.upsert_widget("sys-health", tpl2, params={"host": "alpha"})
        assert rec3.params == {"host": "alpha"}
        assert rec3.template_vars == ("host",)

        # Sending static payload (no params) clears template metadata
        rec4 = store.upsert_widget("sys-health", _sample_payload("Static now"))
        assert rec4.has_template is False
        assert rec4.template_vars == ()
        assert rec4.params is None

        # params-only on static or nonexistent slot fails cleanly
        with pytest.raises(WidgetStoreError, match="no template"):
            store.upsert_widget("sys-health", params={"host": "beta"})
        with pytest.raises(WidgetStoreError, match="does not exist"):
            store.upsert_widget("missing-slot", params={"x": 1})
    finally:
        store.close()


def test_migrates_legacy_db_without_template_columns(tmp_path: Path) -> None:
    import sqlite3

    db_path = tmp_path / "legacy.db"
    conn = sqlite3.connect(str(db_path))
    conn.executescript(
        """
        CREATE TABLE widget_slots (
            widget_id TEXT PRIMARY KEY,
            revision INTEGER NOT NULL,
            etag TEXT NOT NULL,
            payload_json TEXT NOT NULL,
            updated_at REAL NOT NULL
        );
        CREATE TABLE widget_overrides (
            widget_id TEXT NOT NULL,
            device_id TEXT NOT NULL,
            revision INTEGER NOT NULL,
            etag TEXT NOT NULL,
            payload_json TEXT NOT NULL,
            updated_at REAL NOT NULL,
            PRIMARY KEY (widget_id, device_id)
        );
        CREATE TABLE devices (
            device_id TEXT PRIMARY KEY,
            device_name TEXT NOT NULL,
            platform TEXT NOT NULL,
            os_version TEXT NOT NULL DEFAULT '',
            bearer_hash TEXT NOT NULL,
            apns_token TEXT,
            apns_environment TEXT NOT NULL DEFAULT 'sandbox',
            push_mode TEXT NOT NULL DEFAULT 'none',
            active_slots_json TEXT NOT NULL DEFAULT '[]',
            created_at REAL NOT NULL,
            last_seen_at REAL NOT NULL
        );
        INSERT INTO devices (device_id, device_name, platform, bearer_hash, apns_token, created_at, last_seen_at)
        VALUES ('dev_old', 'iPhone', 'ios', 'hash', 'tok', 100.0, 100.0);
        INSERT INTO widget_slots (widget_id, revision, etag, payload_json, updated_at)
        VALUES ('old-slot', 3, '"3-old"', '{"body":{"text":"Old","type":"text"},"schema_version":1,"title":"Old"}', 100.0);
        """
    )
    conn.commit()
    conn.close()

    store = WidgetStore(db_path)
    try:
        rec = store.get_widget("old-slot")
        assert rec is not None
        assert rec.payload["title"] == "Old"
        assert rec.has_template is False
        assert rec.params is None
        device = store.get_device("dev_old")
        assert device is not None
        assert device.apns_token == "tok"
        assert device.widget_sizes == {}
    finally:
        store.close()
