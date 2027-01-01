package com.geminicharm

import android.Manifest
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import com.google.android.gms.auth.api.identity.Identity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.geminicharm.agent.LunaAccessibilityAgent
import com.geminicharm.assist.CharmWakeToken
import com.geminicharm.model.FaceGazeState
import com.geminicharm.model.LiveConnectionState
import com.geminicharm.model.MotionState
import com.geminicharm.ui.avatar.CharmAvatarCanvas
import com.geminicharm.ui.avatar.LiveTranscriptVisualizer
import com.geminicharm.ui.miniapps.LunaAppsHubSheet
import com.geminicharm.ui.miniapps.LunaMiniAppRunner
import com.geminicharm.ui.sheets.HistoryDrawer
import com.geminicharm.ui.sheets.QuickSettingsSheet
import com.geminicharm.ui.theme.GeminiCharmTheme
import com.geminicharm.ui.vision.CameraVisionOverlay
import kotlinx.coroutines.flow.StateFlow

private enum class ActiveOverlay { NONE, HISTORY, SETTINGS, MINIGAMES }

class CharmActivity : AppCompatActivity() {

    private val viewModel: CharmViewModel by viewModels()

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        if (grants[Manifest.permission.CAMERA] == true) {
            viewModel.syncFaceTrackingState()
        }
        if (grants[Manifest.permission.RECORD_AUDIO] == true) {
            viewModel.startLiveSession()
        }
    }

    private val googleConsentLauncher = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK && result.data != null) {
            runCatching {
                val authResult = Identity.getAuthorizationClient(this)
                    .getAuthorizationResultFromIntent(result.data)
                val token = authResult.accessToken.orEmpty()
                if (token.isNotBlank()) {
                    viewModel.onNativeGoogleTokenReceived(token, this)
                } else {
                    viewModel.onNativeGoogleAuthCancelled("No access token returned by Google.")
                }
            }.onFailure { err ->
                viewModel.onNativeGoogleAuthCancelled(err.message)
            }
        } else {
            val detail = runCatching {
                if (result.data != null) {
                    Identity.getAuthorizationClient(this).getAuthorizationResultFromIntent(result.data)
                    null
                } else null
            }.exceptionOrNull()?.message
            val msg = if (!detail.isNullOrBlank()) {
                "Google sign-in failed: $detail"
            } else {
                "Google sign-in cancelled (code=${result.resultCode}). Make sure an Android OAuth Client for com.geminicharm + SHA-1 is added in Google Cloud Console, or enter its Client ID below."
            }
            viewModel.onNativeGoogleAuthCancelled(msg)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        viewModel.attachLifecycleOwner(this)
        // Route hardware Volume Up/Down keys directly to standard Media volume (0..15 + true mute)
        volumeControlStream = AudioManager.STREAM_MUSIC
        if (savedInstanceState == null) {
            applyVoiceVolumeFraction(DEFAULT_VOICE_VOLUME)
        } else {
            viewModel.setOutputVolume(readVoiceVolumeFraction())
        }
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        configureImmersiveOledWindow()
        handleIntentExtras(intent)

        setContent {
            val state by viewModel.uiState.collectAsState()
            val agentRuns by viewModel.agentRuns.collectAsState()
            var overlay by remember { mutableStateOf(ActiveOverlay.NONE) }
            var voiceVolumeFraction by remember { mutableFloatStateOf(readVoiceVolumeFraction()) }

            // Keep Luna's in-app volume slider and AudioTrack gain live-synced with hardware
            // Volume Up/Down keys, Bluetooth headset volume, and Android's system volume HUD
            DisposableEffect(Unit) {
                val receiver = object : BroadcastReceiver() {
                    override fun onReceive(context: Context?, intent: Intent?) {
                        val frac = readVoiceVolumeFraction()
                        voiceVolumeFraction = frac
                        viewModel.setOutputVolume(frac)
                    }
                }
                val filter = IntentFilter("android.media.VOLUME_CHANGED_ACTION")
                ContextCompat.registerReceiver(
                    this@CharmActivity,
                    receiver,
                    filter,
                    ContextCompat.RECEIVER_EXPORTED
                )
                onDispose {
                    runCatching { unregisterReceiver(receiver) }
                }
            }

            // Keep OLED awake when actively engaged (live audio, vision, mini-app, arcade, or active Antigravity relay)
            val keepAwake = state.liveState == LiveConnectionState.CONNECTED ||
                state.liveState == LiveConnectionState.CONNECTING ||
                state.isBridgeBusy ||
                state.cameraVisionEnabled ||
                state.activeMiniApp != null ||
                overlay == ActiveOverlay.MINIGAMES
            LaunchedEffect(keepAwake) {
                if (keepAwake) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
            }

            // Close active Mini-App or open drawers cleanly with system back gesture/button
            BackHandler(enabled = state.activeMiniApp != null || overlay != ActiveOverlay.NONE) {
                if (state.activeMiniApp != null) {
                    viewModel.closeActiveMiniApp()
                } else {
                    overlay = ActiveOverlay.NONE
                }
            }

            fun openProtectedOverlay(target: ActiveOverlay) {
                if (state.isLockedByBiometric) {
                    promptBiometricUnlock()
                    return
                }
                val km = getSystemService(KeyguardManager::class.java)
                if (km != null && km.isKeyguardLocked &&
                    (target == ActiveOverlay.SETTINGS || target == ActiveOverlay.HISTORY)
                ) {
                    km.requestDismissKeyguard(
                        this,
                        object : KeyguardManager.KeyguardDismissCallback() {
                            override fun onDismissSucceeded() {
                                overlay = target
                            }
                        }
                    )
                } else {
                    overlay = target
                }
            }

            GeminiCharmTheme(palette = state.persona.palette) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0xFF040A1C)),
                    contentAlignment = Alignment.Center
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        CharmMainStage(
                            state = state,
                            motionFlow = viewModel.motionState,
                            audioLevelsFlow = viewModel.audioLevels,
                            faceGazeFlow = viewModel.faceGazeState,
                            voiceVolumeFraction = voiceVolumeFraction,
                            onVolumeChange = { frac ->
                                voiceVolumeFraction = frac
                                applyVoiceVolumeFraction(frac)
                            },
                            onRefreshVolume = { voiceVolumeFraction = readVoiceVolumeFraction() },
                            onPetAvatar = { viewModel.onAvatarPetted() },
                            onPttPressStart = { triggerPttStartWithPermission() },
                            onPttPressEnd = { viewModel.onPttPressEnd() },
                            onToggleVision = { triggerVisionWithPermission() },
                            onSwitchCamera = { viewModel.switchCameraFacing() },
                            onCameraFrame = { viewModel.onCameraFrameCaptured(it) },
                            onOpenSettings = { openProtectedOverlay(ActiveOverlay.SETTINGS) },
                            onInstallPendingUpdate = { viewModel.installPendingOrLatestUpdate() }
                        )

                        // Swipe-Down: Conversation History, Errands & Memory Vault
                        AnimatedVisibility(
                            visible = overlay == ActiveOverlay.HISTORY,
                            enter = slideInVertically { -it } + fadeIn(),
                            exit = slideOutVertically { -it } + fadeOut()
                        ) {
                            HistoryDrawer(
                                charmName = state.persona.name,
                                palette = state.persona.palette,
                                messages = state.messages,
                                tasks = state.tasks,
                                memories = state.memories,
                                agentRuns = agentRuns,
                                selfRules = state.selfRules,
                                capabilityGaps = state.capabilityGaps,
                                isSendingText = state.isSendingText,
                                onSendText = { viewModel.sendTextMessage(it) },
                                onAddTask = { viewModel.addManualTask(it) },
                                onToggleTask = { viewModel.toggleTaskCompleted(it) },
                                onDeleteTask = { viewModel.deleteTask(it) },
                                onDeleteMemory = { viewModel.deleteMemory(it) },
                                onDelegateGoal = { viewModel.delegateAutonomousGoal(it) },
                                onCancelAgentRun = { viewModel.cancelAgentRun(it) },
                                onDeleteSelfRule = { viewModel.deleteSelfRule(it) },
                                onEvolveFromFailures = { viewModel.evolveFromCapabilityGaps() },
                                onDeleteCapabilityGap = { viewModel.deleteCapabilityGap(it) },
                                onClearHistory = { viewModel.clearHistory() },
                                onDismiss = { overlay = ActiveOverlay.NONE }
                            )
                        }

                        // Swipe-Up: Quick Settings, Customization & Launcher Control
                        AnimatedVisibility(
                            visible = overlay == ActiveOverlay.SETTINGS,
                            enter = slideInVertically { it } + fadeIn(),
                            exit = slideOutVertically { it } + fadeOut()
                        ) {
                            QuickSettingsSheet(
                                persona = state.persona,
                                config = state.config,
                                isDetectingModel = state.isDetectingModel,
                                onUpdatePersona = { viewModel.updatePersona(it) },
                                onSelectForm = { viewModel.setPersonaForm(it) },
                                onSelectPalette = { viewModel.setPersonaPalette(it) },
                                onSelectAccessory = { viewModel.setPersonaAccessory(it) },
                                onSelectVoice = { viewModel.setPersonaVoice(it) },
                                onUpdateConfig = { viewModel.updateConfig(it) },
                                onToggleFaceTracking = { enabled ->
                                    viewModel.updateConfig { it.copy(faceTrackingEnabled = enabled) }
                                    if (enabled) {
                                        val hasCam = ContextCompat.checkSelfPermission(
                                            this@CharmActivity,
                                            Manifest.permission.CAMERA
                                        ) == PackageManager.PERMISSION_GRANTED
                                        if (!hasCam) {
                                            permissionLauncher.launch(arrayOf(Manifest.permission.CAMERA))
                                        }
                                    }
                                },
                                onAutoDetectModel = { viewModel.autoDetectLiveModel() },
                                onOpenHistory = { overlay = ActiveOverlay.HISTORY },
                                onOpenMinigames = { overlay = ActiveOverlay.MINIGAMES },
                                onOpenLauncherSettings = { openDefaultHomeSettings() },
                                onOpenAssistantSettings = { openDefaultAssistantSettings() },
                                onOpenWifiSettings = {
                                    runCatching { startActivity(Intent(Settings.ACTION_WIFI_SETTINGS)) }
                                },
                                onOpenBluetoothSettings = {
                                    runCatching { startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }
                                },
                                onSelectSafetyLevel = { viewModel.setSafetyLevel(it) },
                                onRequestPersonalPermissions = { requestPersonalContextPermissions() },
                                onOpenNotificationListenerSettings = { openNotificationListenerSettings() },
                                isGoogleAuthBusy = state.isGoogleAuthBusy,
                                googleAuthStatus = state.googleAuthStatus,
                                appSigningSha1 = state.appSigningSha1,
                                onSignInWithGoogle = {
                                    viewModel.startGoogleSignIn(this@CharmActivity) { pendingIntent ->
                                        googleConsentLauncher.launch(
                                            IntentSenderRequest.Builder(pendingIntent.intentSender).build()
                                        )
                                    }
                                },
                                onDisconnectGoogle = { viewModel.disconnectGoogleAccount() },
                                onCopySha1 = { copyTextToClipboard("Gemini Luna SHA-1", state.appSigningSha1) },
                                isUiAgentConnected = LunaAccessibilityAgent.isConnected,
                                onOpenAccessibilitySettings = { openAccessibilitySettings() },
                                isBridgeBusy = state.isBridgeBusy,
                                bridgeStatus = state.bridgeStatus,
                                hasPendingApkUpdate = state.pendingApkUpdate != null,
                                needsInstallPermission = state.pendingApkUpdate?.needsInstallPermission == true,
                                onTestBridge = { viewModel.testAntigravityBridge() },
                                onInstallSelfUpdate = { viewModel.installPendingOrLatestUpdate() },
                                onLockNow = {
                                    overlay = ActiveOverlay.NONE
                                    viewModel.lockNow()
                                },
                                onDismiss = { overlay = ActiveOverlay.NONE }
                            )
                        }

                        // Luna Mini-Apps & Arcade Hub Overlay
                        AnimatedVisibility(
                            visible = overlay == ActiveOverlay.MINIGAMES && state.activeMiniApp == null,
                            enter = fadeIn(),
                            exit = fadeOut()
                        ) {
                            LunaAppsHubSheet(
                                palette = state.persona.palette,
                                miniApps = state.miniApps,
                                isGeneratingApp = state.isGeneratingMiniApp,
                                generationError = state.miniAppError,
                                pinballBest = state.pinballHighScore,
                                onGenerateMiniApp = { viewModel.generateAndLaunchMiniApp(it) },
                                onLaunchMiniApp = { app ->
                                    if (app.usesCamera) {
                                        ensureCameraPermissionThen { viewModel.launchMiniApp(app) }
                                    } else {
                                        viewModel.launchMiniApp(app)
                                    }
                                },
                                onDeleteMiniApp = { viewModel.deleteMiniApp(it) },
                                onHaptic = { viewModel.hapticTick(it) },
                                onScoreEarned = { score -> viewModel.reportMinigameScore(score) },
                                onDismiss = { overlay = ActiveOverlay.NONE }
                            )
                        }

                        // Active Sandboxed Luna Mini-App Runner (e.g. Karuta Song Camera)
                        val runningApp = state.activeMiniApp
                        LaunchedEffect(runningApp?.id, runningApp?.usesCamera) {
                            if (runningApp?.usesCamera == true) {
                                ensureCameraPermissionThen { }
                            }
                        }
                        if (runningApp != null) {
                            LunaMiniAppRunner(
                                app = runningApp,
                                palette = state.persona.palette,
                                onAnalyzeCameraFrame = { jpeg, prompt ->
                                    viewModel.analyzeMiniAppCameraFrame(jpeg, prompt)
                                },
                                onLoadScopedData = { appId, key ->
                                    viewModel.loadMiniAppScopedData(appId, key)
                                },
                                onSaveScopedData = { appId, key, value ->
                                    viewModel.saveMiniAppScopedData(appId, key, value)
                                },
                                onVibrate = { ms -> viewModel.hapticDuration(ms) },
                                onRuntimeError = { appId, err ->
                                    viewModel.reportMiniAppRuntimeError(appId, err)
                                },
                                onRequestAutoFix = { app, err ->
                                    viewModel.autoFixMiniAppRuntimeError(app, err)
                                },
                                onBack = { viewModel.closeActiveMiniApp() }
                            )
                        }

                        // Explicit 1-tap owner confirmation before Antigravity modifies code & rebuilds Luna
                        val pendingSelfMod = state.pendingSelfModifyRequest
                        if (pendingSelfMod != null && !state.isLockedByBiometric) {
                            SelfUpgradeConfirmationCard(
                                goal = pendingSelfMod.goal,
                                accent = state.persona.palette.primary,
                                onApprove = { viewModel.approvePendingSelfModify() },
                                onCancel = { viewModel.dismissPendingSelfModify() }
                            )
                        }

                        // Optional Biometric Fingerprint Owner Lock (like Charm's side fingerprint button)
                        if (state.isLockedByBiometric) {
                            BiometricLockOverlay(
                                charmName = state.persona.name,
                                accent = state.persona.palette.primary,
                                onUnlockTap = { promptBiometricUnlock() }
                            )
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.attachForegroundActivity(this)
        viewModel.onAppForegrounded()
    }

    override fun onPause() {
        super.onPause()
        viewModel.attachForegroundActivity(null)
        viewModel.onPttPressEnd()
        viewModel.onAppBackgrounded()
    }

    override fun onStop() {
        super.onStop()
        viewModel.onAppStopped()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntentExtras(intent)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        val state = viewModel.uiState.value
        if (state.isLockedByBiometric) return super.onKeyDown(keyCode, event)
        if (state.config.volumeButtonPtt &&
            (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN || keyCode == KeyEvent.KEYCODE_VOLUME_UP)
        ) {
            if (event?.repeatCount == 0) {
                triggerPttStartWithPermission()
            }
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean {
        val state = viewModel.uiState.value
        if (state.config.volumeButtonPtt &&
            (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN || keyCode == KeyEvent.KEYCODE_VOLUME_UP)
        ) {
            viewModel.onPttPressEnd()
            return true
        }
        return super.onKeyUp(keyCode, event)
    }

    private fun handleIntentExtras(intent: Intent?) {
        // Handle Google OAuth 2.0 PKCE redirect (com.geminicharm:/oauth2redirect or com.geminicharm://oauth2redirect)
        val dataUri = intent?.data
        if (dataUri != null && dataUri.scheme == "com.geminicharm" &&
            (dataUri.path == "/oauth2redirect" || dataUri.host == "oauth2redirect")
        ) {
            viewModel.handleGoogleOAuthRedirect(dataUri)
            return
        }

        // Only allow ADB/debug provisioning when explicitly opted in at build time
        // (`-PallowDebugIntentProvisioning=true`) so third-party apps on debug builds cannot hijack URLs/keys.
        if (BuildConfig.DEBUG && BuildConfig.ALLOW_DEBUG_INTENT_PROVISIONING) {
            val key = intent?.getStringExtra("gemini_api_key")
            if (!key.isNullOrBlank()) {
                viewModel.applyApiKeyFromDebugIntent(key)
            }
            val bridgeUrl = intent?.getStringExtra("bridge_url")
            val bridgeToken = intent?.getStringExtra("bridge_token")
            if (!bridgeUrl.isNullOrBlank() || !bridgeToken.isNullOrBlank()) {
                viewModel.applyBridgeFromDebugIntent(bridgeUrl, bridgeToken)
            }
        }

        // Only auto-start mic when woken by our own OS-bound VoiceInteractionSession (verified via nonce)
        // or standard system ASSIST action — never from arbitrary untrusted intents.
        val verifiedToken = CharmWakeToken.consume(intent?.getStringExtra(EXTRA_WAKE_TOKEN))
        val isTrustedAssist = verifiedToken ||
            intent?.action == Intent.ACTION_ASSIST ||
            intent?.action == "android.intent.action.VOICE_ASSIST"

        if (isTrustedAssist) {
            if (!viewModel.uiState.value.isLockedByBiometric) {
                // Pre-warm Live session on Side-Key wake without opening mic until PTT held
                viewModel.startLiveSession()
            } else {
                promptBiometricUnlock()
            }
        }
    }

    private fun requireUnlockedDevice(onUnlocked: () -> Unit) {
        if (viewModel.uiState.value.isLockedByBiometric) {
            promptBiometricUnlock()
            return
        }
        val km = getSystemService(KeyguardManager::class.java)
        if (km != null && km.isKeyguardLocked) {
            km.requestDismissKeyguard(
                this,
                object : KeyguardManager.KeyguardDismissCallback() {
                    override fun onDismissSucceeded() {
                        onUnlocked()
                    }
                }
            )
            return
        }
        onUnlocked()
    }

    private fun triggerPttStartWithPermission() {
        requireUnlockedDevice {
            val hasMic = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
            if (hasMic) {
                viewModel.onPttPressStart()
            } else {
                permissionLauncher.launch(
                    arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA)
                )
            }
        }
    }

    private fun triggerVisionWithPermission() {
        requireUnlockedDevice {
            val hasCam = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.CAMERA
            ) == PackageManager.PERMISSION_GRANTED
            if (hasCam) {
                viewModel.toggleCameraVision()
            } else {
                permissionLauncher.launch(
                    arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
                )
            }
        }
    }

    private fun promptBiometricUnlock() {
        val manager = BiometricManager.from(this)
        val canAuth = manager.canAuthenticate(
            BiometricManager.Authenticators.BIOMETRIC_STRONG or
                BiometricManager.Authenticators.DEVICE_CREDENTIAL
        )
        if (canAuth != BiometricManager.BIOMETRIC_SUCCESS) {
            viewModel.unlockBiometric()
            return
        }
        val executor = ContextCompat.getMainExecutor(this)
        val prompt = BiometricPrompt(
            this,
            executor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    viewModel.unlockBiometric()
                }
            }
        )
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle("Unlock Gemini Luna")
            .setSubtitle("Verify owner fingerprint to wake ${viewModel.uiState.value.persona.name}")
            .setAllowedAuthenticators(
                BiometricManager.Authenticators.BIOMETRIC_STRONG or
                    BiometricManager.Authenticators.DEVICE_CREDENTIAL
            )
            .build()
        prompt.authenticate(info)
    }

    private fun openDefaultHomeSettings() {
        runCatching {
            startActivity(Intent(Settings.ACTION_HOME_SETTINGS))
        }.onFailure {
            runCatching { startActivity(Intent(Settings.ACTION_SETTINGS)) }
        }
    }

    private fun ensureCameraPermissionThen(onGranted: () -> Unit) {
        val hasCam = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED
        if (hasCam) {
            onGranted()
        } else {
            permissionLauncher.launch(arrayOf(Manifest.permission.CAMERA))
        }
    }

    private fun requestPersonalContextPermissions() {
        val perms = mutableListOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
            Manifest.permission.READ_CALENDAR,
            Manifest.permission.READ_CONTACTS
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms.add(Manifest.permission.READ_MEDIA_IMAGES)
        }
        permissionLauncher.launch(perms.toTypedArray())
    }

    private fun openNotificationListenerSettings() {
        runCatching {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }.onFailure {
            runCatching { startActivity(Intent(Settings.ACTION_SETTINGS)) }
        }
    }

    private fun openAccessibilitySettings() {
        runCatching {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }.onFailure {
            runCatching { startActivity(Intent(Settings.ACTION_SETTINGS)) }
        }
    }

    private fun copyTextToClipboard(label: String, text: String) {
        val cm = getSystemService(ClipboardManager::class.java) ?: return
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
    }

    private fun readVoiceVolumeFraction(): Float {
        val am = getSystemService(AudioManager::class.java) ?: return DEFAULT_VOICE_VOLUME
        if (am.isStreamMute(AudioManager.STREAM_MUSIC)) return 0f
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val cur = am.getStreamVolume(AudioManager.STREAM_MUSIC)
        return (cur.toFloat() / max.toFloat()).coerceIn(0f, 1f)
    }

    private fun applyVoiceVolumeFraction(fraction: Float) {
        val am = getSystemService(AudioManager::class.java) ?: return
        val clamped = fraction.coerceIn(0f, 1f)
        val mediaMax = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val mediaTarget = kotlin.math.round(clamped * mediaMax).toInt().coerceIn(0, mediaMax)
        runCatching {
            am.setStreamVolume(AudioManager.STREAM_MUSIC, mediaTarget, 0)
        }
        viewModel.setOutputVolume(if (mediaTarget == 0) 0f else clamped)
    }

    private fun openDefaultAssistantSettings() {
        runCatching {
            startActivity(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS))
        }.onFailure {
            runCatching { startActivity(Intent(Settings.ACTION_SETTINGS)) }
        }
    }

    private fun configureImmersiveOledWindow() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.navigationBars())
    }

    companion object {
        const val ACTION_WAKE_CHARM = "com.geminicharm.ACTION_WAKE_CHARM"
        const val EXTRA_WAKE_TOKEN = "extra_wake_token"
        private const val DEFAULT_VOICE_VOLUME = 0.25f
    }
}

