package com.geminicharm.agent

/**
 * Deterministic token-saving gate for multimodal Antigravity delegations.
 *
 * Ensures Luna NEVER wastes upload bandwidth or Antigravity multimodal tokens by attaching
 * raw audio WAVs, camera photos, or video clips unless the user's request explicitly mentions
 * hearing/audio/music/songs/tunes, seeing/looking-at/photos, or video/clips/motion.
 */
data class ResolvedMediaAttachment(
    val attachAudio: Boolean,
    val ambientAudioSeconds: Int,
    val attachPhoto: Boolean,
    val attachVideo: Boolean,
    val videoSeconds: Int
) {
    val hasAnyMedia: Boolean
        get() = attachAudio || attachPhoto || attachVideo
}

object LunaMediaIntentGate {

    private val AUDIO_KEYWORDS = Regex(
        pattern = "\\b(" +
            "audio|sound|sounds|noise|noises|hear|hearing|heard|listen|listening|" +
            "music|musical|song|songs|tune|tunes|melody|melodies|lyrics|lyric|" +
            "rhythm|chord|chords|sing|singing|sang|hum|humming|whistle|whistling|" +
            "album|symphony|shazam|ringtone|chime|beep|beeping|siren|birdsong|" +
            "audio recording|voice recording|audio clip|music track|audio track|" +
            "what's playing|what is playing|playing right now|who sings|what artist|what band" +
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

    fun mentionsAudioIntent(text: String): Boolean {
        if (text.isBlank()) return false
        return AUDIO_KEYWORDS.containsMatchIn(text)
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
     * Resolves which media modalities should actually be captured and transmitted.
     * Even if the LLM sets includeAudio/includePhoto/includeVideo=true (or live vision is open),
     * media is suppressed unless the combined user message + delegated goal explicitly references
     * that modality.
     */
    fun resolve(
        userMessage: String,
        goal: String,
        requestedAudio: Boolean,
        requestedAmbientAudioSeconds: Int,
        requestedPhoto: Boolean,
        requestedVideo: Boolean,
        requestedVideoSeconds: Int,
        hasLiveCameraOpen: Boolean
    ): ResolvedMediaAttachment {
        val combined = "$userMessage $goal".trim()
        val explicitAudio = mentionsAudioIntent(combined)
        val explicitVideo = mentionsVideoIntent(combined)
        val explicitPhoto = mentionsPhotoIntent(combined)

        val attachAudio = (requestedAudio || requestedAmbientAudioSeconds > 0 || explicitAudio) && explicitAudio
        val ambientSec = if (attachAudio) {
            requestedAmbientAudioSeconds.coerceIn(0, 12)
        } else {
            0
        }

        val attachVideo = (requestedVideo || explicitVideo) && explicitVideo
        val attachPhoto = !attachVideo && ((requestedPhoto || hasLiveCameraOpen || explicitPhoto) && explicitPhoto)

        return ResolvedMediaAttachment(
            attachAudio = attachAudio,
            ambientAudioSeconds = ambientSec,
            attachPhoto = attachPhoto,
            attachVideo = attachVideo,
            videoSeconds = requestedVideoSeconds.coerceIn(2, 10)
        )
    }
}
