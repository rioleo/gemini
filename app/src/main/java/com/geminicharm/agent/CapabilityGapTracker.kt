package com.geminicharm.agent

import com.geminicharm.model.CapabilityGapCategory
import com.geminicharm.model.CapabilityGapStatus
import com.geminicharm.model.LunaCapabilityGap
import org.json.JSONObject
import java.util.Locale

/**
 * Automated self-improvement feedback loop for Gemini Luna.
 *
 * Captures tool failures, missing capabilities, and conversational walls into structured
 * [LunaCapabilityGap] logs, deduplicates repeated occurrences, and compiles them into
 * concrete self-upgrade prompts for Antigravity to fix and rebuild into a new APK.
 */
object CapabilityGapTracker {

    private val FAILURE_STATUSES = setOf("failed", "error", "unknown_tool", "not_found", "unavailable")

    private val BENIGN_EXEMPT_TOOLS = setOf(
        "complete_task",
        "upgrade_mini_app"
    )

    private val WALL_PATTERNS = listOf(
        Regex("\\b(?:i\\s+)?(?:could\\s*not|couldn't|unable\\s+to|failed\\s+to|can't|cannot)\\s+(?:open|launch|access|change|toggle|find\\s+(?:a\\s+)?tool)\\b", RegexOption.IGNORE_CASE),
        Regex("\\b(?:i\\s+)?(?:don't|do\\s+not)\\s+have\\s+(?:a\\s+tool|the\\s+capability|permission\\s+to\\s+open|an\\s+intent)\\b", RegexOption.IGNORE_CASE),
        Regex("\\bmissing\\s+(?:tool|capability|permission)\\b", RegexOption.IGNORE_CASE)
    )

    fun parseCategory(raw: String): CapabilityGapCategory {
        val norm = raw.trim().uppercase(Locale.US).replace('-', '_').replace(' ', '_')
        return CapabilityGapCategory.entries.firstOrNull { it.name == norm }
            ?: when {
                norm.contains("MISSING") -> CapabilityGapCategory.MISSING_TOOL
                norm.contains("DATA") || norm.contains("INCOMPLETE") -> CapabilityGapCategory.INCOMPLETE_DATA
                norm.contains("LOGIC") -> CapabilityGapCategory.LOGIC_GAP
                norm.contains("USER") || norm.contains("CORRECT") -> CapabilityGapCategory.USER_CORRECTION
                else -> CapabilityGapCategory.FAILED_TOOL
            }
    }

    /**
     * Inspects a tool execution result and returns a [LunaCapabilityGap] when an action or lookup
     * hit a real capability/execution failure rather than a benign user-disabled or empty state.
     */
    fun classifyToolOutcome(
        toolName: String,
        args: JSONObject,
        response: JSONObject,
        userRequest: String,
        nowMs: Long = System.currentTimeMillis()
    ): LunaCapabilityGap? {
        val status = response.optString("status")
        val detail = response.optString("message")
            .ifBlank { response.optString("reason") }
            .ifBlank { response.optString("action") }
            .ifBlank { args.toString() }
        val targetHint = response.optString("action")
            .ifBlank { args.optString("section") }
            .ifBlank { args.optString("action") }
            .ifBlank { args.optString("app") }
        return classifyToolOutcome(
            toolName = toolName,
            status = status,
            detail = detail,
            targetHint = targetHint,
            userRequest = userRequest,
            nowMs = nowMs
        )
    }

    fun classifyToolOutcome(
        toolName: String,
        status: String,
        detail: String,
        targetHint: String = "",
        userRequest: String,
        nowMs: Long = System.currentTimeMillis()
    ): LunaCapabilityGap? {
        if (toolName in BENIGN_EXEMPT_TOOLS) return null
        val normStatus = status.trim().lowercase(Locale.US)
        if (normStatus !in FAILURE_STATUSES && normStatus != "accessibility_not_enabled") return null

        val category = when (normStatus) {
            "unknown_tool" -> CapabilityGapCategory.MISSING_TOOL
            "accessibility_not_enabled" -> CapabilityGapCategory.FAILED_TOOL
            else -> CapabilityGapCategory.FAILED_TOOL
        }

        val summary = when (toolName) {
            "send_android_intent", "open_system_settings" ->
                "Failed to open system settings or intent ($targetHint)"
            "open_app" ->
                "Could not launch app '$targetHint'"
            else ->
                "Tool '$toolName' returned '$normStatus'"
        }.take(180)

        return LunaCapabilityGap(
            category = category,
            userRequest = userRequest.trim().take(240),
            summary = summary,
            toolName = toolName,
            errorDetail = detail.trim().take(220),
            status = CapabilityGapStatus.OPEN,
            createdAtMs = nowMs
        )
    }

