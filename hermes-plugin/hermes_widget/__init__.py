"""Hermes Agent plugin entrypoint for hermes-widget."""

from __future__ import annotations

from pathlib import Path
from typing import Any

from .cli import dispatch_parsed, setup_subparser
from .tools import TOOL_SPECS, make_handlers
from .version import PLUGIN_VERSION

__version__ = PLUGIN_VERSION
__all__ = ["__version__", "register"]


def register(ctx: Any) -> None:
    """Register hermes-widget tools, CLI command, and skill with Hermes Agent."""
    handlers = make_handlers()
    for name, schema, emoji in TOOL_SPECS:
        ctx.register_tool(
            name=name,
            toolset="widget",
            schema=schema,
            handler=handlers[name],
            emoji=emoji,
        )

    if hasattr(ctx, "register_cli_command"):
        ctx.register_cli_command(
            name="widget",
            help="Manage Hermes AI Widget server, pairing, and pushes.",
            setup_fn=setup_subparser,
            handler_fn=dispatch_parsed,
        )

    skill_path = Path(__file__).resolve().parent / "skills" / "hermes-widget" / "SKILL.md"
    if hasattr(ctx, "register_skill") and skill_path.is_file():
        ctx.register_skill(
            "hermes-widget",
            skill_path,
            description="Layout recipes, family point budgets, overflow control, and Liquid Glass best practices for widget_update.",
        )
