package com.geminicharm.agent

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Base64
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPOutputStream

/**
 * Optional multimodal media attachments forwarded from Gemini Luna to Antigravity:
 * - raw 16 kHz WAV recording (user speech + ambient audio/music)
 * - JPEG camera photo
 * - short H.264/AAC MP4 clip and/or rolling live JPEG camera frames
 */
data class DelegatedMediaBundle(
    val audioWavBytes: ByteArray? = null,
    val photoJpegBytes: ByteArray? = null,
    val videoMp4Bytes: ByteArray? = null,
    val videoFramesJpeg: List<ByteArray> = emptyList(),
    val videoFps: Float = 1f
) {
    fun summaryLabels(): List<String> = buildList {
        if (audioWavBytes != null && audioWavBytes.isNotEmpty()) add("audio")
        if (photoJpegBytes != null && photoJpegBytes.isNotEmpty()) add("photo")
        if (videoMp4Bytes != null && videoMp4Bytes.isNotEmpty()) add("video")
        else if (videoFramesJpeg.isNotEmpty()) add("${videoFramesJpeg.size} frames")
    }
}

data class HostMemoryBootstrap(
    val coreFacts: List<Pair<String, String>>,
    val recentEpisodes: List<String>,
    val activeMemoryCount: Int,
    val episodeCount: Int
)

data class BridgeHealth(
    val ok: Boolean,
    val antigravityConnected: Boolean,
    val apkAvailable: Boolean,
    val message: String,
    val apkUpdatedMs: Long = 0L,
    val apkSizeBytes: Long = 0L,
    val apkSha256: String = ""
)

data class DownloadedApk(
    val file: File,
    val sizeBytes: Long,
    val sha256: String
)

sealed interface UpdateInstallLaunchResult {
    data class InstallerLaunched(val sizeKb: Long) : UpdateInstallLaunchResult
    data object NeedsUnknownSourcesPermission : UpdateInstallLaunchResult
    data class Failed(val message: String) : UpdateInstallLaunchResult
}

