package com.geminicharm.ui.avatar

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import com.geminicharm.model.AvatarAccessory
import com.geminicharm.model.AvatarForm
import com.geminicharm.model.AvatarMood
import com.geminicharm.model.AvatarPalette
import com.geminicharm.model.CharmPersona
import com.geminicharm.model.FaceGazeState
import com.geminicharm.model.LiveConnectionState
import com.geminicharm.model.MotionState
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

private const val TWO_PI = (2.0 * PI).toFloat()
private const val DEFAULT_STAR_SIZE_SCALE = 2.0f

private fun lerpF(a: Float, b: Float, t: Float): Float = a + (b - a) * t

/**
 * Deterministic 3D star particle belonging to Luna's semi-organized iridescent star cloud.
 */
internal data class CloudStar(
    val bx: Float,           // Base unit-sphere X
    val by: Float,           // Base unit-sphere Y
    val bz: Float,           // Base unit-sphere Z
    val shellRadius: Float,  // Distance from cloud center (0.10 .. 1.22)
    val baseSize: Float,     // Visual core radius in px (scaled by screen)
    val twinkleSpeed: Float,
    val phase: Float,
    val hueSeed: Float,      // 0..1 position along the iridescent pearl/prism spectrum
    val orbitTilt: Float,    // Subtle per-star orbital drift inclination
    val tier: Int,           // 0 = dense inner core, 1 = organized lattice, 2 = loose ethereal halo
    val isHero: Boolean      // Renders delicate 4-point diffraction starlight flare
)

internal data class DeepFieldStar(
    val xNorm: Float,
    val yNorm: Float,
    val radius: Float,
    val phase: Float,
    val hueSeed: Float
)

internal data class StarMote(
    var x: Float,
    var y: Float,
    var vx: Float,
    var vy: Float,
    var size: Float,
    var hueSeed: Float,
    var life: Float = 1f,
    var decayRate: Float = 1.35f
)

internal data class SemanticRipple(
    var progress: Float = 0f,
    var speed: Float = 0.55f,
    var strength: Float = 0.5f,
    var hueOffset: Float = 0f,
    var active: Boolean = false
)

/**
 * Continuous, zero-allocation simulation state for Luna's living star field.
 * All angular phases and semantic parameters are integrated frame-by-frame with exponential
 * damping so transitions between moods, speech, and conversation topics are completely seamless.
 */
internal class StarFieldSimState(initialForm: AvatarForm) {
    var currentForm: AvatarForm = initialForm
        private set

    var stars: List<CloudStar> = generateStarCloud(initialForm)
        private set

    val deepField: List<DeepFieldStar> = generateDeepFieldStars()

    // Pre-allocated projection & draw buffers (zero per-frame allocations)
    var projX = FloatArray(stars.size)
        private set
    var projY = FloatArray(stars.size)
        private set
    var projZ = FloatArray(stars.size)
        private set
    var projAlpha = FloatArray(stars.size)
        private set
    var drawOrder = IntArray(stars.size) { it }
        private set

    val starPath = Path()
    val tapMotes = ArrayList<StarMote>(48)
    val ripples = Array(6) { SemanticRipple() }
    private var nextRippleIdx = 0

    // Continuous integrated phases (wrapped per-channel for eternal precision & zero jumps)
    var tier0Yaw = 0f
    var tier1Yaw = 0f
    var tier2Yaw = 0f
    var pitchPhase = 0f
    var breathAngle = 0f
    var flowTime = 0f
    var shimmerPhase = 0f
    var filamentPhase = 0f

    // Smoothly damped audio & motion channels
    var smoothInput = 0f
    var smoothOutput = 0f
    var smoothVoice = 0f
    var parallaxX = 0f
    var parallaxY = 0f
    var yawTilt = 0f
    var pitchTilt = 0f
    var faceOffsetX = 0f
    var faceOffsetY = 0f
    var faceScaleBoost = 0f
    var updatePulseBlend = 0f
    var updatePulsePhase = 0f
    var centerYFrac = 0.43f

    // Smoothly damped semantic sentiment & conversational context channels
    var valence = 0f
    var arousal = 0.18f
    var curiosity = 0.15f
    var focus = 0.25f
    var warmth = 0.20f
    var momentum = 0f
    var orderFactor = 0.42f
    var surgeEnergy = 0f
    var zenCalm = 1f

    // Smooth topic blend weights (prevents abrupt visual switches when topic shifts)
    var wAnalytic = 0f
    var wCreative = 0f
    var wPlanning = 0f
    var wEmpathetic = 0f
    var wUrgent = 0f
    var wAgentic = 0f

    private var lastTurnSequence = -1
    private var lastAmbientSparkTimer = 0f

    fun ensureForm(form: AvatarForm) {
        if (form == currentForm) return
        currentForm = form
        stars = generateStarCloud(form)
        if (projX.size != stars.size) {
            projX = FloatArray(stars.size)
            projY = FloatArray(stars.size)
            projZ = FloatArray(stars.size)
            projAlpha = FloatArray(stars.size)
            drawOrder = IntArray(stars.size) { it }
        }
        spawnRipple(strength = 0.65f, speed = 0.55f, hueOffset = 0.15f)
    }

    fun addTapBurst(tapOffset: Offset) {
        repeat(18) { idx ->
            if (tapMotes.size >= 64) {
                tapMotes.removeAt(0)
            }
            val angle = (idx / 18f) * TWO_PI + Random.nextFloat() * 0.35f
            val speed = Random.nextFloat() * 290f + 85f
            tapMotes.add(
                StarMote(
                    x = tapOffset.x,
                    y = tapOffset.y,
                    vx = cos(angle) * speed,
                    vy = sin(angle) * speed,
                    size = Random.nextFloat() * 5.2f + 2.2f,
                    hueSeed = (idx / 18f + Random.nextFloat() * 0.15f) % 1f,
                    life = 1f,
                    decayRate = 1.28f + Random.nextFloat() * 0.35f
                )
            )
        }
        surgeEnergy = (surgeEnergy + 0.35f).coerceAtMost(1f)
        spawnRipple(strength = 0.72f, speed = 0.75f, hueOffset = 0.08f)
    }

    fun spawnRipple(strength: Float, speed: Float, hueOffset: Float) {
        val r = ripples[nextRippleIdx]
        r.progress = 0f
        r.speed = speed
        r.strength = strength.coerceIn(0.15f, 1f)
        r.hueOffset = hueOffset
        r.active = true
        nextRippleIdx = (nextRippleIdx + 1) % ripples.size
    }

