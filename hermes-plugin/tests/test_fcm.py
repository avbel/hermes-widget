"""Unit tests for FCM HTTP v1 client, dispatcher routing, /health, and CLI test-push."""

from __future__ import annotations

import asyncio
import json
from pathlib import Path
from urllib.parse import parse_qs

import httpx
import jwt
from cryptography.hazmat.primitives import serialization
from cryptography.hazmat.primitives.asymmetric import rsa
from fastapi.testclient import TestClient

from hermes_widget.apns import APNsClient, APNsConfig
from hermes_widget.cli import run_cli
from hermes_widget.dispatcher import WidgetDispatcher
from hermes_widget.fcm import FCMClient, FCMConfig, FCM_SCOPE
from hermes_widget.server import create_app
from hermes_widget.store import WidgetStore


def _make_rsa_key_pem() -> tuple[str, str]:
    key = rsa.generate_private_key(public_exponent=65537, key_size=2048)
    priv_pem = key.private_bytes(
        encoding=serialization.Encoding.PEM,
        format=serialization.PrivateFormat.PKCS8,
        encryption_algorithm=serialization.NoEncryption(),
    ).decode("utf-8")
    pub_pem = key.public_key().public_bytes(
        encoding=serialization.Encoding.PEM,
        format=serialization.PublicFormat.SubjectPublicKeyInfo,
    ).decode("utf-8")
    return priv_pem, pub_pem


def _write_service_account(path: Path, priv_pem: str, *, project_id: str = "demo-project") -> Path:
    sa = {
        "type": "service_account",
        "project_id": project_id,
        "client_email": "fcm-sender@demo-project.iam.gserviceaccount.com",
        "private_key": priv_pem,
        "token_uri": "https://oauth2.googleapis.com/token",
    }
    path.write_text(json.dumps(sa), encoding="utf-8")
    return path


def test_fcm_config_from_service_account_and_env(tmp_path: Path, monkeypatch) -> None:
    priv_pem, _ = _make_rsa_key_pem()
    sa_path = _write_service_account(tmp_path / "fcm-service-account.json", priv_pem)
    env_file = tmp_path / "fcm.env"
    env_file.write_text(f"HERMES_FCM_SERVICE_ACCOUNT_PATH={sa_path}\n", encoding="utf-8")

    monkeypatch.delenv("HERMES_FCM_SERVICE_ACCOUNT_PATH", raising=False)
    monkeypatch.delenv("HERMES_FCM_PROJECT_ID", raising=False)

    cfg = FCMConfig.from_env(env_file)
    assert cfg is not None
    assert cfg.project_id == "demo-project"
    assert cfg.client_email == "fcm-sender@demo-project.iam.gserviceaccount.com"

    # Override project_id via env
    monkeypatch.setenv("HERMES_FCM_PROJECT_ID", "override-project")
    cfg2 = FCMConfig.from_env(env_file)
    assert cfg2 is not None
    assert cfg2.project_id == "override-project"


