"""Locked-down, data-only Jinja2 expression templating for widget payloads."""

from __future__ import annotations

import copy
import json
import math
import re
from typing import Any

from jinja2 import StrictUndefined, Undefined, UndefinedError, meta, nodes
from jinja2.exceptions import SecurityError, TemplateSyntaxError
from jinja2.sandbox import ImmutableSandboxedEnvironment

from .validator import MAX_PAYLOAD_BYTES, MAX_TREE_DEPTH

MAX_TEMPLATE_BYTES = MAX_PAYLOAD_BYTES
MAX_PARAMS_BYTES = MAX_PAYLOAD_BYTES
MAX_TEMPLATE_STRING_LEN = 2048
MAX_AST_NODES = 128

ALLOWED_FILTERS = frozenset(
    {
        "default",
        "d",
        "round",
        "int",
        "float",
        "abs",
        "min",
        "max",
        "lower",
        "upper",
        "title",
        "capitalize",
        "trim",
        "length",
        "count",
        "join",
        "replace",
        "first",
        "last",
        "truncate",
        "string",
        "bool",
    }
)

ALLOWED_TESTS = frozenset(
    {
        "defined",
        "undefined",
        "none",
        "boolean",
        "number",
        "integer",
        "float",
        "string",
        "mapping",
        "sequence",
        "iterable",
        "true",
        "false",
        "even",
        "odd",
        "in",
        "eq",
        "equalto",
        "ne",
        "lt",
        "lessthan",
        "le",
        "gt",
        "greaterthan",
        "ge",
        "divisibleby",
    }
)

_ALLOWED_EXPR_NODES = (
    nodes.Template,
    nodes.Output,
    nodes.TemplateData,
    nodes.Const,
    nodes.Name,
    nodes.Getattr,
    nodes.Getitem,
    nodes.Slice,
    nodes.CondExpr,
    nodes.Compare,
    nodes.Operand,
    nodes.And,
    nodes.Or,
    nodes.Not,
    nodes.Add,
    nodes.Sub,
    nodes.Mul,
    nodes.Div,
    nodes.FloorDiv,
    nodes.Mod,
    nodes.Pos,
    nodes.Neg,
    nodes.Concat,
    nodes.List,
    nodes.Tuple,
    nodes.Dict,
    nodes.Pair,
    nodes.Filter,
    nodes.Test,
    nodes.Keyword,
)

_SINGLE_EXPR_RE = re.compile(r"^\{\{-?\s*(.+?)\s*-?\}\}$", re.DOTALL)


class TemplateError(ValueError):
    """Raised when a widget template or its parameters are invalid or unsafe."""


class _SafeWidgetTemplateEnv(ImmutableSandboxedEnvironment):
    intercepted_binops = frozenset({"*"})

    def call_binop(self, context: Any, operator: str, left: Any, right: Any) -> Any:
        if operator == "*" and (
            isinstance(left, (str, bytes, bytearray, list, tuple))
            or isinstance(right, (str, bytes, bytearray, list, tuple))
        ):
            raise TemplateError(
                "Sequence/string multiplication is not allowed in widget templates."
            )
        return super().call_binop(context, operator, left, right)

    def is_safe_callable(self, obj: Any) -> bool:
        return False


def _build_env() -> _SafeWidgetTemplateEnv:
    env = _SafeWidgetTemplateEnv(
        undefined=StrictUndefined,
        finalize=lambda v: "" if v is None else v,
        autoescape=False,
    )
    env.globals.clear()
    env.filters = {k: v for k, v in env.filters.items() if k in ALLOWED_FILTERS}
    env.tests = {k: v for k, v in env.tests.items() if k in ALLOWED_TESTS}
    return env


_ENV = _build_env()


# Allowlist spec: (string_required, string_optional, typed_required, typed_optional)
_FieldSpec = tuple[frozenset[str], frozenset[str], frozenset[str], frozenset[str]]
_EMPTY_FS: frozenset[str] = frozenset()

_TOP_LEVEL_SPEC: _FieldSpec = (
    _EMPTY_FS,
    frozenset({"title", "subtitle", "updated_at", "accent_color"}),
    _EMPTY_FS,
    frozenset({"refresh_interval_seconds"}),
)

