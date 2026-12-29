"""CLI for running the Hermes Widget API server, pairing devices, and testing pushes."""

from __future__ import annotations

import argparse
import asyncio
import json
import os
import sys
import urllib.parse
from typing import Sequence

from .apns import APNsClient, APNsConfig
from .fcm import FCMClient, FCMConfig
from .server import DEFAULT_GZIP_MIN_BYTES
from .store import DEFAULT_DB_PATH, WidgetStore
from .version import API_VERSION, PLUGIN_NAME, PLUGIN_VERSION


def _default_gzip_min_bytes() -> int:
    raw = os.environ.get("HERMES_WIDGET_GZIP_MIN_BYTES", "").strip()
    return int(raw) if raw else DEFAULT_GZIP_MIN_BYTES


def setup_subparser(parser: argparse.ArgumentParser) -> None:
    """Attach hermes-widget flags and subcommands to *parser* (used by Hermes CLI and standalone)."""
    parser.add_argument("--db", default=str(DEFAULT_DB_PATH), help="Path to SQLite state database.")
    sub = parser.add_subparsers(dest="widget_command", required=True)

    serve = sub.add_parser("serve", help="Run the FastAPI HTTP/SSE widget API server.")
    serve.add_argument(
        "--host",
        default="127.0.0.1",
        help="Bind address (keep 127.0.0.1 behind Tailscale Serve/Funnel or a TLS reverse proxy; only use 0.0.0.0 with a LAN firewall).",
    )
    serve.add_argument("--port", type=int, default=8787, help="Port to bind.")
    serve.add_argument(
        "--gzip-min-bytes",
        type=int,
        default=_default_gzip_min_bytes(),
        help="Compress widget JSON responses >= N bytes with gzip when client sends Accept-Encoding: gzip (0 disables; default: 2048).",
    )

    pair = sub.add_parser("pair", help="Create a one-time pairing token for an Apple device.")
    pair.add_argument(
        "--url",
        default=os.environ.get("HERMES_WIDGET_PUBLIC_URL", "http://127.0.0.1:8787"),
        help="Public/LAN/Tailscale base URL encoded in the pairing URI.",
    )
    pair.add_argument("--label", default="", help="Optional label for this pairing token.")
    pair.add_argument("--ttl", type=int, default=600, help="Token lifetime in seconds (default: 600).")
    pair.add_argument("--json", action="store_true", dest="as_json", help="Emit JSON output.")

    sub.add_parser("status", help="Show paired devices, widget slots, and APNs configuration status.")
    sub.add_parser("list", help="List widget slots and revisions.")

    push = sub.add_parser("test-push", help="Send a test APNs push to a paired device.")
    push.add_argument("device_id", help="Target device_id.")
    push.add_argument("--widget-id", default="daily-brief", help="Widget slot ID included in background pushes.")


def _build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(
        prog="hermes widget",
        description="Manage Hermes AI Widget server and paired devices.",
    )
    setup_subparser(parser)
    return parser


def format_pairing_uri(base_url: str, token: str) -> str:
    params = urllib.parse.urlencode({"url": base_url.rstrip("/"), "token": token})
    return f"hermes-widget://pair?{params}"


def dispatch_parsed(args: argparse.Namespace, *, store: WidgetStore | None = None) -> int:
    owns_store = store is None
    st = store if store is not None else WidgetStore(args.db)
    command = getattr(args, "widget_command", None)

    try:
        if command == "serve":
            import uvicorn

            from .server import create_app

            apns_cfg = APNsConfig.from_env()
            apns_client = APNsClient(apns_cfg) if apns_cfg else None
            fcm_cfg = FCMConfig.from_env()
            fcm_client = FCMClient(fcm_cfg) if fcm_cfg else None
            internal_token = os.environ.get("HERMES_WIDGET_INTERNAL_TOKEN")
            app = create_app(
                st,
                apns_client=apns_client,
                fcm_client=fcm_client,
                internal_token=internal_token,
                gzip_min_bytes=args.gzip_min_bytes,
            )
            uvicorn.run(app, host=args.host, port=args.port, timeout_graceful_shutdown=5)
            return 0

        if command == "pair":
            token, expires_at = st.create_pairing_token(label=args.label, ttl_seconds=args.ttl)
            uri = format_pairing_uri(args.url, token)
            if args.as_json:
                print(json.dumps({"token": token, "uri": uri, "expires_at": expires_at}, indent=2))
            else:
                print(f"Pairing token: {token}")
                print(f"Pairing URI:   {uri}")
                print(f"Expires at:    {int(expires_at)} (epoch seconds)")
                try:
                    import qrcode

                    qr = qrcode.QRCode(border=1)
                    qr.add_data(uri)
                    qr.make(fit=True)
                    qr.print_ascii(invert=True)
                except ImportError:
                    pass
            return 0

        if command == "status":
            apns_cfg = APNsConfig.from_env()
            fcm_cfg = FCMConfig.from_env()
            report = {
                "plugin": PLUGIN_NAME,
                "plugin_version": PLUGIN_VERSION,
                "api_version": API_VERSION,
                "db_path": str(st.db_path),
                "apns_configured": apns_cfg is not None,
                "fcm_configured": fcm_cfg is not None,
                "devices": [d.to_public_dict() for d in st.list_devices()],
                "widgets": st.list_widgets(),
            }
            print(json.dumps(report, indent=2))
            return 0

        if command == "list":
            print(json.dumps({"widgets": st.list_widgets()}, indent=2))
            return 0

        if command == "test-push":
            device = st.get_device(args.device_id)
            if device is None:
                print(f"Unknown device_id: {args.device_id}", file=sys.stderr)
                return 1
            if device.push_mode == "fcm":
                fcm_cfg = FCMConfig.from_env()
                if fcm_cfg is None:
                    print(
                        "FCM is not configured. Set HERMES_FCM_SERVICE_ACCOUNT_PATH "
                        "(or place fcm-service-account.json in $HERMES_HOME/widget/).",
                        file=sys.stderr,
                    )
                    return 2
                fcm_client = FCMClient(fcm_cfg)
                result = asyncio.run(fcm_client.send_update(device, widget_id=args.widget_id))
                if result.should_delete_token and result.token:
                    st.clear_apns_token(result.token)
                print(json.dumps(result.__dict__, indent=2))
                return 0 if result.ok else 1

            apns_cfg = APNsConfig.from_env()
            if apns_cfg is None:
                print(
                    "APNs is not configured. Set HERMES_APNS_TEAM_ID, HERMES_APNS_KEY_ID, "
                    "HERMES_APNS_BUNDLE_ID, HERMES_APNS_KEY_PATH.",
                    file=sys.stderr,
                )
                return 2
            client = APNsClient(apns_cfg)
            result = asyncio.run(client.send_update(device, widget_id=args.widget_id))
            if result.ok and result.environment != device.apns_environment:
                st.set_apns_environment(device.device_id, result.environment)
            if result.should_delete_token and result.token:
                st.clear_apns_token(result.token)
            print(json.dumps(result.__dict__, indent=2))
            return 0 if result.ok else 1

        return 1
    finally:
        if owns_store:
            st.close()


def run_cli(argv: Sequence[str] | None = None, *, store: WidgetStore | None = None) -> int:
    parser = _build_parser()
    args = parser.parse_args(list(argv) if argv is not None else None)
    return dispatch_parsed(args, store=store)


def main() -> None:
    raise SystemExit(run_cli())


if __name__ == "__main__":
    main()
