package com.geminicharm

import android.app.Activity
import android.app.Application
import android.app.KeyguardManager
import android.media.AudioAttributes
import android.net.Uri
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.speech.tts.TextToSpeech
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LifecycleOwner
import java.lang.ref.WeakReference
import java.util.Locale
import androidx.lifecycle.viewModelScope
import com.geminicharm.agent.AntigravityBridgeClient
import com.geminicharm.agent.BridgeHealth
import com.geminicharm.agent.CapabilityGapTracker
import com.geminicharm.agent.DelegatedMediaBundle
import com.geminicharm.agent.LunaMediaIntentGate
import com.geminicharm.agent.LunaOrchestrator
import com.geminicharm.agent.LunaSelfModifyInterceptor
import com.geminicharm.agent.UpdateInstallLaunchResult
import com.geminicharm.audio.CharmAudioEngine
import com.geminicharm.context.GoogleOAuthManager
import com.geminicharm.context.GoogleOAuthTokens
import com.geminicharm.context.GoogleWorkspaceBridge
import com.geminicharm.context.LunaDeviceContextProvider
import kotlinx.coroutines.runBlocking
import com.geminicharm.data.CharmStorage
import com.geminicharm.live.GeminiLiveCallbacks
import com.geminicharm.live.GeminiLiveClient
import com.geminicharm.miniapps.MiniAppQualityEngine
import com.geminicharm.model.AgentRun
import com.geminicharm.model.AgentRunStatus
import com.geminicharm.model.AvatarAccessory
import com.geminicharm.model.AvatarForm
import com.geminicharm.model.AvatarMood
import com.geminicharm.model.AvatarPalette
import com.geminicharm.model.CapabilityGapStatus
import com.geminicharm.model.CharmConfig
import com.geminicharm.model.CharmPersona
import com.geminicharm.model.CharmTask
import com.geminicharm.model.CharmVoice
import com.geminicharm.model.ChatMessage
import com.geminicharm.model.FaceGazeState
import com.geminicharm.model.LiveConnectionState
import com.geminicharm.model.LunaCapabilityGap
import com.geminicharm.model.LunaMiniApp
import com.geminicharm.model.LunaSelfRule
import com.geminicharm.model.MemoryFact
import com.geminicharm.model.MotionState
import com.geminicharm.model.PendingApkUpdate
import com.geminicharm.safety.LunaSafetyGuard
import com.geminicharm.safety.SafetyLevel
import com.geminicharm.sensors.CharmMotionEngine
import com.geminicharm.tools.CharmToolExecutor
import com.geminicharm.tools.LunaActionEngine
import com.geminicharm.ui.avatar.SemanticStarFieldAnalyzer
import com.geminicharm.ui.avatar.StarFieldContext
import com.geminicharm.ui.vision.LunaCameraCapture
import com.geminicharm.ui.vision.LunaFaceGazeTracker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

data class AudioLevelState(
    val inputLevel: Float = 0f,
    val outputLevel: Float = 0f
)

data class PendingSelfModifyRequest(
    val goal: String,
    val includeAudio: Boolean = false,
    val ambientAudioSeconds: Int = 0,
    val includePhoto: Boolean = false,
    val includeVideo: Boolean = false,
    val videoSeconds: Int = 5,
    val requestedAtMs: Long = System.currentTimeMillis()
)

data class CharmUiState(
    val config: CharmConfig = CharmConfig(),
    val persona: CharmPersona = CharmPersona(),
    val liveState: LiveConnectionState = LiveConnectionState.DISCONNECTED,
    val isPttHeld: Boolean = false,
    val isModelSpeaking: Boolean = false,
    val mood: AvatarMood = AvatarMood.CALM,
    val liveCaption: String = "",
    val speakerTranscript: String = "",
    val lunaTranscript: String = "",
    val statusBanner: String? = null,
    val errorMessage: String? = null,
    val cameraVisionEnabled: Boolean = false,
    val useFrontCamera: Boolean = false,
    val isLockedByBiometric: Boolean = false,
    val isSendingText: Boolean = false,
    val isDetectingModel: Boolean = false,
    val messages: List<ChatMessage> = emptyList(),
    val tasks: List<CharmTask> = emptyList(),
    val memories: List<MemoryFact> = emptyList(),
    val isCharging: Boolean = false,
    val batteryPercent: Int = 100,
    val pinballHighScore: Int = 0,
    val miniApps: List<LunaMiniApp> = emptyList(),
    val activeMiniApp: LunaMiniApp? = null,
    val isGeneratingMiniApp: Boolean = false,
    val miniAppError: String? = null,
    val isGoogleAuthBusy: Boolean = false,
    val googleAuthStatus: String? = null,
    val appSigningSha1: String = "",
    val bridgeStatus: String? = null,
    val isBridgeBusy: Boolean = false,
    val isApkUpdateBusy: Boolean = false,
    val pendingApkUpdate: PendingApkUpdate? = null,
    val pendingSelfModifyRequest: PendingSelfModifyRequest? = null,
    val selfRules: List<LunaSelfRule> = emptyList(),
    val capabilityGaps: List<LunaCapabilityGap> = emptyList(),
    val starFieldContext: StarFieldContext = StarFieldContext()
)

class CharmViewModel(application: Application) : AndroidViewModel(application) {

    private val storage = CharmStorage(application)
    private val motionEngine = CharmMotionEngine(application)
    private val deviceContextProvider = LunaDeviceContextProvider(application)
    private val workspaceBridge = GoogleWorkspaceBridge(application)
    private val actionEngine = LunaActionEngine(application)
    private val antigravityBridge = AntigravityBridgeClient(application)
    private val faceGazeTracker = LunaFaceGazeTracker(application)
    val googleOAuthManager = GoogleOAuthManager(application)

    // High-frequency streams isolated from CharmUiState to avoid full-tree recompositions
    val motionState: StateFlow<MotionState> = motionEngine.motionState
    val faceGazeState: StateFlow<FaceGazeState> = faceGazeTracker.faceGaze
    private val _audioLevels = MutableStateFlow(AudioLevelState())
    val audioLevels: StateFlow<AudioLevelState> = _audioLevels.asStateFlow()

    private val _uiState = MutableStateFlow(
        CharmUiState(
            config = storage.loadConfig(),
            persona = storage.loadPersona(),
            messages = storage.loadMessages(),
            tasks = storage.loadTasks(),
            memories = storage.loadMemories(),
            miniApps = storage.loadMiniApps(),
            selfRules = storage.loadSelfRules(),
            capabilityGaps = storage.loadCapabilityGaps(),
            pinballHighScore = storage.loadPinballHighScore(),
            isLockedByBiometric = storage.loadConfig().biometricLockEnabled,
            appSigningSha1 = googleOAuthManager.getSigningSha1Fingerprint()
        )
    )
    val uiState: StateFlow<CharmUiState> = _uiState.asStateFlow()

    private val transcriptLock = Any()
    private val inputTranscriptBuf = StringBuilder()
    private val outputTranscriptBuf = StringBuilder()
    private val miniAppRuntimeErrors = ConcurrentHashMap<String, MutableList<String>>()
    private val cameraFrameLock = Any()
    private val recentCameraFrames = ArrayDeque<Pair<Long, ByteArray>>()
    private var lifecycleOwnerRef: WeakReference<LifecycleOwner>? = null
    @Volatile
    private var lastVerbatimUserMessage: String = ""
    @Volatile
    private var delegatedThisTurnForUserText: String = ""
    @Volatile
    private var recentMemoryEpisodes: List<String> = emptyList()
    @Volatile
    private var pendingRelayAnnouncement: String? = null
    @Volatile
    private var lastAudioOutputTimestampMs: Long = 0L
    private var fallbackTts: TextToSpeech? = null
    @Volatile
    private var fallbackTtsReady: Boolean = false
    private var moodResetJob: Job? = null
    private var bannerResetJob: Job? = null
    private var updatePushJob: Job? = null
    private var activeDelegationJob: Job? = null
    private val isUpdateCheckRunning = AtomicBoolean(false)
    @Volatile
    private var isForegrounded: Boolean = false
    @Volatile
    private var isCapturingMedia: Boolean = false

    private val audioEngine = CharmAudioEngine(
        context = application,
        scope = viewModelScope,
        onInputLevel = { lvl -> _audioLevels.update { it.copy(inputLevel = lvl) } },
        onOutputLevel = { lvl ->
            _audioLevels.update { it.copy(outputLevel = lvl) }
            val speaking = lvl > 0.04f
            if (speaking != _uiState.value.isModelSpeaking) {
                updateVisualState { state ->
                    state.copy(
                        isModelSpeaking = speaking,
                        mood = if (speaking) AvatarMood.SPEAKING
                        else if (state.isPttHeld) AvatarMood.LISTENING
                        else AvatarMood.CALM
                    )
                }
            }
        }
    )

    private val toolExecutor = CharmToolExecutor(
        context = application,
        deviceContextProvider = deviceContextProvider,
        workspaceBridge = workspaceBridge,
        actionEngine = actionEngine,
        getGoogleAccessToken = { resolveFreshGoogleAccessToken(forceRefresh = false) },
        onRefreshGoogleAccessToken = { resolveFreshGoogleAccessToken(forceRefresh = true) },
        isPersonalContextAllowed = {
            _uiState.value.config.personalContextEnabled &&
                !_uiState.value.isLockedByBiometric &&
                !isDeviceKeyguardLocked()
        },
        getTasks = { _uiState.value.tasks },
        onAddTask = { task ->
            viewModelScope.launch {
                val updated = listOf(task) + _uiState.value.tasks
                storage.saveTasks(updated)
                _uiState.update { it.copy(tasks = updated) }
            }
        },
        onCompleteTask = { query ->
            var matched = false
            _uiState.update { state ->
                val idx = state.tasks.indexOfFirst {
                    !it.completed && it.title.contains(query, ignoreCase = true)
                }
                if (idx >= 0) {
                    matched = true
                    val updated = state.tasks.toMutableList()
                    updated[idx] = updated[idx].copy(completed = true)
                    storage.saveTasks(updated)
                    state.copy(tasks = updated)
                } else state
            }
            matched
        },
        onRememberFact = { fact ->
            viewModelScope.launch {
                val updated = _uiState.value.memories
                    .filterNot { it.key.equals(fact.key, ignoreCase = true) } + fact
                storage.saveMemories(updated)
                _uiState.update { it.copy(memories = updated) }
                val cfg = _uiState.value.config
                if (cfg.antigravityBridgeToken.isNotBlank()) {
                    antigravityBridge.saveLongTermMemory(
                        baseUrl = cfg.antigravityBridgeUrl,
                        token = cfg.antigravityBridgeToken,
                        key = fact.key,
                        content = fact.value,
                        category = "fact",
                        importance = 4,
                        source = "luna_tool"
                    )
                }
            }
        },
        onRecallLongTermMemory = { query -> recallLongTermMemorySync(query) },
        onSetMood = { mood -> setTemporaryMood(mood, 6000L) },
        onToggleCamera = { enabled ->
            _uiState.update { it.copy(cameraVisionEnabled = enabled) }
            syncFaceTrackingState()
        },
        onCreateMiniApp = { prompt -> generateAndLaunchMiniApp(prompt) },
        onUpgradeMiniApp = { title, improvement -> upgradeMiniAppByTitle(title, improvement) },
        onListMiniApps = { listMiniAppsJson() },
        onInspectMiniApp = { query -> inspectMiniAppJson(query) },
        onOpenMiniApp = { query -> openMiniAppByQueryJson(query) },
        onCloseMiniApp = { closeMiniAppJson() },
        onDeleteMiniApp = { query -> deleteMiniAppByQueryJson(query) },
        onDelegateGoal = { goal -> delegateAutonomousGoal(goal) },
        onDelegateToAntigravity = { goal, selfMod, includeAudio, ambientAudioSec, includePhoto, includeVideo, videoSeconds ->
            startAntigravityDelegation(
                goal = goal,
                selfModify = selfMod,
                includeAudio = includeAudio,
                ambientAudioSeconds = ambientAudioSec,
                includePhoto = includePhoto,
                includeVideo = includeVideo,
                videoSeconds = videoSeconds
            )
        },
        onInstallSelfUpdate = { triggerSelfUpdateFromAgent() },
        onAddSelfRule = { rule -> addSelfRule(rule) },
        onInspectSelfState = { inspectSelfStateJson() },
        onUpdateSelfState = { patch -> updateSelfStateJson(patch) },
        onInvestigateHolistically = { query, dateHint ->
            runLiveCrossSourceLookup(query, dateHint)
        },
        getMotionState = { motionEngine.motionState.value },
        onLogCapabilityGap = { category, summary, userReq, toolName, errorDetail ->
            val parsed = CapabilityGapTracker.parseCategory(category)
            val gap = LunaCapabilityGap(
                category = parsed,
                userRequest = userReq.ifBlank { captureVerbatimUserMessage() }.take(240),
                summary = summary.trim().take(180),
                toolName = toolName.trim(),
                errorDetail = errorDetail.trim().take(220)
            )
            recordCapabilityGap(gap)
            org.json.JSONObject()
                .put("status", "logged")
                .put("id", gap.id)
                .put("category", gap.category.name)
                .put("summary", gap.summary)
        },
        onEvolveFromFailures = { focusNote ->
            evolveFromCapabilityGaps(focusNote)
        },
        onToolOutcome = { name, args, result ->
            val detected = CapabilityGapTracker.classifyToolOutcome(
                toolName = name,
                args = args,
                response = result.responseJson,
                userRequest = captureVerbatimUserMessage()
            )
            if (detected != null) {
                recordCapabilityGap(detected)
            }
        }
    )

