package com.geminicharm.model

import androidx.compose.ui.graphics.Color
import com.geminicharm.safety.SafetyLevel
import java.util.UUID

enum class AvatarForm(val displayName: String, val tagline: String) {
    STARLIGHT_ORB("Lunar", "Obsidian lunar core"),
    CYBER_KITSUNE("Prism", "Faceted sentinel"),
    RETRO_BOT("Visor", "OLED hardware unit"),
    SPROUT_SPIRIT("Compass", "Celestial astrolabe"),
    ASTRAL_CAT("Monolith", "Minimalist optical lens")
}

enum class AvatarPalette(
    val displayName: String,
    val primary: Color,
    val secondary: Color,
    val glow: Color,
    val core: Color
) {
    GEMINI_SAPPHIRE(
        "Gemini Blue",
        Color(0xFF6B8CFF),
        Color(0xFF9E6BFF),
        Color(0xFF4285F4),
        Color(0xFFE6EEFF)
    ),
    NEBULA_VIOLET(
        "Nebula",
        Color(0xFFB37BFF),
        Color(0xFFFF6EC7),
        Color(0xFF8C52FF),
        Color(0xFFF7E8FF)
    ),
    MINT_AURORA(
        "Aurora",
        Color(0xFF3BF0C5),
        Color(0xFF38B6FF),
        Color(0xFF00D9A5),
        Color(0xFFE3FFF8)
    ),
    ROSE_QUARTZ(
        "Sakura",
        Color(0xFFFF78A8),
        Color(0xFFFFB26B),
        Color(0xFFFF4D8D),
        Color(0xFFFFEDF4)
    ),
    SOLAR_AMBER(
        "Solstice",
        Color(0xFFFFB84D),
        Color(0xFFFF6B57),
        Color(0xFFFF9800),
        Color(0xFFFFF5E1)
    )
}

enum class AvatarAccessory(val displayName: String) {
    NONE("Clean"),
    SPARKLE_HALO("Orbital Ring"),
    STAR_GLASSES("HUD Visor"),
    CYBER_HEADPHONES("Comms Rig"),
    ROYAL_CROWN("Apex Crest")
}

enum class AvatarMood {
    CALM,
    HAPPY,
    EXCITED,
    LISTENING,
    SPEAKING,
    THINKING,
    LOVE,
    SURPRISED,
    SLEEPY,
    DIZZY,
    CHARGING,
    PROUD,
    CURIOUS
}

enum class CharmVoice(val apiName: String, val description: String) {
    AOEDE("Aoede", "Warm & breezy"),
    PUCK("Puck", "Upbeat & playful"),
    KORE("Kore", "Crisp & calm"),
    CHARON("Charon", "Deep & grounded"),
    FENRIR("Fenrir", "Bold & energetic"),
    ZEPHYR("Zephyr", "Bright & friendly"),
    LEDA("Leda", "Gentle & expressive"),
    ORUS("Orus", "Steady & clear")
}

enum class LiveConnectionState {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
    ERROR
}

enum class AgentRunStatus {
    RUNNING,
    COMPLETED,
    FAILED,
    CANCELLED
}

data class AgentStepLog(
    val summary: String,
    val timestampMs: Long = System.currentTimeMillis()
)

data class AgentRun(
    val id: String = UUID.randomUUID().toString(),
    val goal: String,
    val role: String = "Lead Orchestrator",
    val status: AgentRunStatus = AgentRunStatus.RUNNING,
    val steps: List<AgentStepLog> = emptyList(),
    val finalSummary: String = "",
    val startedAtMs: Long = System.currentTimeMillis(),
    val completedAtMs: Long? = null
)

data class LunaSelfRule(
    val id: String = UUID.randomUUID().toString(),
    val rule: String,
    val createdAtMs: Long = System.currentTimeMillis()
)

enum class CapabilityGapCategory(val label: String) {
    FAILED_TOOL("Failed Tool"),
    MISSING_TOOL("Missing Tool"),
    INCOMPLETE_DATA("Incomplete Data"),
    LOGIC_GAP("Logic Gap"),
    USER_CORRECTION("User Feedback")
}

