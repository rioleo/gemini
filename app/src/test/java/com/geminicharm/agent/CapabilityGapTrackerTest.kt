package com.geminicharm.agent

import com.geminicharm.model.CapabilityGapCategory
import com.geminicharm.model.CapabilityGapStatus
import com.geminicharm.model.LunaCapabilityGap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CapabilityGapTrackerTest {

    @Test
    fun classifiesSettingsToolFailureAndIgnoresBenignOutcomes() {
        val gap = CapabilityGapTracker.classifyToolOutcome(
            toolName = "send_android_intent",
            status = "failed",
            detail = "No Activity found",
            targetHint = "android.settings.BATTERY_SETTINGS",
            userRequest = "Open OS battery settings for this app",
            nowMs = 1_000L
        )
        assertNotNull(gap)
        assertEquals(CapabilityGapCategory.FAILED_TOOL, gap!!.category)
        assertEquals("send_android_intent", gap.toolName)
        assertTrue(gap.summary.contains("system settings", ignoreCase = true))

        val unknown = CapabilityGapTracker.classifyToolOutcome(
            toolName = "nonexistent_tool",
            status = "unknown_tool",
            detail = "",
            userRequest = "Do magic"
        )
        assertNotNull(unknown)
        assertEquals(CapabilityGapCategory.MISSING_TOOL, unknown!!.category)

        val benign = CapabilityGapTracker.classifyToolOutcome(
            toolName = "search_gmail",
            status = "disabled_by_user",
            detail = "",
            userRequest = "Check my email"
        )
        assertNull(benign)

        val benignComplete = CapabilityGapTracker.classifyToolOutcome(
            toolName = "complete_task",
            status = "not_found",
            detail = "",
            targetHint = "milk",
            userRequest = "Complete milk task"
        )
        assertNull(benignComplete)
    }

    @Test
    fun detectsCapabilityWallWithoutFalsePositivesOnNormalAnswers() {
        val wall = CapabilityGapTracker.detectResponseWall(
            userRequest = "Open my OS battery settings",
            assistantReply = "I tried, but I could not open system settings on this device."
        )
        assertNotNull(wall)
        assertEquals(CapabilityGapCategory.LOGIC_GAP, wall!!.category)

        val normal = CapabilityGapTracker.detectResponseWall(
            userRequest = "Anything on Thursday?",
            assistantReply = "I checked your calendar, Gmail, and notifications and found no events on Thursday."
        )
        assertNull(normal)
    }

    @Test
    fun deduplicatesTransitionsAndBuildsSelfEvolutionPrompt() {
        val first = LunaCapabilityGap(
            id = "g1",
            category = CapabilityGapCategory.FAILED_TOOL,
            userRequest = "Open battery settings",
            summary = "Failed to open system settings",
            toolName = "send_android_intent",
            errorDetail = "ActivityNotFoundException",
            createdAtMs = 10_000L
        )
        val duplicate = first.copy(id = "g2", errorDetail = "Missing package URI", createdAtMs = 20_000L)

        val merged = CapabilityGapTracker.mergeOrAddGap(listOf(first), duplicate)
        assertEquals(1, merged.size)
        assertEquals("Missing package URI", merged[0].errorDetail)

        val prompt = CapabilityGapTracker.buildSelfEvolutionPrompt(merged, focusNote = "Fix settings intent")
        assertTrue(prompt.contains("Fix settings intent"))
        assertTrue(prompt.contains("Failed to open system settings"))
        assertTrue(prompt.contains("send_android_intent"))

        val evolving = CapabilityGapTracker.markStatus(
            merged,
            fromStatuses = setOf(CapabilityGapStatus.OPEN),
            toStatus = CapabilityGapStatus.EVOLVING
        )
        assertEquals(CapabilityGapStatus.EVOLVING, evolving[0].status)

        val resolved = CapabilityGapTracker.markStatus(
            evolving,
            fromStatuses = setOf(CapabilityGapStatus.EVOLVING),
            toStatus = CapabilityGapStatus.RESOLVED,
            nowMs = 50_000L
        )
        assertEquals(CapabilityGapStatus.RESOLVED, resolved[0].status)
        assertEquals(50_000L, resolved[0].resolvedAtMs)
    }
}
