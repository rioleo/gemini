package com.geminicharm.ui.avatar

import com.geminicharm.model.AvatarMood
import com.geminicharm.model.ChatMessage
import com.geminicharm.model.LiveConnectionState
import kotlin.math.exp

/**
 * High-level conversational domain inferred from recent turns, active tools, and session state.
 * Drives subtle structural choreography and harmonic color bias in the 3D star field.
 */
enum class ConversationTopic {
    AMBIENT,
    ANALYTICAL_CODE,
    CREATIVE_POETIC,
    PLANNING_WORKSPACE,
    EMPATHETIC_PERSONAL,
    URGENT_ALERT,
    AGENTIC_FLOW
}

/**
 * Semantic & affective snapshot of the ongoing conversation for the star field engine.
 * All continuous axes are normalized and smoothly damped by the frame simulator.
 */
data class StarFieldContext(
    val valence: Float = 0f,           // -1f (tense/somber) .. +1f (warm/joyful)
    val arousal: Float = 0.18f,        //  0f (serene)       ..  1f (energetic/intense)
    val curiosity: Float = 0.15f,      //  0f (settled)      ..  1f (inquisitive/exploratory)
    val focus: Float = 0.25f,          //  0f (diffuse)      ..  1f (structured/analytical)
    val warmth: Float = 0.20f,         //  0f (neutral)      ..  1f (empathetic/intimate)
    val topic: ConversationTopic = ConversationTopic.AMBIENT,
    val momentum: Float = 0f,          //  0f (idle)         ..  1f (active turn exchange)
    val turnSequence: Int = 0          // Increments on new turns or semantic shifts to cue ripples
)

/**
 * Lightweight, zero-latency on-device analyzer that extracts continuous semantic sentiment
 * and conversational domain context from live transcripts, recent messages, and Luna's state.
 */
object SemanticStarFieldAnalyzer {

    private val WORD_REGEX = Regex("[a-zA-Z0-9']+")

    private val NEGATIONS = setOf(
        "not", "never", "no", "dont", "don't", "doesnt", "doesn't", "didnt", "didn't",
        "isnt", "isn't", "arent", "aren't", "cant", "can't", "wont", "won't",
        "hardly", "without", "barely", "neither"
    )

    private val INTENSIFIERS = setOf(
        "very", "super", "really", "so", "extremely", "totally", "deeply",
        "incredibly", "absolutely", "utterly", "quite", "especially"
    )

    private val POSITIVE_WORDS = setOf(
        "good", "great", "awesome", "amazing", "love", "loved", "loving", "happy",
        "glad", "joy", "yay", "nice", "perfect", "brilliant", "wonderful", "excited",
        "exciting", "fun", "haha", "lol", "thank", "thanks", "grateful", "appreciate",
        "win", "won", "solved", "fixed", "works", "working", "cool", "beautiful",
        "sweet", "proud", "excellent", "fantastic", "delightful", "relief", "relieved",
        "smooth", "clean", "alive", "organic", "yes", "helped", "helpful"
    )

    private val NEGATIVE_WORDS = setOf(
        "error", "fail", "failed", "failing", "crash", "crashed", "broken", "break",
        "bug", "bugs", "stuck", "urgent", "asap", "emergency", "warning", "alert",
        "wrong", "bad", "worse", "worst", "hate", "annoying", "frustrated", "frustrating",
        "worried", "worry", "stress", "stressed", "sad", "sorry", "anxious", "problem",
        "issue", "deadline", "critical", "down", "unable", "cant", "can't", "hard",
        "difficult", "pain", "hurt", "tired", "exhausted", "confused", "lost"
    )

    private val CURIOSITY_WORDS = setOf(
        "why", "how", "what", "when", "where", "which", "who", "wonder", "wondering",
        "curious", "explore", "exploring", "imagine", "maybe", "perhaps", "could",
        "idea", "ideas", "brainstorm", "theory", "universe", "meaning", "discover",
        "weird", "interesting", "fascinating", "question", "suppose", "possible"
    )

