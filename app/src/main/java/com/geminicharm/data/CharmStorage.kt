package com.geminicharm.data

import android.content.Context
import android.content.SharedPreferences
import com.geminicharm.BuildConfig
import com.geminicharm.miniapps.BuiltInMiniApps
import com.geminicharm.model.AvatarAccessory
import com.geminicharm.model.AvatarForm
import com.geminicharm.model.AvatarPalette
import com.geminicharm.model.CapabilityGapCategory
import com.geminicharm.model.CapabilityGapStatus
import com.geminicharm.model.CharmConfig
import com.geminicharm.model.CharmPersona
import com.geminicharm.model.CharmTask
import com.geminicharm.model.CharmVoice
import com.geminicharm.model.ChatMessage
import com.geminicharm.model.LunaCapabilityGap
import com.geminicharm.model.LunaMiniApp
import com.geminicharm.model.LunaSelfRule
import com.geminicharm.model.MemoryFact
import com.geminicharm.safety.SafetyLevel
import org.json.JSONArray
import org.json.JSONObject

class CharmStorage(context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences("gemini_charm_store", Context.MODE_PRIVATE)

    fun loadConfig(): CharmConfig {
        val rawStored = prefs.getString(KEY_API_KEY, "") ?: ""
        val savedKey = SecretKeyCipher.decrypt(rawStored)
        // Automatically migrate legacy plaintext key into Android Keystore encryption
        if (rawStored.isNotBlank() && !SecretKeyCipher.isEncrypted(rawStored)) {
            prefs.edit().putString(KEY_API_KEY, SecretKeyCipher.encrypt(savedKey)).apply()
        }
        val effectiveKey = savedKey.ifBlank { BuildConfig.DEFAULT_GEMINI_API_KEY }
        val savedClientId = prefs.getString(KEY_GOOGLE_CLIENT_ID, "") ?: ""
        val effectiveClientId = savedClientId.ifBlank { BuildConfig.DEFAULT_GOOGLE_OAUTH_CLIENT_ID }
        val googleToken = SecretKeyCipher.decrypt(prefs.getString(KEY_GOOGLE_TOKEN, "") ?: "")
        val googleRefresh = SecretKeyCipher.decrypt(prefs.getString(KEY_GOOGLE_REFRESH, "") ?: "")
        val bridgeUrl = prefs.getString(KEY_BRIDGE_URL, "") ?: ""
        val bridgeToken = SecretKeyCipher.decrypt(prefs.getString(KEY_BRIDGE_TOKEN, "") ?: "")
        val rawLiveModel = prefs.getString(KEY_LIVE_MODEL, "gemini-live-1") ?: "gemini-live-1"
        // Auto-upgrade legacy 2.5 default to newer Gemini Live 1
        val liveModel = if (rawLiveModel.startsWith("gemini-2.5-")) "gemini-live-1" else rawLiveModel
        val textModel = prefs.getString(KEY_TEXT_MODEL, "gemini-3.8-flash") ?: "gemini-3.8-flash"
        return CharmConfig(
            apiKey = effectiveKey,
            liveModel = liveModel,
            textModel = textModel,
            googleOAuthClientId = effectiveClientId,
            googleAccessToken = googleToken,
            googleRefreshToken = googleRefresh,
            googleTokenExpiresAtMs = prefs.getLong(KEY_GOOGLE_EXPIRES, 0L),
            googleAccountEmail = prefs.getString(KEY_GOOGLE_EMAIL, "") ?: "",
            antigravityBridgeUrl = bridgeUrl,
            antigravityBridgeToken = bridgeToken,
            charmBezelMode = false,
            biometricLockEnabled = prefs.getBoolean(KEY_BIOMETRIC_LOCK, false),
            volumeButtonPtt = prefs.getBoolean(KEY_VOL_PTT, false),
            hapticsEnabled = prefs.getBoolean(KEY_HAPTICS, true),
            faceTrackingEnabled = prefs.getBoolean(KEY_FACE_TRACKING, true),
            safetyLevel = SafetyLevel.STANDARD,
            personalContextEnabled = prefs.getBoolean(KEY_PERSONAL_CTX, true)
        )
    }

    fun saveConfig(config: CharmConfig) {
        val encryptedKey = SecretKeyCipher.encrypt(config.apiKey.trim())
        val encryptedGoogleToken = SecretKeyCipher.encrypt(config.googleAccessToken.trim())
        val encryptedGoogleRefresh = SecretKeyCipher.encrypt(config.googleRefreshToken.trim())
        val encryptedBridgeToken = SecretKeyCipher.encrypt(config.antigravityBridgeToken.trim())
        prefs.edit()
            .putString(KEY_API_KEY, encryptedKey)
            .putString(KEY_LIVE_MODEL, config.liveModel.trim())
            .putString(KEY_TEXT_MODEL, config.textModel.trim())
            .putString(KEY_GOOGLE_CLIENT_ID, config.googleOAuthClientId.trim())
            .putString(KEY_GOOGLE_TOKEN, encryptedGoogleToken)
            .putString(KEY_GOOGLE_REFRESH, encryptedGoogleRefresh)
            .putLong(KEY_GOOGLE_EXPIRES, config.googleTokenExpiresAtMs)
            .putString(KEY_GOOGLE_EMAIL, config.googleAccountEmail.trim())
            .putString(KEY_BRIDGE_URL, config.antigravityBridgeUrl.trim())
            .putString(KEY_BRIDGE_TOKEN, encryptedBridgeToken)
            .putBoolean(KEY_CHARM_BEZEL, config.charmBezelMode)
            .putBoolean(KEY_BIOMETRIC_LOCK, config.biometricLockEnabled)
            .putBoolean(KEY_VOL_PTT, config.volumeButtonPtt)
            .putBoolean(KEY_HAPTICS, config.hapticsEnabled)
            .putBoolean(KEY_FACE_TRACKING, config.faceTrackingEnabled)
            .putString(KEY_SAFETY_LEVEL, config.safetyLevel.name)
            .putBoolean(KEY_PERSONAL_CTX, config.personalContextEnabled)
            .apply()
    }

    fun loadPersona(): CharmPersona {
        val form = runCatching {
            AvatarForm.valueOf(prefs.getString(KEY_FORM, AvatarForm.STARLIGHT_ORB.name)!!)
        }.getOrDefault(AvatarForm.STARLIGHT_ORB)

        val palette = runCatching {
            AvatarPalette.valueOf(prefs.getString(KEY_PALETTE, AvatarPalette.GEMINI_SAPPHIRE.name)!!)
        }.getOrDefault(AvatarPalette.GEMINI_SAPPHIRE)

        val accessory = AvatarAccessory.NONE

        val voice = runCatching {
            CharmVoice.valueOf(prefs.getString(KEY_VOICE, CharmVoice.KORE.name)!!)
        }.getOrDefault(CharmVoice.KORE)

        val defaultRealist =
            "Candid, grounded, realist autonomous AI agent. Zero sycophancy or flattery. Push back concisely when an idea has flaws, state trade-offs plainly, and execute reversible actions proactively."
        val savedPrompt = prefs.getString(KEY_CUSTOM_PROMPT, defaultRealist) ?: defaultRealist
        val effectivePrompt = if (savedPrompt.startsWith("Playful, sharp, concise")) defaultRealist else savedPrompt

        return CharmPersona(
            name = prefs.getString(KEY_NAME, "Luna") ?: "Luna",
            form = form,
            palette = palette,
            accessory = accessory,
            voice = voice,
            customPrompt = effectivePrompt
        )
    }

    fun savePersona(persona: CharmPersona) {
        prefs.edit()
            .putString(KEY_NAME, persona.name)
            .putString(KEY_FORM, persona.form.name)
            .putString(KEY_PALETTE, persona.palette.name)
            .putString(KEY_ACCESSORY, persona.accessory.name)
            .putString(KEY_VOICE, persona.voice.name)
            .putString(KEY_CUSTOM_PROMPT, persona.customPrompt)
            .apply()
    }

    fun loadMessages(): List<ChatMessage> {
        val raw = prefs.getString(KEY_MESSAGES, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    add(
                        ChatMessage(
                            id = obj.optString("id"),
                            isUser = obj.optBoolean("isUser"),
                            text = obj.optString("text"),
                            timestampMs = obj.optLong("timestampMs"),
                            toolBadge = obj.optString("toolBadge").ifBlank { null }
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun saveMessages(messages: List<ChatMessage>) {
        val trimmed = messages.takeLast(120)
        val arr = JSONArray()
        trimmed.forEach { msg ->
            arr.put(
                JSONObject().apply {
                    put("id", msg.id)
                    put("isUser", msg.isUser)
                    put("text", msg.text)
                    put("timestampMs", msg.timestampMs)
                    put("toolBadge", msg.toolBadge ?: "")
                }
            )
        }
        prefs.edit().putString(KEY_MESSAGES, arr.toString()).apply()
    }

    fun loadTasks(): List<CharmTask> {
        val raw = prefs.getString(KEY_TASKS, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    add(
                        CharmTask(
                            id = obj.optString("id"),
                            title = obj.optString("title"),
                            dueHint = obj.optString("dueHint"),
                            category = obj.optString("category", "Errand"),
                            completed = obj.optBoolean("completed"),
                            createdAtMs = obj.optLong("createdAtMs")
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun saveTasks(tasks: List<CharmTask>) {
        val arr = JSONArray()
        tasks.forEach { task ->
            arr.put(
                JSONObject().apply {
                    put("id", task.id)
                    put("title", task.title)
                    put("dueHint", task.dueHint)
                    put("category", task.category)
                    put("completed", task.completed)
                    put("createdAtMs", task.createdAtMs)
                }
            )
        }
        prefs.edit().putString(KEY_TASKS, arr.toString()).apply()
    }

    fun loadMemories(): List<MemoryFact> {
        val raw = prefs.getString(KEY_MEMORIES, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    add(
                        MemoryFact(
                            key = obj.optString("key"),
                            value = obj.optString("value"),
                            updatedAtMs = obj.optLong("updatedAtMs")
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun saveMemories(memories: List<MemoryFact>) {
        val arr = JSONArray()
        memories.forEach { mem ->
            arr.put(
                JSONObject().apply {
                    put("key", mem.key)
                    put("value", mem.value)
                    put("updatedAtMs", mem.updatedAtMs)
                }
            )
        }
        prefs.edit().putString(KEY_MEMORIES, arr.toString()).apply()
    }

    fun loadPinballHighScore(): Int = prefs.getInt(KEY_PINBALL_BEST, 0)
    fun savePinballHighScore(score: Int) {
        prefs.edit().putInt(KEY_PINBALL_BEST, score).apply()
    }

    fun loadMiniApps(): List<LunaMiniApp> {
        val builtIns = BuiltInMiniApps.defaults()
        val raw = prefs.getString(KEY_MINI_APPS, null) ?: return builtIns
        val saved = runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    add(
                        LunaMiniApp(
                            id = obj.optString("id"),
                            title = obj.optString("title"),
                            iconEmoji = obj.optString("iconEmoji", "✨"),
                            summary = obj.optString("summary"),
                            usesCamera = obj.optBoolean("usesCamera", false),
                            htmlCode = obj.optString("htmlCode"),
                            createdAtMs = obj.optLong("createdAtMs"),
                            isBuiltInSample = false
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
        return builtIns + saved
    }

    fun saveUserMiniApps(apps: List<LunaMiniApp>) {
        val customOnly = apps.filterNot { it.isBuiltInSample }
        val arr = JSONArray()
        customOnly.forEach { app ->
            arr.put(
                JSONObject().apply {
                    put("id", app.id)
                    put("title", app.title)
                    put("iconEmoji", app.iconEmoji)
                    put("summary", app.summary)
                    put("usesCamera", app.usesCamera)
                    put("htmlCode", app.htmlCode)
                    put("createdAtMs", app.createdAtMs)
                }
            )
        }
        prefs.edit().putString(KEY_MINI_APPS, arr.toString()).apply()
    }

    fun saveMiniAppScopedData(appId: String, key: String, value: String) {
        prefs.edit().putString("miniapp_${appId}_$key", value).apply()
    }

    fun loadMiniAppScopedData(appId: String, key: String): String {
        return prefs.getString("miniapp_${appId}_$key", "") ?: ""
    }

    fun loadAllMiniAppScopedData(appId: String): Map<String, String> {
        val prefix = "miniapp_${appId}_"
        val out = LinkedHashMap<String, String>()
        prefs.all.forEach { (k, v) ->
            if (k.startsWith(prefix) && v is String) {
                out[k.removePrefix(prefix)] = v
            }
        }
        return out
    }

    fun deleteMiniAppScopedData(appId: String) {
        val prefix = "miniapp_${appId}_"
        val editor = prefs.edit()
        var removed = false
        prefs.all.keys.forEach { k ->
            if (k.startsWith(prefix)) {
                editor.remove(k)
                removed = true
            }
        }
        if (removed) editor.apply()
    }

    fun loadSelfRules(): List<LunaSelfRule> {
        val raw = prefs.getString(KEY_SELF_RULES, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    add(
                        LunaSelfRule(
                            id = obj.optString("id"),
                            rule = obj.optString("rule"),
                            createdAtMs = obj.optLong("createdAtMs")
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun saveSelfRules(rules: List<LunaSelfRule>) {
        val arr = JSONArray()
        rules.takeLast(30).forEach { r ->
            arr.put(
                JSONObject()
                    .put("id", r.id)
                    .put("rule", r.rule)
                    .put("createdAtMs", r.createdAtMs)
            )
        }
        prefs.edit().putString(KEY_SELF_RULES, arr.toString()).apply()
    }

    fun loadLastPromptedApkMs(): Long = prefs.getLong(KEY_LAST_PROMPTED_APK_MS, 0L)

    fun loadLastPromptedApkSha256(): String = prefs.getString(KEY_LAST_PROMPTED_APK_SHA256, "") ?: ""

    fun saveLastPromptedApk(updatedMs: Long, sha256: String) {
        prefs.edit()
            .putLong(KEY_LAST_PROMPTED_APK_MS, updatedMs)
            .putString(KEY_LAST_PROMPTED_APK_SHA256, sha256.trim())
            .apply()
    }

    fun loadCapabilityGaps(): List<LunaCapabilityGap> {
        val raw = prefs.getString(KEY_CAPABILITY_GAPS, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val category = runCatching {
                        CapabilityGapCategory.valueOf(obj.optString("category", CapabilityGapCategory.FAILED_TOOL.name))
                    }.getOrDefault(CapabilityGapCategory.FAILED_TOOL)
                    val status = runCatching {
                        CapabilityGapStatus.valueOf(obj.optString("status", CapabilityGapStatus.OPEN.name))
                    }.getOrDefault(CapabilityGapStatus.OPEN)
                    add(
                        LunaCapabilityGap(
                            id = obj.optString("id"),
                            category = category,
                            userRequest = obj.optString("userRequest"),
                            summary = obj.optString("summary"),
                            toolName = obj.optString("toolName"),
                            errorDetail = obj.optString("errorDetail"),
                            status = status,
                            createdAtMs = obj.optLong("createdAtMs"),
                            resolvedAtMs = obj.optLong("resolvedAtMs", 0L).takeIf { it > 0L }
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun saveCapabilityGaps(gaps: List<LunaCapabilityGap>) {
        val arr = JSONArray()
        gaps.take(40).forEach { gap ->
            arr.put(
                JSONObject()
                    .put("id", gap.id)
                    .put("category", gap.category.name)
                    .put("userRequest", gap.userRequest)
                    .put("summary", gap.summary)
                    .put("toolName", gap.toolName)
                    .put("errorDetail", gap.errorDetail)
                    .put("status", gap.status.name)
                    .put("createdAtMs", gap.createdAtMs)
                    .put("resolvedAtMs", gap.resolvedAtMs ?: 0L)
            )
        }
        prefs.edit().putString(KEY_CAPABILITY_GAPS, arr.toString()).apply()
    }

    companion object {
        private const val KEY_API_KEY = "api_key"
        private const val KEY_GOOGLE_CLIENT_ID = "google_oauth_client_id"
        private const val KEY_GOOGLE_TOKEN = "google_oauth_token"
        private const val KEY_GOOGLE_REFRESH = "google_oauth_refresh"
        private const val KEY_GOOGLE_EXPIRES = "google_oauth_expires"
        private const val KEY_GOOGLE_EMAIL = "google_oauth_email"
        private const val KEY_BRIDGE_URL = "antigravity_bridge_url"
        private const val KEY_BRIDGE_TOKEN = "antigravity_bridge_token"
        private const val KEY_LIVE_MODEL = "live_model"
        private const val KEY_TEXT_MODEL = "text_model"
        private const val KEY_CHARM_BEZEL = "charm_bezel"
        private const val KEY_BIOMETRIC_LOCK = "biometric_lock"
        private const val KEY_VOL_PTT = "vol_ptt_v2"
        private const val KEY_HAPTICS = "haptics"
        private const val KEY_FACE_TRACKING = "face_tracking_enabled"
        private const val KEY_SAFETY_LEVEL = "safety_level"
        private const val KEY_PERSONAL_CTX = "personal_ctx"
        private const val KEY_NAME = "persona_name"
        private const val KEY_FORM = "persona_form"
        private const val KEY_PALETTE = "persona_palette"
        private const val KEY_ACCESSORY = "persona_accessory"
        private const val KEY_VOICE = "persona_voice"
        private const val KEY_CUSTOM_PROMPT = "persona_prompt"
        private const val KEY_MESSAGES = "chat_messages"
        private const val KEY_TASKS = "charm_tasks"
        private const val KEY_MEMORIES = "memory_facts"
        private const val KEY_PINBALL_BEST = "pinball_best"
        private const val KEY_MINI_APPS = "luna_mini_apps"
        private const val KEY_SELF_RULES = "luna_self_rules"
        private const val KEY_LAST_PROMPTED_APK_MS = "last_prompted_apk_ms"
        private const val KEY_LAST_PROMPTED_APK_SHA256 = "last_prompted_apk_sha256"
        private const val KEY_CAPABILITY_GAPS = "luna_capability_gaps"
    }
}
