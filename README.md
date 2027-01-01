# Gemini Luna

**A pocket AI companion for Android that sees, hears, remembers, and improves itself.**

Inspired by dedicated AI hardware like Meta's Muse Charm, Gemini Luna turns any Android phone (especially a foldable's cover screen) into a calm, voice-first companion—no special hardware and no root required.

Instead of a cluttered chat feed or a sycophantic assistant that gives up after checking one app, Luna pairs a fast on-device companion with your desktop **Antigravity** agent over a private connection.

---

## What It's Like to Use

### 1. A Quiet Presence That Stays Out of Your Way
Open Luna—or wake it from any screen with your phone's Side key—and you see a living cloud of blue and iridescent stars floating on a deep midnight-blue sky.
- As you move left or right, the star cluster subtly drifts and tilts to meet your gaze.
- The microphone stays **off** unless you're physically holding Push-to-Talk, so it never listens accidentally or interrupts itself.
- Luna is candid and direct—no filler, no flattery.

### 2. Real Answers, Not Shallow Shrugs
> *"Is anything happening on Thursday?"*

Most assistants glance at an empty calendar and say you're free. Luna cross-checks your calendar, recent notifications, Gmail, Google Drive, and your multi-year conversation history—and escalates to your desktop Antigravity agent whenever deeper digging is needed.

### 3. Point, Listen, and Ask About the World Around You
- **Live camera:** Double-tap to show Luna what's in front of you (*"Can you tell me what I'm making?"*) for an immediate answer—no awkward waiting or wrong guesses.
- **Songs and room audio:** Hear a track in a cafe and ask *"What's this song?"* Luna pauses, records a clean clip of the room audio, and sends the actual recording (not just a transcript) to Antigravity to identify.
- **Smart restraint:** For everyday questions about your schedule, email, or code, Luna skips sending photos, audio, or video so responses stay fast and lightweight.

### 4. Remembers You Across Months and Years
> *"Remember that ramen spot in Shibuya we talked about last fall?"*

Luna maintains a private long-term memory vault on your computer—shared across every conversation and thread, and synced to your phone for offline access. It remembers your preferences, family, ongoing projects, and dated past conversations without starting from scratch every time you open the app.

### 5. Builds Mini-Apps on the Fly
> *"Make me an app for my kids that plays a matching song whenever it sees a Karuta card on camera."*

Need a hyper-personal tool that doesn't exist on the Play Store? Describe it out loud and Luna generates a sandboxed mini-app and opens it right on your phone.

### 6. Redesigns and Upgrades Itself by Voice
> *"Make the stars more blue, switch the background to dark blue, and pulse gently when an update is ready."*

Because Luna connects securely to Antigravity on your computer, you can literally ask Luna to change how she looks or behaves. Antigravity edits the app's code, rebuilds it, and pushes an instant notification back to your phone—just tap **Update Ready** to install.

---

## How It Works

```mermaid
flowchart LR
    You["You (Voice, Camera, Room Audio)"]
    Luna["Gemini Luna on Android\nInstant voice, live vision, mini-apps"]
    Host["Your Computer (Antigravity)\nDeep research, long-term memory,\nmusic/photo/video analysis & self-upgrades"]

    You <--> Luna
    Luna <-->|"Private link (Tailscale or USB)"| Host
    Host -.->|"Instant push updates"| Luna
```

- **On your phone:** Fast live conversation, live camera understanding, face-following star cluster, and mini-apps.
- **On your computer:** Heavy lifting across your tools and files, multi-year memory, and automatic app self-upgrades pushed straight back to your phone.

---

## Getting Started

### 1. Install Luna on Your Android Phone

You'll need **JDK 17** and the **Android SDK** on your computer.

```bash
git clone https://github.com/rioleo/gemini-luna.git
cd gemini-luna

# Point Gradle to your Android SDK
echo "sdk.dir=$HOME/Library/Android/sdk" > local.properties

# Build and install over USB
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Open **Settings** (top-right icon) in Luna to add your Gemini API key and connect your Google Account.

*(Optional)* Wake Luna from anywhere with your phone's Side key:
```bash
adb shell cmd role add-role-holder --user 0 android.app.role.ASSISTANT com.geminicharm
```

### 2. Connect Your Computer (Antigravity Bridge)

From a terminal inside **Antigravity**:

```bash
./bridge/start_bridge.sh 8787
```

This automatically generates a private pairing token (`~/.gemini/luna_bridge_token`), bridges USB when plugged in, and—if [Tailscale](https://tailscale.com/) is installed—sets up a private HTTPS link. Enter the printed URL and token in Luna **Settings** once, then unplug USB and Luna stays connected over Wi-Fi or 5G.

---

## Privacy & Guardrails

- **Push-to-Talk only:** The microphone is physically off until you hold to speak.
- **Lockscreen & self-upgrade protection:** Personal data and Antigravity tasks require an unlocked phone, and code self-upgrades require an explicit on-device **Approve** tap.
- **Face tracking stays on your phone:** The front camera never saves or uploads frames; you can toggle it off anytime in Settings or by voice.
- **Private by default:** Your API keys and tokens stay encrypted on your device, your long-term memory lives privately on your own computer, and the computer bridge requires your personal token over a private connection.
- **Sandboxed mini-apps & built-in safety:** Generated mini-apps run isolated from your keys and personal data, and destructive device actions are hard-blocked.

See [SECURITY.md](SECURITY.md) for the full threat model and opt-in advanced options.

---

## License

MIT — see [LICENSE](LICENSE).