    fun step(
        dtRaw: Float,
        mood: AvatarMood,
        liveState: LiveConnectionState,
        inputLevel: Float,
        outputLevel: Float,
        motion: MotionState,
        context: StarFieldContext,
        faceGaze: FaceGazeState = FaceGazeState(),
        isUpdatePulseActive: Boolean = false,
        targetCenterYFraction: Float = 0.43f
    ) {
        val dt = dtRaw.coerceIn(0.001f, 0.05f)

        // React to new turns or semantic shifts with a gentle ripple & shimmer surge
        if (lastTurnSequence == -1) {
            lastTurnSequence = context.turnSequence
        } else if (context.turnSequence != lastTurnSequence) {
            lastTurnSequence = context.turnSequence
            val shiftHue = when (context.topic) {
                ConversationTopic.URGENT_ALERT -> 0.56f
                ConversationTopic.EMPATHETIC_PERSONAL -> 0.48f
                ConversationTopic.CREATIVE_POETIC -> 0.32f
                ConversationTopic.ANALYTICAL_CODE -> 0.04f
                ConversationTopic.PLANNING_WORKSPACE -> 0.68f
                ConversationTopic.AGENTIC_FLOW -> 0.85f
                ConversationTopic.AMBIENT -> 0.20f
            }
            spawnRipple(
                strength = (0.40f + context.arousal * 0.38f + context.momentum * 0.20f).coerceAtMost(0.95f),
                speed = 0.48f + context.arousal * 0.36f,
                hueOffset = shiftHue
            )
            surgeEnergy = (surgeEnergy + 0.42f + context.arousal * 0.25f).coerceAtMost(1f)
        }

        // Exponentially damp audio levels & 3D tilt parallax
        smoothInput = damp(smoothInput, inputLevel.coerceIn(0f, 1f), 18f, dt)
        smoothOutput = damp(smoothOutput, outputLevel.coerceIn(0f, 1f), 18f, dt)
        val targetVoice = maxOf(smoothInput, smoothOutput)
        smoothVoice = damp(smoothVoice, targetVoice, 18f, dt)

        val nowMs = System.currentTimeMillis()
        val faceFresh = faceGaze.detected || (faceGaze.lastSeenMs > 0L && nowMs - faceGaze.lastSeenMs < 2200L)
        val targetFaceX = if (faceFresh) faceGaze.x.coerceIn(-1f, 1f) else 0f
        val targetFaceY = if (faceFresh) faceGaze.y.coerceIn(-1f, 1f) else 0f
        val targetFaceScale = if (faceFresh) ((faceGaze.scale - 0.22f) * 0.28f).coerceIn(-0.04f, 0.08f) else 0f
        val faceLambda = if (faceFresh) 4.4f else 1.4f
        faceOffsetX = damp(faceOffsetX, targetFaceX, faceLambda, dt)
        faceOffsetY = damp(faceOffsetY, targetFaceY, faceLambda, dt)
        faceScaleBoost = damp(faceScaleBoost, targetFaceScale, 2.2f, dt)

        val targetTiltX = (-motion.gravityX * 5.6f).coerceIn(-56f, 56f)
        val targetTiltY = if (motion.isUpsideDown) -42f else ((motion.gravityY - 7.5f) * 3.8f).coerceIn(-34f, 34f)
        val targetYawTilt = ((-motion.gravityX * 0.048f) + faceOffsetX * 0.44f).coerceIn(-0.68f, 0.68f)
        val targetPitchTilt = (((motion.gravityY - 7.5f) * 0.036f) + faceOffsetY * 0.28f).coerceIn(-0.52f, 0.52f)

        parallaxX = damp(parallaxX, targetTiltX, 6.5f, dt)
        parallaxY = damp(parallaxY, targetTiltY, 6.5f, dt)
        yawTilt = damp(yawTilt, targetYawTilt, 6.0f, dt)
        pitchTilt = damp(pitchTilt, targetPitchTilt, 6.0f, dt)
        centerYFrac = damp(centerYFrac, targetCenterYFraction.coerceIn(0.28f, 0.50f), 5.5f, dt)

        // Exponentially damp semantic sentiment & topic blend weights
        valence = damp(valence, context.valence, 2.2f, dt)
        arousal = damp(arousal, context.arousal, 2.8f, dt)
        curiosity = damp(curiosity, context.curiosity, 2.4f, dt)
        focus = damp(focus, context.focus, 2.6f, dt)
        warmth = damp(warmth, context.warmth, 2.2f, dt)
        momentum = damp(momentum, context.momentum, 1.8f, dt)
        surgeEnergy = damp(surgeEnergy, 0f, 1.9f, dt)

        wAnalytic = damp(wAnalytic, if (context.topic == ConversationTopic.ANALYTICAL_CODE) 1f else 0f, 2.2f, dt)
        wCreative = damp(wCreative, if (context.topic == ConversationTopic.CREATIVE_POETIC) 1f else 0f, 2.2f, dt)
        wPlanning = damp(wPlanning, if (context.topic == ConversationTopic.PLANNING_WORKSPACE) 1f else 0f, 2.2f, dt)
        wEmpathetic = damp(wEmpathetic, if (context.topic == ConversationTopic.EMPATHETIC_PERSONAL) 1f else 0f, 2.2f, dt)
        wUrgent = damp(wUrgent, if (context.topic == ConversationTopic.URGENT_ALERT) 1f else 0f, 2.6f, dt)
        wAgentic = damp(wAgentic, if (context.topic == ConversationTopic.AGENTIC_FLOW) 1f else 0f, 2.4f, dt)

        val isListening = mood == AvatarMood.LISTENING || smoothInput > 0.04f
        val isSpeaking = mood == AvatarMood.SPEAKING || smoothOutput > 0.04f
        val isThinking = mood == AvatarMood.THINKING || liveState == LiveConnectionState.CONNECTING

        val zenTarget = when {
            isListening || isSpeaking || smoothVoice > 0.04f -> 0f
            mood == AvatarMood.EXCITED || mood == AvatarMood.DIZZY || mood == AvatarMood.SURPRISED -> 0f
            isThinking -> 0.58f
            mood == AvatarMood.HAPPY || mood == AvatarMood.CURIOUS || mood == AvatarMood.PROUD || mood == AvatarMood.LOVE -> 0.45f
            else -> 1f
        } * (1f - (surgeEnergy * 0.85f).coerceIn(0f, 0.85f))
        zenCalm = damp(zenCalm, zenTarget.coerceIn(0f, 1f), 1.8f, dt)

        val targetOrder = when {
            isListening -> 0.86f
            isThinking -> 0.78f
            isSpeaking -> 0.54f + focus * 0.14f
            else -> (0.48f + focus * 0.28f + wAnalytic * 0.18f + wPlanning * 0.14f - wCreative * 0.06f)
                .coerceIn(0.38f, 0.90f)
        }
        orderFactor = damp(orderFactor, targetOrder, 2.6f, dt)

        // Continuous angular velocities modulated smoothly by mood + sentiment + zen calmness
        val moodSpeed = when (mood) {
            AvatarMood.EXCITED -> 1.55f
            AvatarMood.THINKING -> 0.88f
            AvatarMood.DIZZY -> 2.45f
            AvatarMood.SLEEPY -> 0.42f
            AvatarMood.CHARGING -> 0.58f
            AvatarMood.LISTENING -> 1.15f
            AvatarMood.SPEAKING -> 1.28f
            AvatarMood.CURIOUS -> 1.05f
            else -> 1.0f
        }
        val effectiveArousal = arousal * (1f - zenCalm * 0.65f)
        val effectiveCuriosity = curiosity * (1f - zenCalm * 0.55f)
        val zenOrbitScale = lerpF(1.0f, 0.34f, zenCalm)
        val semanticSpeed = 0.82f + effectiveArousal * 0.68f + effectiveCuriosity * 0.20f + surgeEnergy * 0.45f +
            wUrgent * 0.35f * (1f - zenCalm * 0.70f) - wEmpathetic * 0.12f
        val baseOmega = (TWO_PI / 26f) * moodSpeed * semanticSpeed * zenOrbitScale

        tier0Yaw = wrapAngle(tier0Yaw + dt * baseOmega * (1.18f + wAnalytic * 0.15f))
        tier1Yaw = wrapAngle(tier1Yaw + dt * baseOmega * (0.86f + wCreative * 0.22f))
        tier2Yaw = wrapAngle(tier2Yaw + dt * baseOmega * (-0.42f - effectiveCuriosity * 0.24f))

        val pitchSpeed = (TWO_PI / 52f) * (0.85f + effectiveCuriosity * 0.55f + wCreative * 0.35f) *
            lerpF(1.0f, 0.38f, zenCalm)
        pitchPhase = wrapAngle(pitchPhase + dt * pitchSpeed)

        val breathRate = (TWO_PI / 5.4f) * (0.78f + effectiveArousal * 0.58f + smoothVoice * 0.35f -
            (if (mood == AvatarMood.SLEEPY) 0.30f else 0f)) * lerpF(1.0f, 0.44f, zenCalm)
        breathAngle = wrapAngle(breathAngle + dt * breathRate)

        val flowRate = (0.65f + effectiveArousal * 0.85f + wCreative * 0.45f * (1f - zenCalm * 0.55f) +
            effectiveCuriosity * 0.30f + surgeEnergy * 0.55f) * lerpF(1.0f, 0.28f, zenCalm)
        flowTime = (flowTime + dt * flowRate) % 1000f

        val shimmerRate = (1f / 11f) * (0.85f + effectiveArousal * 0.55f + surgeEnergy * 0.60f +
            wCreative * 0.25f) * lerpF(1.0f, 0.45f, zenCalm)
        shimmerPhase = (shimmerPhase + dt * shimmerRate) % 1f

        val filamentRate = (0.22f + focus * 0.35f + wAgentic * 0.45f + wAnalytic * 0.32f +
            (if (isThinking) 0.16f else 0f) + smoothVoice * 0.28f) * lerpF(1.0f, 0.42f, zenCalm)
        filamentPhase = (filamentPhase + dt * filamentRate) % 1f

        // Smooth gentle breathing beacon whenever an app update is available or being installed
        updatePulseBlend = damp(updatePulseBlend, if (isUpdatePulseActive) 1f else 0f, 2.2f, dt)
        updatePulsePhase = wrapAngle(updatePulsePhase + dt * (TWO_PI / 2.6f))

        // Periodic soft acoustic/semantic ripple when actively listening, speaking, thinking, or update ready
        lastAmbientSparkTimer += dt
        val rippleInterval = when {
            isSpeaking && smoothOutput > 0.14f -> 0.95f
            isListening -> 1.65f
            isThinking || wAgentic > 0.5f -> 2.35f
            wUrgent > 0.5f && zenCalm < 0.5f -> 1.45f
            isUpdatePulseActive -> 2.6f
            else -> 999f
        }
        if (lastAmbientSparkTimer >= rippleInterval) {
            lastAmbientSparkTimer = 0f
            val baseRippleStrength = if (isThinking && !isListening && !isSpeaking) 0.22f else 0.30f
            spawnRipple(
                strength = (baseRippleStrength + smoothVoice * 0.45f + effectiveArousal * 0.18f).coerceAtMost(0.85f),
                speed = (0.46f + effectiveArousal * 0.25f) * lerpF(1.0f, 0.72f, zenCalm),
                hueOffset = if (isListening) 0.0f else shimmerPhase * 0.35f
            )
        }

        // Advance active ripples
        for (i in ripples.indices) {
            val r = ripples[i]
            if (r.active) {
                r.progress += dt * r.speed
                if (r.progress >= 1f) {
                    r.active = false
                    r.progress = 0f
                }
            }
        }

        // Advance interactive tap motes
        var mIdx = tapMotes.lastIndex
        while (mIdx >= 0) {
            val m = tapMotes[mIdx]
            m.life -= dt * m.decayRate
            if (m.life <= 0f) {
                tapMotes.removeAt(mIdx)
            } else {
                val drag = exp(-2.2f * dt)
                m.x += m.vx * dt
                m.y += m.vy * dt
                m.vx *= drag
                m.vy = m.vy * drag - 18f * dt
            }
            mIdx--
        }
    }

