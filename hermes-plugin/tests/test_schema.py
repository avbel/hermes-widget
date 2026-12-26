from __future__ import annotations

import json
import math
from pathlib import Path

import pytest

from hermes_widget.validator import MAX_PAYLOAD_BYTES, validate_payload

FIXTURES = Path(__file__).resolve().parents[2] / "schema" / "fixtures"


@pytest.mark.parametrize("path", sorted((FIXTURES / "valid").glob("*.json")), ids=lambda p: p.name)
def test_valid_golden_fixtures(path: Path) -> None:
    data = json.loads(path.read_text(encoding="utf-8"))
    assert validate_payload(data) == []


@pytest.mark.parametrize("path", sorted((FIXTURES / "invalid").glob("*.json")), ids=lambda p: p.name)
def test_invalid_golden_fixtures(path: Path) -> None:
    data = json.loads(path.read_text(encoding="utf-8"))
    errors = validate_payload(data)
    assert errors, f"Expected validation errors for {path.name}"


def test_rejects_non_finite_numbers() -> None:
    payload = {
        "schema_version": 1,
        "body": {"type": "progress", "value": math.nan, "total": 1.0},
    }
    errors = validate_payload(payload)
    assert any("finite" in e for e in errors)


def test_rejects_oversized_payload() -> None:
    payload = {
        "schema_version": 1,
        "body": {
            "type": "vstack",
            "children": [
                {"type": "text", "text": "x" * 1000}
                for _ in range((MAX_PAYLOAD_BYTES // 1000) + 2)
            ],
        },
    }
    errors = validate_payload(payload)
    assert any("bytes exceeds max" in e for e in errors)


@pytest.mark.parametrize("overflow", ["auto", "fit", "truncate"])
def test_accepts_valid_overflow_modes(overflow: str) -> None:
    payload = {
        "schema_version": 1,
        "overflow": overflow,
        "body": {"type": "text", "text": "ok"},
    }
    assert validate_payload(payload) == []


def test_rejects_invalid_overflow_mode() -> None:
    payload = {
        "schema_version": 1,
        "overflow": "zoom",
        "body": {"type": "text", "text": "nope"},
    }
    errors = validate_payload(payload)
    assert any("overflow" in e for e in errors)


def test_root_and_bundled_schemas_match() -> None:
    root_schema = Path(__file__).resolve().parents[2] / "schema" / "widget-payload.v1.json"
    bundled_schema = Path(__file__).resolve().parents[1] / "hermes_widget" / "schema" / "widget-payload.v1.json"
    assert root_schema.read_bytes() == bundled_schema.read_bytes()
