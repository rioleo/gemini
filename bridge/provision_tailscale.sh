#!/usr/bin/env bash
set -euo pipefail

# Automatically exposes Gemini Luna's Host Bridge over private Tailscale HTTPS
# (tailscale serve --bg http://127.0.0.1:<port>) and auto-provisions the resulting
# https://<machine>.<tailnet>.ts.net URL + Bearer token to any USB-connected Android device.

PORT="${1:-8787}"
TS_DIR="${HOME}/.gemini/luna_tailscale"
TS_SOCK="${TS_DIR}/tailscaled.sock"
TS_STATE="${TS_DIR}/tailscaled.state"
TOKEN_FILE="${HOME}/.gemini/luna_bridge_token"

find_adb() {
  if command -v adb >/dev/null 2>&1; then
    command -v adb
  elif [ -x "${HOME}/Library/Android/sdk/platform-tools/adb" ]; then
    echo "${HOME}/Library/Android/sdk/platform-tools/adb"
  else
    echo ""
  fi
}

find_tailscale() {
  if [ -x "/Applications/Tailscale.app/Contents/MacOS/Tailscale" ] && \
     /Applications/Tailscale.app/Contents/MacOS/Tailscale status >/dev/null 2>&1; then
    echo "app"
  elif command -v tailscale >/dev/null 2>&1; then
    echo "cli"
  elif [ -x "/opt/homebrew/bin/tailscale" ]; then
    echo "brew"
  else
    echo "none"
  fi
}

TS_MODE="$(find_tailscale)"
if [ "$TS_MODE" = "none" ]; then
  echo "[Tailscale] Not installed. Run: brew install tailscale"
  exit 1
fi

run_ts() {
  if [ "$TS_MODE" = "app" ]; then
    /Applications/Tailscale.app/Contents/MacOS/Tailscale "$@"
  else
    local bin="tailscale"
    [ "$TS_MODE" = "brew" ] && bin="/opt/homebrew/bin/tailscale"
    "$bin" --socket="${TS_SOCK}" "$@"
  fi
}

ensure_userspace_daemon() {
  [ "$TS_MODE" = "app" ] && return 0
  mkdir -p "${TS_DIR}"
  chmod 700 "${TS_DIR}"
  if ! run_ts status >/dev/null 2>&1; then
    local daemon_bin="tailscaled"
    [ -x "/opt/homebrew/opt/tailscale/bin/tailscaled" ] && daemon_bin="/opt/homebrew/opt/tailscale/bin/tailscaled"
    nohup "${daemon_bin}" \
      --tun=userspace-networking \
      --statedir="${TS_DIR}" \
      --state="${TS_STATE}" \
      --socket="${TS_SOCK}" \
      --port=0 >"${TS_DIR}/tailscaled.log" 2>&1 &
    for _ in 1 2 3 4 5 6 7 8 9 10; do
      [ -S "${TS_SOCK}" ] && break
      sleep 0.3
    done
  fi
}

ensure_userspace_daemon

STATUS_JSON="$(run_ts status --json 2>/dev/null || echo '{}')"
BACKEND_STATE="$(python3 -c 'import sys,json; d=json.loads(sys.argv[1]); print(d.get("BackendState",""))' "$STATUS_JSON" 2>/dev/null || echo "")"
DNS_NAME="$(python3 -c 'import sys,json; d=json.loads(sys.argv[1]); print((d.get("Self") or {}).get("DNSName","").rstrip("."))' "$STATUS_JSON" 2>/dev/null || echo "")"

if [ "$BACKEND_STATE" != "Running" ] || [ -z "$DNS_NAME" ]; then
  echo "[Tailscale] Not signed in yet (state=${BACKEND_STATE:-unknown})."
  echo "[Tailscale] Run: tailscale --socket=\"${TS_SOCK}\" up --hostname=luna-antigravity-host"
  exit 2
fi

# Configure private Tailscale HTTPS reverse proxy -> 127.0.0.1:$PORT
run_ts serve --bg "http://127.0.0.1:${PORT}" >/dev/null 2>&1 || run_ts serve --bg "${PORT}" >/dev/null 2>&1 || true

TS_URL="https://${DNS_NAME}"
echo "[Tailscale] Private HTTPS endpoint active: ${TS_URL} -> http://127.0.0.1:${PORT}"

# Auto-provision URL + Bearer token straight into Gemini Luna if a device is attached over USB
ADB_BIN="$(find_adb)"
if [ -n "$ADB_BIN" ] && "$ADB_BIN" devices 2>/dev/null | grep -q $'\tdevice$'; then
  "$ADB_BIN" reverse "tcp:${PORT}" "tcp:${PORT}" >/dev/null 2>&1 || true
  if [ -f "$TOKEN_FILE" ]; then
    TOKEN="$(cat "$TOKEN_FILE")"
    "$ADB_BIN" shell am start -n com.geminicharm/.CharmActivity \
      --es bridge_url "${TS_URL}" \
      --es bridge_token "${TOKEN}" >/dev/null 2>&1 || true
    echo "[Tailscale] Auto-provisioned ${TS_URL} into Gemini Luna over USB."
  fi
fi
