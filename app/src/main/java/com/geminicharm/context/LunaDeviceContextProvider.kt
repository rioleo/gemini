package com.geminicharm.context

import android.Manifest
import android.accounts.AccountManager
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.CalendarContract
import android.provider.ContactsContract
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Reads live owner context from the Android device (Location, Calendar, Contacts,
 * Accounts, Device Hardware/Network, and Recent Notifications) when permissions are granted.
 * Strictly used by the primary Gemini Luna agent — never exposed to sandboxed Mini-Apps.
 */
class LunaDeviceContextProvider(private val context: Context) {

    @SuppressLint("MissingPermission")
    fun getLocationJson(): JSONObject {
        val fine = hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)
        val coarse = hasPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
        if (!fine && !coarse) {
            return JSONObject()
                .put("status", "permission_required")
                .put("message", "Location permission is not granted yet.")
        }

        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            ?: return JSONObject().put("status", "unavailable")

        val providers = listOf(
            LocationManager.FUSED_PROVIDER,
            LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER,
            LocationManager.PASSIVE_PROVIDER
        )
        var best: Location? = null
        for (p in providers) {
            val loc = runCatching { lm.getLastKnownLocation(p) }.getOrNull() ?: continue
            if (best == null || loc.time > best.time) {
                best = loc
            }
        }
        if (best == null) {
            return JSONObject()
                .put("status", "no_fix_yet")
                .put("message", "No cached GPS/network fix yet; step near a window or open Maps briefly.")
        }

        val addressText = runCatching {
            @Suppress("DEPRECATION")
            val list = Geocoder(context, Locale.getDefault()).getFromLocation(best.latitude, best.longitude, 1)
            val a = list?.firstOrNull()
            if (a != null) {
                listOfNotNull(a.featureName, a.thoroughfare, a.locality, a.adminArea, a.countryName)
                    .distinct()
                    .joinToString(", ")
            } else ""
        }.getOrDefault("")