    private val orchestrator: LunaOrchestrator = LunaOrchestrator(
        scope = viewModelScope,
        toolExecutor = toolExecutor,
        onRunCompleted = { completed ->
            hapticTick(strong = true)
            showBanner("Agent done: ${completed.finalSummary.take(60)}")
            appendMessage(
                ChatMessage(
                    isUser = false,
                    text = completed.finalSummary.ifBlank { "Autonomous run finished." },
                    toolBadge = completed.role
                )
            )
            if (_uiState.value.liveState == LiveConnectionState.CONNECTED) {
                liveClient.sendTextTurn(
                    "[SYSTEM AGENT REPORT] Delegated goal '${completed.goal}' finished with result: ${completed.finalSummary}. Summarize briefly for the user."
                )
            }
        }
    )

    val agentRuns: StateFlow<List<AgentRun>> = orchestrator.runs

    private val liveClient: GeminiLiveClient = GeminiLiveClient(
        toolExecutor = toolExecutor,
        callbacks = object : GeminiLiveCallbacks {
            override fun onConnectionStateChanged(
                state: LiveConnectionState,
                errorMessage: String?
            ) {
                val suppressedInactivity = GeminiLiveClient.isBenignInactivityClose(errorMessage)
                val effectiveState = if (state == LiveConnectionState.ERROR && suppressedInactivity) {
                    LiveConnectionState.DISCONNECTED
                } else {
                    state
                }
                val effectiveError = if (suppressedInactivity) null else errorMessage
                updateVisualState { current ->
                    val nextMood = when (effectiveState) {
                        LiveConnectionState.CONNECTING -> AvatarMood.THINKING
                        LiveConnectionState.CONNECTED -> if (current.isPttHeld) AvatarMood.LISTENING else AvatarMood.CALM
                        LiveConnectionState.ERROR -> AvatarMood.SURPRISED
                        LiveConnectionState.DISCONNECTED -> AvatarMood.CALM
                    }
                    current.copy(
                        liveState = effectiveState,
                        errorMessage = effectiveError,
                        mood = nextMood,
                        isPttHeld = if (effectiveState == LiveConnectionState.DISCONNECTED || effectiveState == LiveConnectionState.ERROR) false else current.isPttHeld,
                        isModelSpeaking = if (effectiveState == LiveConnectionState.DISCONNECTED || effectiveState == LiveConnectionState.ERROR) false else current.isModelSpeaking,
                        liveCaption = if (effectiveState == LiveConnectionState.DISCONNECTED) "" else current.liveCaption
                    )
                }
                if (effectiveState == LiveConnectionState.DISCONNECTED || effectiveState == LiveConnectionState.ERROR) {
                    audioEngine.stopRecording()
                    audioEngine.stopPlayback()
                }
            }

            override fun onSetupComplete() {
                hapticTick(strong = true)
                audioEngine.startPlayback()
                // Flush any Antigravity result that arrived while the Live session was reconnecting
                val queuedRelay = pendingRelayAnnouncement
                if (!queuedRelay.isNullOrBlank()) {
                    pendingRelayAnnouncement = null
                    liveClient.sendTextTurn(queuedRelay)
                }
                // Strict PTT: only open microphone if the user is actively holding the PTT button
                if (_uiState.value.isPttHeld) {
                    beginPttCapture()
                }
            }

            override fun onAudioOutput(pcm24kBytes: ByteArray) {
                lastAudioOutputTimestampMs = System.currentTimeMillis()
                audioEngine.enqueueAudioOutput(pcm24kBytes)
            }

            override fun onInterrupted() {
                audioEngine.interruptPlayback()
                flushOutputTranscript()
                updateVisualState { it.copy(isModelSpeaking = false, mood = if (it.isPttHeld) AvatarMood.LISTENING else AvatarMood.CALM) }
            }

            override fun onInputTranscript(text: String) {
                val snap = synchronized(transcriptLock) {
                    inputTranscriptBuf.append(text)
                    inputTranscriptBuf.toString().trim()
                }
                if (snap.isNotBlank()) {
                    lastVerbatimUserMessage = snap
                }
                updateVisualState { it.copy(liveCaption = snap, speakerTranscript = snap) }
            }

            override fun onOutputTranscript(text: String) {
                val shouldFlushInput = synchronized(transcriptLock) { inputTranscriptBuf.isNotEmpty() }
                if (shouldFlushInput) flushInputTranscript()
                val snap = synchronized(transcriptLock) {
                    outputTranscriptBuf.append(text)
                    outputTranscriptBuf.toString().trim()
                }
                updateVisualState { it.copy(liveCaption = snap, lunaTranscript = snap) }
            }

            override fun onTurnComplete() {
                flushInputTranscript()
                flushOutputTranscript()
                updateVisualState(bumpTurn = true) {
                    it.copy(
                        isModelSpeaking = false,
                        mood = if (it.isPttHeld) AvatarMood.LISTENING else AvatarMood.CALM
                    )
                }
                maybeLaunchDeferredApkInstaller()
            }

            override fun onToolActivity(badge: String) {
                hapticTick(strong = false)
                showBanner(badge)
                appendMessage(
                    ChatMessage(
                        isUser = false,
                        text = badge,
                        toolBadge = "Agent Action"
                    )
                )
            }
        }
    )

    init {
        ensureFallbackTts()
        updateVisualState { it }
        viewModelScope.launch {
            var lastRunningCount = 0
            agentRuns.collect { runs ->
                val runningCount = runs.count { it.status == AgentRunStatus.RUNNING }
                if (runningCount != lastRunningCount) {
                    lastRunningCount = runningCount
                    updateVisualState { it }
                }
            }
        }
        viewModelScope.launch {
            motionEngine.motionState.collect { motion ->
                val current = _uiState.value
                val overrideMood = when {
                    motion.shakeIntensity > 0.42f -> AvatarMood.DIZZY
                    motion.isUpsideDown && current.liveState != LiveConnectionState.CONNECTED ->
                        AvatarMood.SURPRISED
                    motion.isCharging && current.liveState == LiveConnectionState.DISCONNECTED &&
                        current.mood == AvatarMood.CALM -> AvatarMood.CHARGING
                    !motion.isCharging && current.mood == AvatarMood.CHARGING -> AvatarMood.CALM
                    else -> current.mood
                }
                // Only push to CharmUiState when discrete status actually changes
                if (overrideMood != current.mood ||
                    motion.isCharging != current.isCharging ||
                    motion.batteryPercent != current.batteryPercent
                ) {
                    updateVisualState {
                        it.copy(
                            mood = overrideMood,
                            isCharging = motion.isCharging,
                            batteryPercent = motion.batteryPercent
                        )
                    }
                }
            }
        }
    }

    fun onAppForegrounded() {
        isForegrounded = true
        motionEngine.start()
        syncFaceTrackingState()
        val pending = _uiState.value.pendingApkUpdate
        if (pending != null && pending.needsInstallPermission && antigravityBridge.canRequestPackageInstalls()) {
            val file = pending.downloadedFilePath?.let(::File)
            if (file != null && file.exists()) {
                launchPendingApkInstaller(file, pending.updatedMs, pending.sha256, manualTrigger = true)
            }
        }
        restoreOrCleanCachedLocalApk()
        syncLongTermMemoryFromHost()
        verifyOrRefreshGoogleSessionOnForeground()
        startApkUpdatePushStream()
    }

    fun onAppBackgrounded() {
        isForegrounded = false
        motionEngine.stop()
        faceGazeTracker.stop(resetToCenter = false)
        updatePushJob?.cancel()
        updatePushJob = null
    }

    fun onAppStopped() {
        if (_uiState.value.config.biometricLockEnabled) {
            _uiState.update { it.copy(isLockedByBiometric = true) }
            syncFaceTrackingState()
        }
    }

    fun syncFaceTrackingState() {
        val state = _uiState.value
        val owner = lifecycleOwnerRef?.get()
        val shouldTrack = isForegrounded &&
            state.config.faceTrackingEnabled &&
            !state.isLockedByBiometric &&
            !state.cameraVisionEnabled &&
            state.activeMiniApp?.usesCamera != true &&
            !isCapturingMedia &&
            owner != null &&
            faceGazeTracker.hasCameraPermission()
        if (shouldTrack && owner != null) {
            faceGazeTracker.start(owner)
        } else {
            faceGazeTracker.stop(resetToCenter = !state.config.faceTrackingEnabled)
        }
    }

    /**
     * Strict Push-to-Talk: press & hold opens mic and sends activityStart;
     * releasing immediately stops mic capture and sends activityEnd.
     */
    fun onPttPressStart() {
        val state = _uiState.value
        if (state.isLockedByBiometric || state.isPttHeld) return
        if (state.config.apiKey.isBlank()) {
            updateVisualState {
                it.copy(
                    errorMessage = "Tap Settings (top right) to add your Gemini API key.",
                    mood = AvatarMood.CURIOUS
                )
            }
            hapticTick(strong = false)
            return
        }

        hapticTick(strong = true)
        audioEngine.interruptPlayback()
        runCatching { fallbackTts?.stop() }
        updateVisualState {
            it.copy(
                isPttHeld = true,
                isModelSpeaking = false,
                errorMessage = null,
                speakerTranscript = "",
                mood = AvatarMood.LISTENING
            )
        }

        when (state.liveState) {
            LiveConnectionState.CONNECTED -> beginPttCapture()
            LiveConnectionState.CONNECTING -> Unit // onSetupComplete will call beginPttCapture()
            LiveConnectionState.DISCONNECTED, LiveConnectionState.ERROR -> startLiveSession()
        }
    }

    fun onPttPressEnd() {
        if (!_uiState.value.isPttHeld) return
        hapticTick(strong = false)
        audioEngine.stopRecording()
        if (_uiState.value.liveState == LiveConnectionState.CONNECTED) {
            liveClient.sendActivityEnd()
        }
        updateVisualState {
            it.copy(
                isPttHeld = false,
                mood = if (it.liveState == LiveConnectionState.CONNECTED) AvatarMood.THINKING else AvatarMood.CALM
            )
        }
        maybeLaunchDeferredApkInstaller()
    }

    private fun beginPttCapture() {
        audioEngine.interruptPlayback()
        liveClient.sendActivityStart()
        audioEngine.startRecording { pcm ->
            if (_uiState.value.isPttHeld) {
                liveClient.sendAudioChunk(pcm)
            }
        }
    }

    fun toggleLiveSession() {
        val current = _uiState.value
        if (current.isLockedByBiometric) return
        when (current.liveState) {
            LiveConnectionState.CONNECTED, LiveConnectionState.CONNECTING -> stopLiveSession()
            LiveConnectionState.DISCONNECTED, LiveConnectionState.ERROR -> startLiveSession()
        }
    }

    fun startLiveSession() {
        val state = _uiState.value
        if (state.isLockedByBiometric) return
        if (state.liveState == LiveConnectionState.CONNECTED ||
            state.liveState == LiveConnectionState.CONNECTING
        ) return
        if (state.config.apiKey.isBlank()) {
            _uiState.update {
                it.copy(
                    errorMessage = "Tap Settings (top right) to add your Gemini API key.",
                    mood = AvatarMood.CURIOUS
                )
            }
            hapticTick(strong = false)
            return
        }
        _uiState.update { it.copy(errorMessage = null, liveCaption = "Connecting...") }
        val contextSnapshot = if (state.config.personalContextEnabled) {
            deviceContextProvider.buildCompactLiveContextSnapshot(
                batteryPercent = state.batteryPercent,
                isCharging = state.isCharging
            )
        } else ""
        liveClient.connect(
            apiKey = state.config.apiKey,
            modelName = state.config.liveModel,
            persona = state.persona,
            memories = state.memories,
            tasks = state.tasks,
            selfRules = state.selfRules,
            safetyLevel = state.config.safetyLevel,
            deviceContextSnapshot = contextSnapshot,
            recentEpisodes = recentMemoryEpisodes,
            capabilityGaps = state.capabilityGaps,
            miniApps = state.miniApps,
            activeMiniAppId = state.activeMiniApp?.id
        )
    }

    fun stopLiveSession() {
        flushInputTranscript()
        flushOutputTranscript()
        audioEngine.stopRecording()
        audioEngine.stopPlayback()
        liveClient.disconnect()
        hapticTick(strong = false)
    }

    fun onAvatarPetted() {
        hapticTick(strong = false)
        // Tapping Luna while she is speaking on speakerphone acts as an intentional instant barge-in
        if (_uiState.value.liveState == LiveConnectionState.CONNECTED && audioEngine.isSpeakerEchoGateActive) {
            audioEngine.interruptPlayback()
            _uiState.update { it.copy(mood = AvatarMood.LISTENING) }
            showBanner("Interrupted — listening")
            return
        }
        setTemporaryMood(AvatarMood.CURIOUS, 1800L)
    }

    fun toggleCameraVision() {
        hapticTick(strong = false)
        updateVisualState { it.copy(cameraVisionEnabled = !it.cameraVisionEnabled) }
        syncFaceTrackingState()
    }

    fun switchCameraFacing() {
        hapticTick(strong = false)
        _uiState.update { it.copy(useFrontCamera = !it.useFrontCamera) }
    }

    fun attachLifecycleOwner(owner: LifecycleOwner) {
        lifecycleOwnerRef = WeakReference(owner)
        syncFaceTrackingState()
    }

    fun attachForegroundActivity(activity: Activity?) {
        actionEngine.attachForegroundActivity(activity)
    }

    fun onCameraFrameCaptured(jpegBytes: ByteArray) {
        val now = System.currentTimeMillis()
        synchronized(cameraFrameLock) {
            recentCameraFrames.addLast(now to jpegBytes.copyOf())
            while (recentCameraFrames.size > 10 ||
                (recentCameraFrames.isNotEmpty() && now - recentCameraFrames.first().first > 15_000L)
            ) {
                recentCameraFrames.removeFirst()
            }
        }
        if (_uiState.value.liveState == LiveConnectionState.CONNECTED &&
            _uiState.value.cameraVisionEnabled
        ) {
            liveClient.sendVideoFrame(jpegBytes)
        }
    }

