from __future__ import annotations

import argparse
import json
from pathlib import Path
from typing import Any, Callable

import httpx

import hermes_widget
from hermes_widget.cli import run_cli
from hermes_widget.dispatcher import WidgetDispatcher
from hermes_widget.store import WidgetStore
from hermes_widget.tools import make_handlers


class FakePluginContext:
    def __init__(self) -> None:
        self.tools: dict[str, dict[str, Any]] = {}
        self.cli_commands: dict[str, Any] = {}
        self.skills: dict[str, dict[str, Any]] = {}

    def register_tool(self, *, name: str, toolset: str, schema: dict, handler: Any, emoji: str = "", **_: Any) -> None:
        self.tools[name] = {"toolset": toolset, "schema": schema, "handler": handler, "emoji": emoji}

    def register_cli_command(
        self,
        name: str,
        help: str,
        setup_fn: Callable,
        handler_fn: Callable | None = None,
        description: str = "",
    ) -> None:
        self.cli_commands[name] = {
            "help": help,
            "setup_fn": setup_fn,
            "handler_fn": handler_fn,
            "description": description,
        }

    def register_skill(self, name: str, path: Path, description: str = "") -> None:
        self.skills[name] = {"path": path, "description": description}


def test_register_exposes_tools_and_cli(tmp_path: Path, capsys: Any) -> None:
    ctx = FakePluginContext()
    hermes_widget.register(ctx)
    assert set(ctx.tools.keys()) == {
        "widget_update",
        "widget_list",
        "widget_list_devices",
        "widget_clear",
    }
    assert "widget" in ctx.cli_commands
    assert "hermes-widget" in ctx.skills
    assert ctx.skills["hermes-widget"]["path"].is_file()

    entry = ctx.cli_commands["widget"]
    parser = argparse.ArgumentParser()
    entry["setup_fn"](parser)
    args = parser.parse_args(["--db", str(tmp_path / "cli.db"), "list"])
    assert entry["handler_fn"] is not None
    rc = entry["handler_fn"](args)
    assert rc == 0
    assert json.loads(capsys.readouterr().out) == {"widgets": []}


def test_tool_handlers_and_cli(tmp_path: Path, capsys: Any) -> None:
    store = WidgetStore(tmp_path / "state.db")
    notified_events: list[dict] = []

    def notify_handler(request: httpx.Request) -> httpx.Response:
        notified_events.append(json.loads(request.content))
        return httpx.Response(200, json={"ok": True})

    dispatcher = WidgetDispatcher(
        store,
        notify_url="http://127.0.0.1:8787/internal/notify",
        notify_transport=httpx.MockTransport(notify_handler),
    )
    handlers = make_handlers(store=store, dispatcher=dispatcher)

    try:
        # Invalid payload returns structured error
        bad = json.loads(
            handlers["widget_update"](
                {"widget_id": "bad!", "payload": {"schema_version": 1, "body": {"type": "text", "text": "x"}}}
            )
        )
        assert bad["ok"] is False

        # Neither payload nor params returns error
        empty = json.loads(handlers["widget_update"]({"widget_id": "daily-brief"}))
        assert empty["ok"] is False

        ok = json.loads(
            handlers["widget_update"](
                {
                    "widget_id": "daily-brief",
                    "payload": {
                        "schema_version": 1,
                        "title": "Hello",
                        "body": {"type": "text", "text": "Hello **World**", "markdown": True},
                    },
                }
            )
        )
        assert ok["ok"] is True
        assert ok["has_template"] is False
        assert ok["sse_notified"] is True
        assert notified_events[0]["event"] == "widget_updated"

        # Templated create + params-only merge update
        tpl_ok = json.loads(
            handlers["widget_update"](
                {
                    "widget_id": "templated",
                    "payload": {
                        "schema_version": 1,
                        "title": "{{ title }}",
                        "body": {
                            "type": "text",
                            "text": "Count: {{ n }} ({{ 'high' if n > 5 else 'low' }})",
                        },
                    },
                    "params": {"title": "Counter", "n": 2},
                }
            )
        )
        assert tpl_ok["ok"] is True
        assert tpl_ok["has_template"] is True
        assert tpl_ok["template_vars"] == ["n", "title"]

        patch_ok = json.loads(
            handlers["widget_update"]({"widget_id": "templated", "params": {"n": 9}})
        )
        assert patch_ok["ok"] is True
        assert patch_ok["revision"] > tpl_ok["revision"]
        assert store.get_widget("templated").payload["body"]["text"] == "Count: 9 (high)"

        listed = json.loads(handlers["widget_list"]({}))
        by_id = {w["widget_id"]: w for w in listed["widgets"]}
        assert "daily-brief" in by_id
        assert by_id["templated"]["has_template"] is True
        assert by_id["templated"]["params"] == {"title": "Counter", "n": 9}
        assert by_id["templated"]["template_vars"] == ["n", "title"]

        cleared = json.loads(handlers["widget_clear"]({"widget_id": "daily-brief"}))
        assert cleared["ok"] is True
        assert cleared["deleted"] == 1

        # CLI pair + status
        rc = run_cli(["pair", "--url", "https://hermes.tailnet.ts.net", "--json"], store=store)
        assert rc == 0
        out = json.loads(capsys.readouterr().out)
        assert out["uri"].startswith("hermes-widget://pair?")
        assert "token=" in out["uri"]
    finally:
        store.close()


