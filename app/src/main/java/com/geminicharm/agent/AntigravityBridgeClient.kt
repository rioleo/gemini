package com.geminicharm.agent

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

data class BridgeHealth(
    val ok: Boolean,
    val antigravityConnected: Boolean,
    val apkAvailable: Boolean,
    val message: String
)

data class RemoteTaskResult(
    val taskId: String,
    val done: Boolean,
    val runState: String,
    val reply: String,
    val apkUpdated: Boolean
)

/**
 * Authenticated client connecting Gemini Luna on Android to a remote Antigravity Host Bridge.
 * Supports:
 * - Delegating arbitrary heavy tasks, MCP/Workspace flows, and real Kotlin self-fixes
 * - Polling live Antigravity ConversationService completion state
 * - Downloading freshly built signed APKs and triggering Android's native OTA self-update installer
 */
class AntigravityBridgeClient(private val context: Context) {

    private val http = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    private fun normalizeBaseUrl(raw: String): String =
        raw.trim().trimEnd('/')

    /**
     * Returns candidate base URLs in priority order:
     * 1. The user's configured URL (e.g. Tailscale HTTPS `https://<host>.ts.net`)
     * 2. Automatic USB `adb reverse` loopback fallback (`http://127.0.0.1:8787`) so Luna
     *    works seamlessly out of the box both wirelessly via Tailscale AND when plugged in via USB.
     */
    private fun candidateBaseUrls(raw: String): List<String> {
        val primary = normalizeBaseUrl(raw)
        val usbFallback = "http://127.0.0.1:8787"
        return when {
            primary.isBlank() -> listOf(usbFallback)
            primary.startsWith("http://127.0.0.1") || primary.startsWith("http://localhost") -> listOf(primary)
            else -> listOf(primary, usbFallback)
        }
    }

    private fun isTailscaleUrl(url: String): Boolean =
        url.startsWith("https://") && url.contains(".ts.net")

