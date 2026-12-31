package com.geminicharm.tools

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import android.view.KeyEvent
import org.json.JSONArray
import org.json.JSONObject
import java.lang.ref.WeakReference
import java.net.URLEncoder
import java.util.Locale

data class SettingsResolutionPlan(
    val canonicalSection: String,
    val actions: List<String>,
    val perAppActions: Set<String> = emptySet()
)

/**
 * Executes real autonomous on-device Android actions for Gemini Luna:
 * launching installed apps, opening OS/app system settings reliably with fallback chains,
 * Google Maps navigation, LED flashlight torch, media playback & volume controls,
 * phone dial/SMS/email drafting, URLs, and clipboard.
 */
class LunaActionEngine(private val context: Context) {

    @Volatile
    private var foregroundActivityRef: WeakReference<Activity>? = null

    fun attachForegroundActivity(activity: Activity?) {
        foregroundActivityRef = activity?.let { WeakReference(it) }
    }

    private fun startActivityReliably(intent: Intent): Boolean {
        val act = foregroundActivityRef?.get()?.takeIf { !it.isFinishing && !it.isDestroyed }
        if (act != null) {
            val launchedFromActivity = runCatching {
                act.startActivity(Intent(intent))
                true
            }.getOrDefault(false)
            if (launchedFromActivity) return true
        }
        return runCatching {
            val appIntent = Intent(intent).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(appIntent)
            true
        }.getOrDefault(false)
    }

    private fun resolvePackageNameOrNull(rawAppOrPkg: String): String? {
        val clean = rawAppOrPkg.trim()
        if (clean.isBlank()) return null
        if (clean == context.packageName) return clean
        val pm = context.packageManager
        if (clean.contains('.') && !clean.contains(' ') && pm.getLaunchIntentForPackage(clean) != null) {
            return clean
        }
        val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = pm.queryIntentActivities(main, 0)
        val lower = clean.lowercase(Locale.US)
        val best = resolved.firstOrNull { it.loadLabel(pm).toString().equals(clean, ignoreCase = true) }
            ?: resolved.firstOrNull { it.loadLabel(pm).toString().lowercase(Locale.US).contains(lower) }
            ?: resolved.firstOrNull { it.activityInfo.packageName.lowercase(Locale.US).contains(lower) }
        return best?.activityInfo?.packageName
    }

    fun isIgnoringBatteryOptimizations(targetPackage: String = context.packageName): Boolean {
        val pm = context.getSystemService(PowerManager::class.java) ?: return false
        return runCatching { pm.isIgnoringBatteryOptimizations(targetPackage) }.getOrDefault(false)
    }

    fun listInstalledApps(query: String = ""): JSONObject {
        val pm = context.packageManager
        val launchIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(launchIntent, 0)
        val q = query.trim().lowercase(Locale.US)
        val out = JSONArray()
        apps.sortedBy { it.loadLabel(pm).toString().lowercase(Locale.US) }.forEach { ri ->
            val label = ri.loadLabel(pm).toString()
            val pkg = ri.activityInfo.packageName
            if (q.isBlank() || label.lowercase(Locale.US).contains(q) || pkg.lowercase(Locale.US).contains(q)) {
                if (out.length() < 35) {
                    out.put(JSONObject().put("name", label).put("package", pkg))
                }
            }
        }
        return JSONObject().put("status", "ok").put("count", out.length()).put("apps", out)
    }

    fun openApp(appQuery: String): JSONObject {
        val q = appQuery.trim()
        if (q.isBlank()) return JSONObject().put("status", "error").put("message", "Empty app name")
        val pm = context.packageManager

        // 1. Direct package match
        pm.getLaunchIntentForPackage(q)?.let { intent ->
            if (startActivityReliably(intent)) {
                return JSONObject().put("status", "launched").put("package", q)
            }
        }

        // 2. Fuzzy match by launcher label
        val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = pm.queryIntentActivities(main, 0)
        val lower = q.lowercase(Locale.US)
        val best = resolved.firstOrNull { it.loadLabel(pm).toString().equals(q, ignoreCase = true) }
            ?: resolved.firstOrNull { it.loadLabel(pm).toString().lowercase(Locale.US).contains(lower) }
            ?: resolved.firstOrNull { it.activityInfo.packageName.lowercase(Locale.US).contains(lower) }

        if (best != null) {
            val pkg = best.activityInfo.packageName
            val launch = pm.getLaunchIntentForPackage(pkg)
            if (launch != null && startActivityReliably(launch)) {
                return JSONObject()
                    .put("status", "launched")
                    .put("app", best.loadLabel(pm).toString())
                    .put("package", pkg)
            }
        }

        if (lower.contains("setting")) {
            val settingsRes = openSystemSettings(section = lower)
            if (settingsRes.optString("status").startsWith("opened")) {
                return settingsRes
            }
        }

        return JSONObject()
            .put("status", "not_found")
            .put("message", "No installed app matched '$q'.")
    }