    private val WARMTH_WORDS = setOf(
        "feel", "feeling", "feelings", "heart", "friend", "friends", "family", "care",
        "caring", "miss", "hope", "hoping", "kind", "comfort", "calm", "breathe",
        "sleep", "rest", "hug", "together", "honest", "trust", "memory", "memories",
        "love", "thank", "thanks", "grateful", "gentle", "soft", "safe", "welcome"
    )

    private val ANALYTICAL_WORDS = setOf(
        "code", "coding", "kotlin", "java", "python", "swift", "rust", "function",
        "class", "refactor", "compile", "gradle", "build", "api", "json", "websocket",
        "algorithm", "shader", "canvas", "render", "rendering", "engine", "database",
        "sql", "git", "commit", "debug", "stack", "architecture", "math", "calculate",
        "physics", "server", "deploy", "linux", "android", "system", "logic", "test",
        "performance", "latency", "memory", "thread", "async", "flow", "state"
    )

    private val CREATIVE_WORDS = setOf(
        "story", "poem", "poetry", "music", "song", "melody", "art", "paint", "draw",
        "design", "color", "colors", "aesthetic", "star", "stars", "starlight", "nebula",
        "galaxy", "cosmic", "dream", "dreams", "light", "glow", "ocean", "wind",
        "rhythm", "flow", "organic", "alive", "write", "creative", "visual", "aurora",
        "iridescent", "constellation", "harmony", "motion"
    )

    private val PLANNING_WORDS = setOf(
        "calendar", "schedule", "meeting", "meetings", "event", "events", "email",
        "gmail", "inbox", "drive", "doc", "docs", "sheet", "flight", "trip", "travel",
        "reminder", "alarm", "timer", "task", "tasks", "errand", "errands", "todo",
        "tomorrow", "today", "tonight", "week", "morning", "book", "reserve", "plan"
    )

    private val URGENT_WORDS = setOf(
        "urgent", "emergency", "crash", "crashed", "broken", "fatal", "security",
        "breach", "deadline", "critical", "immediately", "now", "help", "alert"
    )

    private val AGENTIC_WORDS = setOf(
        "search", "check", "find", "look", "investigate", "delegate", "antigravity",
        "upgrade", "install", "automate", "scan", "camera", "screen", "run", "execute",
        "open", "send", "create", "generate"
    )