    private fun damp(current: Float, target: Float, lambda: Float, dt: Float): Float {
        return current + (target - current) * (1f - exp(-lambda * dt))
    }

    private fun wrapAngle(a: Float): Float {
        val m = a % TWO_PI
        return if (m < 0f) m + TWO_PI else m
    }
}

/**
 * Renders the living volumetric 3D star field onto Compose's DrawScope using continuous
 * semantic & affective simulation state.
 */
internal fun DrawScope.renderStarField(
    sim: StarFieldSimState,
    persona: CharmPersona,
    mood: AvatarMood,
    liveState: LiveConnectionState,
    motion: MotionState
) {
    val palette = persona.palette
    val minDim = min(size.width, size.height)
    // Condensed jewel-like ethereal cluster proportions (with subtle proximity bloom when leaning in)
    val cloudRadius = minDim * (0.285f + sim.faceScaleBoost * 0.25f)

    // Organic center float modulated by breath, warmth buoyancy, curiosity lean, and front-camera face tracking
    val floatZenScale = lerpF(1.0f, 0.28f, sim.zenCalm)
    val floatAmpY = minDim * (0.010f + sim.warmth * 0.005f + sim.arousal * 0.004f) * floatZenScale
    val floatAmpX = minDim * (0.004f + sim.curiosity * 0.006f) * floatZenScale
    val floatY = sin(sim.breathAngle) * floatAmpY - sim.warmth * minDim * 0.008f * lerpF(1.0f, 0.45f, sim.zenCalm)
    val floatX = cos(sim.breathAngle * 0.5f + sim.pitchPhase) * floatAmpX
    val faceShiftX = sim.faceOffsetX * size.width * 0.27f
    val faceShiftY = sim.faceOffsetY * size.height * 0.085f
    val center = Offset(
        x = (size.width * 0.5f + sim.parallaxX + floatX + faceShiftX)
            .coerceIn(cloudRadius * 0.72f, size.width - cloudRadius * 0.72f),
        y = (size.height * sim.centerYFrac + sim.parallaxY + floatY + faceShiftY)
            .coerceIn(cloudRadius * 0.68f, size.height * 0.62f)
    )

    val updateWave = (sin(sim.updatePulsePhase) + 1f) * 0.5f
    val updatePulse = sim.updatePulseBlend * updateWave

    val isListening = mood == AvatarMood.LISTENING || sim.smoothInput > 0.04f
    val isSpeaking = mood == AvatarMood.SPEAKING || sim.smoothOutput > 0.04f
    val isThinking = mood == AvatarMood.THINKING || liveState == LiveConnectionState.CONNECTING
    val sleepyDim = if (mood == AvatarMood.SLEEPY) 0.72f else 1.0f

    // 0. Rich midnight dark-blue celestial backdrop (pulses gently in cerulean-sapphire when an app update is ready/installing)
    val bgTop = lerp(Color(0xFF06112B), Color(0xFF0B2252), updatePulse * 0.70f)
    val bgMid = lerp(Color(0xFF040B1F), Color(0xFF08193D), updatePulse * 0.65f)
    val bgEdge = lerp(Color(0xFF020614), Color(0xFF040D24), updatePulse * 0.55f)
    drawRect(
        brush = Brush.verticalGradient(
            colors = listOf(bgTop, bgMid, bgEdge)
        )
    )
    val ambientGlowRadius = maxOf(size.width, size.height) * (0.68f + updatePulse * 0.14f)
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(
                lerp(Color(0xFF10285C), Color(0xFF1E5299), updatePulse * 0.85f)
                    .copy(alpha = (0.48f + updatePulse * 0.24f) * sleepyDim),
                Color(0xFF09173B).copy(alpha = (0.24f + updatePulse * 0.14f) * sleepyDim),
                Color.Transparent
            ),
            center = center,
            radius = ambientGlowRadius
        ),
        radius = ambientGlowRadius,
        center = center
    )

    // Semantic color tint blended seamlessly with the user's selected persona palette
    val semanticTint = computeSemanticTint(sim, palette, mood, isListening)
    val semanticTintWeight = (0.14f + abs(sim.valence) * 0.16f + sim.warmth * 0.14f +
        sim.wUrgent * 0.22f + (if (isListening) 0.14f else 0f)).coerceIn(0.12f, 0.52f)

    // 1. Faint distant deep-field stardust for infinite OLED depth
    val deepScale = (minDim / 800f).coerceIn(0.8f, 1.8f)
    sim.deepField.forEach { bg ->
        val tw = (sin(sim.breathAngle * 0.85f + bg.phase) + 1f) * 0.5f
        val c = sampleSemanticColor(
            t = (bg.hueSeed + sim.shimmerPhase * 0.45f) % 1f,
            paletteTint = palette.core,
            semanticTint = semanticTint,
            tintWeight = 0.26f,
            valence = sim.valence
        )
        val bx = (bg.xNorm * size.width + sim.parallaxX * 0.14f - sim.faceOffsetX * 26f).mod(size.width)
        val by = (bg.yNorm * size.height + sim.parallaxY * 0.14f - sim.faceOffsetY * 14f).mod(size.height)
        drawCircle(
            color = c.copy(alpha = (0.07f + tw * (0.16f + sim.momentum * 0.06f)) * sleepyDim),
            radius = bg.radius * deepScale,
            center = Offset(bx, by)
        )
    }

    // 2. Soft volumetric iridescent nebula veil (3 drifting translucent wisps, zero hard edge)
    val nebulaBreath = 1.0f + sin(sim.breathAngle) * (0.045f + sim.warmth * 0.03f) * lerpF(1.0f, 0.35f, sim.zenCalm) +
        sim.smoothOutput * 0.22f - sim.smoothInput * 0.06f + sim.surgeEnergy * 0.08f +
        updatePulse * 0.14f
    val veil1Color = sampleSemanticColor(
        t = (sim.shimmerPhase + 0.05f) % 1f,
        paletteTint = palette.primary,
        semanticTint = semanticTint,
        tintWeight = semanticTintWeight,
        valence = sim.valence
    )
    val veil2Color = sampleSemanticColor(
        t = (sim.shimmerPhase + 0.38f) % 1f,
        paletteTint = palette.secondary,
        semanticTint = semanticTint,
        tintWeight = semanticTintWeight * 0.9f,
        valence = sim.valence
    )
    val veil3Color = if (motion.isCharging && liveState == LiveConnectionState.DISCONNECTED) {
        Color(0xFF4BF5C6)
    } else {
        sampleSemanticColor(
            t = (sim.shimmerPhase + 0.72f) % 1f,
            paletteTint = palette.core,
            semanticTint = semanticTint,
            tintWeight = semanticTintWeight * 0.8f,
            valence = sim.valence
        )
    }

    val wispOrbit = sim.tier1Yaw
    val wispOffset1 = Offset(
        center.x + cos(wispOrbit) * cloudRadius * 0.24f,
        center.y + sin(wispOrbit) * cloudRadius * 0.18f
    )
    val wispOffset2 = Offset(
        center.x + cos(wispOrbit + 2.2f) * cloudRadius * 0.26f,
        center.y + sin(wispOrbit + 2.2f) * cloudRadius * 0.20f
    )

    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(
                veil1Color.copy(alpha = (0.23f + sim.smoothVoice * 0.14f + sim.warmth * 0.06f) * sleepyDim),
                veil3Color.copy(alpha = 0.08f * sleepyDim),
                Color.Transparent
            ),
            center = wispOffset1,
            radius = cloudRadius * 1.44f * nebulaBreath
        ),
        radius = cloudRadius * 1.44f * nebulaBreath,
        center = wispOffset1
    )
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(
                veil2Color.copy(alpha = (0.19f + sim.smoothVoice * 0.12f + sim.wCreative * 0.06f) * sleepyDim),
                veil2Color.copy(alpha = 0.04f * sleepyDim),
                Color.Transparent
            ),
            center = wispOffset2,
            radius = cloudRadius * 1.26f * nebulaBreath
        ),
        radius = cloudRadius * 1.26f * nebulaBreath,
        center = wispOffset2
    )

    // 3. Soft expanding semantic & acoustic starlight ripples
    for (i in sim.ripples.indices) {
        val r = sim.ripples[i]
        if (!r.active) continue
        val eased = 1f - (1f - r.progress) * (1f - r.progress)
        val waveR = cloudRadius * (0.48f + eased * (1.02f + sim.smoothVoice * 0.30f))
        val fade = (1f - r.progress) * (1f - r.progress)
        val waveColor = if (isListening) {
            Color(0xFF7DF9E8)
        } else {
            sampleSemanticColor(
                t = (sim.shimmerPhase + r.hueOffset + r.progress * 0.25f) % 1f,
                paletteTint = palette.core,
                semanticTint = semanticTint,
                tintWeight = semanticTintWeight,
                valence = sim.valence
            )
        }
        drawCircle(
            color = waveColor.copy(alpha = (fade * r.strength * 0.34f).coerceIn(0f, 0.36f)),
            radius = waveR,
            center = center,
            style = Stroke(width = (1.3f + r.strength * 1.6f + sim.smoothVoice * 1.4f))
        )
    }

    // 4. Project all 3D cloud stars through organic multi-octave curl & semantic choreography
    val pitchZenScale = lerpF(1.0f, 0.40f, sim.zenCalm)
    val curiosityTilt = sin(sim.pitchPhase * 1.7f) * (0.08f + sim.curiosity * 0.16f) * pitchZenScale
    val dizzyWobble = if (mood == AvatarMood.DIZZY) sin(sim.flowTime * 4.5f) * 0.26f else 0f
    val basePitch = sin(sim.pitchPhase) * 0.28f * pitchZenScale + sim.pitchTilt + curiosityTilt + dizzyWobble
    val cosP = cos(basePitch)
    val sinP = sin(basePitch)

    val shakeBoost = if (motion.shakeIntensity > 0.3f) motion.shakeIntensity * 0.28f else 0f
    val scaleFactor = (minDim / 820f).coerceIn(0.75f, 2.0f)

    // Precompute per-tier rotation cos/sin outside the star loop
    val cosT0 = cos(sim.tier0Yaw)
    val sinT0 = sin(sim.tier0Yaw)
    val cosT1 = cos(sim.tier1Yaw)
    val sinT1 = sin(sim.tier1Yaw)
    val cosT2 = cos(sim.tier2Yaw)
    val sinT2 = sin(sim.tier2Yaw)

    val stars = sim.stars
    val n = stars.size
    val projX = sim.projX
    val projY = sim.projY
    val projZ = sim.projZ
    val projAlpha = sim.projAlpha
    val drawOrder = sim.drawOrder

    val driftZenScale = lerpF(1.0f, 0.28f, sim.zenCalm)
    val flowAmt = (1f - sim.orderFactor) * (0.72f + sim.wCreative * 0.45f + sim.curiosity * 0.28f) * driftZenScale
    val swirlStrength = (0.06f + sim.wCreative * 0.14f + sim.curiosity * 0.08f + sim.arousal * 0.06f) * driftZenScale
    val buoyantLift = -sim.warmth * 0.07f - sim.wEmpathetic * 0.06f

    for (i in 0 until n) {
        val s = stars[i]

        // Organic 3D curl-like spatial drift (smooth across neighboring stars, never erratic)
        val tierSpread = when (s.tier) {
            0 -> 0.13f
            1 -> 0.24f
            else -> 0.42f
        }
        val disorder = flowAmt * tierSpread
        val spatialPhaseX = s.by * 2.7f - s.bz * 1.9f + sim.flowTime * 0.85f + s.phase * 0.35f
        val spatialPhaseY = s.bz * 2.4f - s.bx * 2.1f + sim.flowTime * 0.72f + s.phase * 0.45f
        val spatialPhaseZ = s.bx * 2.6f - s.by * 1.8f + sim.flowTime * 0.78f + s.phase * 0.30f

        val driftX = sin(spatialPhaseX) * disorder + cos(sim.flowTime * 1.1f + s.by * 3.4f) * swirlStrength * (s.tier + 0.5f)
        val driftY = cos(spatialPhaseY) * disorder + buoyantLift * (0.6f + s.shellRadius)
        val driftZ = sin(spatialPhaseZ) * disorder + sin(sim.flowTime * 1.1f + s.bx * 3.4f) * swirlStrength * (s.tier + 0.5f)

        // Subtle helical disc flattening during planning/analytical focus; soft bloom when warm/speaking
        val discCohesion = (sim.wPlanning * 0.22f + sim.wAnalytic * 0.16f).coerceAtMost(0.30f)
        val idleBreathAmp = lerpF(0.036f, 0.011f, sim.zenCalm) + sim.warmth * lerpF(0.028f, 0.008f, sim.zenCalm)
        val urgentJitter = sim.wUrgent * 0.04f * (1f - sim.zenCalm * 0.85f) * sin(sim.flowTime * 5.2f + s.phase)
        val radialPulse = when {
            isSpeaking -> 1.0f + sim.smoothOutput * (0.22f + 0.14f * sin(sim.breathAngle * 2f + s.phase))
            isListening -> 0.90f - sim.smoothInput * 0.08f + sin(sim.breathAngle * 1.5f + s.phase) * 0.025f
            else -> 1.0f + sin(sim.breathAngle + s.phase * 0.5f) * idleBreathAmp
        } + sim.surgeEnergy * 0.08f * (0.5f + s.shellRadius) +
            updatePulse * 0.09f * (0.65f + s.shellRadius * 0.5f) +
            shakeBoost * sin(sim.breathAngle * 6f + s.phase) +
            urgentJitter

        val r = s.shellRadius * radialPulse
        val lx = (s.bx + driftX) * r
        val ly = (s.by * (1f - discCohesion * (if (s.tier == 1) 0.55f else 0.15f)) + driftY) * r
        val lz = (s.bz + driftZ) * r

        // Differential orbital rotation per tier + individual inclination
        val baseCosY = when (s.tier) {
            0 -> cosT0
            1 -> cosT1
            else -> cosT2
        }
        val baseSinY = when (s.tier) {
            0 -> sinT0
            1 -> sinT1
            else -> sinT2
        }
        val tiltFactor = sim.yawTilt + s.orbitTilt * (1f - sim.wAnalytic * 0.45f)
        val cosTilt = cos(tiltFactor)
        val sinTilt = sin(tiltFactor)
        val cosY = baseCosY * cosTilt - baseSinY * sinTilt
        val sinY = baseSinY * cosTilt + baseCosY * sinTilt

        val rx = lx * cosY - lz * sinY
        val rz1 = lx * sinY + lz * cosY

        val ry = ly * cosP - rz1 * sinP
        val rz = ly * sinP + rz1 * cosP

        // Perspective depth projection (camera at z = 3.2)
        val persp = 3.2f / (3.2f - rz.coerceIn(-1.7f, 1.7f))
        projX[i] = center.x + rx * cloudRadius * persp
        projY[i] = center.y + ry * cloudRadius * persp
        projZ[i] = rz

        val depthAlpha = ((rz + 1.55f) / 2.45f).coerceIn(0.24f, 1.0f)
        // Asymmetric harmonic twinkle so stars shimmer organically without rapid pulsing in zen mode
        val twWave = sin(sim.breathAngle * s.twinkleSpeed + s.phase) * 0.72f +
            sin(sim.flowTime * (s.twinkleSpeed * 1.6f) + s.phase * 1.7f) * 0.28f
        val twAmp = lerpF(0.30f, 0.14f, sim.zenCalm)
        val twinkle = ((1f - twAmp) + twAmp * twWave).coerceIn(0.32f, 1.0f)
        val tierFade = when (s.tier) {
            0 -> 1.0f
            1 -> 0.93f
            else -> (0.66f + sim.curiosity * 0.14f).coerceAtMost(0.84f)
        }
        projAlpha[i] = (depthAlpha * twinkle * tierFade * sleepyDim).coerceIn(0.15f, 1f)
        drawOrder[i] = i
    }

    // Depth-sort back-to-front (insertion sort on ~168 nearly-sorted ints is ultra-fast & zero-alloc)
    for (i in 1 until n) {
        val keyIdx = drawOrder[i]
        val keyZ = projZ[keyIdx]
        var j = i - 1
        while (j >= 0 && projZ[drawOrder[j]] > keyZ) {
            drawOrder[j + 1] = drawOrder[j]
            j--
        }
        drawOrder[j + 1] = keyIdx
    }

    // 5. Gossamer iridescent constellation filaments + traveling semantic light pulses
    val maxLinkDist = cloudRadius * (0.30f + sim.orderFactor * 0.15f + sim.wPlanning * 0.04f)
    val maxLinkDistSq = maxLinkDist * maxLinkDist
    var filamentBudget = if (isThinking || isListening || sim.wAnalytic > 0.4f || sim.wAgentic > 0.4f) 80 else 54
    val pulseVisibility = (sim.focus * 0.55f + sim.wAgentic * 0.65f + sim.wAnalytic * 0.50f +
        sim.smoothVoice * 0.45f + (if (isThinking) 0.55f else 0f) + sim.surgeEnergy * 0.5f).coerceIn(0f, 1f)
    var pulseIndex = 0

    for (a in 0 until n) {
        if (filamentBudget <= 0) break
        val sa = stars[a]
        if (sa.tier == 2 || (!sa.isHero && a % 2 != 0)) continue
        val ax = projX[a]
        val ay = projY[a]
        val az = projZ[a]
        if (az < -0.55f) continue

        for (b in (a + 1) until min(a + 24, n)) {
            if (filamentBudget <= 0) break
            val sb = stars[b]
            if (sb.tier == 2) continue
            val bx = projX[b]
            val by = projY[b]
            val dx = bx - ax
            val dy = by - ay
            val dSq = dx * dx + dy * dy
            if (dSq in 64f..maxLinkDistSq) {
                val proximity = 1f - sqrt(dSq) / maxLinkDist
                val lineAlpha = proximity * (0.11f + sim.orderFactor * 0.15f + sim.smoothVoice * 0.10f +
                    sim.surgeEnergy * 0.08f) * min(projAlpha[a], projAlpha[b])
                if (lineAlpha > 0.02f) {
                    val lineHue = (sa.hueSeed + sim.shimmerPhase + az * 0.18f).mod(1f)
                    val lineColor = sampleSemanticColor(
                        t = lineHue,
                        paletteTint = palette.core,
                        semanticTint = semanticTint,
                        tintWeight = semanticTintWeight * 0.75f,
                        valence = sim.valence
                    )
                    drawLine(
                        color = lineColor.copy(alpha = lineAlpha.coerceAtMost(0.42f)),
                        start = Offset(ax, ay),
                        end = Offset(bx, by),
                        strokeWidth = (1.15f * scaleFactor).coerceIn(0.95f, 2.1f),
                        cap = StrokeCap.Round
                    )

                    // Traveling light spark along active constellation filaments
                    if (pulseVisibility > 0.18f && (pulseIndex % 4 == 0)) {
                        val travelT = (sim.filamentPhase * (1f + (pulseIndex % 3) * 0.22f) + a * 0.13f).mod(1f)
                        val px = ax + dx * travelT
                        val py = ay + dy * travelT
                        val sparkEnvelope = sin(travelT * PI.toFloat())
                        val sparkAlpha = (sparkEnvelope * pulseVisibility * proximity * 0.75f).coerceIn(0f, 0.85f)
                        if (sparkAlpha > 0.05f) {
                            drawCircle(
                                color = lerp(lineColor, Color.White, 0.6f).copy(alpha = sparkAlpha),
                                radius = (1.8f * scaleFactor * (0.7f + sim.smoothVoice * 0.45f)).coerceIn(1.2f, 3.4f),
                                center = Offset(px, py)
                            )
                        }
                    }
                    pulseIndex++
                    filamentBudget--
                }
            }
        }
    }

    // 6. Render stars back-to-front as crisp pinpoint starlight & tapered 4-point celestial gleams
    val proudLift = if (mood == AvatarMood.PROUD) 0.15f else 0f
    for (k in 0 until n) {
        val idx = drawOrder[k]
        val s = stars[idx]
        val sx = projX[idx]
        val sy = projY[idx]
        val sz = projZ[idx]
        val alpha = projAlpha[idx]
        val depthScale = ((sz + 2.2f) / 2.5f).coerceIn(0.45f, 1.45f)

        val iridT = (s.hueSeed + sim.shimmerPhase + sz * 0.24f + (sx - center.x) / (cloudRadius * 3.4f)).mod(1f)
        val baseStarColor = sampleSemanticColor(
            t = iridT,
            paletteTint = if (isListening) Color(0xFF7DF9E8) else palette.primary,
            semanticTint = semanticTint,
            tintWeight = semanticTintWeight,
            valence = sim.valence
        )
        val starColor = lerp(
            lerp(baseStarColor, Color(0xFF66D4FF), updatePulse * 0.28f),
            Color.White,
            0.06f + updatePulse * 0.08f
        )

        val voiceBoost = if (s.tier == 0) {
            1f + sim.smoothVoice * 0.28f + sim.surgeEnergy * 0.14f + proudLift + updatePulse * 0.16f
        } else {
            1f + sim.smoothVoice * 0.16f + sim.surgeEnergy * 0.08f + updatePulse * 0.10f
        }
        val coreR = s.baseSize * DEFAULT_STAR_SIZE_SCALE * scaleFactor * depthScale * voiceBoost
        val pos = Offset(sx, sy)

        // Soft, luminous starlight halo (gentle aura without overpowering glare)
        if (s.isHero && sz > -0.45f) {
            drawCircle(
                color = starColor.copy(alpha = (alpha * 0.08f).coerceAtMost(0.12f)),
                radius = coreR * 2.5f,
                center = pos
            )
            drawCircle(
                color = starColor.copy(alpha = (alpha * 0.14f).coerceAtMost(0.21f)),
                radius = coreR * 1.6f,
                center = pos
            )
        } else if (s.tier <= 1 && sz > -0.20f) {
            drawCircle(
                color = starColor.copy(alpha = (alpha * 0.12f).coerceAtMost(0.18f)),
                radius = coreR * 1.5f,
                center = pos
            )
        }

        // Tapered 4-point celestial star gleam on hero stars (muted shine and smooth non-bouncy flare)
        if (s.isHero && sz > -0.45f) {
            val flareWave = 0.5f + 0.5f * sin(sim.breathAngle * s.twinkleSpeed + s.phase)
            val flareAmp = lerpF(0.28f, 0.09f, sim.zenCalm)
            val twinkleFlare = (1f - flareAmp * 0.5f) + flareAmp * flareWave
            val rayLen = coreR * (2.35f + sim.smoothVoice * 1.45f + sim.arousal * 0.38f * (1f - sim.zenCalm * 0.65f) + sim.surgeEnergy * 0.65f) * twinkleFlare
            drawCelestialStar(
                path = sim.starPath,
                center = pos,
                rx = rayLen * 0.88f,
                ry = rayLen * 1.12f,
                waist = coreR * 0.44f,
                color = starColor.copy(alpha = (alpha * 0.50f).coerceAtMost(0.58f))
            )
            drawCelestialStar(
                path = sim.starPath,
                center = pos,
                rx = rayLen * 0.50f,
                ry = rayLen * 0.64f,
                waist = coreR * 0.28f,
                color = lerp(starColor, Color.White, 0.52f).copy(alpha = (alpha * 0.52f).coerceAtMost(0.60f))
            )
        } else if (s.tier <= 1 && s.baseSize > 1.35f && sz > -0.05f) {
            val microLen = coreR * (1.42f + sim.surgeEnergy * 0.25f)
            drawCelestialStar(
                path = sim.starPath,
                center = pos,
                rx = microLen * 0.85f,
                ry = microLen,
                waist = coreR * 0.40f,
                color = lerp(starColor, Color.White, 0.22f).copy(alpha = (alpha * 0.45f).coerceAtMost(0.54f))
            )
        }

        // Soft luminous star body & restrained inner core (larger presence, not glaring)
        drawCircle(
            color = starColor.copy(alpha = (alpha * 0.76f).coerceAtMost(0.80f)),
            radius = coreR * 0.95f,
            center = pos
        )
        drawCircle(
            color = lerp(starColor, Color.White, 0.68f).copy(alpha = (alpha * 0.54f).coerceAtMost(0.62f)),
            radius = (coreR * 0.28f).coerceAtLeast(0.85f),
            center = pos
        )
    }

    // 7. Subtle ethereal accessory accents
    drawCelestialAccessory(
        accessory = persona.accessory,
        center = center,
        cloudRadius = cloudRadius,
        shimmerPhase = sim.shimmerPhase,
        breathPhase = sim.breathAngle,
        paletteCore = palette.core,
        semanticTint = semanticTint,
        starPath = sim.starPath
    )

    // 8. Interactive iridescent starlight motes on tap
    for (i in 0 until sim.tapMotes.size) {
        val m = sim.tapMotes[i]
        val mColor = sampleSemanticColor(
            t = (m.hueSeed + sim.shimmerPhase) % 1f,
            paletteTint = palette.core,
            semanticTint = semanticTint,
            tintWeight = 0.24f,
            valence = sim.valence
        )
        val mPos = Offset(m.x, m.y)
        val r = m.size * m.life
        drawCelestialStar(
            path = sim.starPath,
            center = mPos,
            rx = r * 2.2f,
            ry = r * 2.6f,
            waist = r * 0.35f,
            color = mColor.copy(alpha = m.life * 0.85f)
        )
        drawCircle(
            color = Color.White.copy(alpha = m.life * 0.95f),
            radius = (r * 0.42f).coerceAtLeast(0.8f),
            center = mPos
        )
    }
}

