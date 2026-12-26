# Hermes AI Widget (iOS / iPadOS 18+, macOS 15+)

## Problem

Build a native **iOS 18.0+, iPadOS 18.0+, and macOS 15.0+** companion app and WidgetKit extension styled with Apple's **Liquid Glass** design language on OS 26+ (with native `.ultraThinMaterial` fallback on iOS 18 / macOS 15), paired with a **Hermes Agent** integration reachable over local network (LAN), VPN (e.g., Tailscale), or external HTTPS. Hermes must expose tools to update widget content for a specific device or broadcast to all devices displaying the same `widget_id`, with near-immediate widget refreshes when Hermes re-renders content plus a manual refresh action. Constraints: paid Apple Developer account available (enabling APNs `WidgetPushHandler` on 26+ and silent background push fallback on iOS 18), and WidgetKit's ~30 MB extension memory ceiling with no `WKWebView`.

## Options considered

| Option | Effort | Risk | Liquid Glass | LLM Reliability | Notes |
| --- | --- | --- | --- | --- | --- |
| **A. HTML (server-rendered PNG)** *(user idea)* | High | High | Poor (flat bitmap) | Medium | Needs headless Chromium + strict offline CSP (SSRF via `<img src>` / CSS `url()`), ignores Dynamic Type, no native controls. |
| **B. SVG (client parser or server PNG)** *(user idea)* | Medium | Medium | Poor–Fair (template tint) | Low–Med | No native runtime SVG renderer in WidgetKit; 3rd-party parsers risk memory/subset failures; poor text wrapping across sizes. |
| **C. SwiftUI JSON DSL only** | Medium | Low | Native | Highest | Safe and Liquid Glass native, but cannot draw bespoke diagrams, heatmaps, or custom graphics outside preset blocks. |
| **E. SwiftUI JSON DSL + 2-pass Virtual `canvas`** *(chosen)* | Medium | Low | **Native** (2-pass accentable) | High | Auto-layout for text/metrics/charts plus a bounded native SwiftUI `Canvas` op list for custom visuals; zero external rendering deps. |
| **F. Pure Virtual Canvas only** *(user idea)* | Low–Med | Low | Good (2-pass) | Low–Med | LLMs struggle with hardcoded `(x, y)` text bounds, wrapping, and reflow across `small`/`medium`/`large`/`extraLarge`. |

**Option E** won because it pairs SwiftUI's native layout, Dynamic Type, accessibility, and Liquid Glass material adaptation for text-heavy content with a lightweight, zero-dependency SwiftUI `Canvas` block for arbitrary vector graphics—keeping both security risk and WidgetKit memory footprint minimal while staying easy for LLMs to generate from a JSON Schema.

## Decision

- **Monorepo layout:**
  - `schema/` — Shared `widget-payload.v1.json` contract and golden valid/invalid fixtures.
  - `hermes-plugin/` — Hermes plugin, SQLite WAL store, dedicated FastAPI/uvicorn HTTP+SSE server, and HTTP/2 APNs client.
  - `apple/` — `Packages/HermesWidgetCore` (Swift 6 package shared by app, widget extension, and unit tests) plus XcodeGen `project.yml` for the multiplatform App and WidgetExtension targets.

- **Rich Format (`widget-payload.v1`, Option E):**
  - Composable SwiftUI layout DSL: `vstack`, `hstack`, `grid`, Markdown `text`, `symbol` (SF Symbols), `metric`, `progress`, `chart` (Swift Charts), `badge`, `divider`, and `spacer`.
  - Embedded `canvas` block: `viewBox` plus bounded vector draw ops (`rect`, `roundedRect`, `circle`, `arc`, `line`, `polyline`, `bezier`, `text`, `symbol`, `linearGradient`). Semantic Liquid Glass color tokens (`primary`, `secondary`, `accent`, `surface`, `positive`, `warning`) and per-op `accented: true` render in a **2-pass SwiftUI `Canvas`** where the accented pass carries `.widgetAccentable()`, so custom drawings adapt to Clear and Tinted Liquid Glass modes.
  - Optional per-family overrides (`small`, `medium`, `large`, `extraLarge`) with automatic reflow when omitted.
  - Hard caps enforced identically on Hermes and Swift: **64 KB** payload, tree depth **≤ 6**, **≤ 80** nodes, **≤ 120** canvas ops, finite coordinates only, and no arbitrary remote image URLs in v1.

