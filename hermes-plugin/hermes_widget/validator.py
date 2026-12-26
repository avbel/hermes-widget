"""Strict validation for widget-payload.v1 documents."""

from __future__ import annotations

import json
import math
import re
from pathlib import Path
from typing import Any

from jsonschema import Draft202012Validator

MAX_PAYLOAD_BYTES = 65_536
MAX_TREE_DEPTH = 6
MAX_NODES = 80
MAX_CANVAS_OPS = 120
MAX_POLYLINE_POINTS = 200

WIDGET_ID_RE = re.compile(r"^[a-zA-Z0-9._-]{1,64}$")
SYMBOL_NAME_RE = re.compile(r"^[a-zA-Z0-9._-]{1,80}$")

_SCHEMA_CACHE: dict[str, Any] | None = None
_VALIDATOR_CACHE: Draft202012Validator | None = None


def _default_schema_path() -> Path:
    here = Path(__file__).resolve()
    candidates = [
        here.parents[2] / "schema" / "widget-payload.v1.json",
        here.parent / "schema" / "widget-payload.v1.json",
    ]
    for candidate in candidates:
        if candidate.is_file():
            return candidate
    raise FileNotFoundError(
        "Could not locate schema/widget-payload.v1.json in "
        + ", ".join(str(c) for c in candidates)
    )


def load_schema(schema_path: Path | None = None) -> dict[str, Any]:
    global _SCHEMA_CACHE
    if schema_path is not None:
        return json.loads(schema_path.read_text(encoding="utf-8"))
    if _SCHEMA_CACHE is None:
        _SCHEMA_CACHE = json.loads(_default_schema_path().read_text(encoding="utf-8"))
    return _SCHEMA_CACHE


def _get_validator(schema_path: Path | None = None) -> Draft202012Validator:
    global _VALIDATOR_CACHE
    if schema_path is not None:
        return Draft202012Validator(load_schema(schema_path))
    if _VALIDATOR_CACHE is None:
        _VALIDATOR_CACHE = Draft202012Validator(load_schema())
    return _VALIDATOR_CACHE


def validate_widget_id(widget_id: str) -> str | None:
    if not isinstance(widget_id, str) or not WIDGET_ID_RE.match(widget_id):
        return (
            f"Invalid widget_id {widget_id!r}: must match {WIDGET_ID_RE.pattern} "
            "(1-64 chars: letters, digits, '.', '_', '-')."
        )
    return None


def _check_finite_numbers(value: Any, path: str, errors: list[str]) -> None:
    if isinstance(value, bool):
        return
    if isinstance(value, float) and not math.isfinite(value):
        errors.append(f"{path}: numeric value must be finite (got {value!r}).")
    elif isinstance(value, list):
        for idx, item in enumerate(value):
            _check_finite_numbers(item, f"{path}[{idx}]", errors)
    elif isinstance(value, dict):
        for key, item in value.items():
            _check_finite_numbers(item, f"{path}.{key}", errors)


def _walk_node(node: Any, path: str, depth: int, counter: list[int], errors: list[str]) -> None:
    if not isinstance(node, dict):
        return
    counter[0] += 1
    if depth > MAX_TREE_DEPTH:
        errors.append(f"{path}: nesting depth {depth} exceeds max {MAX_TREE_DEPTH}.")
        return
    if counter[0] > MAX_NODES:
        if counter[0] == MAX_NODES + 1:
            errors.append(f"{path}: total node count exceeds max {MAX_NODES}.")
        return

    node_type = node.get("type")
    if node_type == "symbol":
        name = node.get("name", "")
        if not isinstance(name, str) or not SYMBOL_NAME_RE.match(name):
            errors.append(f"{path}.name: invalid SF Symbol name {name!r}.")
    elif node_type == "canvas":
        ops = node.get("ops")
        if isinstance(ops, list):
            if len(ops) > MAX_CANVAS_OPS:
                errors.append(
                    f"{path}.ops: canvas op count {len(ops)} exceeds max {MAX_CANVAS_OPS}."
                )
            for idx, op in enumerate(ops):
                if not isinstance(op, dict):
                    continue
                if op.get("op") == "polyline":
                    pts = op.get("points")
                    if isinstance(pts, list) and len(pts) > MAX_POLYLINE_POINTS:
                        errors.append(
                            f"{path}.ops[{idx}].points: {len(pts)} points exceeds max {MAX_POLYLINE_POINTS}."
                        )
                elif op.get("op") == "symbol":
                    name = op.get("name", "")
                    if not isinstance(name, str) or not SYMBOL_NAME_RE.match(name):
                        errors.append(
                            f"{path}.ops[{idx}].name: invalid SF Symbol name {name!r}."
                        )

    children = node.get("children")
    if isinstance(children, list):
        for idx, child in enumerate(children):
            _walk_node(child, f"{path}.children[{idx}]", depth + 1, counter, errors)


def validate_payload(
    payload: Any,
    *,
    schema_path: Path | None = None,
) -> list[str]:
    """Validate a widget payload dict against schema and hard runtime limits.

    Returns an empty list when valid, or human/LLM-actionable error strings.
    """
    errors: list[str] = []
    if not isinstance(payload, dict):
        return ["Payload must be a JSON object."]

    _check_finite_numbers(payload, "$", errors)
    if errors:
        return errors

    try:
        encoded = json.dumps(payload, ensure_ascii=False, allow_nan=False).encode("utf-8")
    except (TypeError, ValueError) as exc:
        return [f"Payload is not valid JSON: {exc}"]

    if len(encoded) > MAX_PAYLOAD_BYTES:
        errors.append(
            f"Payload size {len(encoded)} bytes exceeds max {MAX_PAYLOAD_BYTES} bytes."
        )

    # Structural limits first so oversized trees yield clear, concise errors.
    if "body" in payload:
        _walk_node(payload["body"], "$.body", 0, [0], errors)

    families = payload.get("families")
    if isinstance(families, dict):
        for family_name, family_node in families.items():
            _walk_node(family_node, f"$.families.{family_name}", 0, [0], errors)

    validator = _get_validator(schema_path)
    for err in sorted(validator.iter_errors(payload), key=lambda e: list(e.absolute_path)):
        loc = "$" + "".join(
            f"[{p}]" if isinstance(p, int) else f".{p}" for p in err.absolute_path
        )
        errors.append(f"{loc}: {err.message}")

    # Preserve order while deduplicating identical messages.
    deduped: list[str] = []
    seen: set[str] = set()
    for msg in errors:
        if msg not in seen:
            seen.add(msg)
            deduped.append(msg)
    return deduped


def canonical_json(payload: dict[str, Any]) -> str:
    return json.dumps(payload, sort_keys=True, separators=(",", ":"), ensure_ascii=False, allow_nan=False)
