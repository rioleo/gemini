package com.geminicharm.ui.avatar

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import com.geminicharm.model.AvatarAccessory
import com.geminicharm.model.AvatarForm
import com.geminicharm.model.AvatarMood
import com.geminicharm.model.CharmPersona
import com.geminicharm.model.LiveConnectionState
import com.geminicharm.model.MotionState
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Deterministic 3D star particle belonging to Luna's semi-organized iridescent star cloud.
 */
private data class CloudStar(
    val bx: Float,           // Base unit-sphere X
    val by: Float,           // Base unit-sphere Y
    val bz: Float,           // Base unit-sphere Z
    val shellRadius: Float,  // Distance from cloud center (0.12 .. 1.48)
    val baseSize: Float,     // Visual core radius in px (scaled by screen)
    val twinkleSpeed: Float,
    val phase: Float,
    val hueSeed: Float,      // 0..1 position along the iridescent pearl/prism spectrum
    val orbitTilt: Float,    // Subtle per-star orbital drift inclination
    val tier: Int,           // 0 = dense inner core, 1 = organized lattice, 2 = loose ethereal halo
    val isHero: Boolean      // Renders delicate 4-point diffraction starlight flare
)

private data class StarMote(
    val x: Float,
    val y: Float,
    val vx: Float,
    val vy: Float,
    val size: Float,
    val hueSeed: Float,
    val life: Float = 1f
)

private data class DeepFieldStar(
    val xNorm: Float,
    val yNorm: Float,
    val radius: Float,
    val phase: Float,
    val hueSeed: Float
)

/**
 * Ethereal, living OLED presence for Gemini Luna:
 * A volumetric 3D cloud of ~190 semi-organized iridescent stars suspended in pure black space.
 * - Inner Fibonacci-structured core + mid constellation lattice with gossamer filaments + drifting halo dust.
 * - Pearlescent iridescent color shifting (opalescent cyan, moonstone violet, rose-quartz, champagne gold).
 * - Reacts organically to voice (blooms & flares), listening (coalesces into harmonic order),
 *   thinking (accelerates constellation drift), device tilt (3D parallax), and touch (starlight ripples).
 */