- **Immediate Delivery + Offline Resilience:**
  - **iOS / iPadOS / macOS 26+ instant push (`push_mode: "widget"`):** `WidgetPushHandler` (`apns-push-type: widgets`, `apns-topic: <bundle-id>.push-type.widgets`, payload `{"aps":{"content-changed":true}}`) plus `WidgetCenter.shared.currentPushInfo` sync on app launch and token rotation. Devices report `apns_environment` (`sandbox` in `#if DEBUG`, `production` in Release) so Hermes routes each token to the matching APNs host.
  - **iOS 18 / iPadOS 18 silent push fallback (`push_mode: "background"`):** Registers standard app APNs token (`apns-push-type: background`, `apns-topic: <bundle-id>`, `apns-priority: 5`, payload `{"aps":{"content-available":1},"widget_id":"..."}`). App wakes in the background, fetches fresh payload into the App Group cache, and reloads timelines.
  - **macOS 15+ live SSE:** Companion app maintains a reconnectable `/v1/events` SSE stream and calls `WidgetCenter.shared.reloadTimelines(ofKind:)` immediately even without APNs.
  - **Pull, manual refresh, and cache:** Timeline provider fetches with `If-None-Match` ETag + monotonic `revision`, `RefreshWidgetIntent` provides manual refresh, and the App Group store caches the last valid payload with a subtle stale indicator when off-LAN/VPN.

- **Hermes Integration & Auth:**
  - Plugin (`plugin.yaml` + `__init__.py` exporting `register(ctx)`, verified against `~/.hermes/hermes-agent/hermes_cli/plugins.py`) registers LLM tools `widget_update`, `widget_list`, `widget_list_devices`, and `widget_clear`, plus CLI subcommands `hermes widget serve|pair|status|test-push`.
  - Dedicated FastAPI/uvicorn widget API server instead of Hermes dashboard `/api/plugins/...` routes, because `hermes_cli/web_server.py` gates dashboard plugin routes with an ephemeral per-process `_SESSION_TOKEN` regenerated on every restart.
  - Shared SQLite WAL database (`~/.hermes/widget/state.db`) lets Hermes CLI, gateway, and cron tool calls persist atomically, dispatch APNs pushes immediately, and wake the local SSE daemon via loopback `POST /internal/notify`.
  - One-time QR/code pairing (`POST /v1/devices/pair`) issues long-lived per-device bearer tokens stored hashed in SQLite and kept in a shared Keychain Access Group / App Group on Apple devices.
  - Multi-device targeting: `widget_update(widget_id, content, device_id=None)` updates the shared slot for all devices displaying `widget_id`, or writes a device-specific override when `device_id` is supplied.

- **Liquid Glass (26+) & Pre-26 Fallback (iOS 18 / macOS 15):**
  - Widgets use `containerBackground(.fill.tertiary, for: .widget)`, branch on `@Environment(\.widgetRenderingMode)` (`.fullColor` / `.accented` / `.vibrant`), apply `.widgetAccentable()` to focal elements and the canvas accent pass, use `.widgetAccentedRenderingMode(_:)` (iOS 18 / macOS 15+), and use `ContainerRelativeShape()` for nested containers.
  - Companion app uses an `AdaptiveGlassModifier` wrapping native `.glassEffect` inside `#available(iOS 26, macOS 26, *)` with an `.ultraThinMaterial` + subtle glass border fallback on iOS 18 / macOS 15.

## Open questions