_NODE_SPECS: dict[str, _FieldSpec] = {
    "vstack": (_EMPTY_FS, _EMPTY_FS, _EMPTY_FS, _EMPTY_FS),
    "hstack": (_EMPTY_FS, _EMPTY_FS, _EMPTY_FS, _EMPTY_FS),
    "grid": (_EMPTY_FS, _EMPTY_FS, _EMPTY_FS, _EMPTY_FS),
    "text": (frozenset({"text"}), frozenset({"color"}), _EMPTY_FS, frozenset({"accented"})),
    "symbol": (
        frozenset({"name"}),
        frozenset({"color"}),
        _EMPTY_FS,
        frozenset({"size", "accented"}),
    ),
    "metric": (
        frozenset({"label", "value"}),
        frozenset({"delta", "delta_color", "symbol", "color"}),
        _EMPTY_FS,
        frozenset({"accented"}),
    ),
    "progress": (
        _EMPTY_FS,
        frozenset({"label", "color"}),
        frozenset({"value"}),
        frozenset({"total", "show_value", "accented"}),
    ),
    "chart": (
        _EMPTY_FS,
        frozenset({"color"}),
        _EMPTY_FS,
        frozenset({"show_axes", "accented"}),
    ),
    "badge": (
        frozenset({"text"}),
        frozenset({"symbol", "color"}),
        _EMPTY_FS,
        frozenset({"accented"}),
    ),
    "divider": (_EMPTY_FS, _EMPTY_FS, _EMPTY_FS, _EMPTY_FS),
    "spacer": (_EMPTY_FS, _EMPTY_FS, _EMPTY_FS, _EMPTY_FS),
    "canvas": (_EMPTY_FS, _EMPTY_FS, _EMPTY_FS, _EMPTY_FS),
}

_CHART_POINT_SPEC: _FieldSpec = (
    frozenset({"label"}),
    frozenset({"series"}),
    frozenset({"value"}),
    _EMPTY_FS,
)

_GRADIENT_STOP_SPEC: _FieldSpec = (
    frozenset({"color"}),
    _EMPTY_FS,
    frozenset({"offset"}),
    frozenset({"opacity"}),
)

_CANVAS_OP_SPECS: dict[str, _FieldSpec] = {
    "rect": (
        _EMPTY_FS,
        frozenset({"fill", "stroke"}),
        frozenset({"x", "y", "width", "height"}),
        frozenset({"line_width", "opacity", "accented"}),
    ),
    "roundedRect": (
        _EMPTY_FS,
        frozenset({"fill", "stroke"}),
        frozenset({"x", "y", "width", "height"}),
        frozenset({"corner_radius", "line_width", "opacity", "accented"}),
    ),
    "circle": (
        _EMPTY_FS,
        frozenset({"fill", "stroke"}),
        frozenset({"cx", "cy", "radius"}),
        frozenset({"line_width", "opacity", "accented"}),
    ),
    "arc": (
        _EMPTY_FS,
        frozenset({"stroke"}),
        frozenset({"cx", "cy", "radius", "start_angle", "end_angle"}),
        frozenset({"clockwise", "line_width", "opacity", "accented"}),
    ),
    "line": (
        _EMPTY_FS,
        frozenset({"stroke"}),
        frozenset({"x1", "y1", "x2", "y2"}),
        frozenset({"line_width", "opacity", "accented"}),
    ),
    "polyline": (
        _EMPTY_FS,
        frozenset({"fill", "stroke"}),
        _EMPTY_FS,
        frozenset({"closed", "line_width", "opacity", "accented"}),
    ),
    "text": (
        frozenset({"text"}),
        frozenset({"color"}),
        frozenset({"x", "y"}),
        frozenset({"font_size", "opacity", "accented"}),
    ),
    "symbol": (
        frozenset({"name"}),
        frozenset({"color"}),
        frozenset({"x", "y"}),
        frozenset({"size", "opacity", "accented"}),
    ),
    "linearGradient": (
        _EMPTY_FS,
        _EMPTY_FS,
        frozenset({"x", "y", "width", "height"}),
        frozenset({"corner_radius", "opacity", "accented"}),
    ),
}


def _has_template_syntax(value: Any) -> bool:
    return isinstance(value, str) and ("{{" in value or "{%" in value or "{#" in value)


