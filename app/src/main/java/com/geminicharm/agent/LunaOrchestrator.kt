package com.geminicharm.agent

import com.geminicharm.model.AgentRun
import com.geminicharm.model.AgentRunStatus
import com.geminicharm.model.AgentStepLog
import com.geminicharm.safety.LunaSafetyGuard
import com.geminicharm.safety.SafetyLevel
import com.geminicharm.tools.CharmToolExecutor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * General-purpose Autonomous Multi-Agent Orchestrator for Gemini Luna.
 *
 * Instead of hardcoded per-feature scripts, Luna delegates any complex goal here:
 * - Runs a multi-turn Gemini 3.8 Flash ReAct tool-calling loop autonomously
 * - Can spawn & coordinate parallel specialist sub-agents (Researcher, Workspace Analyst,
 *   Device/UI Operator, Mini-App Builder) via `spawn_subagents`
 * - Executes general-purpose Android UI, Intent, Context, and Workspace tools directly
 * - Exposes live progress & a one-tap Kill Switch for every active run
 */
class LunaOrchestrator(
    private val scope: CoroutineScope,
    private val toolExecutor: CharmToolExecutor,
    private val onRunCompleted: (AgentRun) -> Unit
) {
    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .build()

    private val _runs = MutableStateFlow<List<AgentRun>>(emptyList())
    val runs: StateFlow<List<AgentRun>> = _runs.asStateFlow()

    private val activeJobs = ConcurrentHashMap<String, Job>()

    fun launchAutonomousGoal(
        goal: String,
        role: String = "Lead Orchestrator",
        apiKey: String,
        modelName: String,
        safetyLevel: SafetyLevel,
        ownerContext: String,
        selfRules: List<String>,
        maxSteps: Int = 8,
        allowDelegation: Boolean = true
    ): AgentRun {
        val runId = UUID.randomUUID().toString()
        val initial = AgentRun(
            id = runId,
            goal = goal,
            role = role,
            status = AgentRunStatus.RUNNING,
            steps = listOf(AgentStepLog(summary = "Planning autonomous execution..."))
        )
        _runs.update { (listOf(initial) + it).take(25) }

        val job = scope.launch(Dispatchers.IO) {
            try {
                val finalAnswer = runReActLoop(
                    runId = runId,
                    goal = goal,
                    role = role,
                    apiKey = apiKey,
                    modelName = modelName,
                    safetyLevel = safetyLevel,
                    ownerContext = ownerContext,
                    selfRules = selfRules,
                    maxSteps = maxSteps,
                    allowDelegation = allowDelegation
                )
                updateRun(runId) {
                    it.copy(
                        status = AgentRunStatus.COMPLETED,
                        finalSummary = finalAnswer,
                        completedAtMs = System.currentTimeMillis()
                    )
                }
                _runs.value.firstOrNull { it.id == runId }?.let(onRunCompleted)
            } catch (_: CancellationException) {
                updateRun(runId) {
                    it.copy(
                        status = AgentRunStatus.CANCELLED,
                        finalSummary = "Stopped by owner.",
                        completedAtMs = System.currentTimeMillis()
                    )
                }
            } catch (err: Exception) {
                val safeErr = (err.message ?: "Orchestration failed")
                    .replace(apiKey.trim().ifBlank { "___" }, "[REDACTED]")
                    .take(180)
                updateRun(runId) {
                    it.copy(
                        status = AgentRunStatus.FAILED,
                        finalSummary = safeErr,
                        completedAtMs = System.currentTimeMillis()
                    )
                }
                _runs.value.firstOrNull { it.id == runId }?.let(onRunCompleted)
            } finally {
                activeJobs.remove(runId)
            }
        }
        activeJobs[runId] = job
        return initial
    }

    fun cancelRun(runId: String) {
        activeJobs.remove(runId)?.cancel()
    }

    fun cancelAll() {
        activeJobs.values.forEach { it.cancel() }
        activeJobs.clear()
    }

    private suspend fun runReActLoop(
        runId: String,
        goal: String,
        role: String,
        apiKey: String,
        modelName: String,
        safetyLevel: SafetyLevel,
        ownerContext: String,
        selfRules: List<String>,
        maxSteps: Int,
        allowDelegation: Boolean
    ): String {
        val safetyCheck = LunaSafetyGuard.checkPromptSafety(goal)
        if (!safetyCheck.safe) return safetyCheck.reason ?: "Blocked by AI Safety Shield."
        if (apiKey.isBlank()) return "Gemini API key missing — configure it in Luna Control."

        val cleanModel = modelName.trim().removePrefix("models/").ifBlank { "gemini-3.8-flash" }
        val rulesBlock = if (selfRules.isEmpty()) "None." else selfRules.joinToString("\n") { "- $it" }

        val systemPrompt = """
            ${LunaSafetyGuard.buildSafetyConstitution(safetyLevel)}

            You are Luna's autonomous sub-agent executing as [$role].
            Tone: Realist, direct, zero sycophancy, concise.
            Execution policy:
            - Do NOT ask permission for reversible actions; execute tool calls step by step until the goal is achieved or genuinely blocked.
            - If the goal splits into independent pieces (e.g. web research + calendar check + email check), call `spawn_subagents` to delegate them in parallel and synthesize their results.
            - For any Android app interaction without a dedicated tool, use `open_app` + `inspect_screen` + `ui_click` / `ui_type` / `ui_scroll` / `ui_global_action` or `send_android_intent`.
            - When finished, return a crisp, factual summary of what you actually did and found.

            Self-authored operating rules:
            $rulesBlock

            Live device & owner context:
            $ownerContext
        """.trimIndent()

        val declarations = buildOrchestratorToolDeclarations(allowDelegation)
        val contents = JSONArray().apply {
            put(
                JSONObject()
                    .put("role", "user")
                    .put("parts", JSONArray().put(JSONObject().put("text", "Goal: $goal")))
            )
        }

        for (step in 1..maxSteps) {
            if (!scope.isActive) throw CancellationException()

            val requestBody = JSONObject().apply {
                put("safetySettings", LunaSafetyGuard.buildGeminiSafetySettingsJson(safetyLevel))
                put(
                    "systemInstruction",
                    JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemPrompt)))
                )
                put(
                    "tools",
                    JSONArray().put(JSONObject().put("functionDeclarations", declarations))
                )
                put("contents", contents)
            }

            val req = Request.Builder()
                .url("https://generativelanguage.googleapis.com/v1beta/models/$cleanModel:generateContent")
                .header("x-goog-api-key", apiKey.trim())
                .post(requestBody.toString().toRequestBody("application/json".toMediaType()))
                .build()

            val responseJson = http.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    error("HTTP ${resp.code}: ${raw.replace(apiKey.trim(), "[REDACTED]").take(160)}")
                }
                JSONObject(raw)
            }

            val candidate = responseJson.optJSONArray("candidates")?.optJSONObject(0)
                ?: error("No candidate returned by Gemini.")
            val finishReason = candidate.optString("finishReason")
            if (finishReason == "SAFETY" || finishReason == "PROHIBITED_CONTENT") {
                return "Stopped under Luna's AI Safety Shield."
            }

            val modelContent = candidate.optJSONObject("content") ?: break
            contents.put(modelContent)

            val parts = modelContent.optJSONArray("parts") ?: JSONArray()
            val functionCalls = mutableListOf<JSONObject>()
            val textParts = StringBuilder()

            for (i in 0 until parts.length()) {
                val p = parts.optJSONObject(i) ?: continue
                p.optJSONObject("functionCall")?.let { functionCalls.add(it) }
                val t = p.optString("text")
                if (t.isNotBlank()) textParts.append(t).append("\n")
            }

            if (functionCalls.isEmpty()) {
                val doneText = textParts.toString().trim().ifBlank { "Completed." }
                appendStep(runId, "Done: ${doneText.take(100)}")
                return doneText
            }

            // Execute all requested tool calls (including parallel sub-agent delegation!)
            val responseParts = JSONArray()
            for (fc in functionCalls) {
                val name = fc.optString("name")
                val args = fc.optJSONObject("args") ?: JSONObject()
                appendStep(runId, "Step $step → $name(${args.toString().take(70)})")

                val resultObj = if (name == "spawn_subagents" && allowDelegation) {
                    executeParallelSubagents(
                        parentRunId = runId,
                        tasksArray = args.optJSONArray("subtasks") ?: JSONArray(),
                        apiKey = apiKey,
                        modelName = cleanModel,
                        safetyLevel = safetyLevel,
                        ownerContext = ownerContext,
                        selfRules = selfRules
                    )
                } else if (name == "web_research") {
                    executeGroundedWebResearch(
                        apiKey = apiKey,
                        modelName = cleanModel,
                        query = args.optString("query"),
                        safetyLevel = safetyLevel
                    )
                } else {
                    val res = toolExecutor.execute(name, args).responseJson
                    // Allow Android window transitions to settle before next inspect_screen step
                    if (name in setOf("open_app", "ui_click", "ui_click_at", "ui_scroll", "ui_global_action", "send_android_intent")) {
                        delay(450L)
                    }
                    res
                }

                responseParts.put(
                    JSONObject().put(
                        "functionResponse",
                        JSONObject()
                            .put("name", name)
                            .put("response", resultObj)
                    )
                )
            }

            contents.put(
                JSONObject()
                    .put("role", "user")
                    .put("parts", responseParts)
            )
        }

        return "Reached max autonomous steps ($maxSteps). Partial progress recorded in Agents log."
    }

    private suspend fun executeParallelSubagents(
        parentRunId: String,
        tasksArray: JSONArray,
        apiKey: String,
        modelName: String,
        safetyLevel: SafetyLevel,
        ownerContext: String,
        selfRules: List<String>
    ): JSONObject = coroutineScope {
        val specs = buildList {
            for (i in 0 until minOf(tasksArray.length(), 4)) {
                val item = tasksArray.optJSONObject(i) ?: continue
                val role = item.optString("role", "Sub-Agent ${i + 1}")
                val task = item.optString("task").trim()
                if (task.isNotBlank()) add(role to task)
            }
        }
        if (specs.isEmpty()) {
            return@coroutineScope JSONObject().put("status", "error").put("message", "No subtasks provided")
        }

        appendStep(parentRunId, "Delegating ${specs.size} parallel sub-agents...")

        val deferreds = specs.map { (subRole, subGoal) ->
            async(Dispatchers.IO) {
                val subId = UUID.randomUUID().toString()
                _runs.update {
                    (listOf(
                        AgentRun(
                            id = subId,
                            goal = subGoal,
                            role = "Sub-Agent: $subRole",
                            status = AgentRunStatus.RUNNING,
                            steps = listOf(AgentStepLog(summary = "Delegated by Lead Orchestrator"))
                        )
                    ) + it).take(25)
                }
                val result = runCatching {
                    runReActLoop(
                        runId = subId,
                        goal = subGoal,
                        role = subRole,
                        apiKey = apiKey,
                        modelName = modelName,
                        safetyLevel = safetyLevel,
                        ownerContext = ownerContext,
                        selfRules = selfRules,
                        maxSteps = 5,
                        allowDelegation = false
                    )
                }.getOrElse { "Failed: ${it.message?.take(100)}" }

                updateRun(subId) {
                    it.copy(
                        status = AgentRunStatus.COMPLETED,
                        finalSummary = result,
                        completedAtMs = System.currentTimeMillis()
                    )
                }
                JSONObject()
                    .put("role", subRole)
                    .put("task", subGoal)
                    .put("result", result)
            }
        }

        val resultsArr = JSONArray()
        deferreds.awaitAll().forEach { resultsArr.put(it) }
        JSONObject().put("status", "ok").put("subagent_results", resultsArr)
    }

    private fun executeGroundedWebResearch(
        apiKey: String,
        modelName: String,
        query: String,
        safetyLevel: SafetyLevel
    ): JSONObject {
        if (query.isBlank()) return JSONObject().put("status", "error")
        return runCatching {
            val body = JSONObject().apply {
                put("safetySettings", LunaSafetyGuard.buildGeminiSafetySettingsJson(safetyLevel))
                put("tools", JSONArray().put(JSONObject().put("googleSearch", JSONObject())))
                put(
                    "contents",
                    JSONArray().put(
                        JSONObject()
                            .put("role", "user")
                            .put("parts", JSONArray().put(JSONObject().put("text", "Research concisely with facts and sources: $query")))
                    )
                )
            }
            val req = Request.Builder()
                .url("https://generativelanguage.googleapis.com/v1beta/models/$modelName:generateContent")
                .header("x-goog-api-key", apiKey.trim())
                .post(body.toString().toRequestBody("application/json".toMediaType()))
                .build()
            http.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) error("HTTP ${resp.code}")
                val text = JSONObject(raw).optJSONArray("candidates")
                    ?.optJSONObject(0)
                    ?.optJSONObject("content")
                    ?.optJSONArray("parts")
                    ?.optJSONObject(0)
                    ?.optString("text")
                    .orEmpty()
                JSONObject().put("status", "ok").put("summary", text.take(1500))
            }
        }.getOrElse { err ->
            JSONObject().put("status", "error").put("message", err.message?.take(120) ?: "Search failed")
        }
    }

    private fun buildOrchestratorToolDeclarations(allowDelegation: Boolean): JSONArray {
        val base = toolExecutor.buildToolDeclarations(includeOrchestratorTrigger = false)

        // Grounded web research primitive for sub-agents
        base.put(
            JSONObject().apply {
                put("name", "web_research")
                put("description", "Search the live web with Google Search grounding to verify facts, prices, weather, flights, or reviews.")
                put("parameters", JSONObject().apply {
                    put("type", "OBJECT")
                    put("properties", JSONObject().apply {
                        put("query", JSONObject().apply { put("type", "STRING") })
                    })
                    put("required", JSONArray(listOf("query")))
                })
            }
        )

        if (allowDelegation) {
            base.put(
                JSONObject().apply {
                    put("name", "spawn_subagents")
                    put("description", "Delegate up to 4 independent subtasks to parallel specialist sub-agents and await all their results.")
                    put("parameters", JSONObject().apply {
                        put("type", "OBJECT")
                        put("properties", JSONObject().apply {
                            put("subtasks", JSONObject().apply {
                                put("type", "ARRAY")
                                put("items", JSONObject().apply {
                                    put("type", "OBJECT")
                                    put("properties", JSONObject().apply {
                                        put("role", JSONObject().apply {
                                            put("type", "STRING")
                                            put("description", "Specialist role, e.g. Researcher, Workspace Analyst, Device Operator.")
                                        })
                                        put("task", JSONObject().apply {
                                            put("type", "STRING")
                                            put("description", "Clear autonomous subtask description.")
                                        })
                                    })
                                    put("required", JSONArray(listOf("role", "task")))
                                })
                            })
                        })
                        put("required", JSONArray(listOf("subtasks")))
                    })
                }
            )
        }

        return base
    }

    private fun appendStep(runId: String, summary: String) {
        updateRun(runId) { run ->
            run.copy(steps = (run.steps + AgentStepLog(summary = summary)).takeLast(20))
        }
    }

    private fun updateRun(runId: String, transform: (AgentRun) -> AgentRun) {
        _runs.update { list ->
            list.map { if (it.id == runId) transform(it) else it }
        }
    }
}