    fun navigateTo(destination: String, mode: String = "d"): JSONObject {
        val dest = destination.trim()
        if (dest.isBlank()) return JSONObject().put("status", "error").put("message", "Empty destination")
        val encoded = URLEncoder.encode(dest, "UTF-8")
        val travelMode = when (mode.lowercase(Locale.US)) {
            "walk", "walking", "w" -> "w"
            "bike", "bicycling", "b" -> "b"
            "transit", "t" -> "r"
            else -> "d"
        }
        val uri = Uri.parse("google.navigation:q=$encoded&mode=$travelMode")
        val ok = runCatching {
            val intent = Intent(Intent.ACTION_VIEW, uri).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        }.getOrElse {
            runCatching {
                val fallback = Intent(
                    Intent.ACTION_VIEW,
                    Uri.parse("geo:0,0?q=$encoded")
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(fallback)
                true
            }.getOrDefault(false)
        }
        return JSONObject().put("status", if (ok) "started" else "failed").put("destination", dest)
    }

    fun toggleFlashlight(enabled: Boolean): JSONObject {
        return runCatching {
            val cm = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val cameraId = cm.cameraIdList.firstOrNull { id ->
                val chars = cm.getCameraCharacteristics(id)
                val hasFlash = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
                val facing = chars.get(CameraCharacteristics.LENS_FACING)
                hasFlash && facing == CameraCharacteristics.LENS_FACING_BACK
            } ?: cm.cameraIdList.firstOrNull { id ->
                cm.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            } ?: return JSONObject().put("status", "unavailable").put("message", "No camera flash found")

            cm.setTorchMode(cameraId, enabled)
            JSONObject().put("status", "ok").put("flashlight", enabled)
        }.getOrElse { err ->
            JSONObject().put("status", "error").put("message", err.message?.take(100) ?: "Torch error")
        }
    }

    fun controlMedia(command: String): JSONObject {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val cmd = command.trim().lowercase(Locale.US)
        when (cmd) {
            "volume_up", "louder" -> {
                am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
                return JSONObject().put("status", "ok").put("command", "volume_up")
            }
            "volume_down", "quieter" -> {
                am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
                return JSONObject().put("status", "ok").put("command", "volume_down")
            }
            "mute" -> {
                am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, AudioManager.FLAG_SHOW_UI)
                return JSONObject().put("status", "ok").put("command", "mute")
            }
            "unmute" -> {
                am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, AudioManager.FLAG_SHOW_UI)
                return JSONObject().put("status", "ok").put("command", "unmute")
            }
        }