def _reject_template_syntax(value: Any, path: str) -> None:
    if isinstance(value, str):
        if _has_template_syntax(value):
            raise TemplateError(
                f"{path}: template expressions are only allowed in data fields, "
                "not markup/layout fields."
            )
    elif isinstance(value, list):
        for idx, item in enumerate(value):
            _reject_template_syntax(item, f"{path}[{idx}]")
    elif isinstance(value, dict):
        for key, item in value.items():
            if _has_template_syntax(key):
                raise TemplateError(
                    f"{path}.{key}: template expressions are not allowed in object keys."
                )
            _reject_template_syntax(item, f"{path}.{key}")


def _check_finite_numbers(value: Any, path: str) -> None:
    if isinstance(value, bool):
        return
    if isinstance(value, float) and not math.isfinite(value):
        raise TemplateError(f"{path}: numeric value must be finite (got {value!r}).")
    elif isinstance(value, list):
        for idx, item in enumerate(value):
            _check_finite_numbers(item, f"{path}[{idx}]")
    elif isinstance(value, dict):
        for key, item in value.items():
            _check_finite_numbers(item, f"{path}.{key}")


def _check_json_size(obj: dict[str, Any], label: str, max_bytes: int) -> None:
    _check_finite_numbers(obj, label)
    try:
        encoded = json.dumps(obj, ensure_ascii=False, allow_nan=False).encode("utf-8")
    except (TypeError, ValueError) as exc:
        raise TemplateError(f"{label} is not valid JSON: {exc}") from exc
    if len(encoded) > max_bytes:
        raise TemplateError(
            f"{label} size {len(encoded)} bytes exceeds max {max_bytes} bytes."
        )


def validate_params(params: Any) -> None:
    """Validate that template parameters are a bounded, JSON-serializable object."""
    if not isinstance(params, dict):
        raise TemplateError("params must be a JSON object.")
    for key in params:
        if not isinstance(key, str):
            raise TemplateError(f"params keys must be strings (got {key!r}).")
    _check_json_size(params, "params", MAX_PARAMS_BYTES)


def _parse_and_validate(source: str, path: str) -> nodes.Template:
    if len(source) > MAX_TEMPLATE_STRING_LEN:
        raise TemplateError(
            f"{path}: template string length {len(source)} exceeds max {MAX_TEMPLATE_STRING_LEN}."
        )
    if "{%" in source:
        raise TemplateError(
            f"{path}: template statements ({{% ... %}}) are not allowed; "
            "use {{{{ ... }}}} expressions for data only."
        )
    if "{#" in source:
        raise TemplateError(f"{path}: template comments ({{# ... #}}) are not allowed.")

    try:
        ast = _ENV.parse(source)
    except TemplateSyntaxError as exc:
        raise TemplateError(f"{path}: invalid template syntax: {exc}") from exc

    for stmt in ast.body:
        if not isinstance(stmt, nodes.Output):
            raise TemplateError(
                f"{path}: template statements ({{% ... %}}) are not allowed; "
                "use {{{{ ... }}}} expressions for data only."
            )

    count = 0
    for node in ast.find_all(nodes.Node):
        count += 1
        if count > MAX_AST_NODES:
            raise TemplateError(f"{path}: template expression is too complex.")
        if isinstance(node, nodes.Call):
            raise TemplateError(
                f"{path}: function/method calls are not allowed in widget templates."
            )
        if isinstance(node, nodes.Pow):
            raise TemplateError(
                f"{path}: exponentiation (**) is not allowed in widget templates."
            )
        if not isinstance(node, _ALLOWED_EXPR_NODES):
            raise TemplateError(
                f"{path}: unsupported template construct {type(node).__name__}."
            )
        if isinstance(node, nodes.Getattr) and node.attr.startswith("_"):
            raise TemplateError(
                f"{path}: private attribute access ({node.attr!r}) is not allowed."
            )
        if isinstance(node, nodes.Filter) and node.name not in ALLOWED_FILTERS:
            raise TemplateError(f"{path}: filter {node.name!r} is not allowed.")
        if isinstance(node, nodes.Test) and node.name not in ALLOWED_TESTS:
            raise TemplateError(f"{path}: test {node.name!r} is not allowed.")

    return ast


