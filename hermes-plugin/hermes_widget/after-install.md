# Hermes Widget Installed

Complete these steps to finish setup:

## 1. Install HTTP/2 support for APNs (required for instant pushes)

`hermes plugins install` does not install Python packages automatically. Ensure `h2` is available in Hermes's active Python environment:

```bash
hermes --run-module site  # find the active venv path
uv pip install --python <HERMES_VENV_PYTHON> h2
```

## 2. Configure APNs (optional — needed for background widget pushes)

Create `$HERMES_HOME/widget/apns.env` with mode `600`:

```env
HERMES_APNS_TEAM_ID=<YOUR_TEAM_ID>
HERMES_APNS_KEY_ID=<YOUR_KEY_ID>
HERMES_APNS_BUNDLE_ID=<prefix>.aiwidget
HERMES_APNS_KEY_PATH=/path/to/AuthKey_<KEY_ID>.p8
```

Check configuration status with:

```bash
hermes widget status
```

## 3. Link the Hermes widget design skill (optional, recommended)

Linking the bundled skill lets Hermes auto-discover layout recipes, family point budgets, and Liquid Glass best practices:

```bash
ln -sfn "$HERMES_HOME/plugins/hermes-widget/skills/hermes-widget" "$HERMES_HOME/skills/hermes-widget"
```

## 4. Start the server, restart Hermes, and pair a device

```bash
hermes gateway restart
hermes widget serve --host 127.0.0.1 --port 8787
# Expose via Tailscale Serve/Funnel (recommended) — never expose port 8787 publicly.
# No Tailscale? Put Caddy/nginx/Cloudflare Tunnel in front of 127.0.0.1:8787,
# or for home LAN only use --host 0.0.0.0 with a LAN firewall and pair http://<lan-ip>:8787.
hermes widget pair --url "https://<hermes-host[:port]>" --label "iphone"
```

To update a subdirectory install later, rerun:

```bash
hermes plugins install avbel/hermes-widget/hermes-plugin/hermes_widget --force --enable
```