async def test_dispatcher_logs_apns_outcomes_without_leaking_token(tmp_path: Path, caplog: Any) -> None:
    import logging

    from hermes_widget.apns import APNsResult

    class FakeAPNsClient:
        async def send_update(self, device: Any, *, widget_id: str, revision: int | None = None) -> APNsResult:
            if device.device_id == dev_ok.device_id:
                return APNsResult(
                    device_id=device.device_id,
                    token=device.apns_token or "",
                    environment=device.apns_environment,
                    push_mode=device.push_mode,
                    status_code=200,
                    ok=True,
                )
            return APNsResult(
                device_id=device.device_id,
                token=device.apns_token or "",
                environment=device.apns_environment,
                push_mode=device.push_mode,
                status_code=410,
                ok=False,
                reason="Unregistered",
                should_delete_token=True,
            )

    store = WidgetStore(tmp_path / "state.db")
    try:
        tok_ok = "secret_apns_token_ok_hex"
        tok_bad = "secret_apns_token_bad_hex"
        p1, _ = store.create_pairing_token()
        dev_ok = store.pair_device(
            pairing_token=p1,
            device_name="iPhone Ok",
            platform="ios",
            os_version="26.0",
            apns_token=tok_ok,
            apns_environment="sandbox",
            push_mode="widget",
        ).device

        p2, _ = store.create_pairing_token()
        dev_bad = store.pair_device(
            pairing_token=p2,
            device_name="iPhone Bad",
            platform="ios",
            os_version="26.0",
            apns_token=tok_bad,
            apns_environment="production",
            push_mode="widget",
        ).device

        dispatcher = WidgetDispatcher(store, apns_client=FakeAPNsClient(), notify_url="")  # type: ignore[arg-type]
        with caplog.at_level(logging.INFO, logger="hermes_widget.dispatcher"):
            outcomes = await dispatcher.dispatch_pushes("test3", revision=5)

        assert len(outcomes) == 2
        assert tok_ok not in caplog.text
        assert tok_bad not in caplog.text
        assert f"APNs push ok: device={dev_ok.device_id} widget=test3 env=sandbox mode=widget status=200" in caplog.text
        assert (
            f"APNs push failed: device={dev_bad.device_id} widget=test3 env=production mode=widget "
            "status=410 reason=Unregistered"
        ) in caplog.text
        refreshed_bad = store.get_device(dev_bad.device_id)
        assert refreshed_bad is not None and refreshed_bad.apns_token is None
    finally:
        store.close()


def test_plugin_version_matches_manifests() -> None:
    import tomllib

    import yaml

    from hermes_widget.version import PLUGIN_VERSION

    plugin_root = Path(__file__).resolve().parent.parent
    manifest = yaml.safe_load((plugin_root / "hermes_widget" / "plugin.yaml").read_text(encoding="utf-8"))
    pyproject = tomllib.loads((plugin_root / "pyproject.toml").read_text(encoding="utf-8"))
    assert hermes_widget.__version__ == PLUGIN_VERSION
    assert manifest["version"] == PLUGIN_VERSION
    assert pyproject["project"]["version"] == PLUGIN_VERSION


def test_skill_frontmatter_and_json_recipes_are_valid() -> None:
    import re

    import yaml

    from hermes_widget.validator import validate_payload

    skill_path = Path(__file__).resolve().parent.parent / "hermes_widget" / "skills" / "hermes-widget" / "SKILL.md"
    text = skill_path.read_text(encoding="utf-8")
    parts = text.split("---", 2)
    assert len(parts) == 3, "Expected YAML frontmatter delimited by ---"
    frontmatter = yaml.safe_load(parts[1])
    assert frontmatter["name"] == "hermes-widget"
    assert frontmatter["version"] == "0.2.0"

    blocks = re.findall(r"```json\s*\n(.*?)\n```", parts[2], flags=re.DOTALL)
    assert len(blocks) == 4
    for idx, block in enumerate(blocks):
        payload = json.loads(block)
        errors = validate_payload(payload)
        assert errors == [], f"Recipe #{idx + 1} invalid: {errors}"


def test_register_auto_links_bundled_skill_and_preserves_user_dir(
    tmp_path: Path, monkeypatch: Any
) -> None:
    monkeypatch.setenv("HERMES_HOME", str(tmp_path))
    expected_dir = (
        Path(__file__).resolve().parent.parent / "hermes_widget" / "skills" / "hermes-widget"
    ).resolve()
    link_path = tmp_path / "skills" / "hermes-widget"

    ctx = FakePluginContext()
    ctx.manifest = object()  # type: ignore[attr-defined]
    hermes_widget.register(ctx)
    assert link_path.is_symlink()
    assert link_path.resolve() == expected_dir
    assert (link_path / "SKILL.md").is_file()

    # Stale symlink gets replaced with the bundled skill dir
    stale_target = tmp_path / "stale-skill"
    stale_target.mkdir()
    link_path.unlink()
    link_path.symlink_to(stale_target, target_is_directory=True)
    hermes_widget.register(ctx)
    assert link_path.is_symlink()
    assert link_path.resolve() == expected_dir

    # Existing real user directory is preserved untouched
    link_path.unlink()
    link_path.mkdir()
    marker = link_path / "CUSTOM.md"
    marker.write_text("user customized", encoding="utf-8")
    hermes_widget.register(ctx)
    assert not link_path.is_symlink()
    assert marker.read_text(encoding="utf-8") == "user customized"
