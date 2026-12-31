package com.geminicharm.ui.avatar

import com.geminicharm.model.AvatarForm
import com.geminicharm.model.AvatarMood
import com.geminicharm.model.ChatMessage
import com.geminicharm.model.LiveConnectionState
import com.geminicharm.model.MotionState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SemanticStarFieldAnalyzerTest {

    @Test
    fun positiveAndWarmConversationRaisesValenceAndWarmth() {
        val ctx = SemanticStarFieldAnalyzer.analyze(
            messages = listOf(
                ChatMessage(isUser = true, text = "Thank you so much! That solved the problem and feels wonderful!")
            ),
            liveCaption = "",
            mood = AvatarMood.HAPPY,
            liveState = LiveConnectionState.CONNECTED,
            isPttHeld = false,
            isModelSpeaking = false,
            cameraVisionEnabled = false,
            activeAgentRuns = 0,
            hasError = false
        )
        assertTrue("Expected positive valence > 0.3, got ${ctx.valence}", ctx.valence > 0.3f)
        assertTrue("Expected warmth > 0.4, got ${ctx.warmth}", ctx.warmth > 0.4f)
    }

    @Test
    fun negationInvertsPositiveSentiment() {
        val positive = SemanticStarFieldAnalyzer.analyze(
            messages = listOf(ChatMessage(isUser = true, text = "Everything works great")),
            liveCaption = "",
            mood = AvatarMood.CALM,
            liveState = LiveConnectionState.DISCONNECTED,
            isPttHeld = false,
            isModelSpeaking = false,
            cameraVisionEnabled = false,
            activeAgentRuns = 0,
            hasError = false
        )
        val negated = SemanticStarFieldAnalyzer.analyze(
            messages = listOf(ChatMessage(isUser = true, text = "This is not good and not working")),
            liveCaption = "",
            mood = AvatarMood.CALM,
            liveState = LiveConnectionState.DISCONNECTED,
            isPttHeld = false,
            isModelSpeaking = false,
            cameraVisionEnabled = false,
            activeAgentRuns = 0,
            hasError = false
        )
        assertTrue("Positive should have higher valence than negated", positive.valence > negated.valence)
        assertTrue("Negated phrase should push valence < 0, got ${negated.valence}", negated.valence < 0f)
    }

    @Test
    fun classifiesAnalyticalCodeAndCreativeTopicsFromLiveCaption() {
        val codeCtx = SemanticStarFieldAnalyzer.analyze(
            messages = emptyList(),
            liveCaption = "Let's refactor the Kotlin canvas render engine and run gradle build",
            mood = AvatarMood.THINKING,
            liveState = LiveConnectionState.CONNECTED,
            isPttHeld = false,
            isModelSpeaking = false,
            cameraVisionEnabled = false,
            activeAgentRuns = 0,
            hasError = false
        )
        assertEquals(ConversationTopic.ANALYTICAL_CODE, codeCtx.topic)
        assertTrue("Analytical context should raise focus", codeCtx.focus > 0.5f)

        val creativeCtx = SemanticStarFieldAnalyzer.analyze(
            messages = emptyList(),
            liveCaption = "Imagine an iridescent nebula of starlight and ocean rhythm",
            mood = AvatarMood.CURIOUS,
            liveState = LiveConnectionState.CONNECTED,
            isPttHeld = false,
            isModelSpeaking = false,
            cameraVisionEnabled = false,
            activeAgentRuns = 0,
            hasError = false
        )
        assertEquals(ConversationTopic.CREATIVE_POETIC, creativeCtx.topic)
        assertTrue("Curious/creative context should raise curiosity", creativeCtx.curiosity > 0.4f)
    }

    @Test
    fun urgentErrorOrActiveAgentOverridesTopicAndBumpsTurnSequence() {
        val base = StarFieldContext(turnSequence = 3, topic = ConversationTopic.AMBIENT)
        val urgent = SemanticStarFieldAnalyzer.analyze(
            messages = listOf(ChatMessage(isUser = true, text = "Urgent! The server crashed right before deadline")),
            liveCaption = "",
            mood = AvatarMood.CALM,
            liveState = LiveConnectionState.CONNECTED,
            isPttHeld = false,
            isModelSpeaking = false,
            cameraVisionEnabled = false,
            activeAgentRuns = 0,
            hasError = false,
            previous = base
        )
        assertEquals(ConversationTopic.URGENT_ALERT, urgent.topic)
        assertTrue(urgent.valence < 0f)
        assertTrue(urgent.arousal > 0.4f)
        assertTrue("Topic shift should increment turnSequence", urgent.turnSequence > base.turnSequence)
    }

    @Test
    fun simulationStepIsContinuousAndFiniteAcrossStateTransitions() {
        val sim = StarFieldSimState(AvatarForm.STARLIGHT_ORB)
        val calmCtx = StarFieldContext(valence = 0.1f, arousal = 0.2f, topic = ConversationTopic.AMBIENT, turnSequence = 1)
        val intenseCtx = StarFieldContext(
            valence = -0.6f,
            arousal = 0.9f,
            curiosity = 0.8f,
            focus = 0.85f,
            warmth = 0.3f,
            topic = ConversationTopic.ANALYTICAL_CODE,
            momentum = 0.95f,
            turnSequence = 2
        )

        repeat(30) {
            sim.step(
                dtRaw = 1f / 60f,
                mood = AvatarMood.CALM,
                liveState = LiveConnectionState.DISCONNECTED,
                inputLevel = 0f,
                outputLevel = 0f,
                motion = MotionState(),
                context = calmCtx
            )
        }
        val yawBefore = sim.tier0Yaw

        // Transition to intense thinking/analytical mode: must advance smoothly and spawn ripple
        sim.step(
            dtRaw = 1f / 60f,
            mood = AvatarMood.THINKING,
            liveState = LiveConnectionState.CONNECTED,
            inputLevel = 0.1f,
            outputLevel = 0.6f,
            motion = MotionState(gravityX = 2.5f, gravityY = 8.0f),
            context = intenseCtx
        )
        val yawAfter = sim.tier0Yaw
        val delta = kotlin.math.abs(yawAfter - yawBefore)
        assertFalse("Angle must remain finite", yawAfter.isNaN())
        assertTrue("Angle delta in 16ms should be small and continuous, got $delta", delta < 0.2f)
        assertTrue("Turn sequence bump should activate a ripple", sim.ripples.any { it.active })
    }

    @Test
    fun idleAndThinkingStatesAreSignificantlyCalmerThanActiveSpeaking() {
        val calmSim = StarFieldSimState(AvatarForm.STARLIGHT_ORB)
        val thinkingSim = StarFieldSimState(AvatarForm.STARLIGHT_ORB)
        val speakingSim = StarFieldSimState(AvatarForm.STARLIGHT_ORB)

        val idleCtx = StarFieldContext(valence = 0.2f, arousal = 0.45f, topic = ConversationTopic.CREATIVE_POETIC)
        val activeCtx = StarFieldContext(valence = 0.4f, arousal = 0.65f, topic = ConversationTopic.CREATIVE_POETIC)

        repeat(180) {
            calmSim.step(
                dtRaw = 1f / 60f,
                mood = AvatarMood.CALM,
                liveState = LiveConnectionState.DISCONNECTED,
                inputLevel = 0f,
                outputLevel = 0f,
                motion = MotionState(),
                context = idleCtx
            )
            thinkingSim.step(
                dtRaw = 1f / 60f,
                mood = AvatarMood.THINKING,
                liveState = LiveConnectionState.CONNECTED,
                inputLevel = 0f,
                outputLevel = 0f,
                motion = MotionState(),
                context = idleCtx
            )
            speakingSim.step(
                dtRaw = 1f / 60f,
                mood = AvatarMood.SPEAKING,
                liveState = LiveConnectionState.CONNECTED,
                inputLevel = 0f,
                outputLevel = 0.5f,
                motion = MotionState(),
                context = activeCtx
            )
        }

        assertTrue("Expected idle zenCalm > 0.9, got ${calmSim.zenCalm}", calmSim.zenCalm > 0.9f)
        assertTrue("Expected thinking zenCalm > 0.45, got ${thinkingSim.zenCalm}", thinkingSim.zenCalm > 0.45f)
        assertTrue("Expected speaking zenCalm < 0.1, got ${speakingSim.zenCalm}", speakingSim.zenCalm < 0.1f)
        assertTrue(
            "Expected calm idle breathAngle (${calmSim.breathAngle}) < speaking (${speakingSim.breathAngle})",
            calmSim.flowTime < speakingSim.flowTime * 0.4f
        )
        assertTrue(
            "Expected thinking flowTime (${thinkingSim.flowTime}) < speaking (${speakingSim.flowTime})",
            thinkingSim.flowTime < speakingSim.flowTime * 0.75f
        )
    }
}