/**
 * Isolated high-frequency scope so 30Hz motion & audio meter emissions
 * only recompose CharmAvatarCanvas—never CameraX or HUD overlays.
 */
@Composable
private fun LunaAvatarLayer(
    state: CharmUiState,
    motionFlow: StateFlow<MotionState>,
    audioLevelsFlow: StateFlow<AudioLevelState>,
    faceGazeFlow: StateFlow<FaceGazeState>,
    centerYFraction: Float,
    onPetAvatar: () -> Unit,
    onDoubleTapVision: () -> Unit
) {
    val motion by motionFlow.collectAsState()
    val levels by audioLevelsFlow.collectAsState()
    val faceGaze by faceGazeFlow.collectAsState()

    val visualLiveState = when {
        state.liveState == LiveConnectionState.CONNECTING -> LiveConnectionState.CONNECTING
        state.isPttHeld || state.isModelSpeaking -> LiveConnectionState.CONNECTED
        else -> LiveConnectionState.DISCONNECTED
    }

    CharmAvatarCanvas(
        persona = state.persona,
        mood = state.mood,
        liveState = visualLiveState,
        inputLevel = if (state.isPttHeld) levels.inputLevel else 0f,
        outputLevel = levels.outputLevel,
        motion = motion,
        onPetAvatar = onPetAvatar,
        onDoubleTapVision = onDoubleTapVision,
        starFieldContext = state.starFieldContext,
        faceGaze = faceGaze,
        isUpdatePulseActive = state.pendingApkUpdate != null || state.isApkUpdateBusy,
        centerYFraction = centerYFraction,
        modifier = Modifier.fillMaxSize()
    )
}