        val keyCode = when (cmd) {
            "play" -> KeyEvent.KEYCODE_MEDIA_PLAY
            "pause" -> KeyEvent.KEYCODE_MEDIA_PAUSE
            "play_pause", "toggle" -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
            "next", "skip" -> KeyEvent.KEYCODE_MEDIA_NEXT
            "previous", "prev", "back" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
            "stop" -> KeyEvent.KEYCODE_MEDIA_STOP
            else -> return JSONObject().put("status", "unknown_command").put("command", cmd)
        }
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
        return JSONObject().put("status", "ok").put("command", cmd)
    }

    fun draftSms(phoneNumber: String, message: String): JSONObject {
        val clean = phoneNumber.trim()
        if (clean.isBlank()) return JSONObject().put("status", "error").put("message", "No phone number")
        val ok = runCatching {
            val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:${Uri.encode(clean)}")).apply {
                putExtra("sms_body", message)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        }.getOrDefault(false)
        return JSONObject().put("status", if (ok) "opened_composer" else "failed").put("to", clean)
    }

    fun dialPhone(phoneNumber: String): JSONObject {
        val clean = phoneNumber.trim()
        if (clean.isBlank()) return JSONObject().put("status", "error").put("message", "No phone number")
        val ok = runCatching {
            val intent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:${Uri.encode(clean)}")).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        }.getOrDefault(false)
        return JSONObject().put("status", if (ok) "dialer_opened" else "failed").put("number", clean)
    }

    fun composeEmail(to: String, subject: String, body: String): JSONObject {
        val ok = runCatching {
            val intent = Intent(Intent.ACTION_SENDTO).apply {
                data = Uri.parse("mailto:")
                if (to.isNotBlank()) putExtra(Intent.EXTRA_EMAIL, arrayOf(to.trim()))
                if (subject.isNotBlank()) putExtra(Intent.EXTRA_SUBJECT, subject)
                if (body.isNotBlank()) putExtra(Intent.EXTRA_TEXT, body)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        }.getOrDefault(false)
        return JSONObject().put("status", if (ok) "composer_opened" else "failed").put("to", to)
    }

    fun openUrl(url: String): JSONObject {
        val clean = url.trim()
        if (!clean.startsWith("https://") && !clean.startsWith("http://")) {
            return JSONObject().put("status", "blocked").put("message", "Only http(s) URLs are allowed.")
        }
        val ok = runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(clean)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        }.getOrDefault(false)
        return JSONObject().put("status", if (ok) "opened" else "failed").put("url", clean)
    }

    fun copyToClipboard(text: String): JSONObject {
        val cm = context.getSystemService(ClipboardManager::class.java)
            ?: return JSONObject().put("status", "unavailable")
        cm.setPrimaryClip(ClipData.newPlainText("Gemini Luna", text))
        return JSONObject().put("status", "copied").put("length", text.length)
    }

    /**
     * Reliably opens Android OS or app-specific system settings with automatic package-URI wiring,
     * foreground-Activity launch preference, and multi-step OEM fallback chains.
     */
    fun openSystemSettings(section: String = "general", appPackage: String = ""): JSONObject {
        val requested = section.trim().ifBlank { "general" }
        val targetPkg = resolvePackageNameOrNull(appPackage) ?: context.packageName
        val plan = resolveSettingsPlan(requested)
        val isTargetUnrestricted = isIgnoringBatteryOptimizations(targetPkg)

        val orderedActions = if (plan.canonicalSection == "app_battery") {
            if (targetPkg == context.packageName && !isTargetUnrestricted) {
                plan.actions
            } else {
                // Already unrestricted or inspecting another app: open App Info / Battery Optimization list
                plan.actions.filterNot { it == Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS }
            }
        } else {
            plan.actions
        }

        val pm = context.packageManager
        for (action in orderedActions) {
            val intent = buildSettingsIntent(action, targetPkg, plan.perAppActions)
            if (intent.resolveActivity(pm) != null && startActivityReliably(intent)) {
                return JSONObject()
                    .put("status", "opened")
                    .put("section", plan.canonicalSection)
                    .put("resolved_action", action)
                    .put("target_package", targetPkg)
                    .put("battery_unrestricted", isTargetUnrestricted)
            }
        }

        // Last-resort direct launch of Settings root or launcher Settings app
        val rootIntent = Intent(Settings.ACTION_SETTINGS)
        if (startActivityReliably(rootIntent)) {
            return JSONObject()
                .put("status", "opened_fallback")
                .put("section", plan.canonicalSection)
                .put("resolved_action", Settings.ACTION_SETTINGS)
                .put("target_package", targetPkg)
                .put("battery_unrestricted", isTargetUnrestricted)
        }

        return JSONObject()
            .put("status", "failed")
            .put("section", plan.canonicalSection)
            .put("message", "Could not resolve or launch Android Settings for '$requested'.")
    }

    private fun buildSettingsIntent(
        action: String,
        targetPackage: String,
        perAppActions: Set<String>
    ): Intent {
        return Intent(action).apply {
            if (action == Settings.ACTION_APP_NOTIFICATION_SETTINGS) {
                putExtra(Settings.EXTRA_APP_PACKAGE, targetPackage)
            } else if (action in perAppActions || action in URI_PACKAGE_SETTINGS_ACTIONS) {
                data = Uri.fromParts("package", targetPackage, null)
            }
        }
    }

    /**
     * General-purpose Android Intent launcher for autonomous orchestration without custom glue.
     * Blocks destructive system intents (wipe, uninstall, factory reset) and repairs common
     * `android.settings.*` mistakes (missing package URI or mis-targeted `setPackage`).
     */
    fun sendAndroidIntent(action: String, dataUri: String = "", packageName: String = ""): JSONObject {
        val cleanAction = action.trim()
        if (cleanAction.isBlank()) {
            return JSONObject().put("status", "error").put("message", "Empty action")
        }
        val lower = cleanAction.lowercase(Locale.US)
        val blocked = listOf("delete", "uninstall", "wipe", "factory_reset", "master_clear", "shutdown", "reboot")
        if (blocked.any { lower.contains(it) }) {
            return JSONObject().put("status", "blocked").put("message", "Destructive system intent blocked by Safety Shield.")
        }

        val cleanPkg = packageName.trim()
        val cleanUri = dataUri.trim()
        val isSettingsAction = cleanAction.startsWith("android.settings.") ||
            cleanAction == Intent.ACTION_POWER_USAGE_SUMMARY
        val isSettingsHostPkg = cleanPkg.contains("settings", ignoreCase = true)

        val effectiveTargetPkg = when {
            cleanUri.startsWith("package:") -> cleanUri.removePrefix("package:").trim()
            cleanPkg.isNotBlank() && !isSettingsHostPkg -> resolvePackageNameOrNull(cleanPkg) ?: cleanPkg
            else -> context.packageName
        }

        val intent = Intent(cleanAction).apply {
            when {
                cleanUri.isNotBlank() -> data = Uri.parse(cleanUri)
                cleanAction == Settings.ACTION_APP_NOTIFICATION_SETTINGS ->
                    putExtra(Settings.EXTRA_APP_PACKAGE, effectiveTargetPkg)
                cleanAction in URI_PACKAGE_SETTINGS_ACTIONS ->
                    data = Uri.fromParts("package", effectiveTargetPkg, null)
            }
            // Never setPackage(targetApp) on an OS settings intent — that prevents Android Settings from resolving it
            if (cleanPkg.isNotBlank() && (!isSettingsAction || isSettingsHostPkg)) {
                setPackage(cleanPkg)
            }
        }

        if (intent.resolveActivity(context.packageManager) != null && startActivityReliably(intent)) {
            return JSONObject()
                .put("status", "sent")
                .put("action", cleanAction)
                .apply {
                    if (isSettingsAction) put("target_package", effectiveTargetPkg)
                }
        }

        // If a settings-like action failed to resolve, automatically route through openSystemSettings fallbacks
        if (isSettingsAction || lower.contains("setting") || lower.contains("battery") || lower.contains("power")) {
            val fallback = openSystemSettings(section = cleanAction, appPackage = effectiveTargetPkg)
            if (fallback.optString("status").startsWith("opened")) {
                return fallback
            }
        }

        return JSONObject()
            .put("status", "failed")
            .put("action", cleanAction)
            .put("message", "No Android Activity resolved for '$cleanAction'.")
    }

    companion object {
        private val URI_PACKAGE_SETTINGS_ACTIONS = setOf(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS
        )

        fun resolveSettingsPlan(rawSection: String): SettingsResolutionPlan {
            val s = rawSection.trim().lowercase(Locale.US)
                .removePrefix("android.settings.")
                .replace('-', '_')
                .replace(' ', '_')

            return when {
                s.contains("app_battery") || s.contains("battery_opt") || s.contains("ignore_battery") ||
                    s.contains("unrestricted") || s.contains("power_saving") || s.contains("background_restriction") ->
                    SettingsResolutionPlan(
                        canonicalSection = "app_battery",
                        actions = listOf(
                            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS,
                            Intent.ACTION_POWER_USAGE_SUMMARY,
                            Settings.ACTION_SETTINGS
                        ),
                        perAppActions = setOf(
                            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS
                        )
                    )

                s.contains("app_info") || s.contains("app_detail") || s.contains("app_setting") ||
                    s.contains("application_detail") || s.contains("permission") ->
                    SettingsResolutionPlan(
                        canonicalSection = "app_info",
                        actions = listOf(
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS,
                            Settings.ACTION_SETTINGS
                        ),
                        perAppActions = setOf(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                    )

                s.contains("battery") || s.contains("power") ->
                    SettingsResolutionPlan(
                        canonicalSection = "battery",
                        actions = listOf(
                            Intent.ACTION_POWER_USAGE_SUMMARY,
                            Settings.ACTION_BATTERY_SAVER_SETTINGS,
                            Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS,
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Settings.ACTION_SETTINGS
                        ),
                        perAppActions = setOf(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                    )

                s.contains("sound") || s.contains("audio") || s.contains("volume") || s.contains("media") ->
                    SettingsResolutionPlan(
                        canonicalSection = "sound",
                        actions = listOf(Settings.ACTION_SOUND_SETTINGS, Settings.ACTION_SETTINGS)
                    )

                s.contains("wifi") || s.contains("wi_fi") || s.contains("network") || s.contains("internet") ->
                    SettingsResolutionPlan(
                        canonicalSection = "wifi",
                        actions = listOf(
                            Settings.ACTION_WIFI_SETTINGS,
                            Settings.ACTION_WIRELESS_SETTINGS,
                            Settings.ACTION_SETTINGS
                        )
                    )

                s.contains("bluetooth") ->
                    SettingsResolutionPlan(
                        canonicalSection = "bluetooth",
                        actions = listOf(Settings.ACTION_BLUETOOTH_SETTINGS, Settings.ACTION_SETTINGS)
                    )

                s.contains("display") || s.contains("screen") || s.contains("brightness") ->
                    SettingsResolutionPlan(
                        canonicalSection = "display",
                        actions = listOf(Settings.ACTION_DISPLAY_SETTINGS, Settings.ACTION_SETTINGS)
                    )

                s.contains("notif") ->
                    SettingsResolutionPlan(
                        canonicalSection = "notifications",
                        actions = listOf(
                            Settings.ACTION_APP_NOTIFICATION_SETTINGS,
                            Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS,
                            Settings.ACTION_SETTINGS
                        ),
                        perAppActions = setOf(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    )

                s.contains("accessib") ->
                    SettingsResolutionPlan(
                        canonicalSection = "accessibility",
                        actions = listOf(Settings.ACTION_ACCESSIBILITY_SETTINGS, Settings.ACTION_SETTINGS)
                    )

                s.contains("assist") || s.contains("voice_input") || s.contains("side_key") ->
                    SettingsResolutionPlan(
                        canonicalSection = "assistant",
                        actions = listOf(Settings.ACTION_VOICE_INPUT_SETTINGS, Settings.ACTION_SETTINGS)
                    )

                s.contains("unknown_source") || s.contains("unknown_app") ||
                    s.contains("manage_unknown") || s.contains("install_unknown") ->
                    SettingsResolutionPlan(
                        canonicalSection = "unknown_sources",
                        actions = listOf(
                            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Settings.ACTION_SETTINGS
                        ),
                        perAppActions = setOf(
                            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS
                        )
                    )

                s.contains("locat") || s.contains("gps") ->
                    SettingsResolutionPlan(
                        canonicalSection = "location",
                        actions = listOf(Settings.ACTION_LOCATION_SOURCE_SETTINGS, Settings.ACTION_SETTINGS)
                    )

                s.contains("privac") ->
                    SettingsResolutionPlan(
                        canonicalSection = "privacy",
                        actions = listOf(Settings.ACTION_PRIVACY_SETTINGS, Settings.ACTION_SETTINGS)
                    )

                s.contains("secur") || s.contains("biometric") ->
                    SettingsResolutionPlan(
                        canonicalSection = "security",
                        actions = listOf(Settings.ACTION_SECURITY_SETTINGS, Settings.ACTION_SETTINGS)
                    )

                s.contains("apps") || s.contains("application") ->
                    SettingsResolutionPlan(
                        canonicalSection = "apps",
                        actions = listOf(
                            Settings.ACTION_APPLICATION_SETTINGS,
                            Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS,
                            Settings.ACTION_SETTINGS
                        )
                    )

                else ->
                    SettingsResolutionPlan(
                        canonicalSection = "general",
                        actions = listOf(Settings.ACTION_SETTINGS)
                    )
            }
        }
    }
}