def _is_single_expr(source: str, ast: nodes.Template) -> str | None:
    if (
        len(ast.body) == 1
        and isinstance(ast.body[0], nodes.Output)
        and len(ast.body[0].nodes) == 1
        and not isinstance(ast.body[0].nodes[0], nodes.TemplateData)
    ):
        match = _SINGLE_EXPR_RE.match(source)
        if match:
            return match.group(1)
    return None


def _fail_if_undefined(value: Any) -> None:
    if isinstance(value, Undefined):
        value._fail_with_undefined_error()
    elif isinstance(value, list):
        for item in value:
            _fail_if_undefined(item)
    elif isinstance(value, tuple):
        for item in value:
            _fail_if_undefined(item)
    elif isinstance(value, dict):
        for item in value.values():
            _fail_if_undefined(item)


def _eval_native_expr(expr_src: str, params: dict[str, Any], path: str) -> Any:
    try:
        # undefined_to_none=False is required so StrictUndefined raises instead of returning None.
        compiled = _ENV.compile_expression(expr_src, undefined_to_none=False)
        val = compiled(params)
        _fail_if_undefined(val)
    except TemplateError:
        raise
    except UndefinedError as exc:
        raise TemplateError(f"{path}: missing template parameter: {exc}") from exc
    except (
        SecurityError,
        TemplateSyntaxError,
        ZeroDivisionError,
        TypeError,
        ValueError,
        LookupError,
    ) as exc:
        raise TemplateError(f"{path}: template evaluation failed: {exc}") from exc
    return copy.deepcopy(val)


def _process_string_field(
    raw: Any,
    params: dict[str, Any] | None,
    path: str,
    *,
    optional: bool,
    found_vars: set[str],
) -> tuple[bool, Any]:
    if not isinstance(raw, str) or not _has_template_syntax(raw):
        return True, copy.deepcopy(raw)

    ast = _parse_and_validate(raw, path)
    found_vars.update(meta.find_undeclared_variables(ast))
    if params is None:
        return True, raw

    single = _is_single_expr(raw, ast)
    if single is not None and optional:
        val = _eval_native_expr(single, params, path)
        if val is None:
            return False, None
        return True, str(val)

    try:
        rendered = _ENV.from_string(raw).render(params)
    except TemplateError:
        raise
    except UndefinedError as exc:
        raise TemplateError(f"{path}: missing template parameter: {exc}") from exc
    except (
        SecurityError,
        TemplateSyntaxError,
        ZeroDivisionError,
        TypeError,
        ValueError,
        LookupError,
    ) as exc:
        raise TemplateError(f"{path}: template evaluation failed: {exc}") from exc
    return True, rendered


def _process_typed_field(
    raw: Any,
    params: dict[str, Any] | None,
    path: str,
    *,
    optional: bool,
    found_vars: set[str],
) -> tuple[bool, Any]:
    if not isinstance(raw, str) or not _has_template_syntax(raw):
        return True, copy.deepcopy(raw)

    ast = _parse_and_validate(raw, path)
    found_vars.update(meta.find_undeclared_variables(ast))
    single = _is_single_expr(raw, ast)
    if single is None:
        raise TemplateError(
            f"{path}: typed data field must be a single {{{{ ... }}}} expression "
            "without surrounding text."
        )
    if params is None:
        return True, raw

    val = _eval_native_expr(single, params, path)
    if val is None and optional:
        return False, None
    return True, val


def _process_object_fields(
    obj: dict[str, Any],
    spec: _FieldSpec,
    params: dict[str, Any] | None,
    path: str,
    found_vars: set[str],
    *,
    skip_keys: frozenset[str] = _EMPTY_FS,
) -> dict[str, Any]:
    str_req, str_opt, typed_req, typed_opt = spec
    out: dict[str, Any] = {}
    for key, val in obj.items():
        if key in skip_keys:
            continue
        field_path = f"{path}.{key}"
        if key in str_req:
            _, rendered = _process_string_field(
                val, params, field_path, optional=False, found_vars=found_vars
            )
            out[key] = rendered
        elif key in str_opt:
            keep, rendered = _process_string_field(
                val, params, field_path, optional=True, found_vars=found_vars
            )
            if keep:
                out[key] = rendered
        elif key in typed_req:
            _, rendered = _process_typed_field(
                val, params, field_path, optional=False, found_vars=found_vars
            )
            out[key] = rendered
        elif key in typed_opt:
            keep, rendered = _process_typed_field(
                val, params, field_path, optional=True, found_vars=found_vars
            )
            if keep:
                out[key] = rendered
        else:
            _reject_template_syntax(val, field_path)
            out[key] = copy.deepcopy(val)
    return out


