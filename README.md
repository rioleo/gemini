# Gemini Luna

**An open-source, pocket OLED AI companion for Android**—inspired by hardware AI pendants like Meta's Muse Charm—powered by the **Gemini Live API** (`BidiGenerateContent`) and a private, low-latency **Remote Antigravity Host Bridge** over Tailscale.

No custom hardware and no root required: turn any Android phone (especially a compact foldable cover screen) into a calm, distraction-free, voice-first companion with a face-following 3D star cloud, live vision, sandboxed personal mini-apps, full multimodal delegation to your desktop Antigravity agent, and **real-time push OTA self-upgrades**.

---

## Why I Built This

I wanted to explore what a dedicated pocket AI companion feels like **without** waiting for bespoke hardware or locking myself into a closed ecosystem—and without creating another cutesy, sycophantic chatbot.

Three ideas drove the design:

1. **Tactile, Living Presence Over App Clutter:** Instead of a chat feed or cartoon mascot, Luna lives on pure OLED black as an ethereal 3D cloud of 168 iridescent stars that subtly glides and tilts toward your face via on-device ML Kit tracking, shifts its color/cohesion with conversation sentiment, and displays a sleek dual live transcript HUD. Strict **Hold-to-Talk (PTT)** ensures the microphone is off unless you're pressing it, with a single-tap volume slider and hardware volume keys wired cleanly to `STREAM_MUSIC` (including true `0%` mute).
2. **Realist Agency, Not Premature Answers:** Most voice assistants check one narrow source (like an empty calendar) and give up. Luna cross-checks live context across Calendar, Notifications, Tasks, Gmail, and Drive—and escalates deeper tasks to your desktop **Antigravity** instance without ever truncating your request.
3. **A Thin Pocket Client Backed by a Self-Evolving Desktop Agent:** Rather than bloating an Android app with brittle per-service integrations, Luna pairs with a zero-dependency **Antigravity Host Bridge** over private **Tailscale Serve HTTPS**. From anywhere on Wi-Fi or 5G, you can ask Luna to handle desktop/MCP/Workspace tasks, identify a song playing in the room, analyze a photo or short video clip, or tell her to redesign her own visuals/behavior—triggering Antigravity to edit this repo, run `./gradlew assembleDebug`, and **push** an instant OTA update notification back to your phone.

---

## Architecture

```mermaid
flowchart LR
    Phone["Gemini Luna (Android / Jetpack Compose)"]
    Live["Gemini Live API (BidiGenerateContent)"]
    Local["On-Device Primitives\n(ML Kit Face Parallax, CameraX Photo/Video,\nPTT Audio + Ambient WAV, Mini-Apps, Accessibility UI)"]
    TS["Private Tailscale Serve HTTPS\n(or USB adb reverse)"]
    Bridge["Antigravity Host Bridge\n(HTTP/1.1 Keep-Alive, Gzip, Long-Poll,\nSSE Push /events, Smart Model Tiering)"]
    AGY["Desktop Antigravity Agent\n(MCP Plugins, Workspace, Browser,\nMultimodal read_file, Gradle OTA Builds)"]

    Phone <-->|"16kHz PCM / 24kHz Voice + 1 FPS Vision"| Live
    Phone <--> Local
    Phone <-->|"Bearer Token + HTTPS (Gzip + Long-Poll)"| TS
    TS <--> Bridge
    Bridge <-->|"ConversationService HTTP+JSON"| AGY
    Bridge -.->|"SSE Push (event: apk_update) -> /apk/latest"| Phone
```

---

## Key Capabilities

- **Living 120Hz OLED Star Cloud & Dual Transcript HUD:** A depth-sorted 3D cloud of 168 tapered 4-point celestial stars ([StarFieldEngine.kt](app/src/main/java/com/geminicharm/ui/avatar/StarFieldEngine.kt), [SemanticStarFieldAnalyzer.kt](app/src/main/java/com/geminicharm/ui/avatar/SemanticStarFieldAnalyzer.kt)) that reacts dynamically to conversation topic, sentiment, voice amplitude, device tilt, touch bursts, and live speaker/Luna transcripts ([LiveTranscriptVisualizer.kt](app/src/main/java/com/geminicharm/ui/avatar/LiveTranscriptVisualizer.kt)).
- **On-Device Front-Camera Face Tracking:** Bundled ML Kit Face Detection ([LunaFaceGazeTracker.kt](app/src/main/java/com/geminicharm/ui/vision/LunaFaceGazeTracker.kt)) smoothly shifts and tilts the star cluster left/right/up/down toward your face at ~8 FPS—100% on-device, automatically pausing whenever live vision or photo/video capture needs the camera, with a one-tap Settings toggle.
- **Strict Hold-to-Talk Voice & Clean Media Volume:** Manual `activityStart`/`activityEnd` signaling (`automaticActivityDetection.disabled = true`) using raw `MIC` input (preserving ambient music/songs for identification), hardware AEC + speaker echo gating, and `STREAM_MUSIC` routing (default 25%, true `0%` mute, synced with hardware volume keys).
- **Token-Efficient, Untruncated Multimodal Antigravity Relay:**
  - **Explicit-Intent Media Gating ([LunaMediaIntentGate.kt](app/src/main/java/com/geminicharm/agent/LunaMediaIntentGate.kt)):** Plain text, calendar, email, and coding tasks send **zero** media bytes or multimodal tokens. Audio (`.wav` + optional clean ambient song capture), photos (`.jpg`), and short video clips (`.mp4` via CameraX `VideoCapture` / rolling frames in [LunaCameraCapture.kt](app/src/main/java/com/geminicharm/ui/vision/LunaCameraCapture.kt)) attach only when you explicitly mention hearing/music/songs, seeing/photos, or video/motion.
  - **Low-Latency Roundtrip Optimization ([luna_antigravity_bridge.py](bridge/luna_antigravity_bridge.py), [AntigravityBridgeClient.kt](app/src/main/java/com/geminicharm/agent/AntigravityBridgeClient.kt)):** Server-side long-polling (`GET /tasks/<id>?wait=22`), HTTP/1.1 keep-alive, transparent gzip upload compression, preferred-transport caching (Tailscale HTTPS ↔ USB loopback), incremental transcript caching with live progress hints, smart model-tier routing (`flash_lite` / `flash` / `pro`), and instant on-device TTS voicing when Gemini Live is idle.