private fun computeSemanticTint(
    sim: StarFieldSimState,
    palette: AvatarPalette,
    mood: AvatarMood,
    isListening: Boolean
): Color {
    if (isListening) return Color(0xFF7DF9E8)
    var tint = palette.primary

    // Blend valence & affective warmth
    if (sim.valence > 0.08f) {
        val warmJoy = lerp(Color(0xFFFFDF9E), Color(0xFFFF9BD6), sim.warmth.coerceIn(0f, 1f))
        tint = lerp(tint, warmJoy, (sim.valence * 0.55f).coerceIn(0f, 0.55f))
    } else if (sim.valence < -0.08f) {
        val tenseTone = lerp(Color(0xFF728DFF), Color(0xFFFF7A8A), sim.arousal.coerceIn(0f, 1f))
        tint = lerp(tint, tenseTone, (-sim.valence * 0.60f).coerceIn(0f, 0.60f))
    }

    // Topic harmonic accents
    if (sim.wAnalytic > 0.05f) tint = lerp(tint, Color(0xFF5CEFFF), sim.wAnalytic * 0.48f)
    if (sim.wCreative > 0.05f) tint = lerp(tint, Color(0xFFD28CFF), sim.wCreative * 0.48f)
    if (sim.wPlanning > 0.05f) tint = lerp(tint, Color(0xFFFFD88A), sim.wPlanning * 0.42f)
    if (sim.wEmpathetic > 0.05f) tint = lerp(tint, Color(0xFFFF9BB8), sim.wEmpathetic * 0.52f)
    if (sim.wAgentic > 0.05f) tint = lerp(tint, Color(0xFF6EFFD0), sim.wAgentic * 0.46f)
    if (sim.wUrgent > 0.05f) tint = lerp(tint, Color(0xFFFF7B6B), sim.wUrgent * 0.62f)

    // Explicit mood accent
    when (mood) {
        AvatarMood.LOVE -> tint = lerp(tint, Color(0xFFFF8EC7), 0.55f)
        AvatarMood.EXCITED -> tint = lerp(tint, Color(0xFFFFE082), 0.40f)
        AvatarMood.CURIOUS -> tint = lerp(tint, Color(0xFF8BE9FD), 0.40f)
        AvatarMood.SLEEPY -> tint = lerp(tint, Color(0xFF8AA2E8), 0.42f)
        else -> Unit
    }
    return tint
}

