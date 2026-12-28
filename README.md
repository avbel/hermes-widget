# Hermes Widget

Native **iOS 18+, iPadOS 18+, and macOS 15+** companion app and WidgetKit extension styled with **Liquid Glass** on OS 26+ (with `.ultraThinMaterial` fallback on iOS 18 / macOS 15), powered by a **Hermes Agent** plugin.

Hermes pushes rich layouts via a safe, declarative JSON DSL ([schema/widget-payload.v1.json](schema/widget-payload.v1.json)) combining SwiftUI layout blocks, inline Markdown, SF Symbols, Swift Charts, and a bounded **2-pass accentable virtual `canvas`** — no HTML/WebKit or runtime SVG parsing. See [docs/solutions/hermes-widget-architecture.md](docs/solutions/hermes-widget-architecture.md) for the full design rationale.

## Architecture

- **`schema/`** — Shared `widget-payload.v1.json` contract and golden valid/invalid fixtures.
- **`hermes-plugin/`** — Hermes plugin (`hermes_widget`), SQLite WAL state store (`$HERMES_HOME/widget/state.db`), dedicated FastAPI/uvicorn HTTP+SSE server, and HTTP/2 APNs client.
- **`apple/`** — Shared Swift 6 package (`Packages/HermesWidgetCore`), XcodeGen spec (`project.yml`), multiplatform companion app (`App/`), and WidgetKit extension (`WidgetExtension/`).

Delivery strategy:
- **OS 26+ (iOS/iPadOS/macOS):** Instant APNs `WidgetPushHandler` (`apns-push-type: widgets`, `content-changed: true`).
- **iOS 18 / iPadOS 18:** Silent background APNs push fallback (`apns-push-type: background`, `content-available: 1`).
- **Live App / macOS:** Reconnectable `/v1/events` SSE stream (raw byte-framed to preserve `\n\n` delimiters) + foreground sync + pull-to-refresh + manual `RefreshWidgetIntent` button.

---

## 1. Install on Hermes

Install directly with Hermes's built-in plugin manager (supports monorepo subdirectories):

```bash
# From GitHub
hermes plugins install avbel/hermes-widget/hermes-plugin/hermes_widget --enable

# Or via SSH / local checkout
hermes plugins install git@github.com:avbel/hermes-widget.git#hermes-plugin/hermes_widget --enable
hermes plugins install file:///path/to/hermes-widget#hermes-plugin/hermes_widget --enable
```

`hermes plugins install` copies `hermes-plugin/hermes_widget` into `$HERMES_HOME/plugins/hermes-widget`, enables it, and displays `after-install.md`. It does not install Python packages automatically, so ensure `h2` (for HTTP/2 APNs pushes) is installed in Hermes's active venv:

```bash
hermes --run-module site  # find the active venv path
uv pip install --python <HERMES_VENV_PYTHON> h2
hermes gateway restart
hermes widget status
```

Enabling the plugin automatically registers `hermes-widget:hermes-widget` and links the bundled skill into `$HERMES_HOME/skills/hermes-widget` (preserving any existing non-symlink directory).

To update a subdirectory install later (since `.git` is not kept for subdirectory clones):

```bash
hermes plugins install avbel/hermes-widget/hermes-plugin/hermes_widget --force --enable
hermes gateway restart
```

### Local development symlink

If you are editing the plugin live from this checkout, symlink it instead:

```bash
ln -sfn "$PWD/hermes-plugin/hermes_widget" "${HERMES_HOME:-$HOME/.hermes}/plugins/hermes-widget"
hermes plugins enable hermes-widget
hermes widget status
```

---

## 2. Configure APNs & Apple Developer Signing

1. **Apple Developer Portal:**
   - Create an **App Group** (e.g. `group.<prefix>.aiwidget`).
   - Create explicit **App IDs** for both the app (`<prefix>.aiwidget`) and widget extension (`<prefix>.aiwidget.widget`), enabling **App Groups** and **Push Notifications** on both and attaching the shared App Group to both.
   - Create an **APNs Auth Key (`.p8`)** configured for **Sandbox & Production** and **Team Scoped (All Topics)**. Download it once (Apple only allows one download) and save it with `chmod 600`.
2. **Hermes APNs config (`$HERMES_HOME/widget/apns.env`, mode `0600`):**
   ```env
   HERMES_APNS_TEAM_ID=<YOUR_TEAM_ID>
   HERMES_APNS_KEY_ID=<YOUR_KEY_ID>
   HERMES_APNS_BUNDLE_ID=<prefix>.aiwidget
   HERMES_APNS_KEY_PATH=/path/to/AuthKey_<KEY_ID>.p8
   ```
   `APNsConfig.from_env()` automatically reads `$HERMES_HOME/widget/apns.env` when env vars aren't exported. Verify with:
   ```bash
   hermes widget status   # expects "apns_configured": true
   ```
