package com.geminicharm.assist

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService
import com.geminicharm.CharmActivity
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicReference

/**
 * In-process one-time cryptographic token proving a wake-and-listen intent
 * genuinely came from our OS-bound VoiceInteractionSession (Side Key),
 * preventing untrusted third-party apps from silently activating the mic.
 */
object CharmWakeToken {
    private val rng = SecureRandom()
    private val activeToken = AtomicReference<String?>(null)

    fun issue(): String {
        val bytes = ByteArray(16)
        rng.nextBytes(bytes)
        val hex = bytes.joinToString("") { "%02x".format(it) }
        activeToken.set(hex)
        return hex
    }

    fun consume(candidate: String?): Boolean {
        if (candidate.isNullOrBlank()) return false
        return activeToken.compareAndSet(candidate, null)
    }
}

/**
 * First-class Android Digital Assistant service so long-pressing the Samsung Side Key
 * (or any Android hardware assistant trigger) wakes Gemini Luna from anywhere —
 * even over the lock screen — and immediately starts listening.
 */
class CharmVoiceInteractionService : VoiceInteractionService()

class CharmVoiceInteractionSessionService : VoiceInteractionSessionService() {
    override fun onNewSession(args: Bundle?): VoiceInteractionSession {
        return CharmVoiceInteractionSession(this)
    }
}

class CharmVoiceInteractionSession(context: Context) : VoiceInteractionSession(context) {
    override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        val wakeToken = CharmWakeToken.issue()
        val launchIntent = Intent(context, CharmActivity::class.java).apply {
            action = CharmActivity.ACTION_WAKE_CHARM
            putExtra(CharmActivity.EXTRA_WAKE_TOKEN, wakeToken)
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP
            )
        }
        runCatching { context.startActivity(launchIntent) }
        finish()
    }
}