/**
 * Generates a deterministic 3D cloud of 168 semi-organized stars tailored to the chosen form.
 */
private fun generateStarCloud(form: AvatarForm): List<CloudStar> {
    val rng = Random(42079 + form.ordinal * 997)
    val goldenAngle = (PI * (3.0 - sqrt(5.0))).toFloat()
    val total = 168
    return List(total) { i ->
        val (tier, tierIndex, tierCount) = when {
            i < 50 -> Triple(0, i, 50)
            i < 126 -> Triple(1, i - 50, 76)
            else -> Triple(2, i - 126, total - 126)
        }

        val frac = (tierIndex + 0.5f) / tierCount.toFloat()
        val phi = acos(1f - 2f * frac)
        val theta = goldenAngle * (tierIndex + tier * 17)

        val jitter = when (tier) {
            0 -> 0.18f
            1 -> 0.28f
            else -> 0.50f
        }
        var ux = sin(phi) * cos(theta) + (rng.nextFloat() - 0.5f) * jitter
        var uy = cos(phi) + (rng.nextFloat() - 0.5f) * jitter
        var uz = sin(phi) * sin(theta) + (rng.nextFloat() - 0.5f) * jitter

        when (form) {
            AvatarForm.STARLIGHT_ORB -> {
                ux *= 1.04f
                uy *= 0.98f
            }
            AvatarForm.SPROUT_SPIRIT -> {
                uy *= 0.52f
                ux *= 1.24f
                uz *= 1.24f
            }
            AvatarForm.ASTRAL_CAT -> {
                ux *= 0.72f
                uy *= 1.32f
                uz *= 0.72f
            }
            AvatarForm.CYBER_KITSUNE -> {
                val l1 = (abs(ux) + abs(uy) + abs(uz)).coerceAtLeast(0.01f)
                ux = (ux * 0.55f + (ux / l1) * 0.45f) * 1.1f
                uy = (uy * 0.55f + (uy / l1) * 0.45f) * 1.1f
                uz = (uz * 0.55f + (uz / l1) * 0.45f) * 1.1f
            }
            AvatarForm.RETRO_BOT -> {
                ux = ux.coerceIn(-0.78f, 0.78f) * 1.18f
                uy = uy.coerceIn(-0.78f, 0.78f) * 1.18f
                uz = uz.coerceIn(-0.78f, 0.78f) * 1.18f
            }
        }

        val norm = sqrt(ux * ux + uy * uy + uz * uz).coerceAtLeast(0.001f)
        ux /= norm
        uy /= norm
        uz /= norm

        val shellRadius = when (tier) {
            0 -> 0.10f + rng.nextFloat() * 0.36f
            1 -> 0.42f + rng.nextFloat() * 0.42f
            else -> 0.80f + rng.nextFloat() * 0.42f
        }
        val isHero = (tier == 0 && i % 4 == 0) || (tier == 1 && i % 7 == 0)
        val baseSize = when {
            isHero -> 2.3f + rng.nextFloat() * 1.4f
            tier == 0 -> 1.3f + rng.nextFloat() * 1.1f
            tier == 1 -> 1.0f + rng.nextFloat() * 1.0f
            else -> 0.7f + rng.nextFloat() * 0.8f
        }

        CloudStar(
            bx = ux,
            by = uy,
            bz = uz,
            shellRadius = shellRadius,
            baseSize = baseSize,
            twinkleSpeed = 0.75f + rng.nextFloat() * 1.45f,
            phase = rng.nextFloat() * TWO_PI,
            hueSeed = (frac * 1.7f + rng.nextFloat() * 0.25f) % 1f,
            orbitTilt = (rng.nextFloat() - 0.5f) * 0.35f,
            tier = tier,
            isHero = isHero
        )
    }
}

