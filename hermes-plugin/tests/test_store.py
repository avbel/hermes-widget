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
