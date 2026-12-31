package com.geminicharm.agent

/**
 * Deterministic token-saving and anti-race gate for multimodal Antigravity delegations.
 *
 * 1. Prevents double-answer race conditions when Gemini Live's camera is already active
 *    (e.g., user points camera at food and asks "what am I making?" — Gemini Live already
 *    sees the live video feed and must answer locally instead of also firing Antigravity).
 * 2. Ensures Luna NEVER wastes upload bandwidth or Antigravity multimodal tokens by attaching
 *    raw audio WAVs, camera photos, or video clips unless the user's request explicitly needs them.
 */
data class ResolvedMediaAttachment(
    val attachAudio: Boolean,
    val ambientAudioSeconds: Int,
    val isSongAudio: Boolean = false,
    val attachPhoto: Boolean,
    val attachVideo: Boolean,
    val videoSeconds: Int
) {
    val hasAnyMedia: Boolean
        get() = attachAudio || attachPhoto || attachVideo
}

object LunaMediaIntentGate {

    private const val DEFAULT_SONG_SECONDS = 18
    private const val RETRY_SONG_SECONDS = 24
    private const val MIN_SONG_SECONDS = 15
    private const val MAX_SONG_SECONDS = 28

    private const val DEFAULT_NON_SONG_SECONDS = 5
    private const val RETRY_NON_SONG_SECONDS = 8
    private const val MIN_NON_SONG_SECONDS = 4
    private const val MAX_NON_SONG_SECONDS = 10

    private val AUDIO_KEYWORDS = Regex(
        pattern = "\\b(" +
            "audio|sound|sounds|noise|noises|hear|hearing|heard|listen|listening|" +
            "music|musical|song|songs|tune|tunes|melody|melodies|lyrics|lyric|" +
            "rhythm|chord|chords|sing|singing|sang|hum|humming|whistle|whistling|" +
            "album|symphony|shazam|ringtone|chime|beep|beeping|siren|birdsong|" +
            "audio recording|voice recording|audio clip|music track|audio track|" +
            "what's playing|what is playing|playing right now|who sings|what artist|what band|" +
            "chorus|verse|beat|guitar|piano|spotify|radio" +
            ")\\b",
        option = RegexOption.IGNORE_CASE
    )

    private val SONG_OR_MUSIC_KEYWORDS = Regex(
        pattern = "\\b(" +
            "music|musical|song|songs|tune|tunes|melody|melodies|lyrics|lyric|" +
            "rhythm|chord|chords|sing|singing|sang|hum|humming|whistle|whistling|" +
            "album|symphony|shazam|music track|audio track|" +
            "what's playing|what is playing|playing right now|who sings|what artist|what band|" +
            "chorus|verse|beat|guitar|piano|spotify|radio" +
            ")\\b",
        option = RegexOption.IGNORE_CASE
    )

    private val AUDIO_RETRY_OR_EXTEND_KEYWORDS = Regex(
        pattern = "\\b(" +
            "try again|listen again|re-listen|hear it|hear now|what about now|how about now|" +
            "still playing|clearer|longer|too short|couldn't identify|could not identify|" +
            "more of|listen longer|record longer|extended" +
            ")\\b",
        option = RegexOption.IGNORE_CASE
    )

    private val VIDEO_KEYWORDS = Regex(
        pattern = "\\b(" +
            "video|videos|video clip|short clip|clips|footage|film|filming|" +
            "motion|moving|movement|movements|gesture|gestures|form check|" +
            "demonstrate|demonstrating|record a video|short video|watch me|watch this|" +
            "record this|recording this" +
            ")\\b",
        option = RegexOption.IGNORE_CASE
    )

    private val PHOTO_KEYWORDS = Regex(
        pattern = "\\b(" +
            "photo|photos|photograph|picture|pictures|pic|pics|image|images|" +
            "snapshot|camera|seeing|visually|visual|" +
            "look at|looking at|what do you see|can you see this|do you see|" +
            "show you|showing you|in front of me|what am i holding|holding this|" +
            "pointing at|point at|read this|scan this|identify this|" +
            "what does this look like|what am i looking at|what's in front|what is in front|" +
            "what color is this|barcode|qr code" +
            ")\\b",
        option = RegexOption.IGNORE_CASE
    )

    // Deictic / present-scene cues that refer to what is physically in front of an OPEN camera
    private val LIVE_CAMERA_SCENE_CUES = Regex(
        pattern = "\\b(" +
            "this|that|here|these|those|making|cooking|baking|eating|drinking|holding|" +
            "wearing|building|drawing|painting|pointing|front of me|on the stove|on the table|in my hand" +
            ")\\b",
        option = RegexOption.IGNORE_CASE
    )

    // Explicit signals that the user genuinely needs remote desktop/MCP/Workspace/coding help
    private val EXPLICIT_REMOTE_ESCALATION_CUES = Regex(
        pattern = "\\b(" +
            "antigravity|gmail|email|emails|inbox|calendar|schedule|drive|google doc|google docs|" +
            "sheet|sheets|slides|slack|notion|linear|github|git|repo|code|codebase|kotlin|android|apk|" +
            "plugin|install|browser|website|order|buy|book|reservation|save to|add to|send to|" +
            "search online|look up online|web search|research|compare prices|file|folder|terminal|desktop" +
            ")\\b",
        option = RegexOption.IGNORE_CASE
    )

    private val NON_VISUAL_TASK_KEYWORDS = Regex(
        pattern = "\\b(calendar|email|gmail|inbox|thursday|friday|monday|tuesday|wednesday|schedule|apk|gradle|codebase)\\b",
        option = RegexOption.IGNORE_CASE
    )

