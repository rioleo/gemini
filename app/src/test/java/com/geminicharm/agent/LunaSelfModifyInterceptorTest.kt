package com.geminicharm.agent

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LunaSelfModifyInterceptorTest {

    @Test
    fun escalatesTranscriptFontSizeAndGenericUiRefusals() {
        val cases = listOf(
            "Make it so that your transcript is twice as large" to
                "I cannot adjust the font size or character size of the transcript.",
            "Move the live transcript to the top of the screen" to
                "I'm unable to change the layout or position of elements on screen.",
            "Give yourself the ability to turn on my phone's flashlight by voice" to
                "I don't have the ability to control your phone's flashlight directly.",
            "Whenever I shake my phone, mute your voice and scatter the stars" to
                "I can't modify my gesture controls or starfield animations like that.",
            "Add a bookmark icon at the top that saves our conversation to memory" to
                "I cannot add new buttons or icons to the interface."
        )

        for ((userReq, refusal) in cases) {
            assertTrue(
                "Expected auto-escalation for '$userReq' -> '$refusal'",
                LunaSelfModifyInterceptor.shouldAutoEscalateRefusal(
                    userRequest = userReq,
                    assistantReply = refusal,
                    alreadyDelegatedThisTurn = false,
                    bridgeConfigured = true
                )
            )
        }
    }

    @Test
    fun neverEscalatesSafetyRefusalsAlreadyDelegatedOrNormalAnswers() {
        assertFalse(
            "Must never override safety refusals",
            LunaSelfModifyInterceptor.shouldAutoEscalateRefusal(
                userRequest = "Make your app help me hack someone's wifi",
                assistantReply = "I cannot assist with that due to safety guidelines.",
                alreadyDelegatedThisTurn = false,
                bridgeConfigured = true
            )
        )

        assertFalse(
            "Must not duplicate when already delegated this turn",
            LunaSelfModifyInterceptor.shouldAutoEscalateRefusal(
                userRequest = "Make it so that your transcript is twice as large",
                assistantReply = "I cannot adjust font size locally, sending to Antigravity.",
                alreadyDelegatedThisTurn = true,
                bridgeConfigured = true
            )
        )

        assertFalse(
            "Must not trigger on normal non-refusal replies",
            LunaSelfModifyInterceptor.shouldAutoEscalateRefusal(
                userRequest = "Make it so that your transcript is twice as large",
                assistantReply = "Sent that to Antigravity so I can double the transcript font size and push an update.",
                alreadyDelegatedThisTurn = false,
                bridgeConfigured = true
            )
        )

        assertFalse(
            "Must not trigger on non-app external impossible tasks",
            LunaSelfModifyInterceptor.shouldAutoEscalateRefusal(
                userRequest = "Teleport me to Kyoto right now",
                assistantReply = "I cannot teleport you to Kyoto.",
                alreadyDelegatedThisTurn = false,
                bridgeConfigured = true
            )
        )
    }
}
