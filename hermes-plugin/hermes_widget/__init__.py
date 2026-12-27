"""Hermes Agent plugin entrypoint for hermes-widget."""

from __future__ import annotations

import logging
import os
from pathlib import Path
from typing import Any

from .cli import dispatch_parsed, setup_subparser
from .tools import TOOL_SPECS, make_handlers
from .version import PLUGIN_VERSION

logger = logging.getLogger(__name__)

__version__ = PLUGIN_VERSION
__all__ = ["__version__", "register"]


def _ensure_skill_symlink(skill_dir: Path, *, hermes_home: Path | None = None) -> Path | None:
    """Link *skill_dir* into ``$HERMES_HOME/skills/<name>`` without clobbering user dirs."""
    home = (
        hermes_home
        if hermes_home is not None
        else Path(os.environ.get("HERMES_HOME", str(Path.home() / ".hermes"))).expanduser()
    )
    skills_root = home / "skills"
    target = skills_root / skill_dir.name
    resolved_src = skill_dir.resolve()
    try:
        skills_root.mkdir(parents=True, exist_ok=True)
        if target.is_symlink():
            if target.resolve() == resolved_src:
                return target
            target.unlink()
        elif target.exists():
            logger.debug(
                "Skipping skill symlink at %s because a non-symlink entry already exists.",
                target,
            )
            return None
        target.symlink_to(resolved_src, target_is_directory=True)
        return target
    except OSError as exc:
        logger.debug("Could not link bundled skill %s -> %s: %s", target, resolved_src, exc)
        return None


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
    if skill_path.is_file():
        if hasattr(ctx, "register_skill"):
            ctx.register_skill(
                "hermes-widget",
                skill_path,
                description="Layout recipes, family point budgets, overflow control, and Liquid Glass best practices for widget_update.",
            )
        if hasattr(ctx, "manifest"):
            _ensure_skill_symlink(skill_path.parent)
