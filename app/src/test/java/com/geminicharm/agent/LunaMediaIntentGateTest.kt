package com.geminicharm.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LunaMediaIntentGateTest {

    @Test
    fun suppressesAllMediaOnPlainTextRequestsEvenWhenRequestedOrCameraOpen() {
        val plan = LunaMediaIntentGate.resolve(
            userMessage = "Check if anything is happening on Thursday in my email or calendar.",
            goal = "Check Thursday schedule across Gmail and Google Calendar",
            requestedAudio = true,
            requestedAmbientAudioSeconds = 6,
            requestedPhoto = true,
            requestedVideo = true,
            requestedVideoSeconds = 5,
            hasLiveCameraOpen = true
        )
        assertFalse(plan.attachAudio)
        assertEquals(0, plan.ambientAudioSeconds)
        assertFalse(plan.attachPhoto)
        assertFalse(plan.attachVideo)
        assertFalse(plan.hasAnyMedia)
    }

    @Test
    fun suppressesAllMediaOnSelfUpgradeRequests() {
        val plan = LunaMediaIntentGate.resolve(
            userMessage = "Make the star cluster 20% brighter and bluer.",
            goal = "Adjust star cluster brightness and palette in StarFieldEngine.kt",
            requestedAudio = true,
            requestedAmbientAudioSeconds = 0,
            requestedPhoto = false,
            requestedVideo = false,
            requestedVideoSeconds = 5,
            hasLiveCameraOpen = false
        )
        assertFalse(plan.hasAnyMedia)
    }

    @Test
    fun capturesLongerAudioForSongsAndShorterAudioForNonSongSounds() {
        val songPlan = LunaMediaIntentGate.resolve(
            userMessage = "What's this song?",
            goal = "Identify the song currently playing",
            requestedAudio = true,
            requestedAmbientAudioSeconds = 6,
            requestedPhoto = false,
            requestedVideo = false,
            requestedVideoSeconds = 5,
            hasLiveCameraOpen = true
        )
        assertTrue(songPlan.attachAudio)
        assertTrue(songPlan.isSongAudio)
        assertEquals(18, songPlan.ambientAudioSeconds)
        assertFalse(songPlan.attachPhoto)
        assertFalse(songPlan.attachVideo)

        val tunePlan = LunaMediaIntentGate.resolve(
            userMessage = "Can you hear that tune?",
            goal = "Identify the tune",
            requestedAudio = false,
            requestedAmbientAudioSeconds = 0,
            requestedPhoto = false,
            requestedVideo = false,
            requestedVideoSeconds = 5,
            hasLiveCameraOpen = false
        )
        assertTrue(tunePlan.attachAudio)
        assertTrue(tunePlan.isSongAudio)
        assertEquals(18, tunePlan.ambientAudioSeconds)
        assertFalse(tunePlan.attachPhoto)
        assertFalse(tunePlan.attachVideo)

        val soundPlan = LunaMediaIntentGate.resolve(
            userMessage = "What is that beeping sound in the kitchen?",
            goal = "Identify the short beeping sound",
            requestedAudio = true,
            requestedAmbientAudioSeconds = 0,
            requestedPhoto = false,
            requestedVideo = false,
            requestedVideoSeconds = 5,
            hasLiveCameraOpen = false
        )
        assertTrue(soundPlan.attachAudio)
        assertFalse(soundPlan.isSongAudio)
        assertEquals(5, soundPlan.ambientAudioSeconds)
    }

    @Test
    fun extendsSongCaptureWhenConversationContextIndicatesRetryOrTooShort() {
        val retryPlan = LunaMediaIntentGate.resolve(
            userMessage = "Try again now",
            goal = "Listen again and identify the playing track",
            recentContext = "U: What's the song?\nL: The recording was too short and muffled to identify.",
            requestedAudio = true,
            requestedAmbientAudioSeconds = 0,
            requestedPhoto = false,
            requestedVideo = false,
            requestedVideoSeconds = 5,
            hasLiveCameraOpen = false
        )
        assertTrue(retryPlan.attachAudio)
        assertTrue(retryPlan.isSongAudio)
        assertEquals(24, retryPlan.ambientAudioSeconds)
    }

    @Test
    fun doesNotAttachAudioForUnrelatedTurnEvenIfRecentContextMentionedSong() {
        val unrelatedPlan = LunaMediaIntentGate.resolve(
            userMessage = "Check my Thursday calendar",
            goal = "Check Thursday events",
            recentContext = "U: What's the song?\nL: The recording was too short.",
            requestedAudio = true,
            requestedAmbientAudioSeconds = 6,
            requestedPhoto = false,
            requestedVideo = false,
            requestedVideoSeconds = 5,
            hasLiveCameraOpen = false
        )
        assertFalse(unrelatedPlan.attachAudio)
        assertEquals(0, unrelatedPlan.ambientAudioSeconds)
    }

    @Test
    fun attachesOnlyPhotoWhenUserMentionsSeeingOrLookingOrPhoto() {
        val plan = LunaMediaIntentGate.resolve(
            userMessage = "Look at this plant I'm seeing, what species is it?",
            goal = "Identify the plant in front of the user",
            requestedAudio = true,
            requestedAmbientAudioSeconds = 0,
            requestedPhoto = true,
            requestedVideo = false,
            requestedVideoSeconds = 5,
            hasLiveCameraOpen = false
        )
        assertFalse(plan.attachAudio)
        assertTrue(plan.attachPhoto)
        assertFalse(plan.attachVideo)
    }

    @Test
    fun attachesVideoWhenUserExplicitlyMentionsVideoOrClip() {
        val plan = LunaMediaIntentGate.resolve(
            userMessage = "Take a short video clip of this hinge moving and tell me what's broken.",
            goal = "Diagnose the moving hinge from a short video clip",
            requestedAudio = false,
            requestedAmbientAudioSeconds = 0,
            requestedPhoto = true,
            requestedVideo = true,
            requestedVideoSeconds = 4,
            hasLiveCameraOpen = false
        )
        assertFalse(plan.attachAudio)
        assertFalse(plan.attachPhoto)
        assertTrue(plan.attachVideo)
        assertEquals(4, plan.videoSeconds)
    }

    @Test
    fun avoidsFalsePositivesOnEverydayIdioms() {
        val idioms = listOf(
            "Can you see if I have any emails from Alex on Thursday?",
            "Look up flights to Tokyo next month",
            "Show me my calendar and tasks",
            "Track my Amazon package",
            "Change your voice to Puck"
        )
        for (phrase in idioms) {
            val plan = LunaMediaIntentGate.resolve(
                userMessage = phrase,
                goal = phrase,
                requestedAudio = true,
                requestedAmbientAudioSeconds = 6,
                requestedPhoto = true,
                requestedVideo = true,
                requestedVideoSeconds = 5,
                hasLiveCameraOpen = true
            )
            assertFalse("Unexpected media attachment for idiom: '$phrase'", plan.hasAnyMedia)
        }
    }

    @Test
    fun handlesVisualSceneQuestionLocallyWhenLiveCameraIsOpen() {
        // Exact user bug: camera open pointed at oyakodon, user asks "can you tell me what I'm making"
        val shouldHandleLocally = LunaMediaIntentGate.shouldHandleLocallyWithLiveVision(
            userMessage = "Can you tell me what I'm making?",
            goal = "Tell the user what they are making",
            selfModify = false,
            hasLiveCameraOpen = true,
            requestedAudio = false,
            requestedVideo = false
        )
        assertTrue("Live camera visual question must be handled locally without Antigravity race", shouldHandleLocally)

        // When user DOES explicitly ask Antigravity / Google Drive while camera is open, allow delegation AND attach live photo
        val explicitEscalationLocal = LunaMediaIntentGate.shouldHandleLocallyWithLiveVision(
            userMessage = "Ask Antigravity to save a recipe for what I'm making to my Google Drive",
            goal = "Save a recipe for what the user is cooking to Google Drive",
            selfModify = false,
            hasLiveCameraOpen = true,
            requestedAudio = false,
            requestedVideo = false
        )
        assertFalse("Explicit Antigravity/Drive escalation should delegate", explicitEscalationLocal)

        val escalatedPlan = LunaMediaIntentGate.resolve(
            userMessage = "Ask Antigravity to save a recipe for what I'm making to my Google Drive",
            goal = "Save a recipe for what the user is cooking to Google Drive",
            requestedAudio = false,
            requestedAmbientAudioSeconds = 0,
            requestedPhoto = false,
            requestedVideo = false,
            requestedVideoSeconds = 5,
            hasLiveCameraOpen = true
        )
        assertTrue("Escalated live-camera cooking request must attach the live photo", escalatedPlan.attachPhoto)
        assertFalse(escalatedPlan.attachAudio)
        assertFalse(escalatedPlan.attachVideo)
    }
}
