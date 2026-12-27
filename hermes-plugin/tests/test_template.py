from __future__ import annotations

import copy
import math

import pytest

from hermes_widget.template import TemplateError, extract_template_vars, render_template
from hermes_widget.validator import validate_payload


def test_interpolation_dotted_paths_and_literal_single_braces() -> None:
    tpl = {
        "schema_version": 1,
        "title": "Host {literal}: {{ server.name }}",
        "body": {
            "type": "text",
            "text": "CPU {{ server.cpu | round(1) }}% · tags: {{ tags | join(', ') }} ({{ tags | length }})",
        },
    }
    params = {"server": {"name": "nas", "cpu": 42.36}, "tags": ["prod", "eu"]}
    orig_tpl = copy.deepcopy(tpl)
    orig_params = copy.deepcopy(params)

    rendered, tvars = render_template(tpl, params)
    assert rendered["title"] == "Host {literal}: nas"
    assert rendered["body"]["text"] == "CPU 42.4% · tags: prod, eu (2)"
    assert tvars == ["server", "tags"]
    assert validate_payload(rendered) == []
    # Inputs must not be mutated
    assert tpl == orig_tpl
    assert params == orig_params
    assert extract_template_vars(tpl) == ["server", "tags"]


def test_conditionals_comparisons_boolean_ops_and_tests() -> None:
    tpl = {
        "schema_version": 1,
        "accent_color": "{{ 'danger' if cpu > 80 else ('warning' if cpu > 60 else 'positive') }}",
        "body": {
            "type": "metric",
            "label": "{{ 'Alert' if (cpu >= 80 and not muted) or force else 'OK' }}",
            "value": "{{ 'Online' if ok else 'Offline' }}",
            "delta": "{{ note if note is defined and note is not none else 'steady' }}",
            "symbol": "{{ 'checkmark.circle.fill' if ok == True and status != 'err' else 'xmark.circle.fill' }}",
            "color": "{{ 'positive' if ok else 'danger' }}",
            "accented": "{{ cpu > 50 }}",
        },
    }

    r1, _ = render_template(
        tpl, {"cpu": 85, "muted": False, "force": False, "ok": True, "status": "ok", "note": "+3%"}
    )
    assert r1["accent_color"] == "danger"
    assert r1["body"]["label"] == "Alert"
    assert r1["body"]["value"] == "Online"
    assert r1["body"]["delta"] == "+3%"
    assert r1["body"]["symbol"] == "checkmark.circle.fill"
    assert r1["body"]["accented"] is True
    assert validate_payload(r1) == []

    r2, _ = render_template(
        tpl, {"cpu": 40, "muted": False, "force": False, "ok": False, "status": "err"}
    )
    assert r2["accent_color"] == "positive"
    assert r2["body"]["label"] == "OK"
    assert r2["body"]["value"] == "Offline"
    assert r2["body"]["delta"] == "steady"
    assert r2["body"]["symbol"] == "xmark.circle.fill"
    assert r2["body"]["accented"] is False
    assert validate_payload(r2) == []


def test_typed_fields_chart_and_canvas_arithmetic() -> None:
    tpl = {
        "schema_version": 1,
        "body": {
            "type": "vstack",
            "children": [
                {
                    "type": "progress",
                    "label": "Disk",
                    "value": "{{ used }}",
                    "total": "{{ total }}",
                    "show_value": "{{ show }}",
                    "color": "{{ 'danger' if used / total > 0.8 else 'mint' }}",
                },
                {
                    "type": "chart",
                    "kind": "bar",
                    "points": "{{ series }}",
                    "show_axes": "{{ axes }}",
                },
                {
                    "type": "chart",
                    "kind": "line",
                    "points": [
                        {"label": "{{ p1_label }}", "value": "{{ p1_val }}"},
                        {"label": "Tue", "value": "{{ p2_val }}"},
                    ],
                },
                {
                    "type": "canvas",
                    "view_box": [100, 100],
                    "ops": [
                        {
                            "op": "arc",
                            "cx": 50,
                            "cy": 50,
                            "radius": 40,
                            "start_angle": -90,
                            "end_angle": "{{ -90 + pct * 3.6 }}",
                            "stroke": "{{ 'teal' if pct >= 50 else 'orange' }}",
                            "accented": "{{ pct >= 50 }}",
                        },
                        {
                            "op": "text",
                            "text": "{{ pct }}%",
                            "x": 50,
                            "y": 50,
                            "color": "primary",
                        },
                    ],
                },
            ],
        },
    }
    params = {
        "used": 85,
        "total": 100,
        "show": True,
        "series": [{"label": "A", "value": 10}, {"label": "B", "value": 25}],
        "axes": False,
        "p1_label": "Mon",
        "p1_val": 12.5,
        "p2_val": 19,
        "pct": 75,
    }
    rendered, _ = render_template(tpl, params)
    assert validate_payload(rendered) == []
    progress, chart1, chart2, canvas = rendered["body"]["children"]
    assert progress["value"] == 85
    assert progress["total"] == 100
    assert progress["show_value"] is True
    assert progress["color"] == "danger"
    assert chart1["points"] == params["series"]
    assert chart1["show_axes"] is False
    assert chart2["points"] == [{"label": "Mon", "value": 12.5}, {"label": "Tue", "value": 19}]
    arc = canvas["ops"][0]
    assert arc["end_angle"] == pytest.approx(180.0)
    assert arc["stroke"] == "teal"
    assert arc["accented"] is True