    fun mentionsAudioIntent(text: String): Boolean {
        if (text.isBlank()) return false
        return AUDIO_KEYWORDS.containsMatchIn(text)
    }

    fun mentionsSongIntent(text: String): Boolean {
        if (text.isBlank()) return false
        return SONG_OR_MUSIC_KEYWORDS.containsMatchIn(text)
    }

    fun mentionsVideoIntent(text: String): Boolean {
        if (text.isBlank()) return false
        return VIDEO_KEYWORDS.containsMatchIn(text)
    }

    fun mentionsPhotoIntent(text: String): Boolean {
        if (text.isBlank()) return false
        return PHOTO_KEYWORDS.containsMatchIn(text)
    }

    /**
     * Returns true when live camera vision is already open and streaming to Gemini Live AND the
     * user's query is an immediate visual/scene question (e.g. "can you tell me what I'm making?")
     * that does NOT require remote Antigravity tools, Workspace, coding, or audio identification.
     *
     * Blocking redundant Antigravity delegation in this case eliminates the double-answer race
     * condition (where Gemini Live answers from the camera while Antigravity guesses from workspace files).
     */
    fun shouldHandleLocallyWithLiveVision(
        userMessage: String,
        goal: String,
        selfModify: Boolean,
        hasLiveCameraOpen: Boolean,
        requestedAudio: Boolean,
        requestedVideo: Boolean
    ): Boolean {
        if (!hasLiveCameraOpen || selfModify) return false
        val combined = "$userMessage $goal".trim()
        if (combined.isBlank()) return false
        if (EXPLICIT_REMOTE_ESCALATION_CUES.containsMatchIn(combined)) return false
        if (requestedAudio && mentionsAudioIntent(combined)) return false
        if (requestedVideo && mentionsVideoIntent(combined)) return false
        return mentionsPhotoIntent(combined) || LIVE_CAMERA_SCENE_CUES.containsMatchIn(combined)
    }

    /**
     * Resolves which media modalities should actually be captured and transmitted.
     * Even if the LLM sets includeAudio/includePhoto/includeVideo=true (or live vision is open),
     * media is suppressed unless the combined user message + delegated goal explicitly references
     * that modality (or is an explicit retry/follow-up to a recent audio/song turn, or an
     * escalated deictic scene request while live camera is open).
     *
     * Adapts ambient audio capture length by context:
     * - Songs/music capture longer snippets (18-24s, up to 28s) so melodies/lyrics arrive intact.
     * - Non-song sounds/noises capture shorter snippets (5-8s, up to 10s).
     */
    fun resolve(
        userMessage: String,
        goal: String,
        recentContext: String = "",
        requestedAudio: Boolean,
        requestedAmbientAudioSeconds: Int,
        requestedPhoto: Boolean,
        requestedVideo: Boolean,
        requestedVideoSeconds: Int,
        hasLiveCameraOpen: Boolean
    ): ResolvedMediaAttachment {
        val combined = "$userMessage $goal".trim()
        val explicitAudio = mentionsAudioIntent(combined)
        val contextMentionsAudio = recentContext.isNotBlank() && mentionsAudioIntent(recentContext)
        val isRetryFollowUp = contextMentionsAudio && AUDIO_RETRY_OR_EXTEND_KEYWORDS.containsMatchIn(combined)
        val explicitVideo = mentionsVideoIntent(combined)
        val explicitPhoto = mentionsPhotoIntent(combined)
        val liveScenePhoto = hasLiveCameraOpen &&
            !explicitAudio &&
            !isRetryFollowUp &&
            LIVE_CAMERA_SCENE_CUES.containsMatchIn(combined) &&
            !NON_VISUAL_TASK_KEYWORDS.containsMatchIn(combined)

        val attachAudio = (requestedAudio || requestedAmbientAudioSeconds > 0 || explicitAudio || isRetryFollowUp) &&
            (explicitAudio || isRetryFollowUp)

        val isSongAudio = attachAudio && (
            mentionsSongIntent(combined) ||
                (isRetryFollowUp && mentionsSongIntent(recentContext))
            )

        val ambientSec = if (!attachAudio) {
            0
        } else {
            val wantsLonger = AUDIO_RETRY_OR_EXTEND_KEYWORDS.containsMatchIn("$combined $recentContext")
            if (isSongAudio) {
                val baseSongSec = if (wantsLonger) RETRY_SONG_SECONDS else DEFAULT_SONG_SECONDS
                maxOf(requestedAmbientAudioSeconds, baseSongSec).coerceIn(MIN_SONG_SECONDS, MAX_SONG_SECONDS)
            } else {
                val baseSoundSec = if (wantsLonger) RETRY_NON_SONG_SECONDS else DEFAULT_NON_SONG_SECONDS
                if (requestedAmbientAudioSeconds > 0) {
                    requestedAmbientAudioSeconds.coerceIn(MIN_NON_SONG_SECONDS, MAX_NON_SONG_SECONDS)
                } else {
                    baseSoundSec
                }
            }
        }

        val attachVideo = (requestedVideo || explicitVideo) && explicitVideo
        val attachPhoto = !attachVideo && (
            ((requestedPhoto || hasLiveCameraOpen || explicitPhoto) && explicitPhoto) ||
                liveScenePhoto
            )

        return ResolvedMediaAttachment(
            attachAudio = attachAudio,
            ambientAudioSeconds = ambientSec,
            isSongAudio = isSongAudio,
            attachPhoto = attachPhoto,
            attachVideo = attachVideo,
            videoSeconds = requestedVideoSeconds.coerceIn(2, 10)
        )
    }
}