def test_fcm_oauth_jwt_caching_and_request_framing() -> None:
    priv_pem, pub_pem = _make_rsa_key_pem()
    cfg = FCMConfig(
        project_id="hermes-proj",
        client_email="sender@hermes-proj.iam.gserviceaccount.com",
        private_key_pem=priv_pem,
    )

    token_calls = 0
    fcm_requests: list[httpx.Request] = []

    def handler(request: httpx.Request) -> httpx.Response:
        nonlocal token_calls
        if str(request.url) == cfg.token_uri:
            token_calls += 1
            form = parse_qs(request.content.decode("utf-8"))
            assert form["grant_type"] == ["urn:ietf:params:oauth:grant-type:jwt-bearer"]
            assertion = form["assertion"][0]
            claims = jwt.decode(
                assertion,
                pub_pem,
                algorithms=["RS256"],
                audience=cfg.token_uri,
            )
            assert claims["iss"] == cfg.client_email
            assert claims["sub"] == cfg.client_email
            assert claims["scope"] == FCM_SCOPE
            return httpx.Response(200, json={"access_token": "ya29.test_token", "expires_in": 3600})

        fcm_requests.append(request)
        return httpx.Response(200, json={"name": "projects/hermes-proj/messages/123"})

    client = FCMClient(cfg, transport=httpx.MockTransport(handler))
    store_dummy = type("D", (), {})()
    del store_dummy

    from hermes_widget.store import DeviceRecord

    dev = DeviceRecord(
        device_id="dev_android_1",
        device_name="Pixel 8",
        platform="android",
        os_version="16",
        apns_token="fcm_tok_abc",
        apns_environment="production",
        push_mode="fcm",
        active_slots=["weather"],
        created_at=0.0,
        last_seen_at=0.0,
    )

    r1 = asyncio.run(client.send_update(dev, widget_id="weather", revision=12))
    r2 = asyncio.run(client.send_update(dev, widget_id="weather", revision=13, event="widget_cleared"))

    assert r1.ok and r2.ok
    assert token_calls == 1  # cached OAuth2 access token reused
    assert len(fcm_requests) == 2

    req1 = fcm_requests[0]
    assert str(req1.url) == "https://fcm.googleapis.com/v1/projects/hermes-proj/messages:send"
    assert req1.headers["authorization"] == "Bearer ya29.test_token"
    body1 = json.loads(req1.content.decode("utf-8"))
    assert body1["message"]["token"] == "fcm_tok_abc"
    assert body1["message"]["android"]["priority"] == "HIGH"
    assert body1["message"]["android"]["collapse_key"] == "hermes_widget_weather"
    assert body1["message"]["data"] == {
        "event": "widget_updated",
        "widget_id": "weather",
        "revision": "12",
    }

    body2 = json.loads(fcm_requests[1].content.decode("utf-8"))
    assert body2["message"]["data"]["event"] == "widget_cleared"
    assert body2["message"]["data"]["revision"] == "13"


def test_fcm_unregistered_clears_token_and_dispatcher_routes(tmp_path: Path) -> None:
    store = WidgetStore(tmp_path / "state.db")
    try:
        # Pair one Android (FCM) device and one iOS (APNs) device
        t1, _ = store.create_pairing_token(label="android")
        android = store.pair_device(
            pairing_token=t1,
            device_name="Pixel",
            platform="android",
            os_version="16",
            apns_environment="production",
            push_mode="fcm",
            apns_token="fcm_stale_tok",
            active_slots=["weather"],
        ).device

        t2, _ = store.create_pairing_token(label="ios")
        ios = store.pair_device(
            pairing_token=t2,
            device_name="iPhone",
            platform="ios",
            os_version="26.0",
            apns_environment="sandbox",
            push_mode="widget",
            apns_token="apns_live_tok",
            active_slots=["weather"],
        ).device

        priv_pem, _ = _make_rsa_key_pem()
        fcm_cfg = FCMConfig(
            project_id="proj",
            client_email="sender@proj.iam.gserviceaccount.com",
            private_key_pem=priv_pem,
        )

        def fcm_handler(request: httpx.Request) -> httpx.Response:
            if str(request.url) == fcm_cfg.token_uri:
                return httpx.Response(200, json={"access_token": "tok", "expires_in": 3600})
            return httpx.Response(
                404,
                json={
                    "error": {
                        "code": 404,
                        "message": "Requested entity was not found.",
                        "status": "NOT_FOUND",
                        "details": [
                            {"@type": "type.googleapis.com/google.firebase.fcm.v1.FcmError", "errorCode": "UNREGISTERED"}
                        ],
                    }
                },
            )

        from cryptography.hazmat.primitives.asymmetric import ec

        ec_pem = ec.generate_private_key(ec.SECP256R1()).private_bytes(
            encoding=serialization.Encoding.PEM,
            format=serialization.PrivateFormat.PKCS8,
            encryption_algorithm=serialization.NoEncryption(),
        ).decode("utf-8")
        apns_cfg = APNsConfig(team_id="TEAM", key_id="KEY", bundle_id="com.hermes.aiwidget", private_key_pem=ec_pem)

        apns_hits: list[str] = []

        def apns_handler(request: httpx.Request) -> httpx.Response:
            apns_hits.append(str(request.url))
            return httpx.Response(200)

        dispatcher = WidgetDispatcher(
            store,
            apns_client=APNsClient(apns_cfg, transport=httpx.MockTransport(apns_handler)),
            fcm_client=FCMClient(fcm_cfg, transport=httpx.MockTransport(fcm_handler)),
            notify_url="",
        )

        payload = {"schema_version": 1, "title": "Weather", "body": {"type": "text", "text": "Hi"}}
        _, results, _ = asyncio.run(dispatcher.publish_update("weather", payload))

        by_mode = {r.push_mode: r for r in results}
        assert set(by_mode.keys()) == {"fcm", "widget"}
        assert by_mode["fcm"].should_delete_token is True
        assert by_mode["fcm"].reason == "UNREGISTERED"
        assert by_mode["widget"].ok is True
        assert len(apns_hits) == 1

        # Stale FCM token was cleared automatically; iOS token remains.
        refreshed_android = store.get_device(android.device_id)
        refreshed_ios = store.get_device(ios.device_id)
        assert refreshed_android is not None and refreshed_android.apns_token is None
        assert refreshed_ios is not None and refreshed_ios.apns_token == "apns_live_tok"
    finally:
        store.close()