def test_optional_none_omitted_and_mixed_string_none_is_empty() -> None:
    tpl = {
        "schema_version": 1,
        "title": "{{ title }}",
        "subtitle": "Note: {{ note }}!",
        "body": {
            "type": "metric",
            "label": "Status",
            "value": "OK",
            "delta": "{{ delta }}",
        },
    }
    rendered, _ = render_template(tpl, {"title": None, "note": None, "delta": None})
    assert "title" not in rendered
    assert "delta" not in rendered["body"]
    assert rendered["subtitle"] == "Note: !"
    assert validate_payload(rendered) == []


def test_strict_missing_keys_and_default_filter() -> None:
    tpl = {
        "schema_version": 1,
        "body": {"type": "text", "text": "Hello {{ who }}"},
    }
    with pytest.raises(TemplateError, match="who"):
        render_template(tpl, {})

    tpl_default = {
        "schema_version": 1,
        "body": {"type": "text", "text": "Hello {{ who | default('world', true) }}"},
    }
    rendered, tvars = render_template(tpl_default, {})
    assert rendered["body"]["text"] == "Hello world"
    assert tvars == ["who"]


def test_filters_safe_subset() -> None:
    tpl = {
        "schema_version": 1,
        "body": {
            "type": "text",
            "text": "{{ name | trim | upper }} · {{ val | round(2) }}",
        },
    }
    rendered, _ = render_template(tpl, {"name": "  hermes  ", "val": 3.14159})
    assert rendered["body"]["text"] == "HERMES · 3.14"


@pytest.mark.parametrize(
    "expr",
    [
        "{% for i in range(3) %}{{ i }}{% endfor %}",
        "{% if ok %}yes{% endif %}",
        "{% set x = 1 %}{{ x }}",
        "{# secret comment #}",
        "{{ name.upper() }}",
        "{{ range(10) }}",
        "{{ 2 ** 100 }}",
        "{{ 'a' * 1000 }}",
        "{{ name.__class__ }}",
        "{{ '%s' | format(name) }}",
    ],
)
def test_rejects_unsafe_expressions(expr: str) -> None:
    tpl = {
        "schema_version": 1,
        "body": {"type": "text", "text": expr},
    }
    with pytest.raises(TemplateError):
        render_template(tpl, {"name": "ok", "ok": True})


@pytest.mark.parametrize(
    "payload",
    [
        {"schema_version": "{{ ver }}", "body": {"type": "text", "text": "hi"}},
        {"schema_version": 1, "overflow": "{{ mode }}", "body": {"type": "text", "text": "hi"}},
        {"schema_version": 1, "body": {"type": "{{ kind }}", "text": "hi"}},
        {"schema_version": 1, "body": {"type": "vstack", "children": "{{ kids }}"}},
        {"schema_version": 1, "body": {"type": "hstack", "alignment": "{{ align }}", "children": []}},
        {
            "schema_version": 1,
            "body": {
                "type": "canvas",
                "view_box": [10, 10],
                "ops": [{"op": "{{ op }}", "x": 1, "y": 1, "width": 2, "height": 2}],
            },
        },
        {
            "schema_version": 1,
            "body": {"type": "text", "text": "hi"},
            "families": {"{{ fam }}": {"type": "text", "text": "x"}},
        },
    ],
)
def test_rejects_placeholders_in_markup_or_structural_fields(payload: dict) -> None:
    with pytest.raises(TemplateError, match="data fields|object keys|family keys"):
        render_template(payload, {"ver": 1, "mode": "auto", "kind": "text", "kids": [], "align": "top", "op": "rect", "fam": "small"})


def test_typed_field_rejects_surrounding_text() -> None:
    tpl = {
        "schema_version": 1,
        "body": {"type": "progress", "value": "val={{ v }}"},
    }
    with pytest.raises(TemplateError, match="single"):
        render_template(tpl, {"v": 5})


def test_no_double_evaluation_and_rejects_non_finite_params() -> None:
    tpl = {
        "schema_version": 1,
        "body": {"type": "text", "text": "{{ msg }}"},
    }
    rendered, _ = render_template(tpl, {"msg": "{{ other }}", "other": "boom"})
    assert rendered["body"]["text"] == "{{ other }}"

    with pytest.raises(TemplateError, match="finite"):
        render_template(tpl, {"msg": math.nan})


def test_reserved_self_param_key_does_not_crash() -> None:
    tpl = {
        "schema_version": 1,
        "body": {
            "type": "vstack",
            "children": [
                {"type": "text", "text": "CPU {{ cpu }}%"},
                {"type": "progress", "value": "{{ cpu }}"},
            ],
        },
    }
    rendered, _ = render_template(tpl, {"self": "ignored", "cpu": 42})
    assert rendered["body"]["children"][0]["text"] == "CPU 42%"
    assert rendered["body"]["children"][1]["value"] == 42
