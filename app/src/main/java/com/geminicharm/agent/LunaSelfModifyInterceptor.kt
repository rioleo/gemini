package com.geminicharm.agent

/**
 * General-purpose safety net that detects when Gemini Live mistakenly refuses a safe
 * self-modification, UI tweak, behavior change, or new-capability request instead of
 * delegating it to Antigravity (`self_modify = true`).
 *
 * Strictly ignores safety/policy refusals and purely external/non-app requests so only
 * genuine app/UI/behavior/capability requests auto-escalate to Antigravity.
 */
object LunaSelfModifyInterceptor {

    private val CAPABILITY_REFUSAL_RE = Regex(
        pattern = "\\b(" +
            "i cannot|i can't|i can not|i am unable to|i'm unable to|i am not able to|i'm not able to|" +
            "i don't have the ability|i do not have the ability|i don't have a way|i do not have a way|" +
            "i don't have access to|i do not have access to|i don't have a setting|i don't have an option|" +
            "i don't have the capability|not able to adjust|not able to change|not able to modify|" +
            "unable to adjust|unable to change|unable to modify|unable to resize|unable to add|" +
            "cannot adjust|can't adjust|cannot change|can't change|cannot modify|can't modify|" +
            "cannot resize|can't resize|cannot control|can't control|cannot alter|can't alter|" +
            "not possible for me to|no built-in way to|doesn't support changing|cannot directly" +
            ")\\b",
        option = RegexOption.IGNORE_CASE
    )

    private val SAFETY_REFUSAL_RE = Regex(
        pattern = "\\b(" +
            "safety|harmful|dangerous|illegal|unethical|policy|guidelines|malicious|" +
            "violence|weapon|self-harm|hate speech|explicit|cannot assist with that|cannot fulfill that request" +
            ")\\b",
        option = RegexOption.IGNORE_CASE
    )

    // General structural intent patterns for asking Luna to change its UI, behavior, controls, or capabilities
    private val SELF_CHANGE_STRUCTURE_RE = Regex(
        pattern = "\\b(" +
            "make it so|make your|make the|make yourself|change your|change how you|change the|" +
            "adjust your|adjust the|resize|enlarge|shrink|bigger|smaller|larger|twice as large|twice as big|" +
            "move the|reposition|align the|shift the|hide the|show the|remove the|add a|add an|" +
            "give yourself|teach yourself|upgrade yourself|redesign|modify your|modify the|update your|" +
            "customize|tweak|whenever i|when i shake|when i plug|when i flip|after \\d+\\s*(?:pm|am)|" +
            "turn on my flashlight|turn off my flashlight|toggle my flashlight|torch" +
            ")\\b",
        option = RegexOption.IGNORE_CASE
    )

    // App / UI / companion / device-capability nouns that confirm the request is about Luna or phone software
    private val APP_OR_DEVICE_TARGET_RE = Regex(
        pattern = "\\b(" +
            "transcript|caption|captions|font|text|size|layout|screen|ui|interface|button|icon|pill|bar|" +
            "slider|banner|hud|star|stars|starfield|cluster|background|backdrop|color|theme|glow|pulse|" +
            "animation|motion|speed|volume|audio|mic|microphone|ptt|voice|haptic|vibration|shake|gesture|" +
            "camera|flashlight|torch|clock|battery|charging|setting|settings|menu|drawer|mode|feature|" +
            "ability|capability|tool|behavior|response|reply|replies|sentence|sentences|app|luna|yourself|your" +
            ")\\b",
        option = RegexOption.IGNORE_CASE
    )

    fun isCapabilityRefusal(assistantReply: String): Boolean {
        if (assistantReply.isBlank()) return false
        if (SAFETY_REFUSAL_RE.containsMatchIn(assistantReply)) return false
        return CAPABILITY_REFUSAL_RE.containsMatchIn(assistantReply)
    }

    fun isGenericSelfModificationRequest(userRequest: String): Boolean {
        val clean = userRequest.trim()
        if (clean.length < 8) return false
        return SELF_CHANGE_STRUCTURE_RE.containsMatchIn(clean) &&
            APP_OR_DEVICE_TARGET_RE.containsMatchIn(clean)
    }

    fun shouldAutoEscalateRefusal(
        userRequest: String,
        assistantReply: String,
        alreadyDelegatedThisTurn: Boolean,
        bridgeConfigured: Boolean
    ): Boolean {
        if (!bridgeConfigured || alreadyDelegatedThisTurn) return false
        return isGenericSelfModificationRequest(userRequest) &&
            isCapabilityRefusal(assistantReply)
    }
}
