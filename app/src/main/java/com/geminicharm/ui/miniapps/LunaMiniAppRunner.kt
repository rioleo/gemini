package com.geminicharm.ui.miniapps

import android.annotation.SuppressLint
import android.content.Intent
import android.provider.MediaStore
import android.speech.tts.TextToSpeech
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.geminicharm.miniapps.LunaMelodyPlayer
import com.geminicharm.model.AvatarPalette
import com.geminicharm.model.LunaMiniApp
import com.geminicharm.ui.vision.CameraVisionOverlay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * Sandboxed runtime for hyper-personal Gemini Luna Mini-Apps.
 * Security guarantees:
 * - Strict CSP blocks arbitrary network fetches from generated JS
 * - No file:// or content:// access; external navigation blocked
 * - Gemini API key NEVER enters the WebView; vision calls run natively in Kotlin
 * - Vision calls rate-limited (>= 2.5s cooldown) to protect API quota
 * - Local storage strictly namespaced per mini-app ID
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
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val melodyPlayer = remember { LunaMelodyPlayer(scope) }
    val latestCameraJpeg = remember { AtomicReference<ByteArray?>(null) }
    val lastVisionCallMs = remember { AtomicLong(0L) }
    var useFrontCamera by remember { mutableStateOf(false) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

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

    val bridge = remember(app.id) {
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
        injectStrictCsp(app.htmlCode)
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

        // Sandboxed WebView running the Mini-App
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(horizontal = 10.dp, vertical = 6.dp)
                .clip(RoundedCornerShape(22.dp))
                .border(1.dp, Color(0xFF20263B), RoundedCornerShape(22.dp))
        ) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    WebView(ctx).apply {
                        setBackgroundColor(android.graphics.Color.parseColor("#07080D"))
                        settings.apply {
                            javaScriptEnabled = true
                            domStorageEnabled = false
                            allowFileAccess = false
                            allowContentAccess = false
                            @Suppress("DEPRECATION")
                            allowFileAccessFromFileURLs = false
                            @Suppress("DEPRECATION")
                            allowUniversalAccessFromFileURLs = false
                            setGeolocationEnabled(false)
                            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                            builtInZoomControls = false
                        }
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(
                                view: WebView?,
                                request: WebResourceRequest?
                            ): Boolean {
                                // Block all external navigations inside sandboxed mini-apps
                                return true
                            }
                        }
                        addJavascriptInterface(bridge, "Luna")
                        loadDataWithBaseURL(
                            "https://luna-sandbox.local/",
                            hardenedHtml,
                            "text/html",
                            "UTF-8",
                            null
                        )
                        webViewRef = this
                    }
                }
            )
        }
    }
}

private fun injectStrictCsp(rawHtml: String): String {
    val cspMeta =
        """<meta http-equiv="Content-Security-Policy" content="default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; img-src data:;">"""
    return if (rawHtml.contains("<head>", ignoreCase = true)) {
        rawHtml.replaceFirst(Regex("<head>", RegexOption.IGNORE_CASE), "<head>\n$cspMeta")
    } else {
        "<!DOCTYPE html><html><head>$cspMeta</head><body>$rawHtml</body></html>"
    }
}
