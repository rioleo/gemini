package com.geminicharm.tools

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.view.KeyEvent
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale

/**
 * Executes real autonomous on-device Android actions for Gemini Luna:
 * launching installed apps, Google Maps navigation, LED flashlight torch,
 * media playback & volume controls, phone dial/SMS/email drafting, URLs, and clipboard.
 */
class LunaActionEngine(private val context: Context) {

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
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            return JSONObject().put("status", "launched").put("package", q)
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
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(launch)
                return JSONObject()
                    .put("status", "launched")
                    .put("app", best.loadLabel(pm).toString())
                    .put("package", pkg)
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
     * General-purpose Android Intent launcher for autonomous orchestration without custom glue.
     * Blocks destructive system intents (wipe, uninstall, factory reset).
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
        return runCatching {
            val intent = Intent(cleanAction).apply {
                if (dataUri.isNotBlank()) data = Uri.parse(dataUri.trim())
                if (packageName.isNotBlank()) setPackage(packageName.trim())
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            JSONObject().put("status", "sent").put("action", cleanAction)
        }.getOrElse { err ->
            JSONObject().put("status", "failed").put("message", err.message?.take(100) ?: "Intent failed")
        }
    }
}