def test_server_health_and_push_token_alias(tmp_path: Path) -> None:
    store = WidgetStore(tmp_path / "state.db")
    try:
        priv_pem, _ = _make_rsa_key_pem()
        fcm_cfg = FCMConfig(
            project_id="proj",
            client_email="sender@proj.iam.gserviceaccount.com",
            private_key_pem=priv_pem,
        )
        app = create_app(store, fcm_client=FCMClient(fcm_cfg))
        client = TestClient(app)

        health = client.get("/health").json()
        assert health["fcm_configured"] is True
        assert health["apns_configured"] is False

        token, _ = store.create_pairing_token()
        paired = client.post(
            "/v1/devices/pair",
            json={
                "pairing_token": token,
                "device_name": "Pixel 9",
                "platform": "android",
                "os_version": "16",
                "push_mode": "fcm",
                "push_token": "fcm_alias_tok",
            },
        )
        assert paired.status_code == 200
        dev_id = paired.json()["device"]["device_id"]
        bearer = paired.json()["bearer_token"]
        assert paired.json()["device"]["has_push_token"] is True

        upd = client.post(
            f"/v1/devices/{dev_id}/push-token",
            headers={"Authorization": f"Bearer {bearer}"},
            json={
                "push_token": "fcm_rotated_tok",
                "apns_environment": "production",
                "push_mode": "fcm",
            },
        )
        assert upd.status_code == 200
        stored = store.get_device(dev_id)
        assert stored is not None and stored.apns_token == "fcm_rotated_tok"
    finally:
        store.close()


def test_cli_test_push_fcm_unconfigured(tmp_path: Path, monkeypatch, capsys) -> None:
    db_path = tmp_path / "state.db"
    store = WidgetStore(db_path)
    try:
        t, _ = store.create_pairing_token()
        dev = store.pair_device(
            pairing_token=t,
            device_name="Pixel",
            platform="android",
            os_version="16",
            apns_environment="production",
            push_mode="fcm",
            apns_token="fcm_tok",
        ).device
    finally:
        store.close()

    monkeypatch.setenv("HERMES_HOME", str(tmp_path))
    monkeypatch.delenv("HERMES_FCM_SERVICE_ACCOUNT_PATH", raising=False)
    monkeypatch.delenv("HERMES_FCM_PROJECT_ID", raising=False)

    rc = run_cli(["--db", str(db_path), "test-push", dev.device_id])
    assert rc == 2
    assert "FCM is not configured" in capsys.readouterr().err
