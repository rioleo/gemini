package com.geminicharm.ui.avatar

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import com.geminicharm.model.AvatarMood
import com.geminicharm.model.CharmPersona
import com.geminicharm.model.FaceGazeState
import com.geminicharm.model.LiveConnectionState
import com.geminicharm.model.MotionState

/**
 * Ethereal, living OLED presence for Gemini Luna:
 * A volumetric 3D cloud of 168 semi-organized iridescent stars suspended in pure black space.
 *
 * Driven by a continuous frame-delta physics & curl-flow simulation that reacts organically to:
 * - Conversation context (analytical/code, creative/poetic, planning, empathetic, urgent, agentic)
 * - Semantic sentiment (valence, arousal, curiosity, focus, warmth, conversational momentum)
 * - Voice energy (blooms on speech, coalesces into harmonic order while listening)
 * - Device motion (3D accelerometer parallax) and touch (starlight ripple bursts)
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
    modifier: Modifier = Modifier,
    starFieldContext: StarFieldContext = StarFieldContext(),
    faceGaze: FaceGazeState = FaceGazeState(),
    isUpdatePulseActive: Boolean = false,
    centerYFraction: Float = 0.43f
) {
    val sim = remember { StarFieldSimState(persona.form) }
    sim.ensureForm(persona.form)

    val latestMood by rememberUpdatedState(mood)
    val latestLiveState by rememberUpdatedState(liveState)
    val latestInputLevel by rememberUpdatedState(inputLevel)
    val latestOutputLevel by rememberUpdatedState(outputLevel)
    val latestMotion by rememberUpdatedState(motion)
    val latestContext by rememberUpdatedState(starFieldContext)
    val latestFaceGaze by rememberUpdatedState(faceGaze)
    val latestUpdatePulseActive by rememberUpdatedState(isUpdatePulseActive)
    val latestCenterYFraction by rememberUpdatedState(centerYFraction)

    var frameTick by remember { mutableLongStateOf(0L) }

    LaunchedEffect(Unit) {
        var lastNanos = 0L
        while (true) {
            withFrameNanos { frameNanos ->
                val dt = if (lastNanos == 0L) {
                    1f / 60f
                } else {
                    ((frameNanos - lastNanos) / 1_000_000_000f)
                }
                lastNanos = frameNanos
                sim.step(
                    dtRaw = dt,
                    mood = latestMood,
                    liveState = latestLiveState,
                    inputLevel = latestInputLevel,
                    outputLevel = latestOutputLevel,
                    motion = latestMotion,
                    context = latestContext,
                    faceGaze = latestFaceGaze,
                    isUpdatePulseActive = latestUpdatePulseActive,
                    targetCenterYFraction = latestCenterYFraction
                )
                frameTick++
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
                        sim.addTapBurst(tapOffset)
                    },
                    onDoubleTap = { onDoubleTapVision() }
                )
            }
    ) {
        // Reading frameTick inside DrawScope invalidates only the draw phase at display refresh rate.
        @Suppress("UNUSED_VARIABLE")
        val tick = frameTick
        renderStarField(
            sim = sim,
            persona = persona,
            mood = latestMood,
            liveState = latestLiveState,
            motion = latestMotion
        )
    }
}