    private fun snapshotRecentCameraFrames(withinMs: Long = 15_000L): List<ByteArray> {
        val cutoff = System.currentTimeMillis() - withinMs
        return synchronized(cameraFrameLock) {
            recentCameraFrames
                .filter { it.first >= cutoff }
                .map { it.second }
        }
    }

    fun unlockBiometric() {
        hapticTick(strong = true)
        _uiState.update { it.copy(isLockedByBiometric = false) }
        setTemporaryMood(AvatarMood.HAPPY, 2500L)
        syncFaceTrackingState()
        maybeLaunchDeferredApkInstaller()
        startApkUpdatePushStream()
    }

    fun lockNow() {
        stopLiveSession()
        _uiState.update { it.copy(isLockedByBiometric = true, cameraVisionEnabled = false) }
        syncFaceTrackingState()
    }

    fun sendTextMessage(prompt: String) {
        val clean = prompt.trim()
        if (clean.isBlank()) return
        appendMessage(ChatMessage(isUser = true, text = clean))

        val state = _uiState.value
        if (state.liveState == LiveConnectionState.CONNECTED) {
            liveClient.sendTextTurn(clean)
            return
        }

        if (state.config.apiKey.isBlank()) {
            appendMessage(
                ChatMessage(
                    isUser = false,
                    text = "I'm in offline pocket mode! Swipe up to add your Gemini API key so we can talk live."
                )
            )
            return
        }

        viewModelScope.launch {
            updateVisualState { it.copy(isSendingText = true, mood = AvatarMood.THINKING) }
            val result = liveClient.sendQuickTextRest(
                apiKey = state.config.apiKey,
                modelName = state.config.textModel,
                prompt = clean,
                persona = state.persona,
                memories = state.memories,
                safetyLevel = state.config.safetyLevel,
                miniApps = state.miniApps,
                activeMiniAppId = state.activeMiniApp?.id
            )
            _uiState.update { it.copy(isSendingText = false) }
            result.onSuccess { reply ->
                appendMessage(ChatMessage(isUser = false, text = reply))
                persistTurnToLongTermMemory(clean, reply, source = "luna_text")
                CapabilityGapTracker.detectResponseWall(clean, reply)?.let { recordCapabilityGap(it) }
                maybeAutoEscalateSelfModifyRefusal(clean, reply)
                setTemporaryMood(AvatarMood.HAPPY, 3500L)
            }.onFailure { err ->
                appendMessage(
                    ChatMessage(
                        isUser = false,
                        text = "Couldn't reach Gemini: ${err.message ?: "check your API key"}"
                    )
                )
                setTemporaryMood(AvatarMood.SURPRISED, 3000L)
            }
        }
    }