private fun generateDeepFieldStars(): List<DeepFieldStar> {
    val rng = Random(13371)
    return List(34) {
        DeepFieldStar(
            xNorm = rng.nextFloat(),
            yNorm = rng.nextFloat(),
            radius = 0.7f + rng.nextFloat() * 1.2f,
            phase = rng.nextFloat() * TWO_PI,
            hueSeed = rng.nextFloat()
        )
    }
}

private val IRIDESCENT_STOPS = arrayOf(
    Color(0xFF3FA9FF), // Electric celestial sapphire blue
    Color(0xFF66C7FF), // Luminous sky-cerulean blue
    Color(0xFF3D7BFF), // Deep royal cobalt blue
    Color(0xFF8AA8FF), // Moonstone periwinkle blue
    Color(0xFFC98CFF), // Prism violet
    Color(0xFFA6E3FF), // Ice-blue starlight
    Color(0xFFFFDF9E), // Champagne starlight gold glint
    Color(0xFF5CEFFF), // Opalescent cyan-blue
    Color(0xFF3FA9FF)  // Wrap cleanly
)

private fun sampleSemanticColor(
    t: Float,
    paletteTint: Color,
    semanticTint: Color,
    tintWeight: Float,
    valence: Float
): Color {
    val wrapped = ((t % 1f) + 1f) % 1f
    val scaled = wrapped * (IRIDESCENT_STOPS.size - 1)
    val idx = scaled.toInt().coerceIn(0, IRIDESCENT_STOPS.size - 2)
    val localT = scaled - idx
    val spectral = lerp(IRIDESCENT_STOPS[idx], IRIDESCENT_STOPS[idx + 1], localT)
    val blendedTint = lerp(paletteTint, semanticTint, 0.58f)
    val base = lerp(spectral, blendedTint, tintWeight.coerceIn(0f, 1f))
    return if (valence > 0.25f) {
        lerp(base, Color(0xFFFFF4E0), ((valence - 0.25f) * 0.16f).coerceIn(0f, 0.14f))
    } else {
        base
    }
}

