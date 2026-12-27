---
name: hermes-widget
description: "Design and push rich Liquid Glass widgets to paired iOS, iPadOS, and macOS devices with widget_update (preferring Jinja2 template params for lightweight partial updates, family-sized layouts, overflow mode, charts, and 2-pass canvas graphics), and pair new Apple devices via QR code or pairing URI."
version: 0.2.0
author: hermes-widget
metadata:
  hermes:
    tags: [widgets, ios, macos, liquid-glass, dashboard, pairing]
---

# Hermes Widget Design Guide

Use this skill whenever creating, updating, or clearing widgets with `widget_update`, `widget_list`, `widget_list_devices`, or `widget_clear`, or when pairing a new Apple device.

## 1. Workflow

1. Call `widget_list_devices()` when unsure which devices are paired, what `platform`/`push_mode` they support, or which `active_slots` are placed on a Home Screen / Desktop.
2. Call `widget_list()` to reuse existing `widget_id` slots instead of spawning duplicates, and check each slot's `has_template`, `template_vars`, and current `params`.
3. Call `widget_update(widget_id, payload=None, params=None, device_id=None)`:
   - **Prefer templates by default** whenever creating a widget whose data may change over time (dashboards, metrics, statuses, counters, schedules, cron-updated cards): put Jinja2 `{{ ... }}` placeholders in data fields and pass initial values in `params`.
   - **For subsequent updates to an existing templated slot:** pass **only** `widget_id` and changed `params` (omit `payload`) instead of resending the full layout JSON. Only pass `payload` again when changing the visual layout.
   - Omit `device_id` to update the **shared** slot across all paired devices, or pass `device_id` to set a per-device **override** (passing `params` only with `device_id` clones the shared template for that device).