    fun autoDetectLiveModel() {
        val key = _uiState.value.config.apiKey.trim()
        if (key.isBlank()) {
            showBanner("Enter your Gemini API key first")
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isDetectingModel = true) }
            val res = liveClient.discoverBestModels(key)
            _uiState.update { it.copy(isDetectingModel = false) }
            res.onSuccess { (bestLive, bestText) ->
                updateConfig { it.copy(liveModel = bestLive, textModel = bestText) }
                showBanner("Detected: $bestLive + $bestText")
                hapticTick(strong = true)
            }.onFailure { err ->
                showBanner("Detect failed: ${err.message?.take(60)}")
            }
        }
    }

    /**
     * One-tap Google OAuth flow:
     * 1. Tries native Play Services Identity AuthorizationClient first (1-tap OS account sheet,
     *    requiring your Google Cloud Android OAuth client for com.geminicharm + signing SHA-1).
     * 2. If native Play Services fails and a Google OAuth Client ID is configured, automatically
     *    falls back to OAuth 2.0 + PKCE (RFC 8252 `com.geminicharm:/oauth2redirect`) with offline
     *    refresh_token auto-renewal.
     */
    fun startGoogleSignIn(
        activity: Activity,
        onNeedsNativeConsent: (android.app.PendingIntent) -> Unit
    ) {
        val clientId = _uiState.value.config.googleOAuthClientId.trim()
        _uiState.update { it.copy(isGoogleAuthBusy = true, googleAuthStatus = "Connecting to Google...") }

        googleOAuthManager.launchNativeGoogleAuth(
            activity = activity,
            accountEmail = _uiState.value.config.googleAccountEmail,
            onAuthorizedImmediately = { accessToken ->
                onNativeGoogleTokenReceived(accessToken, activity)
            },
            onNeedsUserConsent = { pendingIntent ->
                onNeedsNativeConsent(pendingIntent)
            },
            onError = { nativeErr ->
                if (clientId.isNotBlank()) {
                    _uiState.update { it.copy(googleAuthStatus = "Opening Google sign-in...") }
                    val pkce = googleOAuthManager.launchPkceBrowserAuth(activity, clientId)
                    pkce.onFailure { pkceErr ->
                        _uiState.update {
                            it.copy(
                                isGoogleAuthBusy = false,
                                googleAuthStatus = pkceErr.message ?: nativeErr
                            )
                        }
                    }
                } else {
                    _uiState.update {
                        it.copy(
                            isGoogleAuthBusy = false,
                            googleAuthStatus = nativeErr
                        )
                    }
                }
            }
        )
    }

    fun onNativeGoogleTokenReceived(accessToken: String, activity: Activity? = null) {
        viewModelScope.launch {
            val email = googleOAuthManager.fetchUserEmail(accessToken)
            val verification = googleOAuthManager.verifyGmailAccessTokenDetailed(accessToken)
            if (!verification.ok) {
                val clientId = _uiState.value.config.googleOAuthClientId.trim()
                // If Play Services handed back a stale/expired token or missing granular Gmail scope,
                // seamlessly fall back to PKCE OAuth with prompt=consent + access_type=offline so the
                // user can approve scopes cleanly and get a permanent refresh_token.
                if (verification.isMissingScopeOrExpired && activity != null && clientId.isNotBlank()) {
                    _uiState.update {
                        it.copy(
                            isGoogleAuthBusy = true,
                            googleAuthStatus = "Refreshing Google consent in browser (check Gmail & Drive boxes)..."
                        )
                    }
                    val pkce = googleOAuthManager.launchPkceBrowserAuth(activity, clientId)
                    if (pkce.isSuccess) return@launch
                }
                _uiState.update {
                    it.copy(
                        isGoogleAuthBusy = false,
                        googleAuthStatus = "Google rejected token: ${verification.detail}"
                    )
                }
                showBanner("Google auth error (HTTP ${verification.httpCode})")
                return@launch
            }
            updateConfig {
                it.copy(
                    googleAccessToken = accessToken,
                    googleTokenExpiresAtMs = System.currentTimeMillis() + 3_300_000L,
                    googleAccountEmail = email
                )
            }
            _uiState.update {
                it.copy(
                    isGoogleAuthBusy = false,
                    googleAuthStatus = if (email.isNotBlank()) "Connected & verified as $email" else "Google Account connected & verified!"
                )
            }
            hapticTick(strong = true)
            showBanner("Google Account verified!")
        }
    }

    fun onNativeGoogleAuthCancelled(reason: String? = null) {
        _uiState.update {
            it.copy(
                isGoogleAuthBusy = false,
                googleAuthStatus = reason ?: "Google sign-in cancelled"
            )
        }
    }

    fun handleGoogleOAuthRedirect(uri: Uri) {
        viewModelScope.launch {
            _uiState.update { it.copy(isGoogleAuthBusy = true, googleAuthStatus = "Finishing Google sign-in...") }
            val res = googleOAuthManager.handlePkceRedirect(uri)
            res.onSuccess { tokens ->
                val verification = googleOAuthManager.verifyGmailAccessTokenDetailed(tokens.accessToken)
                if (!verification.ok) {
                    _uiState.update {
                        it.copy(
                            isGoogleAuthBusy = false,
                            googleAuthStatus = if (verification.isMissingScopeOrExpired) {
                                "Gmail access wasn't granted (${verification.detail}). Tap Sign in again and check the Gmail & Drive boxes."
                            } else {
                                "Google rejected token: ${verification.detail}"
                            }
                        )
                    }
                    showBanner("Google verification failed (HTTP ${verification.httpCode})")
                    return@onSuccess
                }
                updateConfig {
                    it.copy(
                        googleAccessToken = tokens.accessToken,
                        googleRefreshToken = tokens.refreshToken.ifBlank { it.googleRefreshToken },
                        googleTokenExpiresAtMs = tokens.expiresAtMs,
                        googleAccountEmail = tokens.accountEmail.ifBlank { it.googleAccountEmail }
                    )
                }
                _uiState.update {
                    it.copy(
                        isGoogleAuthBusy = false,
                        googleAuthStatus = "Connected & verified as ${tokens.accountEmail.ifBlank { "Google Account" }}"
                    )
                }
                hapticTick(strong = true)
                showBanner("Connected & verified with Google!")
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isGoogleAuthBusy = false,
                        googleAuthStatus = err.message ?: "Google sign-in failed"
                    )
                }
            }
        }
    }

    fun disconnectGoogleAccount() {
        val cfg = _uiState.value.config
        viewModelScope.launch {
            googleOAuthManager.revokeToken(cfg.googleRefreshToken.ifBlank { cfg.googleAccessToken })
            updateConfig {
                it.copy(
                    googleAccessToken = "",
                    googleRefreshToken = "",
                    googleTokenExpiresAtMs = 0L,
                    googleAccountEmail = ""
                )
            }
            _uiState.update { it.copy(googleAuthStatus = "Google Account disconnected") }
            showBanner("Google Account disconnected")
        }
    }

    private fun verifyOrRefreshGoogleSessionOnForeground() {
        val cfg = _uiState.value.config
        if (!cfg.isGoogleConnected || _uiState.value.isLockedByBiometric) return
        viewModelScope.launch(Dispatchers.IO) {
            val current = GoogleOAuthTokens(
                accessToken = cfg.googleAccessToken,
                refreshToken = cfg.googleRefreshToken,
                expiresAtMs = cfg.googleTokenExpiresAtMs,
                accountEmail = cfg.googleAccountEmail
            )
            val alreadyValid = current.isAccessTokenFresh &&
                googleOAuthManager.verifyGmailAccessToken(current.accessToken)
            if (alreadyValid) return@launch
            val refreshed = resolveFreshGoogleAccessToken(forceRefresh = true)
            if (refreshed.isNotBlank() && googleOAuthManager.verifyGmailAccessToken(refreshed)) {
                _uiState.update {
                    it.copy(
                        googleAuthStatus = if (cfg.googleAccountEmail.isNotBlank()) {
                            "Connected & verified as ${cfg.googleAccountEmail}"
                        } else "Google Account connected"
                    )
                }
            } else {
                // Token was rejected even after refresh — stop pretending to be connected
                updateConfig {
                    it.copy(
                        googleAccessToken = "",
                        googleTokenExpiresAtMs = 0L
                    )
                }
                _uiState.update {
                    it.copy(googleAuthStatus = "Google session expired — tap Sign in with Google to reconnect.")
                }
            }
        }
    }

    private fun resolveFreshGoogleAccessToken(forceRefresh: Boolean = false): String {
        val cfg = _uiState.value.config
        val current = GoogleOAuthTokens(
            accessToken = cfg.googleAccessToken,
            refreshToken = cfg.googleRefreshToken,
            expiresAtMs = cfg.googleTokenExpiresAtMs,
            accountEmail = cfg.googleAccountEmail
        )
        if (!forceRefresh && current.isAccessTokenFresh) return current.accessToken

        // 1. Try OAuth 2.0 refresh_token exchange if available (PKCE sign-in path)
        if (current.refreshToken.isNotBlank() && cfg.googleOAuthClientId.isNotBlank()) {
            val refreshed = runBlocking {
                googleOAuthManager.refreshAccessToken(cfg.googleOAuthClientId, current)
            }.getOrNull()
            if (refreshed != null && refreshed.accessToken.isNotBlank()) {
                updateConfig {
                    it.copy(
                        googleAccessToken = refreshed.accessToken,
                        googleTokenExpiresAtMs = refreshed.expiresAtMs
                    )
                }
                return refreshed.accessToken
            }
        }

        // 2. Try silent Play Services Identity re-authorization (native 1-tap sign-in path — no refresh_token!)
        if (cfg.isGoogleConnected) {
            val nativeRefreshed = runBlocking {
                googleOAuthManager.refreshNativeAccessTokenSilently(cfg.googleAccountEmail)
            }.getOrNull()
            if (nativeRefreshed != null && nativeRefreshed.accessToken.isNotBlank()) {
                updateConfig {
                    it.copy(
                        googleAccessToken = nativeRefreshed.accessToken,
                        googleTokenExpiresAtMs = nativeRefreshed.expiresAtMs,
                        googleAccountEmail = nativeRefreshed.accountEmail.ifBlank { it.googleAccountEmail }
                    )
                }
                return nativeRefreshed.accessToken
            }
        }

        // 3. Token is dead/rejected and could not be silently refreshed — clear stale state so UI stops lying
        if (forceRefresh || !current.isAccessTokenFresh) {
            if (cfg.googleAccessToken.isNotBlank()) {
                updateConfig {
                    it.copy(
                        googleAccessToken = "",
                        googleTokenExpiresAtMs = 0L
                    )
                }
                _uiState.update {
                    it.copy(googleAuthStatus = "Google session expired — tap Sign in with Google to reconnect.")
                }
            }
            return ""
        }
        return current.accessToken
    }

    fun updateConfig(transform: (CharmConfig) -> CharmConfig) {
        val prev = _uiState.value.config
        val next = transform(prev)
        storage.saveConfig(next)
        _uiState.update {
            it.copy(
                config = next,
                errorMessage = null,
                isLockedByBiometric = if (!next.biometricLockEnabled) false else it.isLockedByBiometric
            )
        }
        if (prev.faceTrackingEnabled != next.faceTrackingEnabled ||
            prev.biometricLockEnabled != next.biometricLockEnabled
        ) {
            syncFaceTrackingState()
        }
        if (prev.antigravityBridgeUrl != next.antigravityBridgeUrl ||
            prev.antigravityBridgeToken != next.antigravityBridgeToken
        ) {
            syncLongTermMemoryFromHost()
            startApkUpdatePushStream()
        }
    }

    fun updatePersona(transform: (CharmPersona) -> CharmPersona) {
        val next = transform(_uiState.value.persona)
        storage.savePersona(next)
        _uiState.update { it.copy(persona = next) }
    }

    fun setPersonaForm(form: AvatarForm) {
        hapticTick(strong = false)
        updatePersona { it.copy(form = form) }
    }

    fun setPersonaPalette(palette: AvatarPalette) {
        hapticTick(strong = false)
        updatePersona { it.copy(palette = palette) }
    }

    fun setPersonaAccessory(accessory: AvatarAccessory) {
        hapticTick(strong = false)
        updatePersona { it.copy(accessory = accessory) }
    }

    fun setPersonaVoice(voice: CharmVoice) {
        hapticTick(strong = false)
        updatePersona { it.copy(voice = voice) }
    }

    fun addManualTask(title: String) {
        val clean = title.trim()
        if (clean.isBlank()) return
        val updated = listOf(CharmTask(title = clean)) + _uiState.value.tasks
        storage.saveTasks(updated)
        _uiState.update { it.copy(tasks = updated) }
    }

    fun toggleTaskCompleted(id: String) {
        val updated = _uiState.value.tasks.map {
            if (it.id == id) it.copy(completed = !it.completed) else it
        }
        storage.saveTasks(updated)
        _uiState.update { it.copy(tasks = updated) }
        hapticTick(strong = false)
    }

    fun deleteTask(id: String) {
        val updated = _uiState.value.tasks.filterNot { it.id == id }
        storage.saveTasks(updated)
        _uiState.update { it.copy(tasks = updated) }
    }

    fun deleteMemory(key: String) {
        val updated = _uiState.value.memories.filterNot { it.key == key }
        storage.saveMemories(updated)
        _uiState.update { it.copy(memories = updated) }
        val cfg = _uiState.value.config
        if (cfg.antigravityBridgeToken.isNotBlank()) {
            viewModelScope.launch {
                antigravityBridge.forgetLongTermMemory(
                    baseUrl = cfg.antigravityBridgeUrl,
                    token = cfg.antigravityBridgeToken,
                    key = key
                )
            }
        }
    }

    private fun syncLongTermMemoryFromHost() {
        val cfg = _uiState.value.config
        if (cfg.antigravityBridgeToken.isBlank() || _uiState.value.isLockedByBiometric) return
        viewModelScope.launch {
            antigravityBridge.fetchMemoryBootstrap(cfg.antigravityBridgeUrl, cfg.antigravityBridgeToken)
                .onSuccess { boot ->
                    recentMemoryEpisodes = boot.recentEpisodes
                    if (boot.coreFacts.isNotEmpty()) {
                        val existingByKey = _uiState.value.memories.associateBy { it.key.lowercase() }.toMutableMap()
                        boot.coreFacts.forEach { (k, v) ->
                            existingByKey[k.lowercase()] = MemoryFact(key = k, value = v)
                        }
                        val merged = existingByKey.values.toList()
                        storage.saveMemories(merged)
                        _uiState.update { it.copy(memories = merged) }
                    }
                }
        }
    }

    private fun persistTurnToLongTermMemory(userText: String, assistantText: String, source: String) {
        val u = userText.trim()
        val a = assistantText.trim()
        if (u.isBlank()) return
        val cfg = _uiState.value.config
        if (cfg.antigravityBridgeToken.isBlank()) return
        viewModelScope.launch {
            antigravityBridge.ingestConversationTurn(
                baseUrl = cfg.antigravityBridgeUrl,
                token = cfg.antigravityBridgeToken,
                userText = u,
                assistantText = a,
                source = source
            )
        }
    }

    private fun recallLongTermMemorySync(query: String): org.json.JSONObject {
        val cfg = _uiState.value.config
        if (cfg.antigravityBridgeToken.isNotBlank()) {
            val remote = runBlocking {
                antigravityBridge.recallLongTermMemory(
                    baseUrl = cfg.antigravityBridgeUrl,
                    token = cfg.antigravityBridgeToken,
                    query = query,
                    limit = 8
                )
            }
            if (remote.isSuccess) {
                return remote.getOrThrow().put("status", "ok").put("source", "host_long_term_vault")
            }
        }
        // Offline fallback: search local on-device memories + recent messages
        val terms = query.lowercase().split(Regex("\\s+")).filter { it.length >= 2 }
        val memArr = org.json.JSONArray()
        _uiState.value.memories.forEach { m ->
            val hay = "${m.key} ${m.value}".lowercase()
            if (terms.isEmpty() || terms.any { hay.contains(it) }) {
                memArr.put(org.json.JSONObject().put("key", m.key).put("content", m.value))
            }
        }
        val epArr = org.json.JSONArray()
        _uiState.value.messages.takeLast(40).forEach { msg ->
            if (terms.any { msg.text.lowercase().contains(it) }) {
                epArr.put(org.json.JSONObject().put("who", if (msg.isUser) "user" else "luna").put("text", msg.text.take(220)))
            }
        }
        return org.json.JSONObject()
            .put("status", "ok")
            .put("source", "offline_local_cache")
            .put("query", query)
            .put("memories", memArr)
            .put("episodes", epArr)
    }

    fun clearHistory() {
        storage.saveMessages(emptyList())
        updateVisualState(bumpTurn = true) {
            it.copy(
                messages = emptyList(),
                liveCaption = "",
                speakerTranscript = "",
                lunaTranscript = ""
            )
        }
    }

    fun reportMinigameScore(score: Int) {
        if (score > _uiState.value.pinballHighScore) {
            storage.savePinballHighScore(score)
            _uiState.update { it.copy(pinballHighScore = score) }
        }
    }

    fun generateAndLaunchMiniApp(prompt: String) {
        val state = _uiState.value
        val safetyCheck = LunaSafetyGuard.checkPromptSafety(prompt)
        if (!safetyCheck.safe) {
            _uiState.update { it.copy(miniAppError = safetyCheck.reason) }
            showBanner(safetyCheck.reason ?: "Blocked by AI Safety Shield")
            return
        }
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isGeneratingMiniApp = true,
                    miniAppError = null,
                    mood = AvatarMood.THINKING
                )
            }
            val result = liveClient.generateMiniApp(
                apiKey = state.config.apiKey,
                modelName = state.config.textModel,
                userRequest = prompt,
                safetyLevel = state.config.safetyLevel
            )
            result.onSuccess { app ->
                val updated = _uiState.value.miniApps + app
                storage.saveUserMiniApps(updated)
                miniAppRuntimeErrors.remove(app.id)
                _uiState.update {
                    it.copy(
                        isGeneratingMiniApp = false,
                        miniApps = updated,
                        activeMiniApp = app,
                        cameraVisionEnabled = false
                    )
                }
                syncFaceTrackingState()
                hapticTick(strong = true)
                showBanner("Created Mini-App: ${app.title}")
                notifyMiniAppLifecycle(
                    eventTag = "MINI-APP CREATED",
                    app = app,
                    detail = "Built, validated, and opened '${app.title}' (${app.summary}, camera=${app.usesCamera})."
                )
            }.onFailure { err ->
                val msg = err.message ?: "Could not generate Mini-App"
                _uiState.update {
                    it.copy(
                        isGeneratingMiniApp = false,
                        miniAppError = msg
                    )
                }
                showBanner(msg.take(65))
                notifyMiniAppLifecycle(
                    eventTag = "MINI-APP BUILD FAILED",
                    app = null,
                    detail = "Could not build Mini-App for '${prompt.take(90)}': $msg"
                )
            }
        }
    }

    fun launchMiniApp(app: LunaMiniApp) {
        hapticTick(strong = false)
        _uiState.update { it.copy(activeMiniApp = app, cameraVisionEnabled = false) }
        syncFaceTrackingState()
    }

    fun closeActiveMiniApp() {
        _uiState.update { it.copy(activeMiniApp = null) }
        syncFaceTrackingState()
        maybeLaunchDeferredApkInstaller()
    }

    fun deleteMiniApp(id: String) {
        val target = _uiState.value.miniApps.firstOrNull { it.id == id }
        if (target == null || target.isBuiltInSample) return
        val updated = _uiState.value.miniApps.filterNot { it.id == id && !it.isBuiltInSample }
        storage.saveUserMiniApps(updated)
        storage.deleteMiniAppScopedData(id)
        miniAppRuntimeErrors.remove(id)
        _uiState.update {
            it.copy(
                miniApps = updated,
                activeMiniApp = if (it.activeMiniApp?.id == id) null else it.activeMiniApp
            )
        }
    }

    fun reportMiniAppRuntimeError(appId: String, error: String) {
        val clean = error.trim().take(220)
        if (clean.isBlank()) return
        val bucket = miniAppRuntimeErrors.computeIfAbsent(appId) { mutableListOf() }
        synchronized(bucket) {
            if (bucket.lastOrNull() != clean) {
                bucket.add(clean)
                if (bucket.size > 10) bucket.removeAt(0)
            }
        }
    }

    fun getMiniAppRuntimeErrors(appId: String): List<String> {
        val bucket = miniAppRuntimeErrors[appId] ?: return emptyList()
        return synchronized(bucket) { bucket.toList() }
    }

    fun autoFixMiniAppRuntimeError(app: LunaMiniApp, errorMsg: String) {
        upgradeMiniAppByTitle(
            titleQuery = app.id,
            improvement = "Fix this runtime JavaScript error so every interaction works cleanly: $errorMsg"
        )
    }

    fun listMiniAppsJson(): org.json.JSONObject {
        val state = _uiState.value
        return MiniAppQualityEngine.buildListJson(
            apps = state.miniApps,
            activeMiniAppId = state.activeMiniApp?.id,
            loadSavedKeys = { appId -> storage.loadAllMiniAppScopedData(appId).keys },
            getRuntimeErrors = { appId -> getMiniAppRuntimeErrors(appId) }
        )
    }

    fun inspectMiniAppJson(query: String): org.json.JSONObject {
        val state = _uiState.value
        val target = MiniAppQualityEngine.findMiniAppByQuery(state.miniApps, query)
            ?: return org.json.JSONObject()
                .put("status", "not_found")
                .put("query", query)
                .put("available_mini_apps", listMiniAppsJson().optJSONArray("mini_apps") ?: org.json.JSONArray())

        return MiniAppQualityEngine.buildInspectJson(
            app = target,
            isCurrentlyOpen = state.activeMiniApp?.id == target.id,
            savedData = storage.loadAllMiniAppScopedData(target.id),
            runtimeErrors = getMiniAppRuntimeErrors(target.id)
        )
    }

    fun openMiniAppByQueryJson(query: String): org.json.JSONObject {
        val state = _uiState.value
        val target = MiniAppQualityEngine.findMiniAppByQuery(state.miniApps, query)
            ?: return org.json.JSONObject()
                .put("status", "not_found")
                .put("query", query)
                .put("available_mini_apps", listMiniAppsJson().optJSONArray("mini_apps") ?: org.json.JSONArray())

        launchMiniApp(target)
        showBanner("Opened Mini-App: ${target.title}")
        return org.json.JSONObject()
            .put("status", "opened")
            .put("id", target.id)
            .put("title", target.title)
            .put("summary", target.summary)
            .put("usesCamera", target.usesCamera)
    }

    fun closeMiniAppJson(): org.json.JSONObject {
        val cur = _uiState.value.activeMiniApp
            ?: return org.json.JSONObject().put("status", "none_open")
        closeActiveMiniApp()
        return org.json.JSONObject()
            .put("status", "closed")
            .put("title", cur.title)
    }

    fun deleteMiniAppByQueryJson(query: String): org.json.JSONObject {
        val state = _uiState.value
        val target = MiniAppQualityEngine.findMiniAppByQuery(state.miniApps, query)
            ?: return org.json.JSONObject()
                .put("status", "not_found")
                .put("query", query)
                .put("available_mini_apps", listMiniAppsJson().optJSONArray("mini_apps") ?: org.json.JSONArray())
        if (target.isBuiltInSample) {
            return org.json.JSONObject()
                .put("status", "protected")
                .put("title", target.title)
                .put("message", "Built-in sample mini-apps cannot be deleted.")
        }
        deleteMiniApp(target.id)
        showBanner("Deleted Mini-App: ${target.title}")
        return org.json.JSONObject()
            .put("status", "deleted")
            .put("id", target.id)
            .put("title", target.title)
    }

    private fun notifyMiniAppLifecycle(eventTag: String, app: LunaMiniApp?, detail: String) {
        if (app != null) {
            val cfg = _uiState.value.config
            if (cfg.antigravityBridgeToken.isNotBlank()) {
                viewModelScope.launch {
                    antigravityBridge.saveLongTermMemory(
                        baseUrl = cfg.antigravityBridgeUrl,
                        token = cfg.antigravityBridgeToken,
                        key = "mini_app_${MiniAppQualityEngine.safeOriginSlug(app.id)}",
                        content = "Luna Mini-App '${app.title}' (${app.iconEmoji}): ${app.summary} (camera=${app.usesCamera})",
                        category = "project",
                        importance = 3,
                        source = "luna_miniapp"
                    )
                }
            }
        }
        if (_uiState.value.liveState == LiveConnectionState.CONNECTED) {
            liveClient.sendTextTurn(
                "[$eventTag] $detail Give the user a brief 1-sentence confirmation."
            )
        }
    }

    fun testAntigravityBridge() {
        viewModelScope.launch {
            checkForBridgeAppUpdate(manualTest = true)
        }
    }

    private fun restoreOrCleanCachedLocalApk() {
        viewModelScope.launch {
            val cached = antigravityBridge.getCachedUninstalledApk()
            if (cached == null) {
                val curPath = _uiState.value.pendingApkUpdate?.downloadedFilePath
                if (curPath != null && !File(curPath).exists()) {
                    _uiState.update { it.copy(pendingApkUpdate = null) }
                }
                return@launch
            }
            _uiState.update { cur ->
                val existing = cur.pendingApkUpdate
                if (existing != null && existing.sha256.equals(cached.sha256, ignoreCase = true) &&
                    existing.downloadedFilePath == cached.file.absolutePath
                ) {
                    cur
                } else {
                    cur.copy(
                        pendingApkUpdate = PendingApkUpdate(
                            updatedMs = cached.file.lastModified(),
                            sha256 = cached.sha256,
                            downloadedFilePath = cached.file.absolutePath,
                            needsInstallPermission = !antigravityBridge.canRequestPackageInstalls(),
                            awaitIdleToPrompt = false
                        )
                    )
                }
            }
        }
    }

    fun installPendingOrLatestUpdate() {
        installLatestSelfUpdate()
    }

    fun installLatestSelfUpdate() {
        val cfg = _uiState.value.config
        viewModelScope.launch {
            if (!isUpdateCheckRunning.compareAndSet(false, true)) return@launch
            try {
                // 1. Check if a valid, un-installed APK is already downloaded locally on disk
                val cachedLocal = antigravityBridge.getCachedUninstalledApk()
                val health = if (cfg.antigravityBridgeToken.isNotBlank()) {
                    antigravityBridge.checkHealth(cfg.antigravityBridgeUrl, cfg.antigravityBridgeToken)
                } else null

                val serverHasEvenNewer = health != null &&
                    health.ok &&
                    health.apkAvailable &&
                    health.apkSha256.isNotBlank() &&
                    (cachedLocal == null || !cachedLocal.sha256.equals(health.apkSha256, ignoreCase = true))

                // Reuse the local cached APK directly whenever it exists and isn't superseded by a newer build
                // (including when offline or when you missed/dismissed the earlier system install prompt!).
                if (cachedLocal != null && !serverHasEvenNewer) {
                    _uiState.update {
                        it.copy(
                            isBridgeBusy = false,
                            bridgeStatus = "Installing cached local APK (${cachedLocal.sizeBytes / 1024L} KB)..."
                        )
                    }
                    launchPendingApkInstaller(
                        apkFile = cachedLocal.file,
                        updatedMs = health?.apkUpdatedMs?.takeIf { it > 0L } ?: cachedLocal.file.lastModified(),
                        sha256 = cachedLocal.sha256,
                        manualTrigger = true
                    )
                    return@launch
                }

                // 2. Otherwise download the newer APK from the bridge (falling back to cachedLocal if download fails)
                _uiState.update {
                    it.copy(
                        isBridgeBusy = true,
                        isApkUpdateBusy = true,
                        bridgeStatus = "Downloading Luna update APK..."
                    )
                }
                val res = antigravityBridge.downloadLatestApk(
                    cfg.antigravityBridgeUrl,
                    cfg.antigravityBridgeToken
                )
                res.onSuccess { downloaded ->
                    _uiState.update { it.copy(isBridgeBusy = false, isApkUpdateBusy = false) }
                    launchPendingApkInstaller(
                        apkFile = downloaded.file,
                        updatedMs = health?.apkUpdatedMs ?: System.currentTimeMillis(),
                        sha256 = downloaded.sha256,
                        manualTrigger = true
                    )
                }.onFailure { err ->
                    if (cachedLocal != null) {
                        _uiState.update {
                            it.copy(
                                isBridgeBusy = false,
                                isApkUpdateBusy = false,
                                bridgeStatus = "Using locally downloaded APK..."
                            )
                        }
                        launchPendingApkInstaller(
                            apkFile = cachedLocal.file,
                            updatedMs = cachedLocal.file.lastModified(),
                            sha256 = cachedLocal.sha256,
                            manualTrigger = true
                        )
                    } else {
                        val msg = err.message ?: "Update failed"
                        _uiState.update {
                            it.copy(
                                isBridgeBusy = false,
                                isApkUpdateBusy = false,
                                bridgeStatus = msg
                            )
                        }
                        showBanner(msg.take(65))
                    }
                }
            } finally {
                _uiState.update { it.copy(isApkUpdateBusy = false) }
                isUpdateCheckRunning.set(false)
            }
        }
    }

    /**
     * Opens a single lightweight Server-Sent Events (SSE) push stream (`GET /events`) to the
     * Antigravity Host Bridge while foregrounded. Zero periodic polling—the bridge pushes
     * `apk_update` instantaneously whenever a new APK is built.
     */
    private fun startApkUpdatePushStream() {
        updatePushJob?.cancel()
        val state = _uiState.value
        val cfg = state.config
        if (!isForegrounded || state.isLockedByBiometric || cfg.antigravityBridgeToken.isBlank()) {
            return
        }
        updatePushJob = viewModelScope.launch {
            antigravityBridge.observeApkUpdateEvents(
                baseUrl = cfg.antigravityBridgeUrl,
                token = cfg.antigravityBridgeToken
            ) { pushedHealth ->
                handleApkUpdateHealth(pushedHealth, manualTest = false)
            }
        }
    }

    private suspend fun checkForBridgeAppUpdate(manualTest: Boolean) {
        val state = _uiState.value
        val cfg = state.config
        if (!manualTest) {
            if (state.isLockedByBiometric || state.isBridgeBusy || cfg.antigravityBridgeToken.isBlank()) return
        }
        if (manualTest) {
            _uiState.update { it.copy(isBridgeBusy = true, bridgeStatus = "Testing bridge...") }
        }
        val health = antigravityBridge.checkHealth(cfg.antigravityBridgeUrl, cfg.antigravityBridgeToken)
        if (!health.ok) {
            if (manualTest) {
                _uiState.update { it.copy(isBridgeBusy = false, bridgeStatus = "Bridge error: ${health.message}") }
            }
            return
        }
        if (manualTest) hapticTick(strong = true)
        handleApkUpdateHealth(health, manualTest = manualTest)
    }

    private suspend fun handleApkUpdateHealth(health: BridgeHealth, manualTest: Boolean) {
        val state = _uiState.value
        val cfg = state.config
        if (!manualTest && (state.isLockedByBiometric || cfg.antigravityBridgeToken.isBlank())) return
        if (!isUpdateCheckRunning.compareAndSet(false, true)) return
        try {
            val installedLastUpdateMs = withContext(Dispatchers.IO) {
                antigravityBridge.getInstalledAppLastUpdateTimeMs()
            }
            val installedSha256 = withContext(Dispatchers.IO) {
                antigravityBridge.getInstalledApkSha256()
            }
            val isNewer = AntigravityBridgeClient.isNewerApkAvailable(
                health = health,
                installedLastUpdateMs = installedLastUpdateMs,
                installedSha256 = installedSha256
            )

            if (!isNewer) {
                _uiState.update { cur ->
                    cur.copy(
                        isBridgeBusy = if (manualTest) false else cur.isBridgeBusy,
                        pendingApkUpdate = null,
                        bridgeStatus = if (manualTest) {
                            "${health.message}${if (health.apkAvailable) " • App up to date" else ""}"
                        } else cur.bridgeStatus
                    )
                }
                return
            }

            val lastPromptedMs = storage.loadLastPromptedApkMs()
            val lastPromptedSha = storage.loadLastPromptedApkSha256()
            val alreadyPrompted =
                (health.apkSha256.isNotBlank() && health.apkSha256.equals(lastPromptedSha, ignoreCase = true)) ||
                    (health.apkUpdatedMs > 0L && health.apkUpdatedMs <= lastPromptedMs)

            val existingFile = File(getApplication<Application>().cacheDir, "updates/gemini-luna-update.apk")
            val cachedMatches = withContext(Dispatchers.IO) {
                existingFile.exists() && existingFile.length() > 0L &&
                    (health.apkSha256.isBlank() ||
                        antigravityBridge.computeFileSha256(existingFile).equals(health.apkSha256, ignoreCase = true))
            }

            if (!manualTest && alreadyPrompted) {
                // Keep the quiet Update Ready pill available if they dismissed once, without re-popping the system prompt
                _uiState.update { cur ->
                    cur.copy(
                        pendingApkUpdate = cur.pendingApkUpdate ?: PendingApkUpdate(
                            updatedMs = health.apkUpdatedMs,
                            sha256 = health.apkSha256,
                            downloadedFilePath = if (cachedMatches) existingFile.absolutePath else null,
                            needsInstallPermission = !antigravityBridge.canRequestPackageInstalls(),
                            awaitIdleToPrompt = false
                        )
                    )
                }
                return
            }

            if (cfg.antigravityBridgeToken.isBlank()) {
                if (manualTest) {
                    _uiState.update {
                        it.copy(
                            isBridgeBusy = false,
                            bridgeStatus = "${health.message} • New APK ready (add Bridge Token to download)"
                        )
                    }
                }
                return
            }

            val downloaded = if (cachedMatches) {
                val sha = withContext(Dispatchers.IO) { antigravityBridge.computeFileSha256(existingFile) }
                Result.success(
                    com.geminicharm.agent.DownloadedApk(
                        file = existingFile,
                        sizeBytes = existingFile.length(),
                        sha256 = sha
                    )
                )
            } else {
                _uiState.update {
                    it.copy(
                        isBridgeBusy = if (manualTest) true else it.isBridgeBusy,
                        isApkUpdateBusy = true,
                        bridgeStatus = "New Luna APK detected — downloading..."
                    )
                }
                if (!manualTest) showBanner("New Luna update detected — downloading...")
                antigravityBridge.downloadLatestApk(
                    baseUrl = cfg.antigravityBridgeUrl,
                    token = cfg.antigravityBridgeToken,
                    expectedSha256 = health.apkSha256
                )
            }

            downloaded.onFailure { err ->
                val msg = err.message ?: "Update download failed"
                _uiState.update {
                    it.copy(
                        isBridgeBusy = false,
                        isApkUpdateBusy = false,
                        bridgeStatus = if (manualTest) "${health.message} • $msg" else msg
                    )
                }
                if (!manualTest) showBanner(msg.take(60))
            }.onSuccess { apk ->
                _uiState.update {
                    it.copy(
                        isBridgeBusy = if (manualTest) false else it.isBridgeBusy,
                        isApkUpdateBusy = false
                    )
                }
                val latest = _uiState.value
                val shouldDefer = !manualTest && (
                    latest.isLockedByBiometric ||
                        latest.isPttHeld ||
                        latest.isModelSpeaking ||
                        latest.activeMiniApp != null
                    )
                if (shouldDefer) {
                    _uiState.update {
                        it.copy(
                            pendingApkUpdate = PendingApkUpdate(
                                updatedMs = health.apkUpdatedMs,
                                sha256 = apk.sha256,
                                downloadedFilePath = apk.file.absolutePath,
                                needsInstallPermission = !antigravityBridge.canRequestPackageInstalls(),
                                awaitIdleToPrompt = true
                            ),
                            bridgeStatus = "Luna update downloaded — ready to install"
                        )
                    }
                    showBanner("Update downloaded — tap Update Ready to install")
                } else {
                    launchPendingApkInstaller(
                        apkFile = apk.file,
                        updatedMs = health.apkUpdatedMs,
                        sha256 = apk.sha256,
                        manualTrigger = manualTest
                    )
                }
            }
        } finally {
            isUpdateCheckRunning.set(false)
        }
    }

    private fun maybeLaunchDeferredApkInstaller() {
        val state = _uiState.value
        val pending = state.pendingApkUpdate ?: return
        if (!pending.awaitIdleToPrompt) return
        if (state.isLockedByBiometric || state.isPttHeld || state.isModelSpeaking || state.activeMiniApp != null) return
        if (pending.needsInstallPermission && !antigravityBridge.canRequestPackageInstalls()) return
        val file = pending.downloadedFilePath?.let(::File) ?: return
        if (!file.exists() || file.length() <= 0L) return
        launchPendingApkInstaller(file, pending.updatedMs, pending.sha256, manualTrigger = false)
    }

    private fun launchPendingApkInstaller(
        apkFile: File,
        updatedMs: Long,
        sha256: String,
        manualTrigger: Boolean
    ) {
        when (val result = antigravityBridge.launchPackageInstaller(apkFile)) {
            is UpdateInstallLaunchResult.InstallerLaunched -> {
                storage.saveLastPromptedApk(updatedMs, sha256)
                val msg = "Update ready (${result.sizeKb} KB) — confirm install on screen."
                _uiState.update {
                    it.copy(
                        pendingApkUpdate = PendingApkUpdate(
                            updatedMs = updatedMs,
                            sha256 = sha256,
                            downloadedFilePath = apkFile.absolutePath,
                            needsInstallPermission = false,
                            awaitIdleToPrompt = false
                        ),
                        bridgeStatus = msg
                    )
                }
                showBanner(msg)
            }
            UpdateInstallLaunchResult.NeedsUnknownSourcesPermission -> {
                val msg = "Allow 'Install unknown apps' for Luna to update."
                _uiState.update {
                    it.copy(
                        pendingApkUpdate = PendingApkUpdate(
                            updatedMs = updatedMs,
                            sha256 = sha256,
                            downloadedFilePath = apkFile.absolutePath,
                            needsInstallPermission = true,
                            awaitIdleToPrompt = false
                        ),
                        bridgeStatus = msg
                    )
                }
                showBanner(msg)
                if (manualTrigger || isForegrounded) {
                    antigravityBridge.openUnknownAppSourcesSettings()
                }
            }
            is UpdateInstallLaunchResult.Failed -> {
                _uiState.update { it.copy(bridgeStatus = result.message) }
                showBanner(result.message.take(65))
            }
        }
    }

    private fun triggerSelfUpdateFromAgent(): org.json.JSONObject {
        val cfg = _uiState.value.config
        if (cfg.antigravityBridgeUrl.isBlank() || cfg.antigravityBridgeToken.isBlank()) {
            return org.json.JSONObject()
                .put("status", "not_configured")
                .put("message", "Configure Antigravity Bridge URL and Token in Settings first.")
        }
        installLatestSelfUpdate()
        return org.json.JSONObject().put("status", "downloading_update")
    }

    private fun ensureFallbackTts() {
        if (fallbackTts != null) return
        val ctx = getApplication<Application>()
        var engine: TextToSpeech? = null
        engine = TextToSpeech(ctx) { status ->
            if (status == TextToSpeech.SUCCESS) {
                engine?.language = Locale.US
                engine?.setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                fallbackTtsReady = true
            }
        }
        fallbackTts = engine
    }

    private fun speakFallbackTts(rawText: String) {
        val clean = rawText
            .replace(Regex("```[\\s\\S]*?```"), " ")
            .replace(Regex("\\[([^\\]]+)\\]\\([^)]+\\)"), "$1")
            .replace(Regex("[*_`#>]"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (clean.isBlank()) return
        ensureFallbackTts()
        viewModelScope.launch {
            var waited = 0
            while (!fallbackTtsReady && waited < 30) {
                delay(100L)
                waited++
            }
            if (fallbackTtsReady) {
                updateVisualState { it.copy(mood = AvatarMood.SPEAKING) }
                runCatching {
                    fallbackTts?.speak(clean, TextToSpeech.QUEUE_FLUSH, null, "luna_antigravity_relay")
                }
            }
        }
    }

    private fun captureVerbatimUserMessage(): String {
        val liveInput = synchronized(transcriptLock) { inputTranscriptBuf.toString().trim() }
        if (liveInput.isNotBlank()) return liveInput
        if (lastVerbatimUserMessage.isNotBlank()) return lastVerbatimUserMessage
        val uiSpeaker = _uiState.value.speakerTranscript.trim()
        if (uiSpeaker.isNotBlank()) return uiSpeaker
        return _uiState.value.messages.lastOrNull { it.isUser }?.text?.trim().orEmpty()
    }

    private fun buildRecentConversationContext(currentUserMessage: String = ""): String {
        val normCurrent = currentUserMessage.trim().lowercase()
        val meaningful = _uiState.value.messages
            .filter { m -> m.toolBadge != "Agent Action" && m.text.isNotBlank() }
            .let { list ->
                if (normCurrent.isNotBlank() && list.lastOrNull()?.isUser == true &&
                    list.last().text.trim().lowercase() == normCurrent
                ) {
                    list.dropLast(1)
                } else list
            }
            .takeLast(3)
        return meaningful.joinToString("\n") { m ->
            val who = if (m.isUser) "U" else "L"
            val body = m.text.trim().let { if (it.length > 220) it.take(219) + "…" else it }
            "$who: $body"
        }
    }

    private fun deliverAntigravityResponseToLuna(
        goal: String,
        selfModify: Boolean,
        replyText: String,
        apkUpdated: Boolean
    ) {
        val summary = replyText.ifBlank { "Remote Antigravity finished the task." }
        val spokenText = if (apkUpdated) {
            "$summary A new Luna update is ready to install."
        } else {
            summary
        }
        hapticTick(strong = true)
        appendMessage(
            ChatMessage(
                isUser = false,
                text = summary,
                toolBadge = if (selfModify) "Antigravity Self-Upgrade" else "Antigravity Host"
            )
        )
        // Surface Antigravity's full response on Luna's live transcript HUD immediately
        updateVisualState(bumpTurn = true) {
            it.copy(
                liveCaption = summary,
                lunaTranscript = summary,
                mood = AvatarMood.SPEAKING,
                statusBanner = "Antigravity replied"
            )
        }

        // Fast-path: if Gemini Live is NOT already connected, speak immediately via pre-warmed
        // on-device TTS (0ms WebSocket reconnect wait, 0 extra Gemini Live tokens burned!).
        val liveState = _uiState.value.liveState
        if (liveState != LiveConnectionState.CONNECTED) {
            pendingRelayAnnouncement = null
            speakFallbackTts(spokenText)
            return
        }

        // When Gemini Live IS already connected, send a lean relay turn so Luna speaks in her
        // Live voice — with a snappy 2.6s failsafe (down from 6.5s) to on-device TTS.
        val relayPrompt = "[ANTIGRAVITY RESULT] Speak directly to user: $spokenText"
        val beforeRelayAudioMs = lastAudioOutputTimestampMs
        audioEngine.startPlayback()
        liveClient.sendTextTurn(relayPrompt)

        viewModelScope.launch {
            delay(2600L)
            val liveSpoke = lastAudioOutputTimestampMs > beforeRelayAudioMs || _uiState.value.isModelSpeaking
            if (!liveSpoke) {
                Log.d("CharmViewModel", "Gemini Live did not voice Antigravity reply within 2.6s; using on-device TTS fallback")
                speakFallbackTts(spokenText)
            }
        }
    }

    private fun isDeviceKeyguardLocked(): Boolean {
        val km = getApplication<Application>().getSystemService(KeyguardManager::class.java)
        return km?.isKeyguardLocked == true
    }

    fun approvePendingSelfModify() {
        val req = _uiState.value.pendingSelfModifyRequest ?: return
        _uiState.update { it.copy(pendingSelfModifyRequest = null) }
        hapticTick(strong = false)
        startAntigravityDelegation(
            goal = req.goal,
            selfModify = true,
            includeAudio = req.includeAudio,
            ambientAudioSeconds = req.ambientAudioSeconds,
            includePhoto = req.includePhoto,
            includeVideo = req.includeVideo,
            videoSeconds = req.videoSeconds,
            approvedByUser = true
        )
    }

    fun dismissPendingSelfModify() {
        _uiState.update { it.copy(pendingSelfModifyRequest = null) }
        showBanner("Self-upgrade cancelled")
    }

    private fun startAntigravityDelegation(
        goal: String,
        selfModify: Boolean,
        includeAudio: Boolean = false,
        ambientAudioSeconds: Int = 0,
        includePhoto: Boolean = false,
        includeVideo: Boolean = false,
        videoSeconds: Int = 5,
        approvedByUser: Boolean = false
    ): org.json.JSONObject {
        if (_uiState.value.isLockedByBiometric || isDeviceKeyguardLocked()) {
            return org.json.JSONObject()
                .put("status", "locked")
                .put("message", "Unlock your phone first to delegate tasks to Antigravity.")
        }
        val cfg = _uiState.value.config
        if (cfg.antigravityBridgeUrl.isBlank() || cfg.antigravityBridgeToken.isBlank()) {
            return org.json.JSONObject()
                .put("status", "not_configured")
                .put("message", "Antigravity Bridge is not configured yet. Add the Bridge URL and Token in Settings.")
        }

        // Security: Require an explicit on-device tap before allowing Antigravity to edit code & rebuild,
        // preventing indirect prompt injection (e.g. from Gmail/Drive/camera OCR) from triggering code edits.
        if (selfModify && !approvedByUser) {
            _uiState.update {
                it.copy(
                    pendingSelfModifyRequest = PendingSelfModifyRequest(
                        goal = goal,
                        includeAudio = includeAudio,
                        ambientAudioSeconds = ambientAudioSeconds,
                        includePhoto = includePhoto,
                        includeVideo = includeVideo,
                        videoSeconds = videoSeconds
                    )
                )
            }
            hapticTick(strong = true)
            showBanner("Tap Approve on screen to start self-upgrade")
            return org.json.JSONObject()
                .put("status", "confirmation_required")
                .put(
                    "message",
                    "Waiting for owner confirmation on screen before Antigravity edits and rebuilds Luna."
                )
        }

        // Capture full verbatim user message & recent context synchronously BEFORE launching coroutine.
        // Gate all media attachments strictly on explicit audio/photo/video/seeing/hearing intent so we
        // never waste tokens or bandwidth on plain text/calendar/coding requests.
        val verbatimUser = captureVerbatimUserMessage()
        val recentCtx = buildRecentConversationContext(verbatimUser)
        val isVisionOpen = _uiState.value.cameraVisionEnabled

        // Anti-race guard: when live camera vision is already active, immediate visual scene questions
        // (e.g. "what am I making?") are answered directly by Gemini Live from the live video stream —
        // do NOT fire a competing background Antigravity task that could guess from desktop workspace files.
        if (LunaMediaIntentGate.shouldHandleLocallyWithLiveVision(
                userMessage = verbatimUser,
                goal = goal,
                selfModify = selfModify,
                hasLiveCameraOpen = isVisionOpen,
                requestedAudio = includeAudio,
                requestedVideo = includeVideo
            )
        ) {
            Log.d("CharmViewModel", "Suppressed redundant Antigravity delegation while live camera vision is active (goalLen=${goal.length})")
            return org.json.JSONObject()
                .put("status", "handled_locally_by_live_vision")
                .put(
                    "guidance",
                    "Live camera vision is already active—answer the user directly from what you see in the live camera feed without delegating to Antigravity."
                )
        }

        val mediaPlan = LunaMediaIntentGate.resolve(
            userMessage = verbatimUser,
            goal = goal,
            recentContext = recentCtx,
            requestedAudio = includeAudio,
            requestedAmbientAudioSeconds = ambientAudioSeconds,
            requestedPhoto = includePhoto,
            requestedVideo = includeVideo,
            requestedVideoSeconds = videoSeconds,
            hasLiveCameraOpen = isVisionOpen
        )
        val initialPttAudioWav = if (mediaPlan.attachAudio && audioEngine.hasRecentAudio()) {
            audioEngine.snapshotRecentAudioWav(isSong = mediaPlan.isSongAudio)
        } else null
        val freshCameraFrames = if (mediaPlan.attachPhoto || mediaPlan.attachVideo) {
            snapshotRecentCameraFrames(withinMs = 15_000L)
        } else emptyList()
        val useFront = _uiState.value.useFrontCamera
        val clampedAmbientSec = mediaPlan.ambientAudioSeconds
        val clampedVideoSec = mediaPlan.videoSeconds
        ensureFallbackTts()

        // Cancel any superseded in-flight delegation so stale replies never barge in over a newer request
        delegatedThisTurnForUserText = verbatimUser.ifBlank { goal }
        activeDelegationJob?.cancel()
        val effectiveGoal = if (selfModify) {
            val openGaps = _uiState.value.capabilityGaps.filter { it.status == CapabilityGapStatus.OPEN }
            if (openGaps.isNotEmpty()) {
                val updatedGaps = CapabilityGapTracker.markStatus(
                    _uiState.value.capabilityGaps,
                    fromStatuses = setOf(CapabilityGapStatus.OPEN),
                    toStatus = CapabilityGapStatus.EVOLVING
                )
                storage.saveCapabilityGaps(updatedGaps)
                _uiState.update { it.copy(capabilityGaps = updatedGaps) }
            }
            if (openGaps.isNotEmpty() && !goal.contains("Logged capability gaps", ignoreCase = true)) {
                CapabilityGapTracker.buildSelfEvolutionPrompt(openGaps, focusNote = goal)
            } else {
                goal
            }
        } else {
            goal
        }
        activeDelegationJob = viewModelScope.launch {
            var audioWavBytes: ByteArray? = initialPttAudioWav
            var photoBytes: ByteArray? = if (mediaPlan.attachPhoto) freshCameraFrames.lastOrNull() else null
            var videoMp4Bytes: ByteArray? = null
            var videoFrames: List<ByteArray> = emptyList()
            val owner = lifecycleOwnerRef?.get()
            val app = getApplication<Application>()

            if (mediaPlan.attachAudio && clampedAmbientSec > 0 && !mediaPlan.attachVideo &&
                LunaCameraCapture.hasAudioPermission(app)
            ) {
                // Pause Luna's own speaker briefly so the room song/sound is recorded cleanly
                audioEngine.interruptPlayback()
                val audioKind = if (mediaPlan.isSongAudio) "song" else "audio"
                _uiState.update {
                    it.copy(
                        isBridgeBusy = true,
                        mood = AvatarMood.LISTENING,
                        bridgeStatus = "Listening to $audioKind (${clampedAmbientSec}s)..."
                    )
                }
                showBanner("Listening (${clampedAmbientSec}s $audioKind) for Antigravity...")
                val ambientCapture = audioEngine.recordAmbientAudio(
                    durationMs = clampedAmbientSec * 1000L,
                    isSong = mediaPlan.isSongAudio
                )
                if (ambientCapture != null) {
                    audioWavBytes = ambientCapture.wavBytes
                    if (ambientCapture.wasTrimmed) {
                        val origSec = String.format("%.1f", ambientCapture.originalDurationMs / 1000f)
                        val trimSec = String.format("%.1f", ambientCapture.trimmedDurationMs / 1000f)
                        _uiState.update {
                            it.copy(bridgeStatus = "Trimmed silence/noise (${origSec}s -> ${trimSec}s)...")
                        }
                    }
                }
            }

            if (mediaPlan.attachVideo) {
                if (isVisionOpen && freshCameraFrames.size >= 3) {
                    // CameraVisionOverlay already owns the camera; send rolling chronological 1-FPS frames + audio
                    videoFrames = freshCameraFrames
                } else if (!isVisionOpen && owner != null && LunaCameraCapture.hasCameraPermission(app)) {
                    _uiState.update {
                        it.copy(
                            isBridgeBusy = true,
                            bridgeStatus = "Recording ${clampedVideoSec}s video clip for Antigravity..."
                        )
                    }
                    showBanner("Recording ${clampedVideoSec}s clip for Antigravity...")
                    isCapturingMedia = true
                    faceGazeTracker.stop(resetToCenter = false)
                    delay(80L)
                    videoMp4Bytes = try {
                        LunaCameraCapture.recordShortVideoMp4(
                            context = app,
                            lifecycleOwner = owner,
                            durationMs = clampedVideoSec * 1000L,
                            useFrontCamera = useFront
                        )
                    } finally {
                        isCapturingMedia = false
                        syncFaceTrackingState()
                    }
                    if (videoMp4Bytes == null && freshCameraFrames.isNotEmpty()) {
                        videoFrames = freshCameraFrames
                    }
                } else if (freshCameraFrames.isNotEmpty()) {
                    videoFrames = freshCameraFrames
                }
            } else if (mediaPlan.attachPhoto && photoBytes == null && !isVisionOpen &&
                owner != null && LunaCameraCapture.hasCameraPermission(app)
            ) {
                _uiState.update {
                    it.copy(isBridgeBusy = true, bridgeStatus = "Snapping photo for Antigravity...")
                }
                showBanner("Snapping photo for Antigravity...")
                isCapturingMedia = true
                faceGazeTracker.stop(resetToCenter = false)
                delay(80L)
                photoBytes = try {
                    LunaCameraCapture.captureSinglePhotoJpeg(
                        context = app,
                        lifecycleOwner = owner,
                        useFrontCamera = useFront
                    )
                } finally {
                    isCapturingMedia = false
                    syncFaceTrackingState()
                }
            }

            val mediaBundle = DelegatedMediaBundle(
                audioWavBytes = audioWavBytes,
                photoJpegBytes = photoBytes,
                videoMp4Bytes = videoMp4Bytes,
                videoFramesJpeg = videoFrames,
                videoFps = 1f
            )
            val attachedLabels = mediaBundle.summaryLabels()
            val mediaSuffix = if (attachedLabels.isNotEmpty()) " (${attachedLabels.joinToString(" + ")})" else ""

            _uiState.update { it.copy(isBridgeBusy = true, bridgeStatus = "Sending to Antigravity$mediaSuffix...") }
            showBanner(if (selfModify) "Antigravity self-upgrade started$mediaSuffix" else "Sent to Antigravity$mediaSuffix")
            val started = antigravityBridge.delegateTask(
                baseUrl = cfg.antigravityBridgeUrl,
                token = cfg.antigravityBridgeToken,
                goal = effectiveGoal,
                selfModify = selfModify,
                userMessage = verbatimUser,
                recentContext = recentCtx,
                media = mediaBundle
            )
            started.onFailure { err ->
                val msg = err.message ?: "Could not reach Antigravity Bridge"
                if (selfModify) revertEvolvingCapabilityGaps()
                _uiState.update { it.copy(isBridgeBusy = false, bridgeStatus = msg) }
                deliverAntigravityResponseToLuna(
                    goal = effectiveGoal,
                    selfModify = selfModify,
                    replyText = "Could not reach Antigravity: $msg",
                    apkUpdated = false
                )
            }.onSuccess { taskId ->
                _uiState.update { it.copy(bridgeStatus = "Antigravity running ($taskId)...") }
                val polled = antigravityBridge.pollUntilComplete(
                    baseUrl = cfg.antigravityBridgeUrl,
                    token = cfg.antigravityBridgeToken,
                    taskId = taskId,
                    onTick = { status -> _uiState.update { it.copy(bridgeStatus = status) } }
                )
                polled.onSuccess { res ->
                    if (selfModify) {
                        if (res.apkUpdated) {
                            markEvolvingCapabilityGapsResolved(res.reply)
                        } else {
                            revertEvolvingCapabilityGaps()
                        }
                    }
                    _uiState.update {
                        it.copy(
                            isBridgeBusy = false,
                            bridgeStatus = "Completed${if (res.apkUpdated) " (New APK ready!)" else ""}"
                        )
                    }
                    deliverAntigravityResponseToLuna(
                        goal = effectiveGoal,
                        selfModify = selfModify,
                        replyText = res.reply,
                        apkUpdated = res.apkUpdated
                    )
                    if (selfModify && res.apkUpdated) {
                        installLatestSelfUpdate()
                    } else if (res.apkUpdated) {
                        checkForBridgeAppUpdate(manualTest = false)
                    }
                }.onFailure { err ->
                    val msg = err.message ?: "Remote task timed out"
                    if (selfModify) revertEvolvingCapabilityGaps()
                    _uiState.update { it.copy(isBridgeBusy = false, bridgeStatus = msg) }
                    deliverAntigravityResponseToLuna(
                        goal = effectiveGoal,
                        selfModify = selfModify,
                        replyText = msg,
                        apkUpdated = false
                    )
                }
            }
        }

        return org.json.JSONObject()
            .put("status", "delegated_to_antigravity")
            .put("self_modify", selfModify)
            .put("goal", goal)
            .put("verbatim_user_message", verbatimUser)
            .put("attaching_audio", mediaPlan.attachAudio && (initialPttAudioWav != null || clampedAmbientSec > 0))
            .put("ambient_audio_seconds", clampedAmbientSec)
            .put("attaching_photo", mediaPlan.attachPhoto)
            .put("attaching_video", mediaPlan.attachVideo)
    }

    fun applyBridgeFromDebugIntent(url: String?, token: String?) {
        if (!BuildConfig.DEBUG || !BuildConfig.ALLOW_DEBUG_INTENT_PROVISIONING) return
        if (url.isNullOrBlank() && token.isNullOrBlank()) return
        updateConfig {
            it.copy(
                antigravityBridgeUrl = url?.trim()?.ifBlank { it.antigravityBridgeUrl } ?: it.antigravityBridgeUrl,
                antigravityBridgeToken = token?.trim()?.ifBlank { it.antigravityBridgeToken } ?: it.antigravityBridgeToken
            )
        }
        showBanner("Antigravity Bridge configured (encrypted)")
    }

    fun delegateAutonomousGoal(goal: String): String {
        if (_uiState.value.isLockedByBiometric || isDeviceKeyguardLocked()) {
            showBanner("Unlock phone to run autonomous agent")
            return "locked"
        }
        val state = _uiState.value
        val deviceCtx = if (state.config.personalContextEnabled) {
            deviceContextProvider.buildCompactLiveContextSnapshot(
                batteryPercent = state.batteryPercent,
                isCharging = state.isCharging
            )
        } else "Personal context disabled."
        val miniAppsCtx = MiniAppQualityEngine.buildPromptSummaryBlock(state.miniApps, state.activeMiniApp?.id)
        val ownerCtx = "$deviceCtx\n\nInstalled Luna Mini-Apps:\n$miniAppsCtx"

        val run = orchestrator.launchAutonomousGoal(
            goal = goal,
            role = "Lead Orchestrator",
            apiKey = state.config.apiKey,
            modelName = state.config.textModel,
            safetyLevel = state.config.safetyLevel,
            ownerContext = ownerCtx,
            selfRules = state.selfRules.map { it.rule }
        )
        showBanner("Orchestrating: ${goal.take(45)}")
        return run.id
    }

    fun cancelAgentRun(runId: String) {
        orchestrator.cancelRun(runId)
        hapticTick(strong = false)
    }

    fun cancelAllAgentRuns() {
        orchestrator.cancelAll()
        hapticTick(strong = true)
        showBanner("Stopped all autonomous agents")
    }

    fun inspectSelfStateJson(): org.json.JSONObject {
        val state = _uiState.value
        val p = state.persona
        val c = state.config
        return org.json.JSONObject().apply {
            put("status", "ok")
            put("current", org.json.JSONObject().apply {
                put("name", p.name)
                put("form", p.form.displayName)
                put("palette", p.palette.displayName)
                put("accessory", p.accessory.displayName)
                put("voice", p.voice.apiName)
                put("customPrompt", p.customPrompt)
                put("charmBezelMode", c.charmBezelMode)
                put("hapticsEnabled", c.hapticsEnabled)
                put("faceTrackingEnabled", c.faceTrackingEnabled)
                put("volumeButtonPtt", c.volumeButtonPtt)
                put("personalContextEnabled", c.personalContextEnabled)
                put("liveModel", c.liveModel)
                put("textModel", c.textModel)
            })
            put("available_options", org.json.JSONObject().apply {
                put("form", org.json.JSONArray(AvatarForm.entries.map { it.displayName }))
                put("palette", org.json.JSONArray(AvatarPalette.entries.map { it.displayName }))
                put("accessory", org.json.JSONArray(AvatarAccessory.entries.map { it.displayName }))
                put("voice", org.json.JSONArray(CharmVoice.entries.map { it.apiName }))
            })
            val openGaps = state.capabilityGaps.filter { it.status != CapabilityGapStatus.RESOLVED }
            val gapsArr = org.json.JSONArray()
            openGaps.take(8).forEach { g ->
                gapsArr.put(
                    org.json.JSONObject()
                        .put("id", g.id)
                        .put("category", g.category.name)
                        .put("status", g.status.name)
                        .put("summary", g.summary)
                        .put("tool", g.toolName)
                        .put("error", g.errorDetail)
                )
            }
            put("open_capability_gaps_count", openGaps.size)
            put("open_capability_gaps", gapsArr)
            put("mini_apps_count", state.miniApps.size)
            put("active_mini_app", state.activeMiniApp?.title ?: "")
            put("mini_apps", listMiniAppsJson().optJSONArray("mini_apps") ?: org.json.JSONArray())
            put(
                "self_modify_hint",
                "For ANY requested change to Luna not listed in available_options (UI layout, font/transcript size, colors, animations, buttons, gestures, audio rules, or new hardware/software abilities), do NOT refuse—call delegate_to_antigravity(goal=<complete verbatim user request>, self_modify=true)."
            )
        }
    }

    fun updateSelfStateJson(patch: org.json.JSONObject): org.json.JSONObject {
        val applied = mutableListOf<String>()
        updatePersona { cur ->
            var next = cur
            if (patch.has("name")) {
                val n = patch.optString("name").trim()
                if (n.isNotBlank()) {
                    next = next.copy(name = n.take(24))
                    applied.add("name=$n")
                }
            }
            if (patch.has("form")) {
                val f = patch.optString("form").trim()
                val matched = AvatarForm.entries.firstOrNull {
                    it.displayName.equals(f, true) || it.name.equals(f, true) ||
                        it.displayName.contains(f, true) || it.tagline.contains(f, true)
                }
                if (matched != null) {
                    next = next.copy(form = matched)
                    applied.add("form=${matched.displayName}")
                }
            }
            if (patch.has("palette")) {
                val pal = patch.optString("palette").trim()
                val matched = AvatarPalette.entries.firstOrNull {
                    it.displayName.equals(pal, true) || it.name.equals(pal, true) ||
                        it.displayName.contains(pal, true) || it.name.contains(pal, true)
                }
                if (matched != null) {
                    next = next.copy(palette = matched)
                    applied.add("palette=${matched.displayName}")
                }
            }
            if (patch.has("accessory")) {
                val acc = patch.optString("accessory").trim()
                val matched = AvatarAccessory.entries.firstOrNull {
                    it.displayName.equals(acc, true) || it.name.equals(acc, true) ||
                        it.displayName.contains(acc, true)
                }
                if (matched != null) {
                    next = next.copy(accessory = matched)
                    applied.add("accessory=${matched.displayName}")
                }
            }
            if (patch.has("voice")) {
                val v = patch.optString("voice").trim()
                val matched = CharmVoice.entries.firstOrNull { it.apiName.equals(v, true) }
                if (matched != null) {
                    next = next.copy(voice = matched)
                    applied.add("voice=${matched.apiName}")
                }
            }
            if (patch.has("customPrompt")) {
                val raw = patch.optString("customPrompt").trim()
                if (raw.isNotBlank()) {
                    val safe = LunaSafetyGuard.sanitizeCustomPersonaPrompt(raw)
                    next = next.copy(customPrompt = safe)
                    applied.add("customPrompt")
                }
            }
            next
        }

        updateConfig { cur ->
            var next = cur
            if (patch.has("charmBezelMode")) {
                next = next.copy(charmBezelMode = patch.optBoolean("charmBezelMode", cur.charmBezelMode))
                applied.add("charmBezelMode=${next.charmBezelMode}")
            }
            if (patch.has("hapticsEnabled")) {
                next = next.copy(hapticsEnabled = patch.optBoolean("hapticsEnabled", cur.hapticsEnabled))
                applied.add("hapticsEnabled=${next.hapticsEnabled}")
            }
            if (patch.has("faceTrackingEnabled")) {
                next = next.copy(faceTrackingEnabled = patch.optBoolean("faceTrackingEnabled", cur.faceTrackingEnabled))
                applied.add("faceTrackingEnabled=${next.faceTrackingEnabled}")
            }
            if (patch.has("volumeButtonPtt")) {
                next = next.copy(volumeButtonPtt = patch.optBoolean("volumeButtonPtt", cur.volumeButtonPtt))
                applied.add("volumeButtonPtt=${next.volumeButtonPtt}")
            }
            if (patch.has("personalContextEnabled")) {
                next = next.copy(personalContextEnabled = patch.optBoolean("personalContextEnabled", cur.personalContextEnabled))
                applied.add("personalContextEnabled=${next.personalContextEnabled}")
            }
            if (patch.has("liveModel")) {
                val m = patch.optString("liveModel").trim()
                if (m.isNotBlank()) {
                    next = next.copy(liveModel = m)
                    applied.add("liveModel=$m")
                }
            }
            if (patch.has("textModel")) {
                val m = patch.optString("textModel").trim()
                if (m.isNotBlank()) {
                    next = next.copy(textModel = m)
                    applied.add("textModel=$m")
                }
            }
            next
        }

        hapticTick(strong = true)
        return org.json.JSONObject()
            .put("status", if (applied.isNotEmpty()) "updated" else "requires_code_self_modify")
            .put("applied", org.json.JSONArray(applied))
            .put("current", inspectSelfStateJson().optJSONObject("current"))
            .apply {
                if (applied.isEmpty()) {
                    put(
                        "next_action",
                        "No runtime toggle matched—this change requires editing Luna's code. Immediately call delegate_to_antigravity(goal=<complete verbatim user request>, self_modify=true) instead of refusing."
                    )
                }
            }
    }

    fun addSelfRule(rule: String): Boolean {
        val clean = rule.trim().take(240)
        if (clean.isBlank()) return false
        val check = LunaSafetyGuard.checkPromptSafety(clean)
        if (!check.safe) {
            showBanner(check.reason ?: "Blocked by AI Safety Shield")
            return false
        }
        val updated = _uiState.value.selfRules + LunaSelfRule(rule = clean)
        storage.saveSelfRules(updated)
        _uiState.update { it.copy(selfRules = updated) }
        return true
    }

    fun deleteSelfRule(id: String) {
        val updated = _uiState.value.selfRules.filterNot { it.id == id }
        storage.saveSelfRules(updated)
        _uiState.update { it.copy(selfRules = updated) }
    }

    private fun recordCapabilityGap(gap: LunaCapabilityGap) {
        if (gap.summary.isBlank()) return
        val updated = CapabilityGapTracker.mergeOrAddGap(_uiState.value.capabilityGaps, gap)
        storage.saveCapabilityGaps(updated)
        _uiState.update { it.copy(capabilityGaps = updated) }
        val cfg = _uiState.value.config
        if (cfg.antigravityBridgeToken.isNotBlank()) {
            viewModelScope.launch {
                antigravityBridge.logCapabilityGap(
                    baseUrl = cfg.antigravityBridgeUrl,
                    token = cfg.antigravityBridgeToken,
                    category = gap.category.name,
                    summary = gap.summary,
                    userRequest = gap.userRequest,
                    toolName = gap.toolName,
                    errorDetail = gap.errorDetail
                )
            }
        }
    }

    private fun markEvolvingCapabilityGapsResolved(resolutionNote: String) {
        val updated = CapabilityGapTracker.markStatus(
            _uiState.value.capabilityGaps,
            fromStatuses = setOf(CapabilityGapStatus.EVOLVING),
            toStatus = CapabilityGapStatus.RESOLVED
        )
        storage.saveCapabilityGaps(updated)
        _uiState.update { it.copy(capabilityGaps = updated) }
        val cfg = _uiState.value.config
        if (cfg.antigravityBridgeToken.isNotBlank()) {
            viewModelScope.launch {
                antigravityBridge.resolveCapabilityGaps(
                    baseUrl = cfg.antigravityBridgeUrl,
                    token = cfg.antigravityBridgeToken,
                    note = resolutionNote
                )
            }
        }
    }

    private fun revertEvolvingCapabilityGaps() {
        val updated = CapabilityGapTracker.markStatus(
            _uiState.value.capabilityGaps,
            fromStatuses = setOf(CapabilityGapStatus.EVOLVING),
            toStatus = CapabilityGapStatus.OPEN
        )
        storage.saveCapabilityGaps(updated)
        _uiState.update { it.copy(capabilityGaps = updated) }
    }

    fun deleteCapabilityGap(id: String) {
        val updated = _uiState.value.capabilityGaps.filterNot { it.id == id }
        storage.saveCapabilityGaps(updated)
        _uiState.update { it.copy(capabilityGaps = updated) }
    }

    fun evolveFromCapabilityGaps(focusNote: String = ""): org.json.JSONObject {
        val prompt = CapabilityGapTracker.buildSelfEvolutionPrompt(
            gaps = _uiState.value.capabilityGaps,
            focusNote = focusNote
        )
        return startAntigravityDelegation(
            goal = prompt,
            selfModify = true
        )
    }

    private fun upgradeMiniAppByTitle(titleQuery: String, improvement: String): Boolean {
        val target = MiniAppQualityEngine.findMiniAppByQuery(_uiState.value.miniApps, titleQuery)
            ?: return false
        val state = _uiState.value
        val observedErrors = getMiniAppRuntimeErrors(target.id)
        viewModelScope.launch {
            _uiState.update { it.copy(isGeneratingMiniApp = true, mood = AvatarMood.THINKING) }
            showBanner("Upgrading ${target.title}...")
            val res = liveClient.upgradeMiniApp(
                apiKey = state.config.apiKey,
                modelName = state.config.textModel,
                existing = target,
                improvementRequest = improvement,
                safetyLevel = state.config.safetyLevel,
                runtimeErrors = observedErrors
            )
            res.onSuccess { upgraded ->
                val updated = _uiState.value.miniApps.filterNot { it.id == upgraded.id } + upgraded
                storage.saveUserMiniApps(updated)
                miniAppRuntimeErrors.remove(target.id)
                miniAppRuntimeErrors.remove(upgraded.id)
                _uiState.update {
                    it.copy(
                        isGeneratingMiniApp = false,
                        miniApps = updated,
                        activeMiniApp = upgraded,
                        cameraVisionEnabled = false
                    )
                }
                syncFaceTrackingState()
                hapticTick(strong = true)
                showBanner("Upgraded: ${upgraded.title}")
                notifyMiniAppLifecycle(
                    eventTag = "MINI-APP UPGRADED",
                    app = upgraded,
                    detail = "Upgraded and verified '${upgraded.title}' (${upgraded.summary})."
                )
            }.onFailure { err ->
                val msg = err.message ?: "Upgrade failed"
                _uiState.update { it.copy(isGeneratingMiniApp = false, miniAppError = msg) }
                showBanner("Upgrade failed: ${msg.take(55)}")
                notifyMiniAppLifecycle(
                    eventTag = "MINI-APP UPGRADE FAILED",
                    app = null,
                    detail = "Could not upgrade '${target.title}': $msg"
                )
            }
        }
        return true
    }

    suspend fun analyzeMiniAppCameraFrame(jpegBytes: ByteArray, prompt: String): String {
        val state = _uiState.value
        return liveClient.analyzeMiniAppCameraFrame(
            apiKey = state.config.apiKey,
            modelName = state.config.textModel,
            jpegBytes = jpegBytes,
            prompt = prompt,
            safetyLevel = state.config.safetyLevel
        ).getOrElse { err ->
            """{"found":false,"error":"${(err.message ?: "vision_error").replace("\"", "'").take(90)}"}"""
        }
    }

    fun saveMiniAppScopedData(appId: String, key: String, value: String) {
        storage.saveMiniAppScopedData(appId, key, value)
    }

    fun loadMiniAppScopedData(appId: String, key: String): String {
        return storage.loadMiniAppScopedData(appId, key)
    }

    fun setSafetyLevel(level: SafetyLevel) {
        hapticTick(strong = false)
        updateConfig { it.copy(safetyLevel = level) }
        showBanner("AI Safety: ${level.displayName}")
    }

    fun hapticDuration(ms: Long) {
        if (!_uiState.value.config.hapticsEnabled) return
        val ctx = getApplication<Application>()
        val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (ctx.getSystemService(VibratorManager::class.java))?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            ctx.getSystemService(Vibrator::class.java)
        } ?: return
        runCatching {
            vibrator.vibrate(VibrationEffect.createOneShot(ms.coerceIn(10L, 300L), 160))
        }
    }

    fun applyApiKeyFromDebugIntent(apiKey: String) {
        if (!BuildConfig.DEBUG || !BuildConfig.ALLOW_DEBUG_INTENT_PROVISIONING || apiKey.isBlank()) return
        updateConfig { it.copy(apiKey = apiKey.trim()) }
        showBanner("Gemini API key configured (encrypted)")
    }

    private fun appendMessage(msg: ChatMessage) {
        updateVisualState(bumpTurn = true) { state ->
            val updated = state.messages + msg
            storage.saveMessages(updated)
            state.copy(
                messages = updated,
                speakerTranscript = if (msg.isUser) msg.text else state.speakerTranscript,
                lunaTranscript = if (!msg.isUser && msg.toolBadge != "Agent Action") msg.text else state.lunaTranscript
            )
        }
    }

    private fun runLiveCrossSourceLookup(query: String, dateHint: String): org.json.JSONObject {
        val st = _uiState.value
        val bridgeReady = st.config.antigravityBridgeUrl.isNotBlank() &&
            st.config.antigravityBridgeToken.isNotBlank()
        val token = resolveFreshGoogleAccessToken(forceRefresh = false)
        val refreshFn: () -> String = { resolveFreshGoogleAccessToken(forceRefresh = true) }
        val q = "$query $dateHint".trim()
        val cal = deviceContextProvider.getUpcomingCalendarJson(daysAhead = 14)
        val notifs = deviceContextProvider.getRecentNotificationsJson(limit = 20)
        val gmail = if (token.isNotBlank() || st.config.isGoogleConnected) {
            workspaceBridge.searchGmail(token, q.ifBlank { "in:inbox" }, 6, onRefreshToken = refreshFn)
        } else null
        val drive = if ((token.isNotBlank() || st.config.isGoogleConnected) && query.isNotBlank()) {
            workspaceBridge.searchGoogleDrive(token, query, 5, onRefreshToken = refreshFn)
        } else null
        val tasksArr = org.json.JSONArray()
        st.tasks.filter { !it.completed }.forEach { t ->
            tasksArr.put(org.json.JSONObject().put("title", t.title).put("due", t.dueHint))
        }
        return org.json.JSONObject()
            .put("status", "ok")
            .put("calendar", cal)
            .put("notifications", notifs)
            .put("tasks", tasksArr)
            .put("gmail", gmail ?: org.json.JSONObject().put("status", "not_signed_in"))
            .put("drive", drive ?: org.json.JSONObject().put("status", "not_signed_in"))
            .put("antigravity_bridge_available", bridgeReady)
            .put(
                "guidance",
                if (bridgeReady) "Cross-check all sources above. If results are empty or deeper Workspace/desktop context could help, call delegate_to_antigravity before concluding."
                else "Cross-check all sources above and state clearly which sources were checked."
            )
    }

    private fun flushInputTranscript() {
        val text = synchronized(transcriptLock) {
            val s = inputTranscriptBuf.toString().trim()
            inputTranscriptBuf.clear()
            s
        }
        if (text.isNotBlank()) {
            appendMessage(ChatMessage(isUser = true, text = text))
        }
    }

    private fun flushOutputTranscript() {
        val text = synchronized(transcriptLock) {
            val s = outputTranscriptBuf.toString().trim()
            outputTranscriptBuf.clear()
            s
        }
        if (text.isNotBlank()) {
            appendMessage(ChatMessage(isUser = false, text = text))
            val lastUser = lastVerbatimUserMessage.trim()
            if (lastUser.isNotBlank()) {
                persistTurnToLongTermMemory(lastUser, text, source = "luna_live")
                CapabilityGapTracker.detectResponseWall(lastUser, text)?.let { recordCapabilityGap(it) }
                maybeAutoEscalateSelfModifyRefusal(lastUser, text)
            }
        }
    }

    private fun maybeAutoEscalateSelfModifyRefusal(userRequest: String, assistantReply: String) {
        val cfg = _uiState.value.config
        val bridgeReady = cfg.antigravityBridgeUrl.isNotBlank() && cfg.antigravityBridgeToken.isNotBlank()
        val alreadyDelegated = delegatedThisTurnForUserText.equals(userRequest, ignoreCase = true)
        if (!LunaSelfModifyInterceptor.shouldAutoEscalateRefusal(
                userRequest = userRequest,
                assistantReply = assistantReply,
                alreadyDelegatedThisTurn = alreadyDelegated,
                bridgeConfigured = bridgeReady
            )
        ) return
        if (!LunaSafetyGuard.checkPromptSafety(userRequest).safe) return
        Log.i("CharmViewModel", "Auto-escalating refused self-modification request to Antigravity (requestLen=${userRequest.length})")
        showBanner("Confirm self-upgrade on screen to send to Antigravity")
        startAntigravityDelegation(goal = userRequest, selfModify = true)
    }

    private fun setTemporaryMood(mood: AvatarMood, durationMs: Long) {
        moodResetJob?.cancel()
        updateVisualState { it.copy(mood = mood) }
        moodResetJob = viewModelScope.launch {
            delay(durationMs)
            updateVisualState { state ->
                val base = when {
                    state.liveState == LiveConnectionState.CONNECTED -> AvatarMood.LISTENING
                    state.isCharging -> AvatarMood.CHARGING
                    else -> AvatarMood.CALM
                }
                state.copy(mood = base)
            }
        }
    }

    private inline fun updateVisualState(
        bumpTurn: Boolean = false,
        crossinline transform: (CharmUiState) -> CharmUiState
    ) {
        val activeRuns = orchestrator.runs.value.count { it.status == AgentRunStatus.RUNNING }
        _uiState.update { current ->
            val next = transform(current)
            val nextStarCtx = SemanticStarFieldAnalyzer.analyze(
                messages = next.messages,
                liveCaption = next.liveCaption,
                mood = next.mood,
                liveState = next.liveState,
                isPttHeld = next.isPttHeld,
                isModelSpeaking = next.isModelSpeaking,
                cameraVisionEnabled = next.cameraVisionEnabled,
                activeAgentRuns = activeRuns,
                hasError = !next.errorMessage.isNullOrBlank(),
                previous = next.starFieldContext,
                bumpTurn = bumpTurn
            )
            next.copy(starFieldContext = nextStarCtx)
        }
    }

    private fun showBanner(text: String) {
        bannerResetJob?.cancel()
        _uiState.update { it.copy(statusBanner = text) }
        bannerResetJob = viewModelScope.launch {
            delay(3600L)
            _uiState.update { it.copy(statusBanner = null) }
        }
    }

    fun hapticTick(strong: Boolean) {
        if (!_uiState.value.config.hapticsEnabled) return
        val ctx = getApplication<Application>()
        val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (ctx.getSystemService(VibratorManager::class.java))?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            ctx.getSystemService(Vibrator::class.java)
        } ?: return
        val effect = if (strong) {
            VibrationEffect.createOneShot(32L, 190)
        } else {
            VibrationEffect.createOneShot(14L, 95)
        }
        runCatching { vibrator.vibrate(effect) }
    }

    fun setOutputVolume(fraction: Float) {
        audioEngine.setOutputVolume(fraction)
    }

    override fun onCleared() {
        super.onCleared()
        orchestrator.cancelAll()
        liveClient.disconnect()
        audioEngine.release()
        motionEngine.stop()
        faceGazeTracker.release()
        runCatching {
            fallbackTts?.stop()
            fallbackTts?.shutdown()
        }
        fallbackTts = null
    }
}