data class RemoteTaskResult(
    val taskId: String,
    val done: Boolean,
    val runState: String,
    val reply: String,
    val apkUpdated: Boolean,
    val stepCount: Int = 0,
    val progress: String = ""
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
        .connectTimeout(5, TimeUnit.SECONDS)
        .writeTimeout(90, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .build()

    private val longPollHttp = http.newBuilder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(35, TimeUnit.SECONDS)
        .build()

    private val healthHttp = http.newBuilder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(7, TimeUnit.SECONDS)
        .build()

    private val downloadHttp = http.newBuilder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .build()

    private val sseHttp = http.newBuilder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()

    @Volatile
    private var cachedInstalledApkSha256: String? = null
    @Volatile
    private var lastWorkingBaseUrl: String? = null
    @Volatile
    private var lastWorkingBaseUrlAtMs: Long = 0L

    private fun normalizeBaseUrl(raw: String): String =
        raw.trim().trimEnd('/')

    /**
     * Returns validated candidate base URLs.
     * Security:
     * - Only allows HTTPS endpoints or explicit local loopback (`http://127.0.0.1` / `http://localhost`).
     * - Never silently falls back from a configured HTTPS URL to `http://127.0.0.1:8787`, preventing
     *   another unprivileged app on Android from binding loopback port 8787 to harvest Bearer tokens
     *   or user media during transient Tailscale disconnects.
     */
    internal fun candidateBaseUrls(raw: String): List<String> =
        resolveCandidateBaseUrls(raw)

    private fun markWorkingBaseUrl(url: String) {
        lastWorkingBaseUrl = url
        lastWorkingBaseUrlAtMs = System.currentTimeMillis()
    }

    private fun gzipBytes(raw: ByteArray): ByteArray {
        val baos = ByteArrayOutputStream(raw.size / 2)
        GZIPOutputStream(baos).use { gz -> gz.write(raw) }
        return baos.toByteArray()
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
                healthHttp.newCall(req).execute().use { resp ->
                    val raw = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        lastError = "HTTP ${resp.code}"
                        return@runCatching null
                    }
                    val json = JSONObject(raw)
                    val agyOk = json.optBoolean("antigravity_connected", false)
                    val apkOk = json.optBoolean("apk_available", false)
                    val apkUpdatedMs = json.optLong("apk_updated_ms", 0L)
                    val apkSizeBytes = json.optLong("apk_size", 0L)
                    val apkSha256 = json.optString("apk_sha256", "").trim()
                    val transport = when {
                        isTailscaleUrl(base) -> "Tailscale HTTPS"
                        base.contains("127.0.0.1") -> "USB Tunnel"
                        else -> "Remote HTTPS"
                    }
                    BridgeHealth(
                        ok = true,
                        antigravityConnected = agyOk,
                        apkAvailable = apkOk,
                        message = if (agyOk) "Connected via $transport" else "Bridge up via $transport (Antigravity env detached)",
                        apkUpdatedMs = apkUpdatedMs,
                        apkSizeBytes = apkSizeBytes,
                        apkSha256 = apkSha256
                    )
                }
            }.getOrElse { err ->
                lastError = err.message?.take(100) ?: "Connection failed"
                null
            }
            if (result != null) {
                markWorkingBaseUrl(base)
                return@withContext result
            }
        }
        BridgeHealth(false, false, false, lastError)
    }

    suspend fun delegateTask(
        baseUrl: String,
        token: String,
        goal: String,
        selfModify: Boolean,
        userMessage: String = "",
        recentContext: String = "",
        media: DelegatedMediaBundle = DelegatedMediaBundle()
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            require(token.isNotBlank()) { "Configure Antigravity Bridge Token in Settings first." }

            val body = JSONObject()
                .put("goal", goal)
                .put("selfModify", selfModify)
                .apply {
                    if (userMessage.isNotBlank()) put("userMessage", userMessage)
                    if (recentContext.isNotBlank()) put("recentContext", recentContext)
                    media.audioWavBytes?.takeIf { it.isNotEmpty() }?.let { wav ->
                        put("audioWavBase64", Base64.encodeToString(wav, Base64.NO_WRAP))
                    }
                    media.photoJpegBytes?.takeIf { it.isNotEmpty() }?.let { jpg ->
                        put("photoJpegBase64", Base64.encodeToString(jpg, Base64.NO_WRAP))
                    }
                    media.videoMp4Bytes?.takeIf { it.isNotEmpty() }?.let { mp4 ->
                        put("videoMp4Base64", Base64.encodeToString(mp4, Base64.NO_WRAP))
                    }
                    if (media.videoFramesJpeg.isNotEmpty()) {
                        val arr = JSONArray()
                        media.videoFramesJpeg.takeLast(12).forEach { frame ->
                            if (frame.isNotEmpty()) {
                                arr.put(Base64.encodeToString(frame, Base64.NO_WRAP))
                            }
                        }
                        if (arr.length() > 0) {
                            put("videoFramesBase64", arr)
                            put("videoFps", media.videoFps.toDouble())
                        }
                    }
                }

            val rawJsonBytes = body.toString().toByteArray(Charsets.UTF_8)
            val useGzip = rawJsonBytes.size > 4096
            val wireBytes = if (useGzip) gzipBytes(rawJsonBytes) else rawJsonBytes

            var lastErr: Throwable? = null
            for (base in candidateBaseUrls(baseUrl)) {
                val attempt = runCatching {
                    val req = Request.Builder()
                        .url("$base/delegate")
                        .header("Authorization", "Bearer ${token.trim()}")
                        .apply {
                            if (useGzip) header("Content-Encoding", "gzip")
                        }
                        .post(wireBytes.toRequestBody("application/json".toMediaType()))
                        .build()

                    http.newCall(req).execute().use { resp ->
                        val raw = resp.body?.string().orEmpty()
                        if (!resp.isSuccessful) error("Bridge HTTP ${resp.code}: ${raw.take(140)}")
                        val id = JSONObject(raw).optString("taskId")
                        if (id.isBlank()) error("Bridge returned no taskId")
                        markWorkingBaseUrl(base)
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
        taskId: String,
        waitSeconds: Int = 0,
        sinceStep: Int = -1
    ): Result<RemoteTaskResult> = withContext(Dispatchers.IO) {
        runCatching {
            val query = if (waitSeconds > 0) "?wait=$waitSeconds&since_step=$sinceStep" else ""
            val client = if (waitSeconds > 0) longPollHttp else http
            var lastErr: Throwable? = null
            for (base in candidateBaseUrls(baseUrl)) {
                val attempt = runCatching {
                    val req = Request.Builder()
                        .url("$base/tasks/$taskId$query")
                        .header("Authorization", "Bearer ${token.trim()}")
                        .get()
                        .build()

                    client.newCall(req).execute().use { resp ->
                        val raw = resp.body?.string().orEmpty()
                        if (!resp.isSuccessful) error("Bridge HTTP ${resp.code}")
                        val json = JSONObject(raw)
                        markWorkingBaseUrl(base)
                        RemoteTaskResult(
                            taskId = taskId,
                            done = json.optBoolean("done", false),
                            runState = json.optString("runState", "RUN_STATE_RUNNING"),
                            reply = json.optString("reply", ""),
                            apkUpdated = json.optBoolean("apkUpdated", false),
                            stepCount = json.optInt("stepCount", 0),
                            progress = json.optString("progress", "")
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
            var consecutiveErrors = 0
            var lastStepCount = -1
            while (System.currentTimeMillis() < deadline) {
                val remainingSec = ((deadline - System.currentTimeMillis()) / 1000L).toInt().coerceAtLeast(1)
                val waitSec = minOf(22, remainingSec)
                val res = getTaskStatus(
                    baseUrl = baseUrl,
                    token = token,
                    taskId = taskId,
                    waitSeconds = waitSec,
                    sinceStep = lastStepCount
                )
                if (res.isSuccess) {
                    consecutiveErrors = 0
                    val st = res.getOrThrow()
                    if (st.done) return@runCatching st
                    if (st.stepCount > lastStepCount) {
                        lastStepCount = st.stepCount
                    }
                    val statusLabel = if (st.progress.isNotBlank()) {
                        "Antigravity: ${st.progress}..."
                    } else {
                        "Antigravity working (${st.runState.removePrefix("RUN_STATE_").lowercase()})..."
                    }
                    onTick(statusLabel)
                    // Brief pause only if the server returned immediately (e.g. legacy bridge without long-poll)
                    delay(150L)
                } else {
                    consecutiveErrors++
                    if (consecutiveErrors >= 30) {
                        throw (res.exceptionOrNull() ?: IllegalStateException("Lost connection to Antigravity Bridge"))
                    }
                    onTick("Reconnecting to Antigravity ($consecutiveErrors)...")
                    delay(2000L)
                }
            }
            error("Antigravity task still running remotely (id=$taskId). Check your desktop Antigravity app.")
        }
    }

    /**
     * Subscribes to the bridge's Server-Sent Events push channel (`GET /events`) so Luna
     * is notified instantaneously whenever a newly built APK appears—eliminating periodic polling.
     * Reconnects cleanly with exponential backoff on transient network switches and exits
     * promptly when the caller's coroutine scope is cancelled (e.g. app backgrounded).
     */
    suspend fun observeApkUpdateEvents(
        baseUrl: String,
        token: String,
        onApkEvent: suspend (BridgeHealth) -> Unit
    ) = withContext(Dispatchers.IO) {
        if (token.isBlank()) return@withContext
        var backoffMs = 2_000L
        val job = currentCoroutineContext()[kotlinx.coroutines.Job]

        while (currentCoroutineContext().isActive) {
            var connectedOnce = false
            for (base in candidateBaseUrls(baseUrl)) {
                if (!currentCoroutineContext().isActive) break
                val req = Request.Builder()
                    .url("$base/events")
                    .header("Authorization", "Bearer ${token.trim()}")
                    .header("Accept", "text/event-stream")
                    .get()
                    .build()
                val call: Call = sseHttp.newCall(req)
                val cancelHandle = job?.invokeOnCompletion { call.cancel() }
                try {
                    call.execute().use { resp ->
                        if (!resp.isSuccessful) return@use
                        connectedOnce = true
                        backoffMs = 2_000L
                        markWorkingBaseUrl(base)

                        val reader = resp.body?.charStream()?.buffered() ?: return@use
                        var currentEvent = ""
                        val dataBuf = StringBuilder()
                        while (currentCoroutineContext().isActive) {
                            val line = reader.readLine() ?: break
                            when {
                                line.startsWith(":") -> continue // keepalive comment
                                line.startsWith("event:") -> {
                                    currentEvent = line.removePrefix("event:").trim()
                                }
                                line.startsWith("data:") -> {
                                    if (dataBuf.isNotEmpty()) dataBuf.append('\n')
                                    dataBuf.append(line.removePrefix("data:").trim())
                                }
                                line.isEmpty() -> {
                                    val payloadStr = dataBuf.toString()
                                    val ev = currentEvent
                                    currentEvent = ""
                                    dataBuf.setLength(0)
                                    if (payloadStr.isNotBlank() && (ev == "hello" || ev == "apk_update")) {
                                        val json = runCatching { JSONObject(payloadStr) }.getOrNull()
                                        if (json != null) {
                                            val transport = when {
                                                isTailscaleUrl(base) -> "Tailscale HTTPS"
                                                base.contains("127.0.0.1") -> "USB Tunnel"
                                                else -> "Remote HTTPS"
                                            }
                                            onApkEvent(
                                                BridgeHealth(
                                                    ok = true,
                                                    antigravityConnected = true,
                                                    apkAvailable = json.optBoolean("apk_available", false),
                                                    message = "Connected via $transport",
                                                    apkUpdatedMs = json.optLong("apk_updated_ms", 0L),
                                                    apkSizeBytes = json.optLong("apk_size", 0L),
                                                    apkSha256 = json.optString("apk_sha256", "").trim()
                                                )
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                } catch (_: Exception) {
                    // Transient network switch or cancellation; loop below handles backoff/exit
                } finally {
                    cancelHandle?.dispose()
                }
                if (connectedOnce) break
            }
            if (!currentCoroutineContext().isActive) break
            delay(backoffMs)
            backoffMs = (backoffMs * 2L).coerceAtMost(30_000L)
        }
    }

    suspend fun fetchMemoryBootstrap(
        baseUrl: String,
        token: String
    ): Result<HostMemoryBootstrap> = withContext(Dispatchers.IO) {
        runCatching {
            require(token.isNotBlank()) { "Bridge token required." }
            var lastErr: Throwable? = null
            for (base in candidateBaseUrls(baseUrl)) {
                val attempt = runCatching {
                    val req = Request.Builder()
                        .url("$base/memory/bootstrap")
                        .header("Authorization", "Bearer ${token.trim()}")
                        .get()
                        .build()
                    healthHttp.newCall(req).execute().use { resp ->
                        val raw = resp.body?.string().orEmpty()
                        if (!resp.isSuccessful) error("Bridge HTTP ${resp.code}")
                        val json = JSONObject(raw)
                        markWorkingBaseUrl(base)
                        val stats = json.optJSONObject("stats")
                        val coreArr = json.optJSONArray("coreMemories") ?: JSONArray()
                        val facts = buildList {
                            for (i in 0 until coreArr.length()) {
                                val obj = coreArr.optJSONObject(i) ?: continue
                                val content = obj.optString("content").trim()
                                if (content.isBlank()) continue
                                val cat = obj.optString("category", "fact")
                                val key = obj.optString("key").ifBlank { "${cat}_${obj.optInt("id", i)}" }
                                add(key to content)
                            }
                        }
                        val epArr = json.optJSONArray("recentEpisodes") ?: JSONArray()
                        val episodes = buildList {
                            for (i in 0 until epArr.length()) {
                                val obj = epArr.optJSONObject(i) ?: continue
                                val date = obj.optString("date")
                                val u = obj.optString("user").take(140)
                                val a = obj.optString("assistant").take(140)
                                if (u.isNotBlank()) {
                                    add(if (a.isNotBlank()) "[$date] User: $u -> $a" else "[$date] User: $u")
                                }
                            }
                        }
                        HostMemoryBootstrap(
                            coreFacts = facts,
                            recentEpisodes = episodes,
                            activeMemoryCount = stats?.optInt("activeMemories", facts.size) ?: facts.size,
                            episodeCount = stats?.optInt("episodes", episodes.size) ?: episodes.size
                        )
                    }
                }
                if (attempt.isSuccess) return@runCatching attempt.getOrThrow()
                lastErr = attempt.exceptionOrNull()
            }
            throw (lastErr ?: IllegalStateException("Could not load long-term memory"))
        }
    }

    suspend fun recallLongTermMemory(
        baseUrl: String,
        token: String,
        query: String,
        limit: Int = 8
    ): Result<JSONObject> = withContext(Dispatchers.IO) {
        runCatching {
            require(token.isNotBlank()) { "Bridge token required." }
            val body = JSONObject().put("query", query).put("limit", limit)
            var lastErr: Throwable? = null
            for (base in candidateBaseUrls(baseUrl)) {
                val attempt = runCatching {
                    val req = Request.Builder()
                        .url("$base/memory/recall")
                        .header("Authorization", "Bearer ${token.trim()}")
                        .post(body.toString().toRequestBody("application/json".toMediaType()))
                        .build()
                    healthHttp.newCall(req).execute().use { resp ->
                        val raw = resp.body?.string().orEmpty()
                        if (!resp.isSuccessful) error("Bridge HTTP ${resp.code}")
                        markWorkingBaseUrl(base)
                        JSONObject(raw)
                    }
                }
                if (attempt.isSuccess) return@runCatching attempt.getOrThrow()
                lastErr = attempt.exceptionOrNull()
            }
            throw (lastErr ?: IllegalStateException("Memory recall failed"))
        }
    }

    suspend fun saveLongTermMemory(
        baseUrl: String,
        token: String,
        key: String,
        content: String,
        category: String = "fact",
        importance: Int = 4,
        source: String = "luna"
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            if (token.isBlank() || content.isBlank()) return@runCatching
            val body = JSONObject()
                .put("key", key)
                .put("content", content)
                .put("category", category)
                .put("importance", importance)
                .put("source", source)
            for (base in candidateBaseUrls(baseUrl)) {
                val ok = runCatching {
                    val req = Request.Builder()
                        .url("$base/memory/remember")
                        .header("Authorization", "Bearer ${token.trim()}")
                        .post(body.toString().toRequestBody("application/json".toMediaType()))
                        .build()
                    healthHttp.newCall(req).execute().use { it.isSuccessful }
                }.getOrDefault(false)
                if (ok) {
                    markWorkingBaseUrl(base)
                    return@runCatching
                }
            }
        }
    }

    suspend fun ingestConversationTurn(
        baseUrl: String,
        token: String,
        userText: String,
        assistantText: String,
        source: String = "luna_live"
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            if (token.isBlank() || userText.isBlank()) return@runCatching
            val body = JSONObject()
                .put("userText", userText)
                .put("assistantText", assistantText)
                .put("source", source)
            for (base in candidateBaseUrls(baseUrl)) {
                val ok = runCatching {
                    val req = Request.Builder()
                        .url("$base/memory/ingest")
                        .header("Authorization", "Bearer ${token.trim()}")
                        .post(body.toString().toRequestBody("application/json".toMediaType()))
                        .build()
                    healthHttp.newCall(req).execute().use { it.isSuccessful }
                }.getOrDefault(false)
                if (ok) {
                    markWorkingBaseUrl(base)
                    return@runCatching
                }
            }
        }
    }

    suspend fun forgetLongTermMemory(
        baseUrl: String,
        token: String,
        key: String,
        query: String = ""
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            if (token.isBlank()) return@runCatching
            val body = JSONObject().put("key", key).put("query", query)
            for (base in candidateBaseUrls(baseUrl)) {
                val ok = runCatching {
                    val req = Request.Builder()
                        .url("$base/memory/forget")
                        .header("Authorization", "Bearer ${token.trim()}")
                        .post(body.toString().toRequestBody("application/json".toMediaType()))
                        .build()
                    healthHttp.newCall(req).execute().use { it.isSuccessful }
                }.getOrDefault(false)
                if (ok) return@runCatching
            }
        }
    }

    suspend fun logCapabilityGap(
        baseUrl: String,
        token: String,
        category: String,
        summary: String,
        userRequest: String,
        toolName: String,
        errorDetail: String
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            if (token.isBlank() || summary.isBlank()) return@runCatching
            val body = JSONObject()
                .put("category", category)
                .put("summary", summary)
                .put("userRequest", userRequest)
                .put("toolName", toolName)
                .put("errorDetail", errorDetail)
            for (base in candidateBaseUrls(baseUrl)) {
                val ok = runCatching {
                    val req = Request.Builder()
                        .url("$base/feedback/log")
                        .header("Authorization", "Bearer ${token.trim()}")
                        .post(body.toString().toRequestBody("application/json".toMediaType()))
                        .build()
                    healthHttp.newCall(req).execute().use { it.isSuccessful }
                }.getOrDefault(false)
                if (ok) {
                    markWorkingBaseUrl(base)
                    return@runCatching
                }
            }
        }
    }

    suspend fun resolveCapabilityGaps(
        baseUrl: String,
        token: String,
        note: String = ""
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            if (token.isBlank()) return@runCatching
            val body = JSONObject().put("note", note)
            for (base in candidateBaseUrls(baseUrl)) {
                val ok = runCatching {
                    val req = Request.Builder()
                        .url("$base/feedback/resolve")
                        .header("Authorization", "Bearer ${token.trim()}")
                        .post(body.toString().toRequestBody("application/json".toMediaType()))
                        .build()
                    healthHttp.newCall(req).execute().use { it.isSuccessful }
                }.getOrDefault(false)
                if (ok) {
                    markWorkingBaseUrl(base)
                    return@runCatching
                }
            }
        }
    }

    fun getInstalledAppLastUpdateTimeMs(): Long = runCatching {
        val pm = context.packageManager
        val pkgInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(context.packageName, 0)
        }
        pkgInfo.lastUpdateTime
    }.getOrDefault(0L)

    fun getInstalledApkSha256(): String {
        cachedInstalledApkSha256?.let { return it }
        val computed = runCatching {
            val sourceDir = context.applicationInfo.sourceDir ?: return@runCatching ""
            computeFileSha256(File(sourceDir))
        }.getOrDefault("")
        if (computed.isNotBlank()) cachedInstalledApkSha256 = computed
        return computed
    }

    fun computeFileSha256(file: File): String {
        if (!file.exists() || !file.isFile) return ""
        val digest = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(65536)
        file.inputStream().use { input ->
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                digest.update(buf, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun canRequestPackageInstalls(): Boolean = runCatching {
        context.packageManager.canRequestPackageInstalls()
    }.getOrDefault(true)

    fun openUnknownAppSourcesSettings(): Boolean = runCatching {
        val intent = Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}")
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        true
    }.getOrDefault(false)

    fun getCachedUpdateApkFile(): File {
        val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
        return File(updatesDir, "gemini-luna-update.apk")
    }

    fun isValidApkFile(file: File): Boolean {
        if (!file.exists() || !file.isFile || file.length() < 64_000L) return false
        return runCatching {
            file.inputStream().use { input ->
                val b0 = input.read()
                val b1 = input.read()
                b0 == 0x50 && b1 == 0x4B
            }
        }.getOrDefault(false)
    }

    /**
     * Inspects any locally cached update APK on disk:
     * - If it matches the currently installed APK's SHA-256, deletes the stale cache file to free space.
     * - If it is a valid APK newer/different from the installed APK, returns it so Luna can launch
     *   Android's installer directly without forcing a re-download.
     */
    suspend fun getCachedUninstalledApk(): DownloadedApk? = withContext(Dispatchers.IO) {
        val file = getCachedUpdateApkFile()
        if (!file.exists()) return@withContext null
        if (!isValidApkFile(file)) {
            runCatching { file.delete() }
            return@withContext null
        }
        val cachedSha = computeFileSha256(file)
        if (cachedSha.isBlank()) return@withContext null
        val installedSha = getInstalledApkSha256()
        if (installedSha.isNotBlank() && cachedSha.equals(installedSha, ignoreCase = true)) {
            // Already installed — reclaim disk space
            runCatching { file.delete() }
            return@withContext null
        }
        DownloadedApk(file = file, sizeBytes = file.length(), sha256 = cachedSha)
    }

    /**
     * Downloads the latest APK from the authenticated Antigravity Host Bridge
     * atomically and verifies ZIP/APK magic bytes + SHA-256.
     */
    suspend fun downloadLatestApk(
        baseUrl: String,
        token: String,
        expectedSha256: String = ""
    ): Result<DownloadedApk> =
        withContext(Dispatchers.IO) {
            runCatching {
                require(token.isNotBlank()) { "Bridge token required." }
                val cleanExpectedSha = expectedSha256.trim().lowercase()

                val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
                val tmpFile = File(updatesDir, "gemini-luna-update.apk.tmp")
                val apkFile = File(updatesDir, "gemini-luna-update.apk")

                var downloadedSha = ""
                var downloadedSize = 0L
                var lastErr: Throwable? = null
                for (base in candidateBaseUrls(baseUrl)) {
                    val attempt = runCatching {
                        val req = Request.Builder()
                            .url("$base/apk/latest")
                            .header("Authorization", "Bearer ${token.trim()}")
                            .get()
                            .build()
                        downloadHttp.newCall(req).execute().use { resp ->
                            if (!resp.isSuccessful) error("APK download failed (HTTP ${resp.code})")
                            val stream = resp.body?.byteStream() ?: error("Empty APK body")
                            val digest = MessageDigest.getInstance("SHA-256")
                            val buf = ByteArray(65536)
                            var total = 0L
                            var headerChecked = false
                            tmpFile.outputStream().use { out ->
                                while (true) {
                                    val n = stream.read(buf)
                                    if (n <= 0) break
                                    if (!headerChecked) {
                                        if (n < 2 || buf[0] != 0x50.toByte() || buf[1] != 0x4B.toByte()) {
                                            error("Downloaded file is not a valid APK")
                                        }
                                        headerChecked = true
                                    }
                                    out.write(buf, 0, n)
                                    digest.update(buf, 0, n)
                                    total += n
                                }
                            }
                            if (total <= 0L) error("Empty APK body")
                            val computedSha = digest.digest().joinToString("") { "%02x".format(it) }
                            if (cleanExpectedSha.isNotBlank() && !computedSha.equals(cleanExpectedSha, ignoreCase = true)) {
                                error("APK integrity check failed (SHA-256 mismatch)")
                            }
                            if (apkFile.exists()) apkFile.delete()
                            if (!tmpFile.renameTo(apkFile)) {
                                tmpFile.copyTo(apkFile, overwrite = true)
                                tmpFile.delete()
                            }
                            downloadedSize = total
                            downloadedSha = computedSha
                        }
                    }
                    if (attempt.isSuccess) break
                    tmpFile.delete()
                    lastErr = attempt.exceptionOrNull()
                }
                if (downloadedSize <= 0L || !apkFile.exists()) {
                    throw (lastErr ?: IllegalStateException("APK download failed"))
                }
                DownloadedApk(file = apkFile, sizeBytes = downloadedSize, sha256 = downloadedSha)
            }
        }

    fun launchPackageInstaller(apkFile: File): UpdateInstallLaunchResult {
        if (!apkFile.exists() || apkFile.length() <= 0L) {
            return UpdateInstallLaunchResult.Failed("Downloaded APK missing")
        }
        val archivePkg = runCatching {
            val pm = context.packageManager
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageArchiveInfo(apkFile.absolutePath, PackageManager.PackageInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageArchiveInfo(apkFile.absolutePath, 0)
            }
            info?.packageName
        }.getOrNull()
        if (archivePkg != context.packageName) {
            runCatching { apkFile.delete() }
            return UpdateInstallLaunchResult.Failed("APK package verification failed")
        }
        if (!canRequestPackageInstalls()) {
            return UpdateInstallLaunchResult.NeedsUnknownSourcesPermission
        }
        return runCatching {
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
            UpdateInstallLaunchResult.InstallerLaunched(apkFile.length() / 1024L)
        }.getOrElse { err ->
            UpdateInstallLaunchResult.Failed(err.message ?: "Could not launch installer")
        }
    }

    /**
     * Downloads the latest APK from the authenticated Antigravity Host Bridge
     * and launches Android's native package installer for OTA self-update.
     */
    suspend fun downloadAndTriggerSelfUpdate(baseUrl: String, token: String): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                val downloaded = downloadLatestApk(baseUrl, token).getOrThrow()
                when (val launched = launchPackageInstaller(downloaded.file)) {
                    is UpdateInstallLaunchResult.InstallerLaunched ->
                        "Downloaded ${launched.sizeKb} KB update — confirm install on screen."
                    UpdateInstallLaunchResult.NeedsUnknownSourcesPermission -> {
                        openUnknownAppSourcesSettings()
                        "Allow 'Install unknown apps' for Luna, then tap Update Ready."
                    }
                    is UpdateInstallLaunchResult.Failed -> error(launched.message)
                }
            }
        }

    companion object {
        fun resolveCandidateBaseUrls(raw: String): List<String> {
            val primary = raw.trim().trimEnd('/')
            val usbLoopback = "http://127.0.0.1:8787"
            return when {
                primary.isBlank() -> listOf(usbLoopback)
                primary.startsWith("https://") -> listOf(primary)
                primary.startsWith("http://127.0.0.1") || primary.startsWith("http://localhost") -> listOf(primary)
                else -> emptyList()
            }
        }

        fun isNewerApkAvailable(
            health: BridgeHealth,
            installedLastUpdateMs: Long,
            installedSha256: String
        ): Boolean {
            if (!health.ok || !health.apkAvailable) return false
            if (health.apkSha256.isNotBlank() && installedSha256.isNotBlank()) {
                if (health.apkSha256.equals(installedSha256, ignoreCase = true)) {
                    return false
                }
                return health.apkUpdatedMs <= 0L || installedLastUpdateMs <= 0L ||
                    health.apkUpdatedMs > installedLastUpdateMs - 10_000L
            }
            return health.apkUpdatedMs > installedLastUpdateMs
        }
    }
}