private fun DrawScope.drawCelestialStar(
    path: Path,
    center: Offset,
    rx: Float,
    ry: Float,
    waist: Float,
    color: Color
) {
    val cx = center.x
    val cy = center.y
    path.reset()
    path.moveTo(cx, cy - ry)
    path.quadraticTo(cx + waist * 0.32f, cy - waist * 0.32f, cx + rx, cy)
    path.quadraticTo(cx + waist * 0.32f, cy + waist * 0.32f, cx, cy + ry)
    path.quadraticTo(cx - waist * 0.32f, cy + waist * 0.32f, cx - rx, cy)
    path.quadraticTo(cx - waist * 0.32f, cy - waist * 0.32f, cx, cy - ry)
    path.close()
    drawPath(path = path, color = color)
}

private fun DrawScope.drawCelestialAccessory(
    accessory: AvatarAccessory,
    center: Offset,
    cloudRadius: Float,
    shimmerPhase: Float,
    breathPhase: Float,
    paletteCore: Color,
    semanticTint: Color,
    starPath: Path
) {
    if (accessory == AvatarAccessory.NONE) return
    val c = sampleSemanticColor((shimmerPhase + 0.25f) % 1f, paletteCore, semanticTint, 0.28f, 0f)
    val floatY = sin(breathPhase * 1.2f) * 5f
    when (accessory) {
        AvatarAccessory.NONE -> Unit
        AvatarAccessory.SPARKLE_HALO -> {
            drawOval(
                color = c.copy(alpha = 0.55f),
                topLeft = Offset(center.x - cloudRadius * 0.72f, center.y - cloudRadius * 1.18f + floatY),
                size = Size(cloudRadius * 1.44f, cloudRadius * 0.26f),
                style = Stroke(width = 2.4f)
            )
        }
        AvatarAccessory.STAR_GLASSES -> {
            drawOval(
                color = c.copy(alpha = 0.36f),
                topLeft = Offset(center.x - cloudRadius * 1.18f, center.y - cloudRadius * 0.24f),
                size = Size(cloudRadius * 2.36f, cloudRadius * 0.48f),
                style = Stroke(width = 2.0f)
            )
        }
        AvatarAccessory.CYBER_HEADPHONES -> {
            drawArc(
                color = c.copy(alpha = 0.45f),
                startAngle = 145f,
                sweepAngle = 70f,
                useCenter = false,
                topLeft = Offset(center.x - cloudRadius * 1.15f, center.y - cloudRadius * 1.15f),
                size = Size(cloudRadius * 2.3f, cloudRadius * 2.3f),
                style = Stroke(width = 2.6f, cap = StrokeCap.Round)
            )
            drawArc(
                color = c.copy(alpha = 0.45f),
                startAngle = -35f,
                sweepAngle = 70f,
                useCenter = false,
                topLeft = Offset(center.x - cloudRadius * 1.15f, center.y - cloudRadius * 1.15f),
                size = Size(cloudRadius * 2.3f, cloudRadius * 2.3f),
                style = Stroke(width = 2.6f, cap = StrokeCap.Round)
            )
        }
        AvatarAccessory.ROYAL_CROWN -> {
            val y = center.y - cloudRadius * 1.16f + floatY
            drawCelestialStar(starPath, Offset(center.x, y - 10f), 11f, 15f, 3.2f, Color(0xFFFFE7B8).copy(alpha = 0.9f))
            drawCelestialStar(starPath, Offset(center.x - 32f, y + 6f), 7f, 10f, 2.2f, c.copy(alpha = 0.78f))
            drawCelestialStar(starPath, Offset(center.x + 32f, y + 6f), 7f, 10f, 2.2f, c.copy(alpha = 0.78f))
        }
    }
}
