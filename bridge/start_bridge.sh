#!/usr/bin/env bash
set -euo pipefail

PORT="${1:-8787}"
shift || true
SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"

# 1. If an Android device is attached over USB, forward localhost:$PORT automatically
if command -v adb >/dev/null 2>&1; then
  adb reverse "tcp:${PORT}" "tcp:${PORT}" >/dev/null 2>&1 || true
elif [ -x "$HOME/Library/Android/sdk/platform-tools/adb" ]; then
  "$HOME/Library/Android/sdk/platform-tools/adb" reverse "tcp:${PORT}" "tcp:${PORT}" >/dev/null 2>&1 || true
fi

# 2. If Tailscale is installed & signed in, auto-configure Tailscale Serve HTTPS
if [ -x "${SCRIPT_DIR}/provision_tailscale.sh" ]; then
  "${SCRIPT_DIR}/provision_tailscale.sh" "${PORT}" || true
fi

exec python3 "${SCRIPT_DIR}/luna_antigravity_bridge.py" --bind 127.0.0.1 --port "${PORT}" "$@"