def _process_point(
    raw: Any,
    params: dict[str, Any] | None,
    path: str,
    found_vars: set[str],
) -> Any:
    if isinstance(raw, str) and _has_template_syntax(raw):
        _, val = _process_typed_field(
            raw, params, path, optional=False, found_vars=found_vars
        )
        return val
    if isinstance(raw, list):
        return [
            _process_typed_field(
                coord, params, f"{path}[{idx}]", optional=False, found_vars=found_vars
            )[1]
            for idx, coord in enumerate(raw)
        ]
    _reject_template_syntax(raw, path)
    return copy.deepcopy(raw)


def _process_canvas_op(
    op_obj: Any,
    params: dict[str, Any] | None,
    path: str,
    found_vars: set[str],
) -> Any:
    if not isinstance(op_obj, dict):
        _reject_template_syntax(op_obj, path)
        return copy.deepcopy(op_obj)

    op_name = op_obj.get("op")
    if _has_template_syntax(op_name):
        raise TemplateError(
            f"{path}.op: template expressions are only allowed in data fields, "
            "not markup/layout fields."
        )
    spec = _CANVAS_OP_SPECS.get(op_name) if isinstance(op_name, str) else None
    if spec is None:
        _reject_template_syntax(op_obj, path)
        return copy.deepcopy(op_obj)

    skip: frozenset[str] = _EMPTY_FS
    if op_name == "polyline":
        skip = frozenset({"points"})
    elif op_name == "linearGradient":
        skip = frozenset({"start", "end", "stops"})

    out = _process_object_fields(op_obj, spec, params, path, found_vars, skip_keys=skip)

    if op_name == "polyline" and "points" in op_obj:
        pts = op_obj["points"]
        pts_path = f"{path}.points"
        if isinstance(pts, str) and _has_template_syntax(pts):
            _, val = _process_typed_field(
                pts, params, pts_path, optional=False, found_vars=found_vars
            )
            out["points"] = val
        elif isinstance(pts, list):
            out["points"] = [
                _process_point(pt, params, f"{pts_path}[{idx}]", found_vars)
                for idx, pt in enumerate(pts)
            ]
        else:
            _reject_template_syntax(pts, pts_path)
            out["points"] = copy.deepcopy(pts)

    if op_name == "linearGradient":
        for pkey in ("start", "end"):
            if pkey in op_obj:
                out[pkey] = _process_point(
                    op_obj[pkey], params, f"{path}.{pkey}", found_vars
                )
        if "stops" in op_obj:
            stops = op_obj["stops"]
            stops_path = f"{path}.stops"
            if isinstance(stops, str) and _has_template_syntax(stops):
                _, val = _process_typed_field(
                    stops, params, stops_path, optional=False, found_vars=found_vars
                )
                out["stops"] = val
            elif isinstance(stops, list):
                rendered_stops = []
                for idx, stop in enumerate(stops):
                    sp = f"{stops_path}[{idx}]"
                    if isinstance(stop, dict):
                        rendered_stops.append(
                            _process_object_fields(
                                stop, _GRADIENT_STOP_SPEC, params, sp, found_vars
                            )
                        )
                    else:
                        _reject_template_syntax(stop, sp)
                        rendered_stops.append(copy.deepcopy(stop))
                out["stops"] = rendered_stops
            else:
                _reject_template_syntax(stops, stops_path)
                out["stops"] = copy.deepcopy(stops)

    return out


