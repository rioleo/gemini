# Gemini Luna

**An open-source, pocket OLED AI companion for Android**—inspired by hardware AI pendants like Meta's Muse Charm—powered by the **Gemini Live API** (`BidiGenerateContent`) and a private **Remote Antigravity Host Bridge** over Tailscale.

No custom hardware and no root required: turn any Android phone (especially a compact foldable cover screen) into a calm, distraction-free, voice-first companion that can see through your camera, act across your phone, build sandboxed personal mini-apps, delegate heavy workflows to your desktop Antigravity agent, and even **redesign and rebuild itself** with OTA APK updates.

---

## Why I Built This

I wanted to explore what a dedicated pocket AI companion feels like **without** waiting for bespoke hardware or locking myself into a closed ecosystem—and without creating another cutesy, sycophantic chatbot.

Three ideas drove the design:

1. **Tactile, Quiet Presence Over App Clutter:** Instead of a chat feed or cartoon mascot, Luna lives on pure OLED black as an ethereal 3D cloud of semi-organized iridescent stars that reacts to your voice, tilt, and touch. Strict **Hold-to-Talk (PTT)** ensures the microphone is physically off unless you're pressing it, with a single-tap volume slider and hardware volume keys wired cleanly to `STREAM_MUSIC`.
2. **Realist Agency, Not Premature Answers:** Most voice assistants check one narrow source (like an empty calendar) and give up. Luna is prompted and wired to cross-check live context across Calendar, Notifications, Tasks, Gmail, and Drive—and escalate anything deeper to a full desktop **Antigravity** instance rather than shrugging.
3. **A Thin Pocket Client Backed by a Self-Evolving Desktop Agent:** Rather than bloating an Android app with brittle per-service integrations, Luna pairs with a zero-dependency **Antigravity Host Bridge** over private **Tailscale HTTPS**. From anywhere on Wi-Fi or 5G, you can ask Luna to handle desktop/MCP/Workspace tasks—or literally tell her to change how she looks or behaves, triggering Antigravity to edit this repo, run `./gradlew assembleDebug`, and push an OTA APK update back to your phone.

---

## Architecture

```mermaid
flowchart LR
    Phone["Gemini Luna (Android / Jetpack Compose)"]
    Live["Gemini Live API (BidiGenerateContent)"]
    Local["On-Device Primitives\n(CameraX, PTT Audio, Accessibility UI,\nSandboxed Mini-Apps, Calendar/Location)"]
    TS["Private Tailscale Serve HTTPS\n(or USB adb reverse)"]
    Bridge["Antigravity Host Bridge\n(bridge/luna_antigravity_bridge.py)"]
    AGY["Desktop Antigravity Agent\n(MCP Plugins, Workspace, Browser,\nRepo Edits & Gradle OTA Builds)"]

    Phone <-->|"16kHz PCM / 24kHz Voice + 1 FPS Vision"| Live
    Phone <--> Local
    Phone <-->|"Bearer Token + HTTPS"| TS
    TS <--> Bridge
    Bridge <-->|"ConversationService HTTP+JSON"| AGY
    AGY -.->|"Rebuilt APK -> /apk/latest OTA"| Phone
```

---

## Key Capabilities

- **Ethereal 120Hz OLED Presence:** A depth-sorted 3D cloud of 168 iridescent, tapered 4-point celestial stars ([CharmAvatarCanvas.kt](app/src/main/java/com/geminicharm/ui/avatar/CharmAvatarCanvas.kt)) with accelerometer parallax, acoustic ripples, and state-driven orbital cohesion.
- **Strict Hold-to-Talk Gemini Live Voice:** Manual `activityStart`/`activityEnd` signaling (`automaticActivityDetection.disabled = true`) with hardware AEC/NS/AGC, speaker echo gating, and `STREAM_MUSIC` routing (true `0%` mute + live hardware Volume Up/Down sync).
- **Side-Key Wake Anywhere:** First-class Android `VoiceInteractionService` ([CharmVoiceInteractionService.kt](app/src/main/java/com/geminicharm/assist/CharmVoiceInteractionService.kt)) and optional Home Launcher mode so long-pressing your phone's Side/Power key wakes Luna from any screen.
- **"Show, Don't Tell" Live Vision & Sandboxed Mini-Apps:** Double-tap to stream 1 FPS CameraX frames into Gemini Live, or spin up hyper-personal sandboxed HTML/CSS/JS Mini-Apps (pre-loaded with **Karuta Song Camera** in [BuiltInMiniApps.kt](app/src/main/java/com/geminicharm/miniapps/BuiltInMiniApps.kt)) with a native offline music-box synthesizer ([LunaMelodyPlayer.kt](app/src/main/java/com/geminicharm/miniapps/LunaMelodyPlayer.kt)).
- **Autonomous Local Orchestrator & Universal UI Control:** Multi-step ReAct orchestrator ([LunaOrchestrator.kt](app/src/main/java/com/geminicharm/agent/LunaOrchestrator.kt)) with parallel sub-agent delegation and an opt-in Android Accessibility UI agent ([LunaAccessibilityAgent.kt](app/src/main/java/com/geminicharm/agent/LunaAccessibilityAgent.kt)).
- **Remote Antigravity Host Bridge & Self-Upgrades:** Zero-dependency Python 3 host bridge ([luna_antigravity_bridge.py](bridge/luna_antigravity_bridge.py)) + automated zero-`sudo` Tailscale Serve HTTPS provisioning ([provision_tailscale.sh](bridge/provision_tailscale.sh)) with automatic Tailscale HTTPS ↔ USB loopback fallback ([AntigravityBridgeClient.kt](app/src/main/java/com/geminicharm/agent/AntigravityBridgeClient.kt)).