@Composable
private fun CharmMainStage(
    state: CharmUiState,
    motionFlow: StateFlow<MotionState>,
    audioLevelsFlow: StateFlow<AudioLevelState>,
    faceGazeFlow: StateFlow<FaceGazeState>,
    voiceVolumeFraction: Float,
    onVolumeChange: (Float) -> Unit,
    onRefreshVolume: () -> Unit,
    onPetAvatar: () -> Unit,
    onPttPressStart: () -> Unit,
    onPttPressEnd: () -> Unit,
    onToggleVision: () -> Unit,
    onSwitchCamera: () -> Unit,
    onCameraFrame: (ByteArray) -> Unit,
    onOpenSettings: () -> Unit,
    onInstallPendingUpdate: () -> Unit
) {
    val palette = state.persona.palette
    var showVolumeSlider by remember { mutableStateOf(false) }
    var showTranscriptVisualizer by remember { mutableStateOf(true) }
    val pttScale by animateFloatAsState(
        targetValue = if (state.isPttHeld) 1.14f else 1.0f,
        label = "ptt_scale"
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF040A1C))
    ) {
        // Living OLED Presence (isolated high-frequency state)
        LunaAvatarLayer(
            state = state,
            motionFlow = motionFlow,
            audioLevelsFlow = audioLevelsFlow,
            faceGazeFlow = faceGazeFlow,
            centerYFraction = if (showTranscriptVisualizer) 0.27f else 0.43f,
            onPetAvatar = onPetAvatar,
            onDoubleTapVision = onToggleVision
        )

        // Subtle top-left OTA update pill whenever a newer APK is ready to install
        val pendingUpdate = state.pendingApkUpdate
        if (pendingUpdate != null && !state.cameraVisionEnabled) {
            Row(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .topCameraSafePadding(horizontal = 16.dp, bottom = 14.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF0E1D1A).copy(alpha = 0.92f))
                    .border(1.dp, Color(0xFF3BF0C5).copy(alpha = 0.75f), CircleShape)
                    .clickable { onInstallPendingUpdate() }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.SystemUpdate,
                    contentDescription = "Install Update",
                    tint = Color(0xFF3BF0C5),
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = if (pendingUpdate.needsInstallPermission) "Allow Install" else "Update Ready",
                    color = Color(0xFF3BF0C5),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        // Minimal top-right bar: Transcript Visualizer toggle, Quick Volume, Settings
        Column(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .topCameraSafePadding(horizontal = 16.dp, bottom = 14.dp),
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                IconButton(
                    onClick = { showTranscriptVisualizer = !showTranscriptVisualizer },
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(
                            if (showTranscriptVisualizer) palette.primary.copy(alpha = 0.25f)
                            else Color(0xFF141826).copy(alpha = 0.8f)
                        )
                        .border(
                            1.dp,
                            if (showTranscriptVisualizer) palette.primary else Color(0xFF252C44),
                            CircleShape
                        )
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Subtitles,
                        contentDescription = "Toggle Transcript Visualizer",
                        tint = if (showTranscriptVisualizer) palette.core else Color.White.copy(alpha = 0.85f),
                        modifier = Modifier.size(20.dp)
                    )
                }

                IconButton(
                    onClick = {
                        onRefreshVolume()
                        showVolumeSlider = !showVolumeSlider
                    },
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(
                            if (showVolumeSlider) palette.primary.copy(alpha = 0.25f)
                            else Color(0xFF141826).copy(alpha = 0.8f)
                        )
                        .border(
                            1.dp,
                            if (showVolumeSlider) palette.primary else Color(0xFF252C44),
                            CircleShape
                        )
                ) {
                    Icon(
                        imageVector = if (voiceVolumeFraction <= 0.02f) Icons.AutoMirrored.Rounded.VolumeOff
                        else Icons.AutoMirrored.Rounded.VolumeUp,
                        contentDescription = "Volume",
                        tint = if (showVolumeSlider) palette.core else Color.White.copy(alpha = 0.85f),
                        modifier = Modifier.size(20.dp)
                    )
                }

                IconButton(
                    onClick = {
                        showVolumeSlider = false
                        onOpenSettings()
                    },
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF141826).copy(alpha = 0.8f))
                        .border(1.dp, Color(0xFF252C44), CircleShape)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Tune,
                        contentDescription = "Settings",
                        tint = Color.White.copy(alpha = 0.85f),
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            AnimatedVisibility(
                visible = showVolumeSlider,
                enter = fadeIn(),
                exit = fadeOut()
            ) {
                Row(
                    modifier = Modifier
                        .widthIn(max = 260.dp)
                        .clip(RoundedCornerShape(22.dp))
                        .background(Color(0xFF121624).copy(alpha = 0.94f))
                        .border(1.dp, palette.primary.copy(alpha = 0.45f), RoundedCornerShape(22.dp))
                        .padding(horizontal = 14.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "${(voiceVolumeFraction * 100).toInt()}%",
                        color = palette.core,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Slider(
                        value = voiceVolumeFraction,
                        onValueChange = onVolumeChange,
                        modifier = Modifier.weight(1f),
                        colors = SliderDefaults.colors(
                            thumbColor = Color.White,
                            activeTrackColor = palette.primary,
                            inactiveTrackColor = Color(0xFF262D45)
                        )
                    )
                }
            }
        }

        // CameraX Vision overlay (appears only when Luna or double-tap activates vision)
        AnimatedVisibility(
            visible = state.cameraVisionEnabled,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopStart)
                .topCameraSafePadding(horizontal = 16.dp, bottom = 0.dp)
                .size(width = 162.dp, height = 216.dp)
        ) {
            CameraVisionOverlay(
                useFrontCamera = state.useFrontCamera,
                isStreamingLive = state.liveState == LiveConnectionState.CONNECTED,
                accentColor = palette.primary,
                onFrameCaptured = onCameraFrame,
                onSwitchCamera = onSwitchCamera,
                onClose = onToggleVision
            )
        }

        // Bottom HUD: Dual Speaker/Luna Transcript Visualizer + PTT status + Hold-to-Talk Mic
        val transcriptLiftDp = with(LocalDensity.current) { 100f.toDp() }
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            AnimatedVisibility(
                visible = showTranscriptVisualizer,
                enter = fadeIn() + slideInVertically { it / 3 },
                exit = fadeOut() + slideOutVertically { it / 3 }
            ) {
                LiveTranscriptVisualizer(
                    speakerTranscript = state.speakerTranscript,
                    lunaTranscript = state.lunaTranscript,
                    lunaName = state.persona.name,
                    palette = palette,
                    mood = state.mood,
                    liveState = state.liveState,
                    isPttHeld = state.isPttHeld,
                    isModelSpeaking = state.isModelSpeaking,
                    audioLevelsFlow = audioLevelsFlow,
                    modifier = Modifier.padding(bottom = transcriptLiftDp)
                )
            }

            val statusText = when {
                state.errorMessage != null -> state.errorMessage
                state.isPttHeld && state.liveState == LiveConnectionState.CONNECTING -> "CONNECTING — KEEP HOLDING"
                state.isPttHeld -> "LISTENING — RELEASE TO SEND"
                state.isModelSpeaking -> "${state.persona.name.uppercase()} SPEAKING"
                state.liveState == LiveConnectionState.CONNECTING -> "CONNECTING..."
                state.statusBanner != null -> state.statusBanner
                state.config.apiKey.isBlank() -> "TAP SETTINGS TO ADD GEMINI API KEY"
                else -> "HOLD MIC TO TALK"
            }

            val statusColor = when {
                state.errorMessage != null -> Color(0xFFFF8A93)
                state.isPttHeld -> Color(0xFF3BF0C5)
                state.isModelSpeaking -> palette.core
                else -> Color(0xFF98A4C4)
            }

            Text(
                text = statusText,
                color = statusColor,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.8.sp,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xFF0E111C).copy(alpha = 0.78f))
                    .padding(horizontal = 14.dp, vertical = 7.dp)
            )

            // Single unmistakable Hold-to-Talk (PTT) Mic Button
            Box(
                modifier = Modifier
                    .scale(pttScale)
                    .size(88.dp)
                    .clip(CircleShape)
                    .background(
                        if (state.isPttHeld) {
                            Brush.radialGradient(listOf(Color(0xFF3BF0C5), Color(0xFF0EA57A)))
                        } else if (state.isModelSpeaking) {
                            Brush.radialGradient(listOf(palette.primary, palette.secondary))
                        } else {
                            Brush.radialGradient(listOf(Color(0xFF1D2234), Color(0xFF111420)))
                        }
                    )
                    .border(
                        width = if (state.isPttHeld) 3.dp else 1.5.dp,
                        color = when {
                            state.isPttHeld -> Color.White
                            state.isModelSpeaking -> palette.core
                            else -> Color(0xFF343D5C)
                        },
                        shape = CircleShape
                    )
                    .pointerInput(Unit) {
                        detectTapGestures(
                            onPress = {
                                onPttPressStart()
                                try {
                                    tryAwaitRelease()
                                } finally {
                                    onPttPressEnd()
                                }
                            }
                        )
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Mic,
                    contentDescription = "Hold to talk",
                    tint = if (state.isPttHeld || state.isModelSpeaking) Color.Black else Color.White,
                    modifier = Modifier.size(36.dp)
                )
            }
        }
    }
}