3. **Xcode project:**
   - Set `DEVELOPMENT_TEAM`, bundle IDs, and App Group in `apple/project.yml`, `apple/Shared/AppConfig.swift`, and `apple/{App,WidgetExtension}/*.entitlements` (keep `CODE_SIGN_IDENTITY: "Apple Development"` so macOS automatic signing works).
   - Regenerate: `xcodegen generate --spec apple/project.yml`.

---

## 3. Run the Server & Network Access

### User systemd unit (Linux)

Save as `~/.config/systemd/user/hermes-widget.service`:

```ini
[Unit]
Description=Hermes AI Widget HTTP/SSE Server
After=network-online.target
Wants=network-online.target

[Service]
Type=exec
WorkingDirectory=%h/.hermes
Environment="HERMES_HOME=%h/.hermes"
ExecStart=%h/.hermes/hermes-agent/.hermes/bin/hermes widget serve --host 127.0.0.1 --port 8787
TimeoutStopSec=10s
Restart=on-failure
RestartSec=5s
StandardOutput=journal
StandardError=journal

[Install]
WantedBy=default.target
```

Validate and start:

```bash
systemd-analyze --user verify ~/.config/systemd/user/hermes-widget.service
systemctl --user daemon-reload
systemctl --user enable --now hermes-widget.service
curl -sf http://127.0.0.1:8787/health
```

### Reaching Hermes from Devices

Keep the server bound to `--host 127.0.0.1` (default) and expose it over HTTPS so plain HTTP port `8787` is never reachable from the public internet.

#### Option A: Tailscale Serve / Funnel (recommended)

- **Tailscale Serve (tailnet only):**
  ```bash
  tailscale serve --bg --https=18787 http://127.0.0.1:8787
  ```
  > If your Tailscale hostname already runs **Funnel** on `:443` / `:8443`, public DNS points `*.ts.net` to Funnel's public IPs. Mobile clients not using Tailscale MagicDNS will time out on tailnet-only ports like `:18787`.
- **Tailscale Funnel (works on Wi-Fi, cellular, and APNs background wakes):**
  ```bash
  tailscale funnel --bg --https=10000 http://127.0.0.1:8787
  ```
  All `/v1/*` endpoints require a paired per-device bearer token (stored SHA-256 hashed in SQLite), and `/internal/notify` accepts loopback requests only.

#### Option B: Fallback — No Tailscale (TLS Reverse Proxy or Cloudflare Tunnel)

If you don't use Tailscale or a similar mesh VPN, keep `hermes widget serve` on `--host 127.0.0.1` and put HTTPS in front of it using **Caddy**, **nginx**, or **Cloudflare Tunnel**:

```caddyfile
# Caddyfile (automatic Let's Encrypt TLS)
widget.example.com {
    reverse_proxy 127.0.0.1:8787
}
```

Pair devices with `https://widget.example.com`. This works over Wi-Fi, cellular, and APNs background wakes while keeping port `8787` loopback-only.

#### Option C: Fallback — Home LAN only (no Tailscale, no proxy/domain)

If you have no VPN, tunnel, or reverse proxy and only need access on your home Wi-Fi, bind `--host 0.0.0.0`, pair with `http://<hermes-host-lan-ip>:8787` (supported via `NSAllowsLocalNetworking`), and **never leave `8787/tcp` open to the public internet**:

```bash
sudo ufw allow from 192.168.0.0/16 to any port 8787 proto tcp
sudo ufw deny 8787/tcp
```

> Do **not** bind solely to a non-loopback LAN/VPN IP unless you also reconfigure `HERMES_WIDGET_NOTIFY_URL`: `/internal/notify` posts to `http://127.0.0.1:8787/internal/notify` and rejects non-loopback callers, so binding only to a non-loopback interface breaks live SSE updates (APNs still works). Note that LAN-only HTTP will not refresh over cellular.

---

## 4. Pair Devices & Add Widgets

Generate a single-use pairing URI (and terminal ASCII QR code if `qrcode` is installed):

```bash
hermes widget pair --url "https://<hermes-host[:port]>" --label "iphone" --ttl 3600
```

- **iPhone / iPad:** Open **Hermes Widget** → **Scan QR with Camera** (or paste the `hermes-widget://pair?...` URI) → **Pair Device**.
- **macOS:** Open **Hermes Widget** → **Import QR from Photo** or paste the URI → **Pair Device**.
- **Add the widget:** Long-press the Home Screen / Desktop → **Add Widget → Hermes AI Widget** → **Edit Widget** → pick a slot (e.g. `hello`). Placing the widget registers its APNs token with Hermes.

