package com.geminicharm.ui.miniapps

import android.annotation.SuppressLint
import android.content.Intent
import android.provider.MediaStore
import android.speech.tts.TextToSpeech
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.geminicharm.miniapps.LunaMelodyPlayer
import com.geminicharm.miniapps.MiniAppQualityEngine
import com.geminicharm.model.AvatarPalette
import com.geminicharm.model.LunaMiniApp
import com.geminicharm.ui.vision.CameraVisionOverlay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * Sandboxed runtime for hyper-personal Gemini Luna Mini-Apps.
 * Security & reliability guarantees:
 * - Strict offline CSP + WebViewClient request interception block arbitrary network calls
 * - No file:// or content:// access; external navigation blocked
 * - Each mini-app gets its own isolated origin (`https://<slug>.luna-sandbox.local/`) so
 *   both native localStorage and window.Luna.saveData stay strictly per-app without crashing
 * - Gemini API key NEVER enters the WebView; vision calls run natively in Kotlin
 * - Vision calls rate-limited (>= 2.5s cooldown) to protect API quota
 * - Runtime JS & console errors are captured and surfaced so Luna can inspect & auto-fix them
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun LunaMiniAppRunner(
    app: LunaMiniApp,
    palette: AvatarPalette,
    onAnalyzeCameraFrame: suspend (ByteArray, String) -> String,
    onLoadScopedData: (String, String) -> String,
    onSaveScopedData: (String, String, String) -> Unit,
    onVibrate: (Long) -> Unit,
    onRuntimeError: (String, String) -> Unit = { _, _ -> },
    onRequestAutoFix: ((LunaMiniApp, String) -> Unit)? = null,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val melodyPlayer = remember { LunaMelodyPlayer(scope) }
    val latestCameraJpeg = remember { AtomicReference<ByteArray?>(null) }
    val lastVisionCallMs = remember { AtomicLong(0L) }
    val lastMusicSearchMs = remember { AtomicLong(0L) }
    var useFrontCamera by remember { mutableStateOf(false) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var latestRuntimeError by remember(app.id, app.htmlCode) { mutableStateOf<String?>(null) }

    val tts = remember {
        var engine: TextToSpeech? = null
        engine = TextToSpeech(context) { status ->
            if (status == TextToSpeech.SUCCESS) {
                engine?.language = Locale.US
            }
        }
        engine
    }

    DisposableEffect(Unit) {
        onDispose {
            melodyPlayer.stop()
            runCatching {
                tts.stop()
                tts.shutdown()
            }
            runCatching { webViewRef?.destroy() }
        }
    }

    val recordError: (String) -> Unit = remember(app.id, app.htmlCode) {
        { rawMsg ->
            val clean = rawMsg.trim().take(220)
            if (clean.isNotBlank()) {
                scope.launch(Dispatchers.Main) {
                    latestRuntimeError = clean
                }
                onRuntimeError(app.id, clean)
            }
        }
    }

    val bridge = remember(app.id, app.htmlCode) {
        object {
            @JavascriptInterface
            fun seeAndAsk(prompt: String, callbackName: String) {
                val safeCallback = callbackName.filter { it.isLetterOrDigit() || it == '_' }
                if (safeCallback.isBlank()) return

                val now = System.currentTimeMillis()
                if (now - lastVisionCallMs.get() < 2500L) {
                    deliverCallback(safeCallback, """{"found":false,"reason":"cooling_down"}""")
                    return
                }
                lastVisionCallMs.set(now)

                val jpeg = latestCameraJpeg.get()
                if (jpeg == null) {
                    deliverCallback(
                        safeCallback,
                        """{"found":false,"reason":"Camera warming up—try again in a moment"}"""
                    )
                    return
                }

                scope.launch {
                    val answer = onAnalyzeCameraFrame(jpeg, prompt.take(600))
                    deliverCallback(safeCallback, answer)
                }
            }

            @JavascriptInterface
            fun playMelody(notesJson: String) {
                melodyPlayer.playMelodyJson(notesJson)
            }

            @JavascriptInterface
            fun stopAudio() {
                melodyPlayer.stop()
                runCatching { tts.stop() }
            }

            @JavascriptInterface
            fun speak(text: String) {
                speak(text, "en-US")
            }

            @JavascriptInterface
            fun speak(text: String, langTag: String) {
                val clean = text.take(240)
                if (clean.isBlank()) return
                runCatching {
                    val locale = if (langTag.isNotBlank()) Locale.forLanguageTag(langTag) else Locale.US
                    tts.language = locale
                    tts.speak(clean, TextToSpeech.QUEUE_FLUSH, null, "luna_miniapp_tts")
                }
            }

            @JavascriptInterface
            fun vibrate() {
                onVibrate(35L)
            }

            @JavascriptInterface
            fun vibrate(ms: Long) {
                onVibrate(ms.coerceIn(10L, 300L))
            }

            @JavascriptInterface
            fun saveData(key: String, value: String) {
                val cleanKey = key.filter { it.isLetterOrDigit() || it == '_' || it == '-' }.take(48)
                if (cleanKey.isNotBlank()) {
                    onSaveScopedData(app.id, cleanKey, value.take(8192))
                }
            }

            @JavascriptInterface
            fun loadData(key: String): String {
                val cleanKey = key.filter { it.isLetterOrDigit() || it == '_' || it == '-' }.take(48)
                return if (cleanKey.isNotBlank()) onLoadScopedData(app.id, cleanKey) else ""
            }

            @JavascriptInterface
            fun openMusicSearch(query: String) {
                val now = System.currentTimeMillis()
                if (now - lastMusicSearchMs.get() < 2000L) return
                lastMusicSearchMs.set(now)
                val clean = query.trim().take(120)
                if (clean.isBlank()) return
                runCatching {
                    val intent = Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH).apply {
                        putExtra(android.app.SearchManager.QUERY, clean)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(intent)
                }
            }

            @JavascriptInterface
            fun reportRuntimeError(message: String) {
                recordError(message)
            }

            private fun deliverCallback(fnName: String, payload: String) {
                val escaped = JSONObject.quote(payload)
                scope.launch(Dispatchers.Main) {
                    webViewRef?.evaluateJavascript(
                        "if(typeof window.$fnName==='function'){window.$fnName($escaped);}",
                        null
                    )
                }
            }
        }
    }

    val hardenedHtml = remember(app.id, app.htmlCode) {
        MiniAppQualityEngine.injectRuntimeHarness(app.htmlCode)
    }
    val appOrigin = remember(app.id) {
        "https://${MiniAppQualityEngine.safeOriginSlug(app.id)}.luna-sandbox.local/"
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF07080D))
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        // Top header bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = Color.White)
            }
            Text(text = app.iconEmoji, fontSize = 22.sp)
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = app.title,
                    color = Color.White,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Sandboxed Luna Mini-App",
                    color = palette.primary,
                    fontSize = 11.sp
                )
            }
        }

        // Runtime error bar with optional 1-tap auto-fix via Luna
        val errText = latestRuntimeError
        if (errText != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xFF281219))
                    .border(1.dp, Color(0xFFFF6B81).copy(alpha = 0.5f), RoundedCornerShape(14.dp))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Runtime issue: $errText",
                    color = Color(0xFFFFB3BE),
                    fontSize = 11.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (onRequestAutoFix != null) {
                    Text(
                        text = "Auto-Fix",
                        color = Color(0xFF07080D),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color(0xFF3BF0C5))
                            .clickable {
                                latestRuntimeError = null
                                onRequestAutoFix(app, errText)
                            }
                            .padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }
            }
        }

        // Embedded live CameraX viewport when the Mini-App uses camera vision
        if (app.usesCamera) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(210.dp)
                    .padding(horizontal = 14.dp, vertical = 4.dp)
            ) {
                CameraVisionOverlay(
                    useFrontCamera = useFrontCamera,
                    isStreamingLive = true,
                    accentColor = palette.primary,
                    onFrameCaptured = { jpeg -> latestCameraJpeg.set(jpeg) },
                    onSwitchCamera = { useFrontCamera = !useFrontCamera },
                    onClose = onBack,
                    modifier = Modifier.fillMaxSize()
                )
            }
        }

        // Sandboxed WebView running the Mini-App; keyed on (id, htmlCode) so upgrades reload immediately
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(horizontal = 10.dp, vertical = 6.dp)
                .clip(RoundedCornerShape(22.dp))
                .border(1.dp, Color(0xFF20263B), RoundedCornerShape(22.dp))
        ) {
            key(app.id, app.htmlCode) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        WebView(ctx).apply {
                            setBackgroundColor(android.graphics.Color.parseColor("#07080D"))
                            settings.apply {
                                javaScriptEnabled = true
                                // Isolated per-app origin keeps localStorage strictly scoped per mini-app
                                domStorageEnabled = true
                                allowFileAccess = false
                                allowContentAccess = false
                                @Suppress("DEPRECATION")
                                allowFileAccessFromFileURLs = false
                                @Suppress("DEPRECATION")
                                allowUniversalAccessFromFileURLs = false
                                setGeolocationEnabled(false)
                                mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                                builtInZoomControls = false
                                mediaPlaybackRequiresUserGesture = false
                            }
                            webChromeClient = object : WebChromeClient() {
                                override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean {
                                    if (consoleMessage?.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                                        recordError(
                                            "${consoleMessage.message()} (line ${consoleMessage.lineNumber()})"
                                        )
                                    }
                                    return super.onConsoleMessage(consoleMessage)
                                }
                            }
                            webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(
                                    view: WebView?,
                                    request: WebResourceRequest?
                                ): Boolean {
                                    // Block all external navigations inside sandboxed mini-apps
                                    return true
                                }

                                override fun shouldInterceptRequest(
                                    view: WebView?,
                                    request: WebResourceRequest?
                                ): WebResourceResponse? {
                                    val scheme = request?.url?.scheme?.lowercase(Locale.US).orEmpty()
                                    val host = request?.url?.host?.lowercase(Locale.US).orEmpty()
                                    val allowed = scheme == "data" ||
                                        scheme == "blob" ||
                                        host.endsWith(".luna-sandbox.local") ||
                                        host == "luna-sandbox.local"
                                    return if (allowed) {
                                        null
                                    } else {
                                        WebResourceResponse(
                                            "text/plain",
                                            "UTF-8",
                                            403,
                                            "Blocked by Luna Sandbox",
                                            emptyMap(),
                                            ByteArrayInputStream(ByteArray(0))
                                        )
                                    }
                                }
                            }
                            addJavascriptInterface(bridge, "_LunaNative")
                            loadDataWithBaseURL(
                                appOrigin,
                                hardenedHtml,
                                "text/html",
                                "UTF-8",
                                null
                            )
                            webViewRef = this
                        }
                    },
                    onRelease = { view ->
                        if (webViewRef === view) webViewRef = null
                        runCatching { view.destroy() }
                    }
                )
            }
        }
    }
}