    /**
     * Detects when Luna's own response indicates she hit a wall on an action/capability request.
     */
    fun detectResponseWall(
        userRequest: String,
        assistantReply: String,
        nowMs: Long = System.currentTimeMillis()
    ): LunaCapabilityGap? {
        val u = userRequest.trim()
        val a = assistantReply.trim()
        if (u.length < 8 || a.length < 12) return null
        if (!WALL_PATTERNS.any { it.containsMatchIn(a) }) return null
        return LunaCapabilityGap(
            category = CapabilityGapCategory.LOGIC_GAP,
            userRequest = u.take(240),
            summary = "Hit capability wall: ${a.take(150)}",
            toolName = "",
            errorDetail = a.take(220),
            status = CapabilityGapStatus.OPEN,
            createdAtMs = nowMs
        )
    }

    /**
     * Merges a newly observed gap into the persisted list, deduplicating identical open gaps
     * within a 10-minute window and retaining at most [maxItems] entries.
     */
    fun mergeOrAddGap(
        existing: List<LunaCapabilityGap>,
        incoming: LunaCapabilityGap,
        dedupeWindowMs: Long = 10 * 60_000L,
        maxItems: Int = 40
    ): List<LunaCapabilityGap> {
        val normSummary = incoming.summary.trim().lowercase(Locale.US)
        val normTool = incoming.toolName.trim().lowercase(Locale.US)
        val duplicateIdx = existing.indexOfFirst { gap ->
            gap.status != CapabilityGapStatus.RESOLVED &&
                gap.toolName.trim().lowercase(Locale.US) == normTool &&
                gap.summary.trim().lowercase(Locale.US) == normSummary &&
                (incoming.createdAtMs - gap.createdAtMs) <= dedupeWindowMs
        }
        if (duplicateIdx >= 0) {
            val mutable = existing.toMutableList()
            val prev = mutable[duplicateIdx]
            mutable[duplicateIdx] = prev.copy(
                userRequest = incoming.userRequest.ifBlank { prev.userRequest },
                errorDetail = incoming.errorDetail.ifBlank { prev.errorDetail },
                createdAtMs = incoming.createdAtMs
            )
            return mutable
        }
        return (listOf(incoming) + existing).take(maxItems)
    }

    fun markStatus(
        gaps: List<LunaCapabilityGap>,
        fromStatuses: Set<CapabilityGapStatus>,
        toStatus: CapabilityGapStatus,
        nowMs: Long = System.currentTimeMillis()
    ): List<LunaCapabilityGap> = gaps.map { gap ->
        if (gap.status in fromStatuses) {
            gap.copy(
                status = toStatus,
                resolvedAtMs = if (toStatus == CapabilityGapStatus.RESOLVED) nowMs else gap.resolvedAtMs
            )
        } else {
            gap
        }
    }

    fun buildSelfEvolutionPrompt(
        gaps: List<LunaCapabilityGap>,
        focusNote: String = ""
    ): String {
        val actionable = gaps.filter { it.status != CapabilityGapStatus.RESOLVED }.take(8)
        return buildString {
            append("Evolve Gemini Luna by fixing the logged capability gaps and failures below, adding unit tests, and rebuilding the APK.")
            if (focusNote.isNotBlank()) {
                append("\n\nFocus note: ").append(focusNote.trim())
            }
            if (actionable.isEmpty()) {
                append("\n\nNo specific open failure logs recorded yet; audit recent tool reliability and improve error recovery.")
            } else {
                append("\n\nLogged capability gaps / failures to fix:")
                actionable.forEachIndexed { idx, gap ->
                    append("\n").append(idx + 1).append(". [").append(gap.category.label).append("] ").append(gap.summary)
                    if (gap.toolName.isNotBlank()) append(" (tool=").append(gap.toolName).append(")")
                    if (gap.errorDetail.isNotBlank()) append(" — detail: ").append(gap.errorDetail)
                    if (gap.userRequest.isNotBlank()) append(" — user asked: \"").append(gap.userRequest).append("\"")
                }
            }
        }
    }
}