- **Xcode license & `xcodegen`** *(blocks Step 5)*: Active developer directory currently points to CommandLineTools and Xcode 27.3's license is unaccepted. Run `sudo xcode-select -s /Applications/Xcode.app/Contents/Developer && sudo xcodebuild -license accept` and `brew install xcodegen` before Step 5.
- **Apple Team ID & Bundle ID prefix** *(blocks Step 6 signing/APNs)*: Step 5 builds unsigned/simulator with placeholder `com.hermes.aiwidget`; real signing requires your Team ID and Bundle ID prefix for App Group, Keychain Sharing, and Push Notifications capabilities.
- **APNs `.p8` Auth Key** *(blocks Step 6 live iOS push)*: Needs `key_id`, `team_id`, and `.p8` file path. Step 2 tests JWT signing and HTTP/2 request framing with a generated test EC key.
- **Hermes venv `h2` package** *(blocks Step 6 live APNs from Hermes's venv)*: `~/.hermes/hermes-agent/venv` already includes `fastapi`, `uvicorn`, `httpx`, `jwt`, `cryptography`, `pydantic`, and `yaml`; only `h2` is missing for HTTP/2 APNs requests.

## Build plan

1. **Shared Widget Payload Contract & Golden Fixtures (`schema/`)**
   - Files: `schema/widget-payload.v1.json`, `schema/fixtures/valid/*.json`, `schema/fixtures/invalid/*.json`, `hermes-plugin/tests/test_schema.py`.
   - Tests: Validate every valid fixture passes and every invalid fixture fails limit/schema/finite-coord checks.
   - Validation: `uv run --directory hermes-plugin pytest tests/test_schema.py`

2. **Hermes Widget Store, HTTP/SSE Server & APNs Client (`hermes-plugin/`)** *(depends on: step 1)*
   - Files: `hermes-plugin/pyproject.toml`, SQLite WAL store, FastAPI server (`/v1/devices/pair`, `/v1/devices/{id}/push-token`, `/v1/widgets`, `/v1/widgets/{widget_id}`, `/v1/events`, `/internal/notify`), per-device hashed bearer auth, ETag/revision handling, HTTP/2 APNs client with `sandbox`/`production` routing and token cleanup.
   - Tests: Unit/integration tests for WAL CRUD + override resolution, pairing/auth/ETag/SSE broadcast, and APNs JWT + framing using a test EC key.
   - Validation: `uv run --directory hermes-plugin pytest tests/test_store.py tests/test_server.py tests/test_apns.py`

3. **Hermes Agent Plugin, LLM Tools & CLI (`hermes-plugin/hermes_widget/`)** *(depends on: step 2)*
   - Files: `plugin.yaml`, `__init__.py` (`register(ctx)`), tool handlers (`widget_update`, `widget_list`, `widget_list_devices`, `widget_clear`), CLI (`serve`, `pair` with QR, `status`, `test-push`), symlink installer script for `~/.hermes/plugins/hermes-widget`.
   - Tests: Mock `PluginContext` registration test, tool validation/broadcast/override tests, CLI smoke tests.
   - Validation: `uv run --directory hermes-plugin pytest tests/test_plugin.py`

4. **Swift Core Package (`apple/Packages/HermesWidgetCore`)** *(depends on: step 1)*
   - Files: `Package.swift` (Swift 6, iOS 18+ / macOS 15+), `WidgetPayload` + `CanvasOp` models & validator, `HermesAPIClient` (REST/ETag/SSE/pairing), `WidgetPayloadStore` (App Group cache + staleness), SwiftUI `LiquidGlassWidgetView`, `AdaptiveGlassModifier`, 2-pass accentable `VirtualCanvasView`, and Swift Charts block.
   - Tests: Swift Testing suite decoding all `schema/fixtures/` plus API/ETag/cache unit tests.
   - Validation: `swift test --package-path apple/Packages/HermesWidgetCore`

5. **Multiplatform Apple App & WidgetKit Extension (`apple/`)** *(depends on: step 4, Xcode license + `xcodegen`)*
   - Files: `apple/project.yml` (XcodeGen), App target (Liquid Glass pairing/QR scanner, LAN/Tailscale/HTTPS server config, live preview across families & rendering modes, device/slot manager, macOS live SSE reloader), WidgetExtension (`AppIntentConfiguration` with dynamic `EntityQuery`, `RefreshWidgetIntent`, `WidgetPushHandler`, Liquid Glass views for `small`/`medium`/`large`/`extraLarge`).
   - Tests: Unsigned macOS and iOS Simulator builds plus extension preview/intent smoke checks.
   - Validation: `xcodegen generate --spec apple/project.yml && DEVELOPER_DIR=/Applications/Xcode.app/Contents/Developer xcodebuild -project apple/HermesWidget.xcodeproj -scheme HermesWidget -destination 'generic/platform=macOS' CODE_SIGNING_ALLOWED=NO build` (plus equivalent iOS Simulator destination build)

6. **Signing, Hermes Install & End-to-End Verification** *(depends on: steps 3 & 5)*
   - Files: Signing/capability configuration (Team ID, Bundle ID, App Group, Keychain Sharing, Push Notifications), `~/.hermes/plugins/hermes-widget` symlink install, APNs `.p8` config, optional `h2` install in Hermes venv.
   - Tests: Live e2e smoke script and real-device checklist: Hermes `widget_update` → macOS SSE instant reload, iOS APNs `WidgetPushHandler` instant wake, manual `RefreshWidgetIntent`, and offline stale fallback.
   - Validation: End-to-end smoke script passes and real iOS + macOS devices confirm instant updates.

## Risks

- **APNs environment mismatch or throttling:** `BadDeviceToken` from sending debug tokens to production (or vice versa) and silent throttling on burst updates. *Mitigation:* store per-device `apns_environment`, delete tokens on `410 Unregistered`, debounce rapid updates (~1–2 s), and keep Pull + manual Refresh active.
- **WidgetKit ~30 MB memory ceiling (Jetsam kills):** Overly complex layouts or bitmaps crash widget rendering. *Mitigation:* enforce strict payload/node/op/depth caps on both Hermes and Swift, forbid arbitrary remote image fetching in v1, and use pure-Swift `Canvas` drawing.
- **Network switching / ATS (LAN ↔ Tailscale ↔ cellular):** Plain HTTP works only on local networks, and off-LAN fetches fail. *Mitigation:* enable `NSAllowsLocalNetworking`, use HTTPS for Tailscale (`tailscale serve`) and external hosts, and render the App Group cached payload with a non-intrusive stale badge instead of blank errors.