enum class CapabilityGapStatus {
    OPEN,
    EVOLVING,
    RESOLVED
}

data class LunaCapabilityGap(
    val id: String = UUID.randomUUID().toString(),
    val category: CapabilityGapCategory = CapabilityGapCategory.FAILED_TOOL,
    val userRequest: String = "",
    val summary: String,
    val toolName: String = "",
    val errorDetail: String = "",
    val status: CapabilityGapStatus = CapabilityGapStatus.OPEN,
    val createdAtMs: Long = System.currentTimeMillis(),
    val resolvedAtMs: Long? = null
)

data class CharmPersona(
    val name: String = "Luna",
    val form: AvatarForm = AvatarForm.STARLIGHT_ORB,
    val palette: AvatarPalette = AvatarPalette.GEMINI_SAPPHIRE,
    val accessory: AvatarAccessory = AvatarAccessory.NONE,
    val voice: CharmVoice = CharmVoice.KORE,
    val customPrompt: String = "Candid, grounded, realist autonomous AI agent. Zero sycophancy or flattery. Push back concisely when an idea has flaws, state trade-offs plainly, and execute reversible actions proactively."
)

data class ChatMessage(
    val id: String = UUID.randomUUID().toString(),
    val isUser: Boolean,
    val text: String,
    val timestampMs: Long = System.currentTimeMillis(),
    val toolBadge: String? = null
)

data class CharmTask(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val dueHint: String = "",
    val category: String = "Errand",
    val completed: Boolean = false,
    val createdAtMs: Long = System.currentTimeMillis()
)

data class MemoryFact(
    val key: String,
    val value: String,
    val updatedAtMs: Long = System.currentTimeMillis()
)

data class MotionState(
    val gravityX: Float = 0f,
    val gravityY: Float = 9.8f,
    val isUpsideDown: Boolean = false,
    val shakeIntensity: Float = 0f,
    val isCharging: Boolean = false,
    val batteryPercent: Int = 100
)

/**
 * Normalized front-camera face position in screen coordinates:
 * - x in [-1f, +1f]: -1 = left edge of device, +1 = right edge of device (mirrored for user)
 * - y in [-1f, +1f]: -1 = top of device, +1 = bottom of device
 * - scale in [0f, 1f]: relative face width in frame (proximity cue)
 */
data class FaceGazeState(
    val x: Float = 0f,
    val y: Float = 0f,
    val scale: Float = 0f,
    val detected: Boolean = false,
    val lastSeenMs: Long = 0L
)

data class LunaMiniApp(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val iconEmoji: String = "✨",
    val summary: String,
    val usesCamera: Boolean = false,
    val htmlCode: String,
    val createdAtMs: Long = System.currentTimeMillis(),
    val isBuiltInSample: Boolean = false
)

data class PendingApkUpdate(
    val updatedMs: Long = 0L,
    val sha256: String = "",
    val downloadedFilePath: String? = null,
    val needsInstallPermission: Boolean = false,
    val awaitIdleToPrompt: Boolean = false
)

data class CharmConfig(
    val apiKey: String = "",
    val liveModel: String = "gemini-live-1",
    val textModel: String = "gemini-3.8-flash",
    val googleOAuthClientId: String = "",
    val googleAccessToken: String = "",
    val googleRefreshToken: String = "",
    val googleTokenExpiresAtMs: Long = 0L,
    val googleAccountEmail: String = "",
    val antigravityBridgeUrl: String = "",
    val antigravityBridgeToken: String = "",
    val charmBezelMode: Boolean = false,
    val biometricLockEnabled: Boolean = false,
    val volumeButtonPtt: Boolean = false,
    val hapticsEnabled: Boolean = true,
    val faceTrackingEnabled: Boolean = true,
    val safetyLevel: SafetyLevel = SafetyLevel.STANDARD,
    val personalContextEnabled: Boolean = true
) {
    val isGoogleConnected: Boolean
        get() = googleAccessToken.isNotBlank() || googleRefreshToken.isNotBlank()
}