/**
 * Applies horizontal display-cutout insets and a top clearance that persists even when
 * status bars are hidden in immersive mode, keeping top controls clear of camera bumps.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Modifier.topCameraSafePadding(
    horizontal: Dp = 16.dp,
    extraTop: Dp = 20.dp,
    minBaseInset: Dp = 40.dp,
    bottom: Dp = 0.dp
): Modifier {
    val density = LocalDensity.current
    val insetTopPx = WindowInsets.displayCutout
        .union(WindowInsets.statusBarsIgnoringVisibility)
        .getTop(density)
    val systemTopDp = with(density) { insetTopPx.toDp() }
    val topClearance = maxOf(systemTopDp, minBaseInset) + extraTop
    return this
        .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
        .padding(start = horizontal, end = horizontal, top = topClearance, bottom = bottom)
}

@Composable
private fun BiometricLockOverlay(
    charmName: String,
    accent: Color,
    onUnlockTap: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.94f)),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier.padding(28.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.AutoAwesome,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(44.dp)
            )
            Text(
                text = "$charmName is asleep",
                color = Color.White,
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "Tap below to unlock with your fingerprint",
                color = Color(0xFF939DB8),
                fontSize = 13.sp,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(6.dp))
            Button(
                onClick = onUnlockTap,
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(containerColor = accent)
            ) {
                Icon(Icons.Rounded.Fingerprint, contentDescription = null, tint = Color.Black)
                Spacer(Modifier.size(8.dp))
                Text("Unlock Luna", color = Color.Black, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun SelfUpgradeConfirmationCard(
    goal: String,
    accent: Color,
    onApprove: () -> Unit,
    onCancel: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.72f))
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .background(Color(0xFF0A1228))
                .border(1.dp, accent.copy(alpha = 0.55f), RoundedCornerShape(24.dp))
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Approve Self-Upgrade?",
                color = Color.White,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "Antigravity will edit Luna's code and rebuild the app for:",
                color = Color(0xFFA8B5D6),
                fontSize = 12.sp
            )
            Text(
                text = goal.take(240),
                color = Color(0xFFE6EEFF),
                fontSize = 13.sp,
                maxLines = 5,
                overflow = TextOverflow.Ellipsis
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = onCancel,
                    modifier = Modifier.weight(1f),
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1A2542))
                ) {
                    Text("Cancel", color = Color.White, fontWeight = FontWeight.SemiBold)
                }
                Button(
                    onClick = onApprove,
                    modifier = Modifier.weight(1f),
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(containerColor = accent)
                ) {
                    Text("Approve", color = Color.Black, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}