        return JSONObject()
            .put("status", "ok")
            .put("latitude", best.latitude)
            .put("longitude", best.longitude)
            .put("accuracy_meters", best.accuracy.toDouble())
            .put("address", addressText)
            .put("provider", best.provider ?: "unknown")
    }

    fun getUpcomingCalendarJson(daysAhead: Int = 7): JSONObject {
        if (!hasPermission(Manifest.permission.READ_CALENDAR)) {
            return JSONObject()
                .put("status", "permission_required")
                .put("message", "Calendar permission is not granted yet.")
        }

        val now = System.currentTimeMillis()
        val end = now + daysAhead.coerceIn(1, 30) * 86_400_000L
        val events = JSONArray()
        val fmt = SimpleDateFormat("EEE MMM d, h:mm a", Locale.getDefault())

        runCatching {
            val uri = CalendarContract.Instances.CONTENT_URI.buildUpon()
                .appendPath(now.toString())
                .appendPath(end.toString())
                .build()
            val projection = arrayOf(
                CalendarContract.Instances.TITLE,
                CalendarContract.Instances.BEGIN,
                CalendarContract.Instances.END,
                CalendarContract.Instances.EVENT_LOCATION
            )
            context.contentResolver.query(
                uri,
                projection,
                null,
                null,
                "${CalendarContract.Instances.BEGIN} ASC"
            )?.use { cursor ->
                var count = 0
                while (cursor.moveToNext() && count < 15) {
                    val title = cursor.getString(0) ?: "(Untitled)"
                    val begin = cursor.getLong(1)
                    val endMs = cursor.getLong(2)
                    val loc = cursor.getString(3).orEmpty()
                    events.put(
                        JSONObject()
                            .put("title", title)
                            .put("start", fmt.format(Date(begin)))
                            .put("end", fmt.format(Date(endMs)))
                            .put("location", loc)
                    )
                    count++
                }
            }
        }

        return JSONObject()
            .put("status", "ok")
            .put("count", events.length())
            .put("events", events)
    }

    fun searchContactsJson(query: String): JSONObject {
        if (!hasPermission(Manifest.permission.READ_CONTACTS)) {
            return JSONObject()
                .put("status", "permission_required")
                .put("message", "Contacts permission is not granted yet.")
        }

        val clean = query.trim()
        val results = JSONArray()
        runCatching {
            val selection = if (clean.isNotBlank()) {
                "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?"
            } else null
            val args = if (clean.isNotBlank()) arrayOf("%$clean%") else null
            context.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(
                    ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                    ContactsContract.CommonDataKinds.Phone.NUMBER
                ),
                selection,
                args,
                "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} ASC"
            )?.use { cursor ->
                val seen = HashSet<String>()
                while (cursor.moveToNext() && results.length() < 12) {
                    val name = cursor.getString(0) ?: continue
                    val number = cursor.getString(1) ?: ""
                    val key = "$name|$number"
                    if (seen.add(key)) {
                        results.put(
                            JSONObject()
                                .put("name", name)
                                .put("phone", number)
                        )
                    }
                }
            }
        }

        return JSONObject()
            .put("status", "ok")
            .put("count", results.length())
            .put("contacts", results)
    }

    fun getRecentNotificationsJson(limit: Int = 10): JSONObject {
        val list = LunaNotificationListener.getRecent(limit)
        val fmt = SimpleDateFormat("h:mm a", Locale.getDefault())
        val arr = JSONArray()
        list.forEach { n ->
            arr.put(
                JSONObject()
                    .put("app", n.packageName.substringAfterLast('.'))
                    .put("title", n.title)
                    .put("text", n.text)
                    .put("time", fmt.format(Date(n.timestampMs)))
            )
        }
        return JSONObject()
            .put("status", "ok")
            .put("count", arr.length())
            .put("notifications", arr)
    }

    @SuppressLint("MissingPermission")
    fun getAccountAndDeviceInfoJson(batteryPercent: Int, isCharging: Boolean): JSONObject {
        // Account identifiers (names & types only — NEVER passwords or auth tokens)
        val accountsArr = JSONArray()
        runCatching {
            val am = AccountManager.get(context)
            am.accounts.forEach { acc ->
                accountsArr.put(
                    JSONObject()
                        .put("name", acc.name)
                        .put("type", acc.type)
                )
            }
        }

        // Network connectivity summary
        val networkType = runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val caps = cm.getNetworkCapabilities(cm.activeNetwork)
            when {
                caps == null -> "offline"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cellular"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_BLUETOOTH) -> "bluetooth"
                else -> "connected"
            }
        }.getOrDefault("unknown")

        // Free internal storage (GB)
        val freeStorageGb = runCatching {
            val stat = StatFs(Environment.getDataDirectory().path)
            val bytes = stat.availableBlocksLong * stat.blockSizeLong
            String.format(Locale.US, "%.1f GB", bytes / 1_073_741_824.0)
        }.getOrDefault("unknown")

        val timeFmt = SimpleDateFormat("EEEE, MMM d, yyyy h:mm a", Locale.getDefault())
        val ignoringBatteryOpt = runCatching {
            val pm = context.getSystemService(android.os.PowerManager::class.java)
            pm?.isIgnoringBatteryOptimizations(context.packageName) ?: false
        }.getOrDefault(false)

        return JSONObject()
            .put("device_manufacturer", Build.MANUFACTURER)
            .put("device_model", Build.MODEL)
            .put("android_version", Build.VERSION.RELEASE)
            .put("local_time", timeFmt.format(Date()))
            .put("timezone", TimeZone.getDefault().id)
            .put("battery_percent", batteryPercent)
            .put("is_charging", isCharging)
            .put("battery_unrestricted", ignoringBatteryOpt)
            .put("network", networkType)
            .put("free_storage", freeStorageGb)
            .put("accounts_count", accountsArr.length())
            .put("accounts", accountsArr)
    }

    /**
     * Compact live context snapshot injected at the start of every Gemini Live session
     * so Luna naturally knows your time, location, account owner, and next upcoming events.
     */
    fun buildCompactLiveContextSnapshot(batteryPercent: Int, isCharging: Boolean): String {
        val sb = StringBuilder()
        val timeFmt = SimpleDateFormat("EEE, MMM d, h:mm a", Locale.getDefault())
        sb.appendLine("- Time: ${timeFmt.format(Date())} (${TimeZone.getDefault().id})")
        sb.appendLine("- Device: ${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE}), Battery $batteryPercent%${if (isCharging) " (charging)" else ""}")

        val loc = getLocationJson()
        if (loc.optString("status") == "ok") {
            val addr = loc.optString("address").ifBlank {
                "${loc.optDouble("latitude")}, ${loc.optDouble("longitude")}"
            }
            sb.appendLine("- Current Location: $addr")
        }

        val info = getAccountAndDeviceInfoJson(batteryPercent, isCharging)
        val accs = info.optJSONArray("accounts")
        if (accs != null && accs.length() > 0) {
            val names = buildList {
                for (i in 0 until minOf(accs.length(), 4)) {
                    val o = accs.optJSONObject(i) ?: continue
                    add("${o.optString("name")} (${o.optString("type")})")
                }
            }
            sb.appendLine("- Device Accounts: ${names.joinToString(", ")}")
        }

        val cal = getUpcomingCalendarJson(daysAhead = 3)
        val events = cal.optJSONArray("events")
        if (events != null && events.length() > 0) {
            sb.appendLine("- Upcoming Calendar (next 3 days):")
            for (i in 0 until minOf(events.length(), 4)) {
                val e = events.optJSONObject(i) ?: continue
                sb.appendLine("  * ${e.optString("title")} at ${e.optString("start")}")
            }
        }

        return sb.toString().trim()
    }

    private fun hasPermission(permission: String): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
}