def _process_node(
    node: Any,
    params: dict[str, Any] | None,
    path: str,
    depth: int,
    found_vars: set[str],
) -> Any:
    if not isinstance(node, dict):
        _reject_template_syntax(node, path)
        return copy.deepcopy(node)
    if depth > MAX_TREE_DEPTH:
        raise TemplateError(f"{path}: nesting depth {depth} exceeds max {MAX_TREE_DEPTH}.")

    node_type = node.get("type")
    if _has_template_syntax(node_type):
        raise TemplateError(
            f"{path}.type: template expressions are only allowed in data fields, "
            "not markup/layout fields."
        )
    spec = _NODE_SPECS.get(node_type) if isinstance(node_type, str) else None
    if spec is None:
        _reject_template_syntax(node, path)
        return copy.deepcopy(node)

    skip: frozenset[str] = _EMPTY_FS
    if node_type in ("vstack", "hstack", "grid"):
        skip = frozenset({"children"})
    elif node_type == "chart":
        skip = frozenset({"points"})
    elif node_type == "canvas":
        skip = frozenset({"ops"})

    out = _process_object_fields(node, spec, params, path, found_vars, skip_keys=skip)

    if node_type in ("vstack", "hstack", "grid") and "children" in node:
        children = node["children"]
        children_path = f"{path}.children"
        if isinstance(children, list):
            out["children"] = [
                _process_node(
                    child, params, f"{children_path}[{idx}]", depth + 1, found_vars
                )
                for idx, child in enumerate(children)
            ]
        else:
            _reject_template_syntax(children, children_path)
            out["children"] = copy.deepcopy(children)

    elif node_type == "chart" and "points" in node:
        pts = node["points"]
        pts_path = f"{path}.points"
        if isinstance(pts, str) and _has_template_syntax(pts):
            _, val = _process_typed_field(
                pts, params, pts_path, optional=False, found_vars=found_vars
            )
            out["points"] = val
        elif isinstance(pts, list):
            rendered_pts = []
            for idx, pt in enumerate(pts):
                pp = f"{pts_path}[{idx}]"
                if isinstance(pt, dict):
                    rendered_pts.append(
                        _process_object_fields(
                            pt, _CHART_POINT_SPEC, params, pp, found_vars
                        )
                    )
                else:
                    _reject_template_syntax(pt, pp)
                    rendered_pts.append(copy.deepcopy(pt))
            out["points"] = rendered_pts
        else:
            _reject_template_syntax(pts, pts_path)
            out["points"] = copy.deepcopy(pts)

    elif node_type == "canvas" and "ops" in node:
        ops = node["ops"]
        ops_path = f"{path}.ops"
        if isinstance(ops, list):
            out["ops"] = [
                _process_canvas_op(op, params, f"{ops_path}[{idx}]", found_vars)
                for idx, op in enumerate(ops)
            ]
        else:
            _reject_template_syntax(ops, ops_path)
            out["ops"] = copy.deepcopy(ops)

    return out


def _process_payload(
    template: dict[str, Any],
    params: dict[str, Any] | None,
) -> tuple[dict[str, Any], list[str]]:
    if not isinstance(template, dict):
        raise TemplateError("Template payload must be a JSON object.")
    _check_json_size(template, "Template", MAX_TEMPLATE_BYTES)
    if params is not None:
        validate_params(params)

    found_vars: set[str] = set()
    out = _process_object_fields(
        template,
        _TOP_LEVEL_SPEC,
        params,
        "$",
        found_vars,
        skip_keys=frozenset({"body", "families"}),
    )

    if "body" in template:
        out["body"] = _process_node(template["body"], params, "$.body", 0, found_vars)

    if "families" in template:
        families = template["families"]
        if isinstance(families, dict):
            rendered_families: dict[str, Any] = {}
            for fam_name, fam_node in families.items():
                if _has_template_syntax(fam_name):
                    raise TemplateError(
                        f"$.families.{fam_name}: template expressions are not allowed "
                        "in family keys."
                    )
                rendered_families[fam_name] = _process_node(
                    fam_node, params, f"$.families.{fam_name}", 0, found_vars
                )
            out["families"] = rendered_families
        else:
            _reject_template_syntax(families, "$.families")
            out["families"] = copy.deepcopy(families)

    return out, sorted(found_vars)


def render_template(
    template: dict[str, Any], params: dict[str, Any]
) -> tuple[dict[str, Any], list[str]]:
    """Render data-field Jinja2 expressions in *template* using *params*.

    Returns ``(rendered_payload, sorted_template_vars)`` without mutating inputs.
    """
    return _process_payload(template, params)


def extract_template_vars(template: dict[str, Any]) -> list[str]:
    """Validate and return sorted placeholder variable names used in *template*."""
    _, found_vars = _process_payload(template, None)
    return found_vars