    fun analyze(
        messages: List<ChatMessage>,
        liveCaption: String,
        mood: AvatarMood,
        liveState: LiveConnectionState,
        isPttHeld: Boolean,
        isModelSpeaking: Boolean,
        cameraVisionEnabled: Boolean,
        activeAgentRuns: Int,
        hasError: Boolean,
        previous: StarFieldContext = StarFieldContext(),
        bumpTurn: Boolean = false
    ): StarFieldContext {
        var posScore = 0f
        var negScore = 0f
        var curioScore = 0f
        var warmScore = 0f
        var totalWeight = 0f

        var analyticalHits = 0f
        var creativeHits = 0f
        var planningHits = 0f
        var personalHits = 0f
        var urgentHits = 0f
        var agenticHits = 0f

        fun scoreText(text: String, weight: Float) {
            if (text.isBlank() || weight <= 0f) return
            val tokens = WORD_REGEX.findAll(text.lowercase()).map { it.value }.toList()
            if (tokens.isEmpty()) return

            totalWeight += weight
            val qCount = text.count { it == '?' }.coerceAtMost(3)
            val bangCount = text.count { it == '!' }.coerceAtMost(3)
            val ellipsis = if ("..." in text || "…" in text) 1f else 0f

            curioScore += qCount * 0.45f * weight
            posScore += bangCount * 0.14f * weight
            warmScore += ellipsis * 0.15f * weight

            for (i in tokens.indices) {
                val w = tokens[i]
                val prev1 = tokens.getOrNull(i - 1)
                val prev2 = tokens.getOrNull(i - 2)
                val negated = prev1 in NEGATIONS || prev2 in NEGATIONS
                val boosted = if (prev1 in INTENSIFIERS || prev2 in INTENSIFIERS) 1.45f else 1.0f
                val step = weight * boosted

                when {
                    w in POSITIVE_WORDS -> if (negated) negScore += step * 0.85f else posScore += step
                    w in NEGATIVE_WORDS -> if (negated) posScore += step * 0.55f else negScore += step
                }

                if (w in CURIOSITY_WORDS) curioScore += step * 0.72f
                if (w in WARMTH_WORDS && !negated) {
                    warmScore += step * 0.80f
                    personalHits += step * 0.85f
                }

                if (w in ANALYTICAL_WORDS) analyticalHits += step
                if (w in CREATIVE_WORDS) creativeHits += step
                if (w in PLANNING_WORDS) planningHits += step
                if (w in URGENT_WORDS && !negated) urgentHits += step
                if (w in AGENTIC_WORDS) agenticHits += step
            }
        }

        // Score recent message window with exponential recency decay
        val recent = messages.takeLast(6)
        val nowMs = System.currentTimeMillis()
        recent.forEachIndexed { idx, msg ->
            val orderDecay = exp(-0.42 * (recent.size - 1 - idx)).toFloat()
            val ageMinutes = ((nowMs - msg.timestampMs).coerceAtLeast(0L)) / 60_000f
            val timeDecay = exp(-0.08 * ageMinutes).toFloat().coerceAtLeast(0.22f)
            val roleBoost = if (msg.isUser) 1.05f else 0.92f
            val w = orderDecay * timeDecay * roleBoost
            scoreText(msg.text, w)
            if (!msg.toolBadge.isNullOrBlank()) {
                agenticHits += w * 1.4f
            }
        }

        // Live streaming transcript carries immediate responsiveness while speaking/listening
        val cleanCaption = liveCaption.trim()
        val hasLiveCaption = cleanCaption.isNotBlank() &&
            !cleanCaption.equals("Connecting...", ignoreCase = true)
        if (hasLiveCaption) {
            scoreText(cleanCaption, 1.45f)
        }

        // Normalize lexical signals into smooth 0..1 / -1..1 ranges
        val normDiv = (totalWeight * 1.35f).coerceAtLeast(1.0f)
        var valence = ((posScore - negScore * 1.1f) / normDiv).coerceIn(-1f, 1f)
        var arousal = ((posScore * 0.45f + negScore * 0.72f + urgentHits * 0.6f) / normDiv)
            .coerceIn(0f, 1f)
        var curiosity = (curioScore / normDiv).coerceIn(0f, 1f)
        var warmth = (warmScore / normDiv).coerceIn(0f, 1f)
        var focus = ((analyticalHits * 0.7f + planningHits * 0.55f + agenticHits * 0.5f) / normDiv)
            .coerceIn(0f, 1f)

        // Blend explicit AvatarMood & live interaction states
        when (mood) {
            AvatarMood.HAPPY -> {
                valence = (valence + 0.55f).coerceIn(-1f, 1f)
                warmth = maxOf(warmth, 0.55f)
                arousal = maxOf(arousal, 0.42f)
            }
            AvatarMood.EXCITED -> {
                valence = (valence + 0.72f).coerceIn(-1f, 1f)
                arousal = maxOf(arousal, 0.85f)
            }
            AvatarMood.LOVE -> {
                valence = (valence + 0.68f).coerceIn(-1f, 1f)
                warmth = maxOf(warmth, 0.92f)
                arousal = arousal.coerceIn(0.25f, 0.65f)
            }
            AvatarMood.PROUD -> {
                valence = (valence + 0.50f).coerceIn(-1f, 1f)
                focus = maxOf(focus, 0.55f)
                arousal = maxOf(arousal, 0.48f)
            }
            AvatarMood.CURIOUS -> {
                curiosity = maxOf(curiosity, 0.82f)
                arousal = maxOf(arousal, 0.36f)
            }
            AvatarMood.THINKING -> {
                focus = maxOf(focus, 0.78f)
                curiosity = maxOf(curiosity, 0.45f)
                arousal = maxOf(arousal, 0.46f)
            }
            AvatarMood.LISTENING -> {
                focus = maxOf(focus, 0.72f)
                arousal = maxOf(arousal, 0.32f)
            }
            AvatarMood.SPEAKING -> {
                arousal = maxOf(arousal, 0.44f)
            }
            AvatarMood.SURPRISED -> {
                arousal = maxOf(arousal, 0.78f)
                curiosity = maxOf(curiosity, 0.65f)
            }
            AvatarMood.DIZZY -> {
                arousal = maxOf(arousal, 0.88f)
                focus *= 0.35f
            }
            AvatarMood.SLEEPY -> {
                arousal = minOf(arousal, 0.14f)
                warmth = maxOf(warmth, 0.35f)
            }
            AvatarMood.CHARGING -> {
                warmth = maxOf(warmth, 0.45f)
                arousal = minOf(arousal, 0.25f)
            }
            AvatarMood.CALM -> Unit
        }

        if (isPttHeld) {
            focus = maxOf(focus, 0.75f)
            arousal = maxOf(arousal, 0.35f)
        }
        if (isModelSpeaking) {
            arousal = maxOf(arousal, 0.46f)
        }
        if (liveState == LiveConnectionState.CONNECTING) {
            focus = maxOf(focus, 0.68f)
            arousal = maxOf(arousal, 0.48f)
        }
        if (hasError || liveState == LiveConnectionState.ERROR) {
            valence = minOf(valence, -0.58f)
            arousal = maxOf(arousal, 0.76f)
        }
        if (activeAgentRuns > 0 || cameraVisionEnabled) {
            focus = maxOf(focus, 0.65f)
            arousal = maxOf(arousal, 0.52f)
        }

        // Determine dominant conversational topic
        val topicScores = listOf(
            ConversationTopic.URGENT_ALERT to (
                urgentHits + if (hasError || liveState == LiveConnectionState.ERROR) 2.2f else 0f
                ),
            ConversationTopic.AGENTIC_FLOW to (
                agenticHits * 0.85f +
                    (if (activeAgentRuns > 0) 2.0f else 0f) +
                    (if (cameraVisionEnabled) 1.5f else 0f)
                ),
            ConversationTopic.ANALYTICAL_CODE to analyticalHits * 1.15f,
            ConversationTopic.CREATIVE_POETIC to creativeHits * 1.15f,
            ConversationTopic.PLANNING_WORKSPACE to planningHits * 1.15f,
            ConversationTopic.EMPATHETIC_PERSONAL to personalHits * 1.05f
        )
        val bestTopic = topicScores.maxByOrNull { it.second }
        val topic = if (bestTopic != null && bestTopic.second >= 0.65f) {
            bestTopic.first
        } else {
            ConversationTopic.AMBIENT
        }

        val momentum = buildMomentum(
            recent = recent,
            hasLiveCaption = hasLiveCaption,
            isActiveSession = liveState == LiveConnectionState.CONNECTED || isPttHeld || isModelSpeaking,
            activeAgentRuns = activeAgentRuns,
            nowMs = nowMs
        )

        val topicChanged = topic != previous.topic
        val sentimentShifted = kotlin.math.abs(valence - previous.valence) > 0.28f ||
            kotlin.math.abs(arousal - previous.arousal) > 0.28f
        val nextSequence = if (bumpTurn || topicChanged || sentimentShifted) {
            previous.turnSequence + 1
        } else {
            previous.turnSequence
        }

        return StarFieldContext(
            valence = valence,
            arousal = arousal,
            curiosity = curiosity,
            focus = focus,
            warmth = warmth,
            topic = topic,
            momentum = momentum,
            turnSequence = nextSequence
        )
    }

    private fun buildMomentum(
        recent: List<ChatMessage>,
        hasLiveCaption: Boolean,
        isActiveSession: Boolean,
        activeAgentRuns: Int,
        nowMs: Long
    ): Float {
        var m = 0f
        if (isActiveSession) m += 0.45f
        if (hasLiveCaption) m += 0.30f
        if (activeAgentRuns > 0) m += 0.25f
        val latest = recent.lastOrNull()
        if (latest != null) {
            val ageSec = ((nowMs - latest.timestampMs).coerceAtLeast(0L)) / 1000f
            m += exp(-ageSec / 120.0).toFloat() * 0.40f
        }
        return m.coerceIn(0f, 1f)
    }
}