4. Call `widget_clear(widget_id, device_id=None)` to remove a slot (or only one device's override).
5. To pair a new iPhone, iPad, or Mac, follow **Section 6 (Pairing a New Device)** — **always ask the user for a device label first**.

## 2. Family Size Budgets

Design for the actual usable point area (subtracting WidgetKit's inner margins):

| Family | Approx. Usable Area | Ideal Density |
| --- | --- | --- |
| `small` | ~150×150 pt | 1–2 focal metrics or 1 compact gauge, 2–4 short lines |
| `medium` | ~320×150 pt | 2-column `hstack` or compact chart/gauge + 2–3 short rows |
| `large` | ~320×340 pt | Header + 2–3 KPI/gauge row + chart or 4–6 list rows |
| `extraLarge` | ~500×340 pt | Multi-column dashboard (`grid` or side-by-side `vstack`s) |

Prefer supplying `families` (`small`, `medium`, `large`, `extraLarge`) whenever one slot might be placed at different sizes instead of cramming a `large` layout into `body`.

## 3. Overflow Control

Set top-level `"overflow"` based on content type:

- `"auto"` (**default**): scales down smoothly to **0.80×** to absorb slight height overflows, then clips with a subtle bottom fade so text stays readable.
- `"fit"`: scales down to **0.50×** — use for dense diagrams, flowcharts, or `canvas` graphics where every element must remain visible.
- `"truncate"`: keeps **1.0×** scale and clips with a bottom fade — use for strict typography cards or feeds.

Always set `line_limit` on headers, titles, and compact card text so a single unexpectedly long string never pushes the rest of the widget off-screen.

## 4. Validated JSON Recipes

### Recipe 1: Compact Brief / Status Card (Inline Markdown + Badge)

```json
{
  "schema_version": 1,
  "title": "Daily Brief",
  "accent_color": "cyan",
  "overflow": "auto",
  "body": {
    "type": "vstack",
    "alignment": "leading",
    "spacing": 6,
    "children": [
      {
        "type": "hstack",
        "alignment": "center",
        "spacing": 6,
        "children": [
          { "type": "symbol", "name": "sun.max.fill", "size": 15, "color": "accent", "accented": true },
          { "type": "text", "text": "Morning Brief", "style": "headline", "weight": "semibold", "line_limit": 1, "accented": true },
          { "type": "spacer" },
          { "type": "badge", "text": "Live", "color": "positive", "accented": true }
        ]
      },
      { "type": "divider" },
      { "type": "text", "text": "**3 tasks** due today · next standup at `10:00`", "markdown": true, "style": "subheadline", "line_limit": 2 },
      { "type": "text", "text": "All background jobs green since midnight.", "style": "caption", "color": "secondary", "line_limit": 2 }
    ]
  }
}
```

### Recipe 2: Metrics + Chart Dashboard (`large`)

```json
{
  "schema_version": 1,
  "title": "Service Metrics",
  "accent_color": "mint",
  "overflow": "auto",
  "body": {
    "type": "vstack",
    "alignment": "leading",
    "spacing": 10,
    "children": [
      {
        "type": "grid",
        "columns": 2,
        "spacing": 10,
        "children": [
          { "type": "metric", "label": "Requests", "value": "14.2k", "delta": "+8%", "delta_color": "positive", "symbol": "arrow.up.right", "accented": true },
          { "type": "metric", "label": "P95 Latency", "value": "42 ms", "delta": "-6 ms", "delta_color": "positive", "symbol": "speedometer" }
        ]
      },
      { "type": "progress", "label": "Daily Quota", "value": 64, "total": 100, "color": "mint", "show_value": true, "accented": true },
      {
        "type": "chart",
        "kind": "area",
        "height": 96,
        "color": "cyan",
        "show_axes": false,
        "accented": true,
        "points": [
          { "label": "Mon", "value": 22 },
          { "label": "Tue", "value": 34 },
          { "label": "Wed", "value": 29 },
          { "label": "Thu", "value": 48 },
          { "label": "Fri", "value": 41 }
        ]
      }
    ]
  }
}
```

### Recipe 3: 2-Pass Virtual `canvas` Radial Gauge

Mark background tracks `"accented": false` and focal arcs/values `"accented": true` so Liquid Glass tinted/clear Home Screens keep clear contrast:

```json
{
  "schema_version": 1,
  "title": "Build Progress",
  "accent_color": "teal",
  "overflow": "fit",
  "body": {
    "type": "hstack",
    "alignment": "center",
    "spacing": 12,
    "children": [
      {
        "type": "canvas",
        "view_box": [120, 120],
        "height": 96,
        "ops": [
          { "op": "arc", "cx": 60, "cy": 60, "radius": 44, "start_angle": -90, "end_angle": 270, "stroke": "tertiary", "line_width": 10, "line_cap": "round", "accented": false },
          { "op": "arc", "cx": 60, "cy": 60, "radius": 44, "start_angle": -90, "end_angle": 198, "stroke": "teal", "line_width": 10, "line_cap": "round", "accented": true },
          { "op": "text", "text": "80%", "x": 60, "y": 60, "font_size": 24, "weight": "bold", "color": "primary", "anchor": "center", "accented": true }
        ]
      },
      {
        "type": "vstack",
        "alignment": "leading",
        "spacing": 4,
        "children": [
          { "type": "text", "text": "Release Check", "style": "headline", "line_limit": 1, "accented": true },
          { "type": "text", "text": "Build & tests green.\nDeploy pending.", "style": "caption", "color": "secondary", "line_limit": 2 }
        ]
      }
    ]
  }
}
```

### Recipe 4: Responsive Multi-Family Payload (`small` / `medium` / `large`)

```json
{
  "schema_version": 1,
  "title": "Pipeline",
  "accent_color": "blue",
  "overflow": "auto",
  "body": {
    "type": "metric",
    "label": "Pipeline",
    "value": "OK",
    "delta": "1h 38m",
    "symbol": "checkmark.circle.fill",
    "color": "positive",
    "accented": true
  },
  "families": {
    "small": {
      "type": "vstack",
      "alignment": "leading",
      "spacing": 6,
      "children": [
        { "type": "symbol", "name": "checkmark.circle.fill", "size": 22, "color": "positive", "accented": true },
        { "type": "metric", "label": "Pipeline", "value": "Done", "delta": "1h 38m", "delta_color": "secondary" }
      ]
    },
    "medium": {
      "type": "hstack",
      "alignment": "center",
      "spacing": 12,
      "children": [
        { "type": "metric", "label": "Pipeline", "value": "Done", "delta": "1h 38m", "symbol": "checkmark.circle.fill", "color": "positive", "accented": true },
        { "type": "divider" },
        {
          "type": "vstack",
          "alignment": "leading",
          "spacing": 4,
          "children": [
            { "type": "badge", "text": "Build OK", "color": "positive" },
            { "type": "badge", "text": "Tests OK", "color": "positive" },
            { "type": "badge", "text": "Deploy OK", "color": "positive" }
          ]
        }
      ]
    },
    "large": {
      "type": "vstack",
      "alignment": "leading",
      "spacing": 8,
      "children": [
        { "type": "text", "text": "Pipeline Summary", "style": "headline", "line_limit": 1, "accented": true },
        { "type": "progress", "label": "Stages Completed", "value": 3, "total": 3, "color": "positive", "show_value": true, "accented": true },
        { "type": "divider" },
        { "type": "text", "text": "**Build** · 18m\n**Test** · 52m\n**Deploy** · 28m", "markdown": true, "style": "subheadline", "line_limit": 4 },
        { "type": "spacer" },
        { "type": "text", "text": "Total: **1h 38m**", "markdown": true, "style": "footnote", "color": "secondary", "line_limit": 1 }
      ]
    }
  }
}
```

## 5. Templated Widgets & Partial Updates

When a slot updates frequently (metrics, statuses, counts), define the layout **once** using sandboxed Jinja2 `{{ ... }}` expressions in **data fields** (`text`, `label`, `value`, `delta`, colors, SF Symbols, `progress`/`chart`/`canvas` numbers, `chart.points`, `accented`) and pass `params` as native JSON types (`bool`, `int`/`float`, `str`, `list`). On subsequent updates, pass **only** `widget_id` and `params` — the server shallow-merges into stored params, re-renders, validates, bumps `revision`/`ETag`, and pushes without resending the whole layout:

```python
# 1. Create template + initial params
widget_update(
    widget_id="server-health",
    payload={
        "schema_version": 1,
        "title": "NAS",
        "accent_color": "{{ 'danger' if cpu > 80 else ('warning' if cpu > 60 else 'positive') }}",
        "body": {
            "type": "metric",
            "label": "CPU Load",
            "value": "{{ cpu | round(1) }}%",
            "delta": "{{ delta | default(none) }}",
            "symbol": "{{ 'checkmark.circle.fill' if ok else 'exclamationmark.triangle.fill' }}",
            "color": "{{ 'positive' if ok else 'danger' }}",
            "accented": True,
        },
    },
    params={"cpu": 34.2, "ok": True, "delta": "-4%"},
)

# 2. Later: update only changed values (no payload needed)
widget_update(widget_id="server-health", params={"cpu": 87.5, "ok": False})
```

- **Data only, never markup:** statements (`{% ... %}`), comments (`{# ... #}`), function/method calls, and structural keys (`type`, `op`, `children`, `families`, `overflow`, `alignment`) are rejected.
- **Typed single expressions:** numeric/boolean/array fields must be a single `{{ expr }}` with no surrounding text; optional single-expression fields evaluating to `null` are omitted cleanly.
- **Strict missing keys:** undefined placeholders fail loudly unless guarded with `| default(...)`. Call `widget_list()` to inspect a slot's `has_template`, `template_vars`, and current `params`.
- **Shared → override:** calling `widget_update(widget_id, params=..., device_id=...)` clones the shared template and base params into a device-specific override without changing the shared slot.

> **Tip:** Parameterize dynamic text, colors (`{{ 'positive' if ok else 'danger' }}`), SF Symbols, progress/chart values, and canvas angles up front when creating a widget so future updates stay tiny.

## 6. Pairing a New Device

Whenever the user asks to pair, link, connect, or add a new iPhone, iPad, or Mac:

1. **Always ask for a device label first:** If the user did not explicitly supply a label (e.g., `"iPhone"`, `"Work MacBook"`, `"Kitchen iPad"`), ask them what label to use **before** running `hermes widget pair`. Never invent a label or pass an empty `--label`.
2. **Determine the reachable server URL (`--url`):** Check `HERMES_WIDGET_PUBLIC_URL`, `tailscale funnel status` / `tailscale serve status` (for the HTTPS route forwarding to `127.0.0.1:8787`), or the configured reverse-proxy / LAN URL. Never use `http://127.0.0.1:8787` for an iPhone or iPad; ask the user if the reachable URL is unclear.
3. **Generate a single-use pairing token:**
   ```bash
   hermes widget pair --url "<REACHABLE_URL>" --label "<USER_LABEL>" --ttl 600 --json
   ```
   Tokens are single-use — generate a separate token for each device. Increase `--ttl` (up to `86400` seconds) if the user will pair later.
4. **Deliver the pairing URI and QR code:** Share the returned `uri` (`hermes-widget://pair?url=...&token=...`) and its expiration. In image-capable chats (e.g., Telegram, Discord, Slack), generate and send a PNG QR code for `uri` if `qrcode`/Pillow or `qrencode` is available; otherwise share the URI (or terminal ASCII QR). Tell the user to scan with the Camera (iOS), import from Photo (macOS), or paste the URI in **Hermes Widget → Connection** (the app parses and checks the server automatically), then tap **Pair Device**.
5. **Confirm pairing:** After the user pairs, call `widget_list_devices()` to verify the new device appears and report its `push_mode` and `has_push_token` status.

## 7. Best Practices & Anti-Patterns

- **Always prefer `params` over resending full payloads:** Design recurring widgets with `{{ ... }}` data placeholders + `params` on creation, and send `widget_update(widget_id, params={...})` with only changed fields on updates.

- **Liquid Glass tinting:** Set `"accented": true` selectively on focal metrics, badges, primary chart lines, and foreground canvas arcs. Leave tracks, dividers, and secondary labels unaccented so tinted/clear Home Screens stay legible.
- **Use semantic colors:** Prefer `primary`, `secondary`, `tertiary`, `accent`, `positive`, `warning`, `danger` (or named hues like `cyan`, `mint`, `teal`, `orange`) instead of hardcoded `#ffffff` / `#000000`, which break in light/dark mode.
- **Keep layouts shallow and compact:** Validators enforce `<= 64 KB`, nesting `depth <= 6`, `<= 80` nodes, `<= 120` canvas ops, `<= 200` polyline points, finite numbers, and valid SF Symbol names (`[a-zA-Z0-9._-]+`).
- **Avoid rapid-fire pushes:** iOS WidgetKit opportunistically budgets and throttles push updates (`apns-push-type: widgets`). Coalesce multi-step progress into meaningful state transitions rather than streaming per-second ticks.
- **No raw HTML or SVG:** Never emit HTML/CSS/JS or `<svg>` strings; use `WidgetNode` primitives and `canvas` ops only.
