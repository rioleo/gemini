package com.geminicharm.ui.avatar

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.geminicharm.AudioLevelState
import com.geminicharm.model.AvatarMood
import com.geminicharm.model.AvatarPalette
import com.geminicharm.model.LiveConnectionState
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

private val SPEAKER_ACCENT = Color(0xFF3BF0C5)

/**
 * Dual-channel live demo HUD displaying both the Speaker ("YOU") and Luna transcripts
 * side-by-side vertically, each paired with an isolated real-time acoustic bar visualizer.
 */
@Composable
fun LiveTranscriptVisualizer(
    speakerTranscript: String,
    lunaTranscript: String,
    lunaName: String,
    palette: AvatarPalette,
    mood: AvatarMood,
    liveState: LiveConnectionState,
    isPttHeld: Boolean,
    isModelSpeaking: Boolean,
    audioLevelsFlow: StateFlow<AudioLevelState>,
    modifier: Modifier = Modifier
) {
    val isThinking = mood == AvatarMood.THINKING || liveState == LiveConnectionState.CONNECTING
    val borderColor = when {
        isPttHeld -> SPEAKER_ACCENT.copy(alpha = 0.55f)
        isModelSpeaking -> palette.primary.copy(alpha = 0.55f)
        isThinking -> palette.secondary.copy(alpha = 0.42f)
        else -> Color(0xFF232B44).copy(alpha = 0.85f)
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .widthIn(max = 736.dp)
            .clip(RoundedCornerShape(22.dp))
            .background(Color(0xFF0A0D16).copy(alpha = 0.82f))
            .border(1.5.dp, borderColor, RoundedCornerShape(22.dp))
            .animateContentSize(animationSpec = tween(220, easing = FastOutSlowInEasing))
            .padding(horizontal = 18.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(11.dp)
    ) {
        // Channel 1: Speaker ("YOU")
        TranscriptChannelRow(
            label = "YOU",
            accentColor = SPEAKER_ACCENT,
            isActive = isPttHeld,
            isPulsing = false,
            transcript = speakerTranscript,
            placeholder = when {
                isPttHeld -> "Listening…"
                lunaTranscript.isBlank() -> "Hold mic to speak — live transcript appears here"
                else -> "Ready for next turn"
            },
            maxTextHeightDp = 86,
            audioLevelsFlow = audioLevelsFlow,
            isInputChannel = true
        )

        HorizontalDivider(
            thickness = 1.dp,
            color = Color(0xFF1A2033).copy(alpha = 0.9f)
        )

        // Channel 2: Luna
        TranscriptChannelRow(
            label = lunaName.uppercase(),
            accentColor = palette.core,
            isActive = isModelSpeaking,
            isPulsing = isThinking && !isModelSpeaking,
            transcript = lunaTranscript,
            placeholder = when {
                liveState == LiveConnectionState.CONNECTING -> "Connecting to Gemini Live…"
                isThinking -> "Thinking…"
                speakerTranscript.isBlank() -> "Luna's live response will appear here"
                else -> "Standing by"
            },
            maxTextHeightDp = 115,
            audioLevelsFlow = audioLevelsFlow,
            isInputChannel = false
        )
    }
}

@Composable
private fun TranscriptChannelRow(
    label: String,
    accentColor: Color,
    isActive: Boolean,
    isPulsing: Boolean,
    transcript: String,
    placeholder: String,
    maxTextHeightDp: Int,
    audioLevelsFlow: StateFlow<AudioLevelState>,
    isInputChannel: Boolean
) {
    val scrollState = rememberScrollState()
    LaunchedEffect(transcript) {
        if (transcript.isNotBlank()) {
            scrollState.animateScrollTo(scrollState.maxValue)
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(
                            if (isActive || isPulsing) accentColor
                            else accentColor.copy(alpha = 0.35f)
                        )
                )
                Text(
                    text = label,
                    color = if (isActive || isPulsing) accentColor else Color(0xFFD0DAF2),
                    fontSize = 16.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.6.sp
                )
            }

            // Isolated high-frequency waveform strip (30Hz emissions recompose only this bar canvas)
            ChannelAudioBars(
                audioLevelsFlow = audioLevelsFlow,
                isInputChannel = isInputChannel,
                isActive = isActive,
                isPulsing = isPulsing,
                accentColor = accentColor
            )
        }

        val hasText = transcript.isNotBlank()
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 29.dp, max = maxTextHeightDp.dp)
                .verticalScroll(scrollState)
        ) {
            Text(
                text = if (hasText) transcript else placeholder,
                color = if (hasText) Color.White else Color(0xFFB8C4E0),
                fontSize = 21.sp,
                lineHeight = 29.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = if (hasText) FontWeight.Normal else FontWeight.Medium,
                fontStyle = if (hasText) FontStyle.Normal else FontStyle.Italic
            )
        }
    }
}

@Composable
private fun ChannelAudioBars(
    audioLevelsFlow: StateFlow<AudioLevelState>,
    isInputChannel: Boolean,
    isActive: Boolean,
    isPulsing: Boolean,
    accentColor: Color
) {
    val levels by audioLevelsFlow.collectAsState()
    val rawLevel = if (isInputChannel) {
        if (isActive) levels.inputLevel else 0f
    } else {
        levels.outputLevel
    }

    val infinite = rememberInfiniteTransition(label = "transcript_wave")
    val wavePhase by infinite.animateFloat(
        initialValue = 0f,
        targetValue = (2f * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(1100, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "wave_phase"
    )

    Canvas(
        modifier = Modifier
            .width(90.dp)
            .height(22.dp)
    ) {
        val barCount = 9
        val spacing = size.width / barCount
        val barWidth = (spacing * 0.52f).coerceAtLeast(3.2f)
        val centerY = size.height * 0.5f

        for (i in 0 until barCount) {
            val normPos = (i - (barCount - 1) * 0.5f) / ((barCount - 1) * 0.5f)
            val envelope = 1f - 0.48f * normPos * normPos
            val harmonic = 0.5f + 0.5f * sin(wavePhase * 1.4f + i * 0.85f)

            val level = when {
                isActive -> (0.20f + rawLevel * 1.35f * (0.45f + 0.55f * harmonic)).coerceIn(0.18f, 1f)
                isPulsing -> (0.18f + 0.36f * abs(sin(wavePhase + i * 0.55f))).coerceIn(0.15f, 0.65f)
                else -> 0.14f
            }
            val barH = (size.height * level * envelope).coerceAtLeast(3.6f)
            val x = i * spacing + (spacing - barWidth) * 0.5f
            val alpha = when {
                isActive -> 0.55f + 0.45f * level
                isPulsing -> 0.45f + 0.30f * level
                else -> 0.22f
            }
            drawRoundRect(
                color = accentColor.copy(alpha = alpha.coerceIn(0.18f, 1f)),
                topLeft = Offset(x, centerY - barH * 0.5f),
                size = Size(barWidth, barH),
                cornerRadius = CornerRadius(barWidth * 0.5f, barWidth * 0.5f)
            )
        }
    }
}