@Composable
fun CharmAvatarCanvas(
    persona: CharmPersona,
    mood: AvatarMood,
    liveState: LiveConnectionState,
    inputLevel: Float,
    outputLevel: Float,
    motion: MotionState,
    onPetAvatar: () -> Unit,
    onDoubleTapVision: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = persona.palette
    val infinite = rememberInfiniteTransition(label = "luna_star_cloud")

    // Slow primary 3D rotation phase (0 .. 2*PI over 26s)
    val rotPhase by infinite.animateFloat(
        initialValue = 0f,
        targetValue = (2f * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(26000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "rot"
    )

    // Ethereal breathing & twinkle phase (0 .. 2*PI over 5.4s)
    val breathPhase by infinite.animateFloat(
        initialValue = 0f,
        targetValue = (2f * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(5400, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "breath"
    )

    // Continuous iridescent spectral shimmer (0 .. 1 over 11s)
    val shimmerPhase by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(11000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "shimmer"
    )

    // Soft acoustic ripple wave when listening / speaking
    val pulseWave by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(2100, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "pulse"
    )

    // Smooth 3D tilt parallax driven by device accelerometer
    val targetTiltX = (-motion.gravityX * 5.6f).coerceIn(-56f, 56f)
    val targetTiltY = when {
        motion.isUpsideDown -> -42f
        else -> ((motion.gravityY - 7.5f) * 3.8f).coerceIn(-34f, 34f)
    }
    val targetYawTilt = (-motion.gravityX * 0.048f).coerceIn(-0.45f, 0.45f)
    val targetPitchTilt = ((motion.gravityY - 7.5f) * 0.036f).coerceIn(-0.38f, 0.38f)

    val parallaxX by animateFloatAsState(
        targetValue = targetTiltX,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 120f),
        label = "px"
    )
    val parallaxY by animateFloatAsState(
        targetValue = targetTiltY,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 120f),
        label = "py"
    )
    val yawTilt by animateFloatAsState(
        targetValue = targetYawTilt,
        animationSpec = spring(dampingRatio = 0.75f, stiffness = 110f),
        label = "yaw"
    )
    val pitchTilt by animateFloatAsState(
        targetValue = targetPitchTilt,
        animationSpec = spring(dampingRatio = 0.75f, stiffness = 110f),
        label = "pitch"
    )

    val smoothVoiceLevel by animateFloatAsState(
        targetValue = maxOf(inputLevel, outputLevel),
        animationSpec = tween(75),
        label = "voice"
    )
    val smoothOutputLevel by animateFloatAsState(
        targetValue = outputLevel,
        animationSpec = tween(75),
        label = "out_voice"
    )
    val smoothInputLevel by animateFloatAsState(
        targetValue = inputLevel,
        animationSpec = tween(75),
        label = "in_voice"
    )

    // Organization factor: listening/thinking tightens the cloud into more organized orbital harmony
    val targetOrder = when {
        mood == AvatarMood.LISTENING || smoothInputLevel > 0.04f -> 0.85f
        mood == AvatarMood.THINKING || liveState == LiveConnectionState.CONNECTING -> 0.70f
        mood == AvatarMood.SPEAKING || smoothOutputLevel > 0.04f -> 0.55f
        else -> 0.38f
    }
    val orderFactor by animateFloatAsState(
        targetValue = targetOrder,
        animationSpec = tween(650, easing = FastOutSlowInEasing),
        label = "order"
    )

    // Pre-seeded semi-organized 3D star cloud (allocated once, zero per-frame GC)
    val cloudStars = remember(persona.form) { generateStarCloud(persona.form) }
    val deepField = remember { generateDeepFieldStars() }

    // Reusable scratch buffers for zero-allocation per-frame projection & star geometry
    val projX = remember(cloudStars.size) { FloatArray(cloudStars.size) }
    val projY = remember(cloudStars.size) { FloatArray(cloudStars.size) }
    val projZ = remember(cloudStars.size) { FloatArray(cloudStars.size) }
    val projAlpha = remember(cloudStars.size) { FloatArray(cloudStars.size) }
    val drawOrder = remember(cloudStars.size) { IntArray(cloudStars.size) { it } }
    val starPath = remember { androidx.compose.ui.graphics.Path() }

    // Interactive starlight ripple motes on tap
    val tapMotes = remember { mutableStateListOf<StarMote>() }
    var lastFrameTick by remember { mutableLongStateOf(0L) }

    LaunchedEffect(tapMotes.size > 0) {
        while (tapMotes.isNotEmpty()) {
            delay(16L)
            lastFrameTick++
            var i = tapMotes.lastIndex
            while (i >= 0) {
                val m = tapMotes[i]
                val nextLife = m.life - 0.022f
                if (nextLife <= 0f) {
                    tapMotes.removeAt(i)
                } else {
                    tapMotes[i] = m.copy(
                        x = m.x + m.vx,
                        y = m.y + m.vy,
                        vx = m.vx * 0.965f,
                        vy = m.vy * 0.965f - 0.04f,
                        life = nextLife
                    )
                }
                i--
            }
        }
    }

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { tapOffset ->
                        onPetAvatar()
                        repeat(18) { idx ->
                            val angle = (idx / 18f) * 2f * PI.toFloat() + Random.nextFloat() * 0.35f
                            val speed = Random.nextFloat() * 5.2f + 1.4f
                            tapMotes.add(
                                StarMote(
                                    x = tapOffset.x,
                                    y = tapOffset.y,
                                    vx = cos(angle) * speed,
                                    vy = sin(angle) * speed,
                                    size = Random.nextFloat() * 5.5f + 2.2f,
                                    hueSeed = (idx / 18f + Random.nextFloat() * 0.15f) % 1f
                                )
                            )
                        }
                    },
                    onDoubleTap = { onDoubleTapVision() }
                )
            }
    ) {
        @Suppress("UNUSED_VARIABLE")
        val tick = lastFrameTick

        val minDim = min(size.width, size.height)
        // Condensed 25% tighter into a dense, jewel-like ethereal star cluster
        val cloudRadius = minDim * 0.285f
        val floatY = sin(breathPhase) * (minDim * 0.011f)
        val floatX = cos(breathPhase * 0.5f) * (minDim * 0.005f)
        val center = Offset(
            x = size.width * 0.5f + parallaxX + floatX,
            y = size.height * 0.43f + parallaxY + floatY
        )

        val isListening = mood == AvatarMood.LISTENING || smoothInputLevel > 0.04f
        val isSpeaking = mood == AvatarMood.SPEAKING || smoothOutputLevel > 0.04f
        val isThinking = mood == AvatarMood.THINKING || liveState == LiveConnectionState.CONNECTING

        // 1. Faint distant deep-field stardust for infinite OLED depth
        deepField.forEach { bg ->
            val tw = (sin(breathPhase * 0.9f + bg.phase) + 1f) * 0.5f
            val c = sampleIridescentColor(
                t = (bg.hueSeed + shimmerPhase * 0.5f) % 1f,
                paletteTint = palette.core,
                tintWeight = 0.22f
            )
            val bx = (bg.xNorm * size.width + parallaxX * 0.14f).mod(size.width)
            val by = (bg.yNorm * size.height + parallaxY * 0.14f).mod(size.height)
            drawCircle(
                color = c.copy(alpha = 0.04f + tw * 0.14f),
                radius = bg.radius * (minDim / 800f).coerceIn(0.8f, 1.8f),
                center = Offset(bx, by)
            )
        }

        // 2. Soft volumetric iridescent nebula veil (3 drifting translucent wisps, zero hard edge)
        val nebulaBreath = 1.0f + sin(breathPhase) * 0.05f + smoothOutputLevel * 0.22f - smoothInputLevel * 0.06f
        val veil1Color = sampleIridescentColor((shimmerPhase + 0.05f) % 1f, palette.primary, 0.28f)
        val veil2Color = sampleIridescentColor((shimmerPhase + 0.38f) % 1f, palette.secondary, 0.24f)
        val veil3Color = if (motion.isCharging && liveState == LiveConnectionState.DISCONNECTED) {
            Color(0xFF4BF5C6)
        } else {
            sampleIridescentColor((shimmerPhase + 0.72f) % 1f, palette.core, 0.20f)
        }

        val wispOffset1 = Offset(
            center.x + cos(rotPhase) * cloudRadius * 0.24f,
            center.y + sin(rotPhase) * cloudRadius * 0.18f
        )
        val wispOffset2 = Offset(
            center.x + cos(rotPhase + 2.2f) * cloudRadius * 0.26f,
            center.y + sin(rotPhase + 2.2f) * cloudRadius * 0.20f
        )
        val wispOffset3 = Offset(
            center.x + cos(rotPhase + 4.3f) * cloudRadius * 0.18f,
            center.y + sin(rotPhase + 4.3f) * cloudRadius * 0.24f
        )

        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    veil1Color.copy(alpha = 0.24f + smoothVoiceLevel * 0.14f),
                    veil3Color.copy(alpha = 0.08f),
                    Color.Transparent
                ),
                center = wispOffset1,
                radius = cloudRadius * 1.42f * nebulaBreath
            ),
            radius = cloudRadius * 1.42f * nebulaBreath,
            center = wispOffset1
        )
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    veil2Color.copy(alpha = 0.20f + smoothVoiceLevel * 0.12f),
                    veil2Color.copy(alpha = 0.04f),
                    Color.Transparent
                ),
                center = wispOffset2,
                radius = cloudRadius * 1.24f * nebulaBreath
            ),
            radius = cloudRadius * 1.24f * nebulaBreath,
            center = wispOffset2
        )

        // 3. Ethereal acoustic ripple ring when listening or speaking
        if (isListening || isSpeaking || isThinking) {
            val waveR = cloudRadius * (0.62f + pulseWave * (0.85f + smoothVoiceLevel * 0.35f))
            val waveColor = if (isListening) {
                Color(0xFF7DF9E8)
            } else {
                sampleIridescentColor((shimmerPhase + pulseWave * 0.35f) % 1f, palette.core, 0.25f)
            }
            drawCircle(
                color = waveColor.copy(alpha = (1f - pulseWave) * (0.20f + smoothVoiceLevel * 0.22f)),
                radius = waveR,
                center = center,
                style = Stroke(width = 1.6f + smoothVoiceLevel * 2.2f)
            )
        }

        // 4. Project all 3D cloud stars into screen coordinates
        val speedBoost = when {
            isThinking -> 2.0f
            isSpeaking -> 1.45f
            isListening -> 1.30f
            else -> 1.0f
        }
        val baseYaw = rotPhase * speedBoost + yawTilt
        val basePitch = sin(rotPhase * 0.5f) * 0.28f + pitchTilt
        val shakeBoost = if (motion.shakeIntensity > 0.3f) motion.shakeIntensity * 0.28f else 0f
        val scaleFactor = (minDim / 820f).coerceIn(0.75f, 2.0f)

        val n = cloudStars.size
        for (i in 0 until n) {
            val s = cloudStars[i]

            // "More or less organized": stars drift gently away from pure spherical shells
            // when idle, and coalesce into sharper harmonic order when listening/thinking
            val disorder = (1f - orderFactor) * when (s.tier) {
                0 -> 0.14f
                1 -> 0.24f
                else -> 0.42f
            }
            val driftX = sin(breathPhase * 0.85f + s.phase) * disorder
            val driftY = cos(breathPhase * 0.72f + s.phase * 1.3f) * disorder
            val driftZ = sin(breathPhase * 0.65f + s.phase * 0.7f) * disorder

            // Voice-reactive radial breathing: blooms outward on speech, tightens slightly on listen
            val radialPulse = when {
                isSpeaking -> 1.0f + smoothOutputLevel * (0.22f + 0.14f * sin(breathPhase * 2f + s.phase))
                isListening -> 0.90f - smoothInputLevel * 0.08f + sin(breathPhase * 1.5f + s.phase) * 0.03f
                else -> 1.0f + sin(breathPhase + s.phase * 0.5f) * 0.045f
            } + shakeBoost * sin(breathPhase * 6f + s.phase)

            val r = s.shellRadius * radialPulse
            val lx = (s.bx + driftX) * r
            val ly = (s.by + driftY) * r
            val lz = (s.bz + driftZ) * r

            // Differential orbital rotation per tier gives hypnotic swirling cloud depth
            val tierYaw = baseYaw * (if (s.tier == 0) 1.18f else if (s.tier == 1) 0.88f else -0.45f) + s.orbitTilt
            val cosY = cos(tierYaw)
            val sinY = sin(tierYaw)
            val rx = lx * cosY - lz * sinY
            val rz1 = lx * sinY + lz * cosY

            val cosP = cos(basePitch)
            val sinP = sin(basePitch)
            val ry = ly * cosP - rz1 * sinP
            val rz = ly * sinP + rz1 * cosP

            // Perspective depth projection (camera at z = 3.2)
            val persp = 3.2f / (3.2f - rz.coerceIn(-1.7f, 1.7f))
            projX[i] = center.x + rx * cloudRadius * persp
            projY[i] = center.y + ry * cloudRadius * persp
            projZ[i] = rz

            val depthAlpha = ((rz + 1.45f) / 2.9f).coerceIn(0.14f, 1.0f)
            val twinkle = 0.58f + 0.42f * sin(breathPhase * s.twinkleSpeed + s.phase)
            val tierFade = when (s.tier) {
                0 -> 0.98f
                1 -> 0.86f
                else -> 0.56f
            }
            projAlpha[i] = (depthAlpha * twinkle * tierFade).coerceIn(0.08f, 1f)
            drawOrder[i] = i
        }

        // Depth-sort back-to-front (insertion sort on ~190 nearly-sorted ints is ultra-fast & zero-alloc)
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

        // 5. Gossamer iridescent constellation filaments connecting nearby organized stars
        val maxLinkDist = cloudRadius * (0.31f + orderFactor * 0.14f)
        val maxLinkDistSq = maxLinkDist * maxLinkDist
        var filamentBudget = if (isThinking || isListening) 76 else 52
        for (a in 0 until n) {
            if (filamentBudget <= 0) break
            val sa = cloudStars[a]
            if (sa.tier == 2 || (!sa.isHero && a % 2 != 0)) continue
            val ax = projX[a]
            val ay = projY[a]
            val az = projZ[a]
            if (az < -0.55f) continue

            for (b in (a + 1) until min(a + 24, n)) {
                if (filamentBudget <= 0) break
                val sb = cloudStars[b]
                if (sb.tier == 2) continue
                val dx = projX[b] - ax
                val dy = projY[b] - ay
                val dSq = dx * dx + dy * dy
                if (dSq in 64f..maxLinkDistSq) {
                    val proximity = 1f - sqrt(dSq) / maxLinkDist
                    val lineAlpha = proximity * (0.11f + orderFactor * 0.14f + smoothVoiceLevel * 0.10f) *
                        min(projAlpha[a], projAlpha[b])
                    if (lineAlpha > 0.02f) {
                        val lineHue = (sa.hueSeed + shimmerPhase + az * 0.18f).mod(1f)
                        val lineColor = sampleIridescentColor(lineHue, palette.core, 0.14f)
                        drawLine(
                            color = lineColor.copy(alpha = lineAlpha.coerceAtMost(0.40f)),
                            start = Offset(ax, ay),
                            end = Offset(projX[b], projY[b]),
                            strokeWidth = (1.15f * scaleFactor).coerceIn(0.95f, 2.1f),
                            cap = StrokeCap.Round
                        )
                        filamentBudget--
                    }
                }
            }
        }

        // 6. Render stars back-to-front as crisp pinpoint starlight & tapered 4-point celestial gleams
        for (k in 0 until n) {
            val idx = drawOrder[k]
            val s = cloudStars[idx]
            val sx = projX[idx]
            val sy = projY[idx]
            val sz = projZ[idx]
            val alpha = projAlpha[idx]
            val depthScale = ((sz + 2.2f) / 2.5f).coerceIn(0.45f, 1.45f)

            // Iridescent color shifts smoothly with 3D angle + shimmerPhase + voice energy
            val iridT = (s.hueSeed + shimmerPhase + sz * 0.24f + (sx - center.x) / (cloudRadius * 3.4f)).mod(1f)
            val starColor = sampleIridescentColor(
                t = iridT,
                paletteTint = if (isListening) Color(0xFF7DF9E8) else palette.primary,
                tintWeight = if (isListening) 0.22f else 0.10f
            )

            val voiceBoost = if (s.tier == 0) 1f + smoothVoiceLevel * 0.42f else 1f + smoothVoiceLevel * 0.22f
            val coreR = s.baseSize * scaleFactor * depthScale * voiceBoost
            val pos = Offset(sx, sy)

            // Subtle, feather-soft glow (no hard reticle/bullseye ring!)
            if (s.isHero && sz > -0.35f) {
                val glowR = coreR * 3.8f
                drawCircle(
                    color = starColor.copy(alpha = (alpha * 0.07f).coerceAtMost(0.11f)),
                    radius = glowR,
                    center = pos
                )
                drawCircle(
                    color = starColor.copy(alpha = (alpha * 0.15f).coerceAtMost(0.22f)),
                    radius = coreR * 2.1f,
                    center = pos
                )
            } else if (s.tier <= 1 && sz > 0.05f) {
                drawCircle(
                    color = starColor.copy(alpha = (alpha * 0.14f).coerceAtMost(0.20f)),
                    radius = coreR * 2.0f,
                    center = pos
                )
            }

            // Tapered 4-point celestial star gleam on hero stars (curved astroid rays, NOT crosshairs!)
            if (s.isHero && sz > -0.45f) {
                val twinkleFlare = 0.72f + 0.48f * abs(sin(breathPhase * s.twinkleSpeed + s.phase))
                val rayLen = coreR * (3.6f + smoothVoiceLevel * 2.6f) * twinkleFlare
                // Soft iridescent outer star gleam
                drawCelestialStar(
                    path = starPath,
                    center = pos,
                    rx = rayLen * 0.88f,
                    ry = rayLen * 1.12f,
                    waist = coreR * 0.48f,
                    color = starColor.copy(alpha = (alpha * 0.82f).coerceAtMost(0.95f))
                )
                // Blazing incandescent white inner star sparkle
                drawCelestialStar(
                    path = starPath,
                    center = pos,
                    rx = rayLen * 0.50f,
                    ry = rayLen * 0.64f,
                    waist = coreR * 0.28f,
                    color = Color.White.copy(alpha = (alpha * 0.96f).coerceAtMost(1f))
                )
            } else if (s.tier <= 1 && s.baseSize > 1.35f && sz > 0.1f) {
                // Subtle micro-twinkle diamond for medium foreground stars
                val microLen = coreR * 2.1f
                drawCelestialStar(
                    path = starPath,
                    center = pos,
                    rx = microLen * 0.85f,
                    ry = microLen,
                    waist = coreR * 0.42f,
                    color = lerp(starColor, Color.White, 0.45f).copy(alpha = (alpha * 0.85f).coerceAtMost(0.95f))
                )
            }

            // Pinpoint incandescent star nucleus
            drawCircle(
                color = starColor.copy(alpha = (alpha * 1.05f).coerceAtMost(1f)),
                radius = coreR * 0.85f,
                center = pos
            )
            drawCircle(
                color = Color.White.copy(alpha = (alpha * 0.96f).coerceAtMost(1f)),
                radius = (coreR * 0.48f).coerceAtLeast(0.75f),
                center = pos
            )
        }

        // 7. Subtle ethereal accessory accents (celestial, never cartoon)
        drawCelestialAccessory(
            accessory = persona.accessory,
            center = center,
            cloudRadius = cloudRadius,
            shimmerPhase = shimmerPhase,
            breathPhase = breathPhase,
            paletteCore = palette.core,
            starPath = starPath
        )

        // 8. Interactive iridescent starlight motes on tap
        tapMotes.forEach { m ->
            val mColor = sampleIridescentColor((m.hueSeed + shimmerPhase) % 1f, palette.core, 0.18f)
            val mPos = Offset(m.x, m.y)
            val r = m.size * m.life
            drawCelestialStar(
                path = starPath,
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
}

/**
 * Generates a deterministic 3D cloud of 192 semi-organized stars tailored to the chosen form:
 * - Tier 0 (46 stars): Luminous Fibonacci-structured inner heart
 * - Tier 1 (88 stars): Semi-organized orbital/spiral constellation lattice
 * - Tier 2 (58 stars): Drifting peripheral stardust fading into pure black OLED space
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

        // Independent Fibonacci sphere per tier so inner core, lattice & halo wrap evenly in 3D
        val frac = (tierIndex + 0.5f) / tierCount.toFloat()
        val phi = acos(1f - 2f * frac)
        val theta = goldenAngle * (tierIndex + tier * 17)

        // Add subtle organic imperfection so the cloud feels alive ("more or less organized")
        val jitter = when (tier) {
            0 -> 0.18f
            1 -> 0.28f
            else -> 0.50f
        }
        var ux = sin(phi) * cos(theta) + (rng.nextFloat() - 0.5f) * jitter
        var uy = cos(phi) + (rng.nextFloat() - 0.5f) * jitter
        var uz = sin(phi) * sin(theta) + (rng.nextFloat() - 0.5f) * jitter

        // Subtle silhouette bias per AvatarForm while staying an ethereal star cloud
        when (form) {
            AvatarForm.STARLIGHT_ORB -> {
                // Balanced ethereal nebula cloud with slight horizontal grace
                ux *= 1.04f
                uy *= 0.98f
            }
            AvatarForm.SPROUT_SPIRIT -> {
                // Tilted spiral galaxy disc
                uy *= 0.52f
                ux *= 1.24f
                uz *= 1.24f
            }
            AvatarForm.ASTRAL_CAT -> {
                // Ethereal vertical aurora pillar
                ux *= 0.72f
                uy *= 1.32f
                uz *= 0.72f
            }
            AvatarForm.CYBER_KITSUNE -> {
                // Crystalline octahedral star cluster
                val l1 = (abs(ux) + abs(uy) + abs(uz)).coerceAtLeast(0.01f)
                ux = (ux * 0.55f + (ux / l1) * 0.45f) * 1.1f
                uy = (uy * 0.55f + (uy / l1) * 0.45f) * 1.1f
                uz = (uz * 0.55f + (uz / l1) * 0.45f) * 1.1f
            }
            AvatarForm.RETRO_BOT -> {
                // Soft harmonic lattice cube-cloud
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
            phase = rng.nextFloat() * (2f * PI).toFloat(),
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
            phase = rng.nextFloat() * (2f * PI).toFloat(),
            hueSeed = rng.nextFloat()
        )
    }
}

// Vivid iridescent mother-of-pearl / prism spectral stops
private val IRIDESCENT_STOPS = arrayOf(
    Color(0xFF5CEFFF), // Luminous opalescent cyan
    Color(0xFF8AA8FF), // Moonstone periwinkle
    Color(0xFFC98CFF), // Prism violet
    Color(0xFFFF9BE0), // Iridescent rose-opal
    Color(0xFFFFDF9E), // Champagne starlight gold
    Color(0xFF6EFFD0), // Aurora mint
    Color(0xFF5CEFFF)  // Wrap cleanly
)

private fun sampleIridescentColor(t: Float, paletteTint: Color, tintWeight: Float): Color {
    val wrapped = ((t % 1f) + 1f) % 1f
    val scaled = wrapped * (IRIDESCENT_STOPS.size - 1)
    val idx = scaled.toInt().coerceIn(0, IRIDESCENT_STOPS.size - 2)
    val localT = scaled - idx
    val spectral = lerp(IRIDESCENT_STOPS[idx], IRIDESCENT_STOPS[idx + 1], localT)
    return lerp(spectral, paletteTint, tintWeight.coerceIn(0f, 1f))
}

/**
 * Renders a razor-tapered 4-point celestial astroid star gleam using concave quadratic curves
 * (feels like genuine glittering starlight, never a flat line crosshair).
 */
private fun DrawScope.drawCelestialStar(
    path: androidx.compose.ui.graphics.Path,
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
    starPath: androidx.compose.ui.graphics.Path
) {
    if (accessory == AvatarAccessory.NONE) return
    val c = sampleIridescentColor((shimmerPhase + 0.25f) % 1f, paletteCore, 0.25f)
    val floatY = sin(breathPhase * 1.2f) * 5f
    when (accessory) {
        AvatarAccessory.NONE -> Unit
        AvatarAccessory.SPARKLE_HALO -> {
            drawOval(
                color = c.copy(alpha = 0.55f),
                topLeft = Offset(center.x - cloudRadius * 0.72f, center.y - cloudRadius * 1.18f + floatY),
                size = androidx.compose.ui.geometry.Size(cloudRadius * 1.44f, cloudRadius * 0.26f),
                style = Stroke(width = 2.4f)
            )
        }
        AvatarAccessory.STAR_GLASSES -> {
            // Subtle equatorial orbital light band
            drawOval(
                color = c.copy(alpha = 0.36f),
                topLeft = Offset(center.x - cloudRadius * 1.18f, center.y - cloudRadius * 0.24f),
                size = androidx.compose.ui.geometry.Size(cloudRadius * 2.36f, cloudRadius * 0.48f),
                style = Stroke(width = 2.0f)
            )
        }
        AvatarAccessory.CYBER_HEADPHONES -> {
            // Twin acoustic crescent arcs framing the star cloud
            drawArc(
                color = c.copy(alpha = 0.45f),
                startAngle = 145f,
                sweepAngle = 70f,
                useCenter = false,
                topLeft = Offset(center.x - cloudRadius * 1.15f, center.y - cloudRadius * 1.15f),
                size = androidx.compose.ui.geometry.Size(cloudRadius * 2.3f, cloudRadius * 2.3f),
                style = Stroke(width = 2.6f, cap = StrokeCap.Round)
            )
            drawArc(
                color = c.copy(alpha = 0.45f),
                startAngle = -35f,
                sweepAngle = 70f,
                useCenter = false,
                topLeft = Offset(center.x - cloudRadius * 1.15f, center.y - cloudRadius * 1.15f),
                size = androidx.compose.ui.geometry.Size(cloudRadius * 2.3f, cloudRadius * 2.3f),
                style = Stroke(width = 2.6f, cap = StrokeCap.Round)
            )
        }
        AvatarAccessory.ROYAL_CROWN -> {
            // Three floating zenith crown stars
            val y = center.y - cloudRadius * 1.16f + floatY
            drawCelestialStar(starPath, Offset(center.x, y - 10f), 11f, 15f, 3.2f, Color(0xFFFFE7B8).copy(alpha = 0.9f))
            drawCelestialStar(starPath, Offset(center.x - 32f, y + 6f), 7f, 10f, 2.2f, c.copy(alpha = 0.78f))
            drawCelestialStar(starPath, Offset(center.x + 32f, y + 6f), 7f, 10f, 2.2f, c.copy(alpha = 0.78f))
        }
    }
}