---

## Security & Privacy Design

- **Hardware-Backed Encryption at Rest:** Gemini API keys, Google OAuth tokens, and Antigravity Bridge tokens are encrypted with `AndroidKeyStore` AES-256-GCM ([SecretKeyCipher.kt](app/src/main/java/com/geminicharm/data/SecretKeyCipher.kt)) with `android:allowBackup="false"`.
- **Authenticated Private Host Bridge:** Binds strictly to `127.0.0.1:8787`, uses a 256-bit Bearer token stored at `~/.gemini/luna_bridge_token` (`0600`) verified in constant time (`hmac.compare_digest`), validates conversation IDs against path traversal, and enforces HTTPS for all non-loopback hosts via [network_security_config.xml](app/src/main/res/xml/network_security_config.xml).
- **Sandboxed Mini-App Runtime:** Generated Mini-Apps run under a strict `default-src 'none'` CSP with `allowFileAccess = false`, `allowContentAccess = false`, blocked external navigation, static code auditing ([LunaSafetyGuard.kt](app/src/main/java/com/geminicharm/safety/LunaSafetyGuard.kt)), and zero exposure of API keys to JavaScript.
- **OS-Level Guardrails:** Cryptographic one-time `SecureRandom` nonce (`CharmWakeToken`) verifies Side-Key wake intents; `LunaAccessibilityAgent` refuses to read `isPassword` fields; destructive system intents (`wipe`, `uninstall`, `factory_reset`) are hard-blocked; Keyguard dismissal is enforced before opening Settings or History over the lock screen.

---

## Quick Start

### 1. Build & Install the Android App

Requirements: **JDK 17** and **Android SDK (API 35/36)**.

```bash
git clone https://github.com/rioleo/gemini-luna.git
cd gemini-luna

# Point Gradle to your local Android SDK (gitignored)
echo "sdk.dir=$HOME/Library/Android/sdk" > local.properties

# Build and install on a USB-connected Android device
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

*(Optional)* Bind Gemini Luna as your Side-Key Digital Assistant:
```bash
adb shell cmd role add-role-holder --user 0 android.app.role.ASSISTANT com.geminicharm
```

Open **Gemini Luna → Settings → Advanced** to paste your Gemini API key (or set `GEMINI_API_KEY=...` in gitignored `local.properties` before building).

### 2. Start the Remote Antigravity Bridge (USB + Private Tailscale HTTPS)

From a terminal inside **Antigravity** (where `ANTIGRAVITY_LS_ADDRESS` and `ANTIGRAVITY_CSRF_TOKEN` are set):

```bash
./bridge/start_bridge.sh 8787
```

What this automates out of the box:
1. Auto-generates a 256-bit Bearer token in `~/.gemini/luna_bridge_token` (`0600`).
2. Sets up `adb reverse tcp:8787 tcp:8787` whenever your phone is plugged in via USB.
3. If **Tailscale** is installed (`brew install tailscale` or Tailscale.app), starts userspace `tailscaled`, enables private **Tailscale Serve HTTPS** (`https://<host>.<tailnet>.ts.net`), and automatically provisions both the HTTPS URL and Bearer token directly into Gemini Luna over USB.

Once paired, unplug USB—Luna automatically connects over private Tailscale HTTPS anywhere on Wi-Fi or 5G (and transparently falls back to `127.0.0.1:8787` when plugged into USB).

---

## License

MIT License — see [LICENSE](LICENSE).
