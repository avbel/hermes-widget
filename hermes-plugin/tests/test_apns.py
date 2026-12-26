from __future__ import annotations

import json

import httpx
import jwt
from cryptography.hazmat.primitives import serialization
from cryptography.hazmat.primitives.asymmetric import ec

from hermes_widget.apns import APNS_PRODUCTION_HOST, APNS_SANDBOX_HOST, APNsClient, APNsConfig
from hermes_widget.store import DeviceRecord


def _test_ec_key_pem() -> tuple[str, str]:
    key = ec.generate_private_key(ec.SECP256R1())
    priv = key.private_bytes(
        serialization.Encoding.PEM,
        serialization.PrivateFormat.PKCS8,
        serialization.NoEncryption(),
    ).decode("utf-8")
    pub = key.public_key().public_bytes(
        serialization.Encoding.PEM,
        serialization.PublicFormat.SubjectPublicKeyInfo,
    ).decode("utf-8")
    return priv, pub


async def test_apns_widget_and_background_framing() -> None:
    priv, pub = _test_ec_key_pem()
    captured: list[httpx.Request] = []

    def handler(request: httpx.Request) -> httpx.Response:
        captured.append(request)
        if request.url.path.endswith("deadtoken"):
            return httpx.Response(410, json={"reason": "Unregistered"})
        return httpx.Response(200)

    cfg = APNsConfig(team_id="TEAM123456", key_id="KEY1234567", bundle_id="com.hermes.widget", private_key_pem=priv)
    client = APNsClient(cfg, transport=httpx.MockTransport(handler))

    dev26 = DeviceRecord(
        device_id="d26",
        device_name="iPhone 26",
        platform="ios",
        os_version="26.0",
        apns_token="tok26",
        apns_environment="production",
        push_mode="widget",
        active_slots=[],
        created_at=0,
        last_seen_at=0,
    )
    res26 = await client.send_update(dev26, widget_id="daily-brief", revision=7)
    assert res26.ok
    assert not res26.should_delete_token

    req26 = captured[0]
    assert str(req26.url) == f"{APNS_PRODUCTION_HOST}/3/device/tok26"
    assert req26.headers["apns-push-type"] == "widgets"
    assert req26.headers["apns-topic"] == "com.hermes.widget.push-type.widgets"
    assert req26.headers["apns-priority"] == "10"
    assert json.loads(req26.content) == {"aps": {"content-changed": True}}

    # Verify ES256 JWT signed cleanly with kid & iss
    bearer = req26.headers["authorization"].split(" ", 1)[1]
    claims = jwt.decode(bearer, pub, algorithms=["ES256"])
    assert claims["iss"] == "TEAM123456"
    assert jwt.get_unverified_header(bearer)["kid"] == "KEY1234567"

    dev18 = DeviceRecord(
        device_id="d18",
        device_name="iPhone 18",
        platform="ios",
        os_version="18.5",
        apns_token="deadtoken",
        apns_environment="sandbox",
        push_mode="background",
        active_slots=[],
        created_at=0,
        last_seen_at=0,
    )
    res18 = await client.send_update(dev18, widget_id="daily-brief", revision=7)
    assert not res18.ok
    assert res18.status_code == 410
    assert res18.reason == "Unregistered"
    assert res18.should_delete_token

    req18 = captured[1]
    assert str(req18.url) == f"{APNS_SANDBOX_HOST}/3/device/deadtoken"
    assert req18.headers["apns-push-type"] == "background"
    assert req18.headers["apns-topic"] == "com.hermes.widget"
    assert req18.headers["apns-priority"] == "5"
    assert json.loads(req18.content) == {
        "aps": {"content-available": 1},
        "widget_id": "daily-brief",
        "revision": 7,
    }


def test_apns_config_from_env_file_fallback(tmp_path: object, monkeypatch: object) -> None:
    from pathlib import Path

    priv, _ = _test_ec_key_pem()
    key_file = Path(str(tmp_path)) / "AuthKey_TEST123456.p8"
    key_file.write_text(priv, encoding="utf-8")
    env_file = Path(str(tmp_path)) / "apns.env"
    env_file.write_text(
        f"# comment\n"
        f"HERMES_APNS_TEAM_ID=TEAM999999\n"
        f"HERMES_APNS_KEY_ID=TEST123456\n"
        f"HERMES_APNS_BUNDLE_ID=com.example.widget\n"
        f"HERMES_APNS_KEY_PATH={key_file}\n",
        encoding="utf-8",
    )
    for var in ("HERMES_APNS_TEAM_ID", "HERMES_APNS_KEY_ID", "HERMES_APNS_BUNDLE_ID", "HERMES_APNS_KEY_PATH"):
        monkeypatch.delenv(var, raising=False)  # type: ignore[attr-defined]

    cfg = APNsConfig.from_env(env_file=env_file)
    assert cfg is not None
    assert cfg.team_id == "TEAM999999"
    assert cfg.key_id == "TEST123456"
    assert cfg.bundle_id == "com.example.widget"

    monkeypatch.setenv("HERMES_APNS_BUNDLE_ID", "com.override.widget")  # type: ignore[attr-defined]
    cfg2 = APNsConfig.from_env(env_file=env_file)
    assert cfg2 is not None
    assert cfg2.bundle_id == "com.override.widget"
