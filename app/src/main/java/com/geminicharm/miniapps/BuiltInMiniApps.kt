package com.geminicharm.miniapps

import com.geminicharm.model.LunaMiniApp

/**
 * Built-in hero showcase Mini-App demonstrating Gemini Luna's hyper-personal
 * hardware-connected mini-app architecture:
 * "Make me an app for my kids that automatically plays a song associated with a Karuta card you see on camera."
 */
object BuiltInMiniApps {

    val KARUTA_SONG_CAMERA = LunaMiniApp(
        id = "builtin_karuta_song_camera",
        title = "Karuta Song Camera",
        iconEmoji = "🎴",
        summary = "Point the camera at a Karuta card — Luna spots it & plays its matching kids song automatically.",
        usesCamera = true,
        isBuiltInSample = true,
        htmlCode = """
<!DOCTYPE html>
<html>
<head>
<meta charset="utf-8" />
<meta name="viewport" content="width=device-width,initial-scale=1,user-scalable=no" />
<style>
  * { box-sizing: border-box; font-family: -apple-system, BlinkMacSystemFont, 'Segoe UI', sans-serif; }
  body {
    margin: 0; padding: 14px; background: #07080D; color: #F4F6FF;
    display: flex; flex-direction: column; gap: 12px;
  }
  .card {
    background: #121626; border: 1px solid #262E4A; border-radius: 20px; padding: 14px;
  }
  .stage {
    text-align: center; background: radial-gradient(circle at top, #1D2442, #101320);
    border: 1.5px solid #6B8CFF66;
  }
  .emoji { font-size: 46px; line-height: 1.1; transition: transform 0.25s; }
  .emoji.pop { transform: scale(1.22) rotate(-6deg); }
  .title { font-size: 18px; font-weight: 800; margin-top: 6px; color: #FFFFFF; }
  .sub { font-size: 12px; color: #A6B2D4; margin-top: 4px; }
  .row { display: flex; gap: 8px; flex-wrap: wrap; }
  button {
    border: none; border-radius: 16px; padding: 12px 14px; font-weight: 700;
    font-size: 13px; cursor: pointer; flex: 1; min-width: 110px;
  }
  .primary { background: linear-gradient(135deg, #6B8CFF, #9E6BFF); color: #05060B; }
  .mint { background: #3BF0C5; color: #05060B; }
  .ghost { background: #1A1F33; color: #E2E8FF; border: 1px solid #2D3554; }
  .pill {
    display: inline-block; padding: 4px 10px; border-radius: 999px; font-size: 11px;
    background: #1D2540; color: #8CA6FF; font-weight: 700; margin-top: 6px;
  }
  .song-item {
    display: flex; justify-content: space-between; align-items: center;
    padding: 9px 10px; border-radius: 12px; background: #0D101B; margin-top: 6px;
    font-size: 12px;
  }
  .song-item button { flex: 0; min-width: auto; padding: 6px 10px; font-size: 11px; }
  input {
    width: 100%; background: #0A0D16; border: 1px solid #2C3452; color: #FFF;
    border-radius: 12px; padding: 9px 11px; font-size: 12px; margin-top: 6px;
  }
</style>
</head>
<body>
  <div class="card stage">
    <div id="emoji" class="emoji">🎴</div>
    <div id="cardTitle" class="title">Hold up a Karuta card!</div>
    <div id="cardSub" class="sub">Luna watches the camera and plays the matching song automatically.</div>
    <div id="statusPill" class="pill">Ready</div>
  </div>

  <div class="row">
    <button class="primary" onclick="scanNow()">Scan Card Now</button>
    <button id="autoBtn" class="ghost" onclick="toggleAuto()">Auto-Scan: OFF</button>
  </div>

  <div class="row">
    <button class="mint" onclick="tryDemoCard()">Try Demo Card</button>
    <button class="ghost" onclick="stopMusic()">Stop Song</button>
  </div>

  <div class="card">
    <div style="font-weight:700;font-size:13px;margin-bottom:4px;">Kids Karuta Songbook</div>
    <div id="songList"></div>
    <div style="margin-top:10px;font-size:11px;color:#8B96B8;">Add custom card keyword → song:</div>
    <input id="customKeyword" placeholder="Card keyword (e.g. cat, crane, flower, あ)" />
    <div class="row" style="margin-top:8px;">
      <button class="ghost" onclick="addCustomMapping()">Save Mapping</button>
    </div>
  </div>

<script>
  const SONGS = {
    sakura: {
      emoji: "🌸", label: "Sakura Sakura", spoken: "Sakura! Cherry blossom song!",
      notes: [
        {freq:440,ms:320},{freq:440,ms:320},{freq:494,ms:520},
        {freq:440,ms:320},{freq:440,ms:320},{freq:494,ms:520},
        {freq:440,ms:280},{freq:494,ms:280},{freq:523,ms:280},{freq:494,ms:280},
        {freq:440,ms:320},{freq:494,ms:220},{freq:440,ms:220},{freq:349,ms:560}
      ]
    },
    momiji: {
      emoji: "🍁", label: "Autumn Leaves (Momiji)", spoken: "Momiji! Autumn leaves song!",
      notes: [
        {freq:523,ms:260},{freq:587,ms:260},{freq:659,ms:340},{freq:587,ms:240},
        {freq:523,ms:260},{freq:440,ms:320},{freq:392,ms:460},
        {freq:440,ms:260},{freq:523,ms:260},{freq:587,ms:320},{freq:523,ms:480}
      ]
    },
    tsuki: {
      emoji: "🌙", label: "Moonlight Lullaby (Tsuki)", spoken: "Tsuki! Moonlight song!",
      notes: [
        {freq:392,ms:320},{freq:440,ms:320},{freq:523,ms:420},{freq:659,ms:380},
        {freq:587,ms:320},{freq:523,ms:320},{freq:440,ms:480}
      ]
    },
    umi: {
      emoji: "🌊", label: "Ocean Waves (Umi)", spoken: "Umi! Ocean waves song!",
      notes: [
        {freq:330,ms:280},{freq:392,ms:280},{freq:440,ms:320},{freq:523,ms:360},
        {freq:440,ms:260},{freq:392,ms:260},{freq:330,ms:440}
      ]
    },
    hoshi: {
      emoji: "⭐", label: "Twinkle Star (Hoshi)", spoken: "Hoshi! Twinkle star song!",
      notes: [
        {freq:523,ms:240},{freq:523,ms:240},{freq:784,ms:240},{freq:784,ms:240},
        {freq:880,ms:240},{freq:880,ms:240},{freq:784,ms:460},
        {freq:698,ms:240},{freq:698,ms:240},{freq:659,ms:240},{freq:659,ms:240},
        {freq:587,ms:240},{freq:587,ms:240},{freq:523,ms:480}
      ]
    },
    kaze: {
      emoji: "🪁", label: "Spring Breeze (Kaze)", spoken: "Kaze! Playful breeze song!",
      notes: [
        {freq:587,ms:220},{freq:659,ms:220},{freq:784,ms:280},{freq:659,ms:220},
        {freq:587,ms:220},{freq:523,ms:260},{freq:587,ms:420}
      ]
    }
  };

  let customRules = [];
  let autoTimer = null;
  let scanning = false;
  let lastCardKey = "";
  let demoIndex = 0;

  function loadCustom() {
    try {
      const saved = window.Luna ? window.Luna.loadData("karuta_rules") : "";
      if (saved) customRules = JSON.parse(saved);
    } catch (e) {}
    renderSongbook();
  }

  function renderSongbook() {
    const el = document.getElementById("songList");
    let html = "";
    for (const [id, s] of Object.entries(SONGS)) {
      html += '<div class="song-item"><span>' + s.emoji + ' ' + s.label +
        '</span><button class="ghost" onclick="playSongById(\'' + id + '\', \'' + s.label + '\')">Play</button></div>';
    }
    customRules.forEach(r => {
      html += '<div class="song-item"><span>✨ "' + r.keyword + '" → ' + SONGS[r.songId].label +
        '</span><button class="ghost" onclick="playSongById(\'' + r.songId + '\', \'' + r.keyword + '\')">Play</button></div>';
    });
    el.innerHTML = html;
  }

  function addCustomMapping() {
    const kw = document.getElementById("customKeyword").value.trim().toLowerCase();
    if (!kw) return;
    const keys = Object.keys(SONGS);
    const pick = keys[customRules.length % keys.length];
    customRules.push({ keyword: kw, songId: pick });
    if (window.Luna) window.Luna.saveData("karuta_rules", JSON.stringify(customRules));
    document.getElementById("customKeyword").value = "";
    renderSongbook();
    setStatus('Saved "' + kw + '" → ' + SONGS[pick].label);
  }

  function setStatus(txt) {
    document.getElementById("statusPill").textContent = txt;
  }

  function playSongById(songId, cardLabel) {
    const song = SONGS[songId] || SONGS.hoshi;
    const emo = document.getElementById("emoji");
    emo.textContent = song.emoji;
    emo.classList.add("pop");
    setTimeout(() => emo.classList.remove("pop"), 320);
    document.getElementById("cardTitle").textContent = cardLabel || song.label;
    document.getElementById("cardSub").textContent = "Now playing: " + song.label;
    setStatus("Playing melody ♪");
    if (window.Luna) {
      window.Luna.vibrate(35);
      window.Luna.playMelody(JSON.stringify(song.notes));
      window.Luna.speak(cardLabel ? ("Found " + cardLabel + "! Playing " + song.label) : song.spoken, "en-US");
    }
  }

  function stopMusic() {
    if (window.Luna) window.Luna.stopAudio();
    setStatus("Stopped");
  }

  function tryDemoCard() {
    const demos = [
      { id: "sakura", name: "Sakura Karuta Card (桜)" },
      { id: "momiji", name: "Momiji Maple Card (紅葉)" },
      { id: "tsuki", name: "Tsuki Moon Card (月)" },
      { id: "hoshi", name: "Hoshi Star Card (星)" }
    ];
    const d = demos[demoIndex % demos.length];
    demoIndex++;
    playSongById(d.id, d.name);
  }

  function toggleAuto() {
    const btn = document.getElementById("autoBtn");
    if (autoTimer) {
      clearInterval(autoTimer);
      autoTimer = null;
      btn.textContent = "Auto-Scan: OFF";
      btn.className = "ghost";
      setStatus("Auto-scan paused");
    } else {
      btn.textContent = "Auto-Scan: ON";
      btn.className = "mint";
      setStatus("Watching camera...");
      scanNow();
      autoTimer = setInterval(scanNow, 4200);
    }
  }

  function scanNow() {
    if (scanning) return;
    if (!window.Luna) { setStatus("Bridge unavailable"); return; }
    scanning = true;
    setStatus("Looking at camera...");
    const prompt =
      "Look at this camera frame. Is someone holding a Karuta card, picture card, drawing, or clear object? " +
      "Reply ONLY with valid JSON: " +
      '{"found":true/false,"cardName":"short playful name","theme":"sakura|momiji|tsuki|umi|hoshi|kaze"} ' +
      "Pick the closest theme based on flowers/pink=sakura, autumn/red/orange=momiji, moon/night=tsuki, water/blue=umi, star/yellow/animals=hoshi, wind/sky/green=kaze.";
    window.Luna.seeAndAsk(prompt, "onVisionResult");
  }

  window.onVisionResult = function(raw) {
    scanning = false;
    try {
      const cleaned = raw.replace(/```json|```/g, "").trim();
      const data = JSON.parse(cleaned);
      if (!data.found) {
        setStatus("No card spotted yet — hold one closer!");
        return;
      }
      const name = data.cardName || "Karuta Card";
      const lower = name.toLowerCase();
      let songId = data.theme || "hoshi";
      for (const r of customRules) {
        if (lower.includes(r.keyword)) { songId = r.songId; break; }
      }
      const key = name + "|" + songId;
      if (key === lastCardKey && autoTimer) {
        setStatus("Same card (" + name + ") — show next!");
        return;
      }
      lastCardKey = key;
      playSongById(songId, name);
    } catch (e) {
      setStatus(raw ? raw.slice(0, 56) : "Couldn't read frame");
    }
  };

  loadCustom();
</script>
</body>
</html>
        """.trimIndent()
    )

    fun defaults(): List<LunaMiniApp> = listOf(KARUTA_SONG_CAMERA)
}
