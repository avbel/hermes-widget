from __future__ import annotations

import json
from pathlib import Path

import httpx
import jwt
from cryptography.hazmat.primitives import serialization
from cryptography.hazmat.primitives.asymmetric import ec

from hermes_widget.apns import APNS_PRODUCTION_HOST, APNS_SANDBOX_HOST, APNsClient, APNsConfig
from hermes_widget.dispatcher import WidgetDispatcher
from hermes_widget.store import DeviceRecord, WidgetStore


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


async def _dispatch(tmp_path: Path, responses: dict[str, httpx.Response]) -> tuple[list[str], DeviceRecord]:
    """Push to a device registered as production; responses are keyed by APNs host."""
    priv, _ = _test_ec_key_pem()
    hosts: list[str] = []

    def handler(request: httpx.Request) -> httpx.Response:
        host = f"https://{request.url.host}"
        hosts.append(host)
        return responses[host]

    cfg = APNsConfig(team_id="TEAM123456", key_id="KEY1234567", bundle_id="com.hermes.widget", private_key_pem=priv)
    store = WidgetStore(tmp_path / "state.db")
    try:
        token, _ = store.create_pairing_token()
        device = store.pair_device(
            pairing_token=token,
            device_name="iPhone",
            platform="ios",
            apns_environment="production",
            push_mode="widget",
            apns_token="tok",
        ).device
        dispatcher = WidgetDispatcher(
            store, apns_client=APNsClient(cfg, transport=httpx.MockTransport(handler)), notify_url=""
        )
        await dispatcher.dispatch_pushes("daily-brief", revision=1)
        updated = store.get_device(device.device_id)
        assert updated is not None
        return hosts, updated
    finally:
        store.close()


async def test_bad_device_token_switches_to_the_environment_that_accepts_it(tmp_path: Path) -> None:
    hosts, device = await _dispatch(
        tmp_path,
        {
            APNS_PRODUCTION_HOST: httpx.Response(400, json={"reason": "BadDeviceToken"}),
            APNS_SANDBOX_HOST: httpx.Response(200),
        },
    )
    assert hosts == [APNS_PRODUCTION_HOST, APNS_SANDBOX_HOST]
    assert device.apns_token == "tok"
    assert device.apns_environment == "sandbox"


async def test_token_rejected_by_both_environments_is_cleared(tmp_path: Path) -> None:
    bad = {"reason": "BadDeviceToken"}
    _, device = await _dispatch(
        tmp_path,
        {
            APNS_PRODUCTION_HOST: httpx.Response(400, json=bad),
            APNS_SANDBOX_HOST: httpx.Response(400, json=bad),
        },
    )
    assert device.apns_token is None
    assert device.apns_environment == "production"


async def test_token_is_kept_when_the_other_environment_is_unavailable(tmp_path: Path) -> None:
    _, device = await _dispatch(
        tmp_path,
        {
            APNS_PRODUCTION_HOST: httpx.Response(400, json={"reason": "BadDeviceToken"}),
            APNS_SANDBOX_HOST: httpx.Response(503, json={"reason": "ServiceUnavailable"}),
        },
    )
    assert device.apns_token == "tok"
    assert device.apns_environment == "production"
