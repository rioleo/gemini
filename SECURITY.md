# Security Policy & Threat Model

## Scope & Intended Deployment

Gemini Luna is designed as a **single-owner personal AI companion** pairing one Android phone with the owner's own desktop **Antigravity** instance over a private connection (USB `adb reverse` or a private [Tailscale](https://tailscale.com/) tailnet).

Do **not** expose `bridge/luna_antigravity_bridge.py` directly to the public internet or share your pairing token (`~/.gemini/luna_bridge_token`) across untrusted users.

## Built-In Security Controls

### On Android
- **Encrypted local storage:** Your Gemini API key, Google OAuth tokens, and Antigravity Bridge token are encrypted at rest via hardware-backed Android Keystore AES-256-GCM (`SecretKeyCipher`) with `android:allowBackup="false"`.
- **Transport security:** Cleartext HTTP is disabled globally (`network_security_config.xml`) except for explicit loopback (`127.0.0.1` / `localhost`). Remote HTTPS bridge URLs never silently fall back to loopback `http://127.0.0.1:8787`, preventing another local app from intercepting Bearer tokens.
- **Lockscreen protection:** Personal context tools (Gmail, Drive, Calendar, Contacts, Notifications, Location), Push-to-Talk, camera vision, and Antigravity delegation are gated behind device unlock (`KeyguardManager.isKeyguardLocked`) and optional biometric lock.
- **1-tap confirmation for self-upgrades:** Even if external content (an email, notification, or camera text) attempts indirect prompt injection, Luna requires an explicit on-device **Approve** tap before dispatching `self_modify=true` to Antigravity.
- **APK integrity verification:** OTA APK downloads verify ZIP magic bytes, advertised SHA-256 digest, and matching package name before launching Android's PackageInstaller (which additionally enforces signing-certificate equality).
- **Debug intent provisioning disabled by default:** Debug builds ignore intent-supplied API keys or bridge URLs unless explicitly opted in at build time (`-PallowDebugIntentProvisioning=true`).
- **Sandboxed Mini-Apps:** Generated mini-apps run in a WebView with a strict offline CSP, isolated per-app origin (`https://<slug>.luna-sandbox.local/`), blocked external navigation/network requests, no access to API keys or Google tokens, rate-limited native bridge calls, and a static JS security audit.
- **Accessibility & Intent guardrails:** `LunaAccessibilityAgent` skips password fields (`isPassword == true`), destructive system intents are blocked, and tool execution is rate-limited.

### On the Host Bridge
- **Loopback bind + constant-time Bearer auth:** The bridge binds to `127.0.0.1:8787` by default, validates `Host` headers against DNS rebinding (`127.0.0.1`, `localhost`, `[::1]`, `*.ts.net`), verifies Bearer tokens with `hmac.compare_digest`, and hides bridge/APK metadata on `/health` unless authenticated.
- **Bounded request parsing:** Request bodies and gzip-compressed payloads are strictly bounded (streaming decompression) to prevent memory exhaustion.
- **Strict file & subprocess safety:** Conversation IDs are regex-validated and path-resolved against traversal; staged media and SQLite memory files use `0700`/`0600` permissions; all subprocess invocations use argument lists (`shell=False`); SQLite queries are parameterized.
- **Opt-in Wireless ADB:** Silent Wireless ADB (`adb tcpip 5555`) and `verifier_verify_adb_installs=0` are **disabled by default** because `tcpip 5555` listens on all device network interfaces. Only enable `LUNA_ENABLE_WIRELESS_ADB=1` if you understand the LAN exposure trade-off; otherwise stick with the default authenticated SSE OTA push flow.

## Reporting a Vulnerability

If you discover a security vulnerability in Gemini Luna, please open a private security advisory on GitHub (`https://github.com/rioleo/gemini-luna/security/advisories/new`) or contact the maintainer rather than posting exploit details in a public issue.
