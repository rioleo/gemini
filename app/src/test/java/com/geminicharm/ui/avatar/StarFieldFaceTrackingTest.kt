package com.geminicharm.ui.avatar

import com.geminicharm.model.AvatarForm
import com.geminicharm.model.AvatarMood
import com.geminicharm.model.FaceGazeState
import com.geminicharm.model.LiveConnectionState
import com.geminicharm.model.MotionState
import org.junit.Assert.assertTrue
import org.junit.Test

class StarFieldFaceTrackingTest {

    @Test
    fun starClusterFollowsFaceLeftRightAndRecenters() {
        val sim = StarFieldSimState(AvatarForm.STARLIGHT_ORB)
        val now = System.currentTimeMillis()
        val ctx = StarFieldContext()
        val neutralMotion = MotionState(gravityX = 0f, gravityY = 7.5f)

        // 1. Face on LEFT side of device (x = -0.85f)
        val leftFace = FaceGazeState(x = -0.85f, y = -0.2f, scale = 0.35f, detected = true, lastSeenMs = now)
        repeat(60) {
            sim.step(
                dtRaw = 1f / 60f,
                mood = AvatarMood.CALM,
                liveState = LiveConnectionState.DISCONNECTED,
                inputLevel = 0f,
                outputLevel = 0f,
                motion = neutralMotion,
                context = ctx,
                faceGaze = leftFace
            )
        }
        assertTrue("Expected star cluster to shift left (< -0.6), got ${sim.faceOffsetX}", sim.faceOffsetX < -0.6f)
        assertTrue("Expected 3D yaw tilt left (< -0.2), got ${sim.yawTilt}", sim.yawTilt < -0.2f)

        // 2. Face moves to RIGHT side of device (x = +0.85f)
        val rightFace = FaceGazeState(x = 0.85f, y = 0.15f, scale = 0.35f, detected = true, lastSeenMs = System.currentTimeMillis())
        repeat(90) {
            sim.step(
                dtRaw = 1f / 60f,
                mood = AvatarMood.CALM,
                liveState = LiveConnectionState.DISCONNECTED,
                inputLevel = 0f,
                outputLevel = 0f,
                motion = neutralMotion,
                context = ctx,
                faceGaze = rightFace
            )
        }
        assertTrue("Expected star cluster to shift right (> 0.6), got ${sim.faceOffsetX}", sim.faceOffsetX > 0.6f)
        assertTrue("Expected 3D yaw tilt right (> 0.2), got ${sim.yawTilt}", sim.yawTilt > 0.2f)

        // 3. Face disappears for > 2.2s -> gently drifts back toward center
        val staleFace = FaceGazeState(x = 0.85f, y = 0.15f, scale = 0.35f, detected = false, lastSeenMs = System.currentTimeMillis() - 5000L)
        repeat(180) {
            sim.step(
                dtRaw = 1f / 60f,
                mood = AvatarMood.CALM,
                liveState = LiveConnectionState.DISCONNECTED,
                inputLevel = 0f,
                outputLevel = 0f,
                motion = neutralMotion,
                context = ctx,
                faceGaze = staleFace
            )
        }
        assertTrue("Expected star cluster to recenter (< 0.12), got ${sim.faceOffsetX}", kotlin.math.abs(sim.faceOffsetX) < 0.12f)
    }

    @Test
    fun updatePulseRampsUpWhenUpdateActiveAndDecaysWhenCleared() {
        val sim = StarFieldSimState(AvatarForm.STARLIGHT_ORB)
        val ctx = StarFieldContext()
        val neutralMotion = MotionState(gravityX = 0f, gravityY = 7.5f)

        repeat(90) {
            sim.step(
                dtRaw = 1f / 60f,
                mood = AvatarMood.CALM,
                liveState = LiveConnectionState.DISCONNECTED,
                inputLevel = 0f,
                outputLevel = 0f,
                motion = neutralMotion,
                context = ctx,
                isUpdatePulseActive = true
            )
        }
        assertTrue("Expected updatePulseBlend > 0.85, got ${sim.updatePulseBlend}", sim.updatePulseBlend > 0.85f)

        repeat(150) {
            sim.step(
                dtRaw = 1f / 60f,
                mood = AvatarMood.CALM,
                liveState = LiveConnectionState.DISCONNECTED,
                inputLevel = 0f,
                outputLevel = 0f,
                motion = neutralMotion,
                context = ctx,
                isUpdatePulseActive = false
            )
        }
        assertTrue("Expected updatePulseBlend < 0.08 after clearing, got ${sim.updatePulseBlend}", sim.updatePulseBlend < 0.08f)
    }
}
