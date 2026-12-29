package com.geminicharm.context

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import java.util.concurrent.CopyOnWriteArrayList

data class CapturedNotification(
    val packageName: String,
    val title: String,
    val text: String,
    val timestampMs: Long
)

/**
 * Local in-memory ring buffer of recent device notifications so Gemini Luna
 * can answer "Did anyone text me?" or "Summarize my alerts" on demand.
 * Never persisted to disk or exposed to sandboxed Mini-Apps.
 */
class LunaNotificationListener : NotificationListenerService() {

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        if (sbn.packageName == packageName) return
        val extras = sbn.notification?.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val text = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
            ?: extras.getCharSequence(Notification.EXTRA_TEXT))?.toString()?.trim().orEmpty()
        if (title.isBlank() && text.isBlank()) return

        recent.add(
            0,
            CapturedNotification(
                packageName = sbn.packageName,
                title = title.take(100),
                text = text.take(260),
                timestampMs = sbn.postTime
            )
        )
        while (recent.size > MAX_ITEMS) {
            recent.removeAt(recent.lastIndex)
        }
    }

    companion object {
        private const val MAX_ITEMS = 25
        private val recent = CopyOnWriteArrayList<CapturedNotification>()

        fun getRecent(limit: Int = 12): List<CapturedNotification> =
            recent.take(limit.coerceIn(1, MAX_ITEMS))
    }
}