- **Real-Time SSE Push OTA Self-Updates:** Instead of polling `/health`, Luna holds a single lightweight authenticated **Server-Sent Events (`GET /events`)** stream while foregrounded. When Antigravity finishes building a new APK, the host bridge debounces the write, hashes SHA-256, and immediately pushes `event: apk_update`—triggering automatic download and Android's 1-tap PackageInstaller prompt (reusing locally cached APKs without re-downloading if you miss a prompt).
- **Durable Multi-Year Cross-Thread Memory ([luna_memory_store.py](bridge/luna_memory_store.py)):** Zero-dependency SQLite + FTS5 (Porter stemming) memory vault stored privately in `~/.gemini/luna_memory/` (`0700` dir, `0600` DB, with a human-readable `MEMORY.md` mirror). Persists core facts, preferences, people, projects, and dated conversation episodes across months and years, automatically injects compact recalled memories into every spawned Antigravity conversation and Luna's Gemini Live prompt, syncs offline to Android, and lets Luna search history on demand via `recall_long_term_memory`.
- **1-Tap Google OAuth & Sandboxed Mini-Apps:** Native Play Services Identity authorization with RFC 8252 PKCE fallback ([GoogleOAuthManager.kt](app/src/main/java/com/geminicharm/context/GoogleOAuthManager.kt)) for Gmail & Drive, plus hyper-personal sandboxed HTML/CSS/JS Mini-Apps (including **Karuta Song Camera** in [BuiltInMiniApps.kt](app/src/main/java/com/geminicharm/miniapps/BuiltInMiniApps.kt) with an offline synthesizer in [LunaMelodyPlayer.kt](app/src/main/java/com/geminicharm/miniapps/LunaMelodyPlayer.kt)).
- **Side-Key Wake & Autonomous Local Orchestrator:** Android `VoiceInteractionService` ([CharmVoiceInteractionService.kt](app/src/main/java/com/geminicharm/assist/CharmVoiceInteractionService.kt)), multi-step ReAct orchestrator ([LunaOrchestrator.kt](app/src/main/java/com/geminicharm/agent/LunaOrchestrator.kt)), and opt-in Accessibility UI agent ([LunaAccessibilityAgent.kt](app/src/main/java/com/geminicharm/agent/LunaAccessibilityAgent.kt)).

---

## Security & Privacy Design

- **Hardware-Backed Encryption at Rest:** Gemini API keys, Google OAuth tokens, and Antigravity Bridge tokens are encrypted with `AndroidKeyStore` AES-256-GCM ([SecretKeyCipher.kt](app/src/main/java/com/geminicharm/data/SecretKeyCipher.kt)) with `android:allowBackup="false"`.
- **100% On-Device Face Tracking:** ML Kit face tracking runs locally in memory; frames are never written to disk or sent over the network.
- **Authenticated Private Host Bridge:** Binds strictly to `127.0.0.1:8787`, uses a 256-bit Bearer token stored at `~/.gemini/luna_bridge_token` (`0600`) verified in constant time (`hmac.compare_digest`), validates conversation IDs against path traversal, stages delegated media in a gitignored `0700` `.luna_media/` directory auto-pruned after 24 hours, and enforces HTTPS for all non-loopback hosts via [network_security_config.xml](app/src/main/res/xml/network_security_config.xml).
- **Sandboxed Mini-App Runtime & Safety Guardrails:** Generated Mini-Apps run under a strict `default-src 'none'` CSP with `allowFileAccess = false`, `allowContentAccess = false`, blocked external navigation, static code auditing ([LunaSafetyGuard.kt](app/src/main/java/com/geminicharm/safety/LunaSafetyGuard.kt)), and zero API key exposure to JavaScript.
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

# Build, run unit tests, and install on a USB-connected Android device
./gradlew assembleDebug testDebugUnitTest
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

Once paired, unplug USB—Luna automatically connects over private Tailscale HTTPS anywhere on Wi-Fi or 5G, receives instant **SSE push OTA updates** whenever a new APK is built, and transparently falls back to `127.0.0.1:8787` when plugged into USB.

---

## License

MIT License — see [LICENSE](LICENSE).
