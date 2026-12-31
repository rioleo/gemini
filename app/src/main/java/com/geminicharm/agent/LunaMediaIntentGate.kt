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
     * Resolves which media modalities should actually be captured and transmitted.
     * Even if the LLM sets includeAudio/includePhoto/includeVideo=true (or live vision is open),
     * media is suppressed unless the combined user message + delegated goal explicitly references
     * that modality (or is an explicit retry/follow-up to a recent audio/song turn).
     *
     * Adapts ambient audio capture length by context:
     * - Songs/music capture longer snippets (18-24s, up to 28s) so melodies/lyrics arrive intact.
     * - Non-song sounds/noises capture shorter snippets (5-8s, up to 10s).
     * Captured audio is then trimmed by [com.geminicharm.audio.AudioClipTrimmer] to strip
     * leading/trailing silence and steady room noise.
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
        val attachPhoto = !attachVideo && ((requestedPhoto || hasLiveCameraOpen || explicitPhoto) && explicitPhoto)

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