Pairing tokens are single-use — generate a new token for each device.

---

## 5. Testing APNs Push Updates

### Step 1: Confirm the device has a push token

```bash
hermes widget status
```

Look for your device with `"has_push_token": true` and note its `device_id`, `apns_environment` (`sandbox` for Xcode Debug builds, `production` for Release/TestFlight), and `push_mode` (`widget` on OS 26+, `background` on iOS 18).

### Step 2: Send a direct test push

```bash
hermes widget test-push <DEVICE_ID> --widget-id <SLOT_ID>
```

Expected output:

```json
{
  "device_id": "dev_...",
  "environment": "sandbox",
  "push_mode": "widget",
  "status_code": 200,
  "ok": true,
  "reason": null,
  "should_delete_token": false
}
```

- `200` (`"ok": true`) confirms your `.p8` key, JWT signing, APNs topic (`<bundle_id>.push-type.widgets` for OS 26+ or `<bundle_id>` for iOS 18), and device token are all valid.
- `400 BadDeviceToken` usually means `apns_environment` mismatches the build (`sandbox` vs `production`).
- `410 Unregistered` removes the stale token automatically — reopen the app or re-add the widget to register a fresh token.

### Step 3: Test end-to-end live update from Hermes

1. Return to the **Home Screen** (leave the app backgrounded — do **not** force-swipe it away from the App Switcher, which suppresses background wakes) and keep the widget visible. For rapid repeat testing, optionally enable **Settings → Developer → WidgetKit Developer Mode** to bypass iOS push throttling.
2. Ask Hermes: *"Update widget slot `<SLOT_ID>` with a new timestamp/value."*
3. Watch server logs while the widget refreshes via APNs:
   ```bash
   journalctl --user -u hermes-widget.service -f
   ```
   You should see `POST /internal/notify` immediately followed by the widget extension pulling `GET /v1/widgets/<SLOT_ID>` (`200 OK`) in the background.

### Troubleshooting

- **`has_push_token: false`:** Add the Hermes AI Widget to your Home Screen (triggers `WidgetPushHandler` on OS 26+), then open the app once to run `WidgetCenter.shared.currentPushInfo` sync. On iOS 18, accept notifications/run on a real device (not Simulator).
- **Widget shows old data after `widget_clear`:** Open the app or tap the widget's refresh button; HTTP `404` clears the cached slot cleanly.

---

## 6. Hermes LLM Tools

| Tool | Purpose |
| --- | --- |
| `widget_update(widget_id, payload=None, params=None, device_id=None)` | Updates a `shared` slot across all devices, or sets a per-device `override` when `device_id` is passed. Pass `payload` + `params` to store a Jinja2 `{{ ... }}` data-field template, then pass `params` only to merge updated values without resending the full layout. Triggers SSE + APNs push. |
| `widget_list()` | Lists existing slots, titles, revisions, override counts, and template metadata (`has_template`, `template_vars`, `params`). |
| `widget_list_devices()` | Lists paired devices, OS versions, `push_mode`, `has_push_token`, active slots, and `widget_sizes` (usable points per family, measured by the widget on that device). |
| `widget_clear(widget_id, device_id=None)` | Deletes a slot (and overrides) everywhere, or clears only one device's override. |

> Widget JSON API responses (`GET /v1/widgets` and `GET /v1/widgets/{widget_id}`) are automatically `gzip`-compressed when `>= 2 KB` (2,048 bytes) and the client sends `Accept-Encoding: gzip` (`URLSession` handles this transparently; `/v1/events` SSE is never compressed). Configure with `--gzip-min-bytes` or `HERMES_WIDGET_GZIP_MIN_BYTES` (`0` disables).

## Development Checks

```bash
# Python plugin + server + schema tests
uv run --directory hermes-plugin --extra dev pytest -q

# Swift core package tests (golden fixtures, ETag/304, SSE byte framing, QR round-trip)
swift test --package-path apple/Packages/HermesWidgetCore

# Swift format + strict lint
swift format lint --strict --recursive --configuration .swift-format \
  apple/Packages/HermesWidgetCore/Package.swift \
  apple/Packages/HermesWidgetCore/Sources \
  apple/Packages/HermesWidgetCore/Tests \
  apple/Shared apple/App apple/WidgetExtension

# Xcode builds (after xcodegen generate --spec apple/project.yml)
xcodebuild -project apple/HermesWidget.xcodeproj -scheme HermesWidget -destination 'platform=macOS' -allowProvisioningUpdates build
xcodebuild -project apple/HermesWidget.xcodeproj -scheme HermesWidget -destination 'generic/platform=iOS' -allowProvisioningUpdates build
```