    suspend fun checkHealth(baseUrl: String, token: String): BridgeHealth = withContext(Dispatchers.IO) {
        val candidates = candidateBaseUrls(baseUrl)
        var lastError = "Connection failed"
        for (base in candidates) {
            val result = runCatching {
                val req = Request.Builder()
                    .url("$base/health")
                    .apply {
                        if (token.isNotBlank()) header("Authorization", "Bearer ${token.trim()}")
                    }
                    .get()
                    .build()
                http.newCall(req).execute().use { resp ->
                    val raw = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        lastError = "HTTP ${resp.code}"
                        return@runCatching null
                    }
                    val json = JSONObject(raw)
                    val agyOk = json.optBoolean("antigravity_connected", false)
                    val apkOk = json.optBoolean("apk_available", false)
                    val transport = when {
                        isTailscaleUrl(base) -> "Tailscale HTTPS"
                        base.contains("127.0.0.1") -> "USB Tunnel"
                        else -> "Remote HTTPS"
                    }
                    BridgeHealth(
                        ok = true,
                        antigravityConnected = agyOk,
                        apkAvailable = apkOk,
                        message = if (agyOk) "Connected via $transport" else "Bridge up via $transport (Antigravity env detached)"
                    )
                }
            }.getOrElse { err ->
                lastError = err.message?.take(100) ?: "Connection failed"
                null
            }
            if (result != null) return@withContext result
        }
        BridgeHealth(false, false, false, lastError)
    }

    suspend fun delegateTask(
        baseUrl: String,
        token: String,
        goal: String,
        selfModify: Boolean,
        userMessage: String = "",
        recentContext: String = ""
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            require(token.isNotBlank()) { "Configure Antigravity Bridge Token in Settings first." }

            val body = JSONObject()
                .put("goal", goal)
                .put("selfModify", selfModify)
                .apply {
                    if (userMessage.isNotBlank()) put("userMessage", userMessage)
                    if (recentContext.isNotBlank()) put("recentContext", recentContext)
                }

            var lastErr: Throwable? = null
            for (base in candidateBaseUrls(baseUrl)) {
                val attempt = runCatching {
                    val req = Request.Builder()
                        .url("$base/delegate")
                        .header("Authorization", "Bearer ${token.trim()}")
                        .post(body.toString().toRequestBody("application/json".toMediaType()))
                        .build()

                    http.newCall(req).execute().use { resp ->
                        val raw = resp.body?.string().orEmpty()
                        if (!resp.isSuccessful) error("Bridge HTTP ${resp.code}: ${raw.take(140)}")
                        val id = JSONObject(raw).optString("taskId")
                        if (id.isBlank()) error("Bridge returned no taskId")
                        id
                    }
                }
                if (attempt.isSuccess) return@runCatching attempt.getOrThrow()
                lastErr = attempt.exceptionOrNull()
            }
            throw (lastErr ?: IllegalStateException("Could not reach Antigravity Bridge"))
        }
    }

    suspend fun getTaskStatus(
        baseUrl: String,
        token: String,
        taskId: String
    ): Result<RemoteTaskResult> = withContext(Dispatchers.IO) {
        runCatching {
            var lastErr: Throwable? = null
            for (base in candidateBaseUrls(baseUrl)) {
                val attempt = runCatching {
                    val req = Request.Builder()
                        .url("$base/tasks/$taskId")
                        .header("Authorization", "Bearer ${token.trim()}")
                        .get()
                        .build()

                    http.newCall(req).execute().use { resp ->
                        val raw = resp.body?.string().orEmpty()
                        if (!resp.isSuccessful) error("Bridge HTTP ${resp.code}")
                        val json = JSONObject(raw)
                        RemoteTaskResult(
                            taskId = taskId,
                            done = json.optBoolean("done", false),
                            runState = json.optString("runState", "RUN_STATE_RUNNING"),
                            reply = json.optString("reply", ""),
                            apkUpdated = json.optBoolean("apkUpdated", false)
                        )
                    }
                }
                if (attempt.isSuccess) return@runCatching attempt.getOrThrow()
                lastErr = attempt.exceptionOrNull()
            }
            throw (lastErr ?: IllegalStateException("Could not poll Antigravity Bridge"))
        }
    }

    suspend fun pollUntilComplete(
        baseUrl: String,
        token: String,
        taskId: String,
        maxWaitSeconds: Int = 900,
        onTick: (String) -> Unit
    ): Result<RemoteTaskResult> = withContext(Dispatchers.IO) {
        runCatching {
            val deadline = System.currentTimeMillis() + maxWaitSeconds * 1000L
            // Initial brief pause so Antigravity transitions into RUN_STATE_RUNNING
            delay(2500L)
            var consecutiveErrors = 0
            while (System.currentTimeMillis() < deadline) {
                val res = getTaskStatus(baseUrl, token, taskId)
                if (res.isSuccess) {
                    consecutiveErrors = 0
                    val st = res.getOrThrow()
                    if (st.done) return@runCatching st
                    onTick("Antigravity working (${st.runState.removePrefix("RUN_STATE_").lowercase()})...")
                    delay(3000L)
                } else {
                    consecutiveErrors++
                    if (consecutiveErrors >= 30) {
                        throw (res.exceptionOrNull() ?: IllegalStateException("Lost connection to Antigravity Bridge"))
                    }
                    onTick("Reconnecting to Antigravity ($consecutiveErrors)...")
                    delay(4000L)
                }
            }
            error("Antigravity task still running remotely (id=$taskId). Check your desktop Antigravity app.")
        }
    }

    /**
     * Downloads the latest APK from the authenticated Antigravity Host Bridge
     * and launches Android's native package installer for OTA self-update.
     */
    suspend fun downloadAndTriggerSelfUpdate(baseUrl: String, token: String): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                require(token.isNotBlank()) { "Bridge token required." }

                val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
                val apkFile = File(updatesDir, "gemini-luna-update.apk")

                var downloaded = false
                var lastErr: Throwable? = null
                for (base in candidateBaseUrls(baseUrl)) {
                    val attempt = runCatching {
                        val req = Request.Builder()
                            .url("$base/apk/latest")
                            .header("Authorization", "Bearer ${token.trim()}")
                            .get()
                            .build()
                        http.newCall(req).execute().use { resp ->
                            if (!resp.isSuccessful) error("APK download failed (HTTP ${resp.code})")
                            val stream = resp.body?.byteStream() ?: error("Empty APK body")
                            apkFile.outputStream().use { out -> stream.copyTo(out) }
                        }
                    }
                    if (attempt.isSuccess) {
                        downloaded = true
                        break
                    }
                    lastErr = attempt.exceptionOrNull()
                }
                if (!downloaded) throw (lastErr ?: IllegalStateException("APK download failed"))

                val uri = FileProvider.getUriForFile(
                    context,
                    "${context.packageName}.fileprovider",
                    apkFile
                )
                val installIntent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, "application/vnd.android.package-archive")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(installIntent)
                "Downloaded ${(apkFile.length() / 1024)} KB update — confirm install on screen."
            }
        }
}
