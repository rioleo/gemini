package com.geminicharm.ui.sheets

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.geminicharm.model.AvatarAccessory
import com.geminicharm.model.AvatarForm
import com.geminicharm.model.AvatarPalette
import com.geminicharm.model.CharmConfig
import com.geminicharm.model.CharmPersona
import com.geminicharm.model.CharmVoice
import com.geminicharm.safety.SafetyLevel

/**
 * Minimal, zero-clutter Luna Settings centered around the Antigravity Bridge,
 * On-Device Holistic Memory Index, and 1-tap Google Sign-In.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun QuickSettingsSheet(
    persona: CharmPersona,
    config: CharmConfig,
    isDetectingModel: Boolean,
    onUpdatePersona: ((CharmPersona) -> CharmPersona) -> Unit,
    onSelectForm: (AvatarForm) -> Unit,
    onSelectPalette: (AvatarPalette) -> Unit,
    onSelectAccessory: (AvatarAccessory) -> Unit,
    onSelectVoice: (CharmVoice) -> Unit,
    onUpdateConfig: ((CharmConfig) -> CharmConfig) -> Unit,
    onToggleFaceTracking: (Boolean) -> Unit,
    onAutoDetectModel: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenMinigames: () -> Unit,
    onOpenLauncherSettings: () -> Unit,
    onOpenAssistantSettings: () -> Unit,
    onOpenWifiSettings: () -> Unit,
    onOpenBluetoothSettings: () -> Unit,
    onSelectSafetyLevel: (SafetyLevel) -> Unit,
    onRequestPersonalPermissions: () -> Unit,
    onOpenNotificationListenerSettings: () -> Unit,
    isGoogleAuthBusy: Boolean,
    googleAuthStatus: String?,
    appSigningSha1: String,
    onSignInWithGoogle: () -> Unit,
    onDisconnectGoogle: () -> Unit,
    onCopySha1: () -> Unit,
    isUiAgentConnected: Boolean,
    onOpenAccessibilitySettings: () -> Unit,
    isBridgeBusy: Boolean,
    bridgeStatus: String?,
    hasPendingApkUpdate: Boolean = false,
    needsInstallPermission: Boolean = false,
    onTestBridge: () -> Unit,
    onInstallSelfUpdate: () -> Unit,
    onLockNow: () -> Unit,
    onDismiss: () -> Unit
) {
    var showAdvanced by remember { mutableStateOf(false) }
    var showBridgeCredentials by remember { mutableStateOf(config.antigravityBridgeUrl.isBlank()) }
    var showKey by remember { mutableStateOf(false) }
    var showBridgeToken by remember { mutableStateOf(false) }
    val palette = persona.palette

    // Keep unused callbacks referenced cleanly without cluttering the UI
    @Suppress("UNUSED_EXPRESSION")
    listOf(
        onUpdatePersona, onSelectForm, onSelectPalette, onSelectAccessory,
        onOpenWifiSettings, onOpenBluetoothSettings, onSelectSafetyLevel,
        onCopySha1, onLockNow, appSigningSha1, isUiAgentConnected
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF07080D))
            .statusBarsPadding()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Minimal Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "Luna",
                color = Color.White,
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold
            )
            IconButton(onClick = onDismiss) {
                Icon(Icons.Rounded.Close, contentDescription = "Close", tint = Color.White)
            }
        }

        // 1. Primary Card: Remote Antigravity Bridge (the core superpower)
        SectionCard(title = "Antigravity Bridge") {
            val isConfigured = config.antigravityBridgeUrl.isNotBlank() && config.antigravityBridgeToken.isNotBlank()
            Text(
                text = if (isConfigured) {
                    config.antigravityBridgeUrl
                } else {
                    "Not connected yet — run ./bridge/start_bridge.sh on your host."
                },
                color = if (isConfigured) Color(0xFF6EFFD0) else Color(0xFF9AA4C2),
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium
            )

            if (!bridgeStatus.isNullOrBlank()) {
                Text(
                    text = bridgeStatus,
                    color = palette.core,
                    fontSize = 11.sp
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = onTestBridge,
                    enabled = !isBridgeBusy,
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(containerColor = palette.primary)
                ) {
                    Text(
                        if (isBridgeBusy) "Checking…" else "Test Bridge",
                        color = Color.Black,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp
                    )
                }
                if (hasPendingApkUpdate) {
                    Button(
                        onClick = onInstallSelfUpdate,
                        enabled = !isBridgeBusy,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF3BF0C5))
                    ) {
                        Text(
                            if (needsInstallPermission) "Allow Install" else "Install Update",
                            color = Color.Black,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp
                        )
                    }
                } else {
                    OutlinedButton(
                        onClick = onInstallSelfUpdate,
                        enabled = !isBridgeBusy,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Update APK", fontSize = 12.sp)
                    }
                }
            }

            Text(
                text = if (showBridgeCredentials) "Hide endpoint settings ▲" else "Edit Bridge URL / Token ▼",
                color = Color(0xFF8B97B8),
                fontSize = 11.sp,
                modifier = Modifier
                    .clickable { showBridgeCredentials = !showBridgeCredentials }
                    .padding(top = 2.dp)
            )

            if (showBridgeCredentials) {
                OutlinedTextField(
                    value = config.antigravityBridgeUrl,
                    onValueChange = { u -> onUpdateConfig { it.copy(antigravityBridgeUrl = u) } },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Bridge URL (Tailscale HTTPS or USB)") },
                    placeholder = { Text("https://luna-antigravity-host.ts.net") },
                    singleLine = true,
                    colors = fieldColors(palette.primary)
                )
                OutlinedTextField(
                    value = config.antigravityBridgeToken,
                    onValueChange = { t -> onUpdateConfig { it.copy(antigravityBridgeToken = t) } },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Bridge Token") },
                    singleLine = true,
                    visualTransformation = if (showBridgeToken) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        Text(
                            text = if (showBridgeToken) "Hide" else "Show",
                            color = palette.primary,
                            fontSize = 12.sp,
                            modifier = Modifier
                                .clickable { showBridgeToken = !showBridgeToken }
                                .padding(8.dp)
                        )
                    },
                    colors = fieldColors(palette.primary)
                )
            }
        }

        // 2. Google Account (1-tap Gmail & Drive access)
        SectionCard(title = "Google Account") {
            if (config.isGoogleConnected) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = config.googleAccountEmail.ifBlank { "Google Connected" },
                            color = Color(0xFF6EFFD0),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Gmail & Drive connected (auto-refresh)",
                            color = Color(0xFF8B97B8),
                            fontSize = 11.sp
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedButton(onClick = onSignInWithGoogle, enabled = !isGoogleAuthBusy) {
                            Text("Reconnect", fontSize = 11.sp)
                        }
                        OutlinedButton(onClick = onDisconnectGoogle) {
                            Text("Disconnect", fontSize = 11.sp)
                        }
                    }
                }
            } else {
                Button(
                    onClick = onSignInWithGoogle,
                    enabled = !isGoogleAuthBusy,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = Color.White)
                ) {
                    if (isGoogleAuthBusy) {
                        CircularProgressIndicator(
                            color = Color.Black,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("Connecting…", color = Color.Black, fontWeight = FontWeight.Bold)
                    } else {
                        Text(
                            "Sign in with Google (Gmail & Drive)",
                            color = Color.Black,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp
                        )
                    }
                }
            }
            if (!googleAuthStatus.isNullOrBlank()) {
                Text(
                    text = googleAuthStatus,
                    color = palette.core,
                    fontSize = 11.sp
                )
            }
        }

        // 3. Presence: Face-Following Star Cluster
        SectionCard(title = "Presence") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(
                        text = "Face-Following Star Cluster",
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "On-device front camera shifts and tilts Luna toward your face (left/right). Never leaves your phone.",
                        color = Color(0xFF8B97B8),
                        fontSize = 11.sp
                    )
                }
                Switch(
                    checked = config.faceTrackingEnabled,
                    onCheckedChange = onToggleFaceTracking,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color.Black,
                        checkedTrackColor = palette.primary
                    )
                )
            }
        }

        // 4. Compact Quick Actions (Agents / History & Mini-Apps)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedButton(
                onClick = onOpenHistory,
                modifier = Modifier.weight(1f)
            ) {
                Icon(Icons.Rounded.History, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Agents & Mind", fontSize = 12.sp)
            }
            OutlinedButton(
                onClick = onOpenMinigames,
                modifier = Modifier.weight(1f)
            ) {
                Icon(Icons.Rounded.SportsEsports, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Mini-Apps", fontSize = 12.sp)
            }
        }

        // 5. Collapsed Advanced Section (kept completely out of the way)
        Text(
            text = if (showAdvanced) "Hide Advanced ▲" else "Advanced (API Key, Voice, Permissions) ▼",
            color = Color(0xFF7D88A8),
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier
                .clickable { showAdvanced = !showAdvanced }
                .padding(vertical = 6.dp)
        )

        if (showAdvanced) {
            SectionCard(title = "Gemini API & Voice") {
                OutlinedTextField(
                    value = config.apiKey,
                    onValueChange = { key -> onUpdateConfig { it.copy(apiKey = key) } },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Gemini API Key") },
                    placeholder = { Text("AIza...") },
                    singleLine = true,
                    visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        Text(
                            text = if (showKey) "Hide" else "Show",
                            color = palette.primary,
                            fontSize = 12.sp,
                            modifier = Modifier
                                .clickable { showKey = !showKey }
                                .padding(8.dp)
                        )
                    },
                    colors = fieldColors(palette.primary)
                )

                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("gemini-live-1", "gemini-4-live", "gemini-3.8-live").forEach { preset ->
                        FilterChip(
                            selected = config.liveModel == preset,
                            onClick = { onUpdateConfig { it.copy(liveModel = preset) } },
                            label = { Text(preset, fontSize = 11.sp) }
                        )
                    }
                }

                Button(
                    onClick = onAutoDetectModel,
                    enabled = !isDetectingModel,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = palette.primary)
                ) {
                    Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = Color.Black, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Auto-Detect Latest Models", color = Color.Black, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                }

                Text("Voice", color = Color(0xFF9AA4C2), fontSize = 11.sp)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    CharmVoice.entries.forEach { v ->
                        FilterChip(
                            selected = persona.voice == v,
                            onClick = { onSelectVoice(v) },
                            label = { Text(v.apiName, fontSize = 11.sp) }
                        )
                    }
                }

                OutlinedButton(onClick = onRequestPersonalPermissions, modifier = Modifier.fillMaxWidth()) {
                    Text("Grant Device Permissions", fontSize = 12.sp)
                }
                OutlinedButton(onClick = onOpenNotificationListenerSettings, modifier = Modifier.fillMaxWidth()) {
                    Text("Notification Access", fontSize = 12.sp)
                }
                OutlinedButton(onClick = onOpenAccessibilitySettings, modifier = Modifier.fillMaxWidth()) {
                    Text("UI Agent Accessibility", fontSize = 12.sp)
                }
                OutlinedButton(onClick = onOpenAssistantSettings, modifier = Modifier.fillMaxWidth()) {
                    Text("Side-Key Digital Assistant", fontSize = 12.sp)
                }
                OutlinedButton(onClick = onOpenLauncherSettings, modifier = Modifier.fillMaxWidth()) {
                    Text("Default Home Launcher", fontSize = 12.sp)
                }
            }
        }

        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun SectionCard(
    title: String,
    content: @Composable () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(Color(0xFF10131F))
            .border(1.dp, Color(0xFF1F263D), RoundedCornerShape(18.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = title.uppercase(),
            color = Color(0xFF8C97B8),
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.sp
        )
        content()
    }
}

@Composable
private fun fieldColors(accent: Color) = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = accent,
    unfocusedBorderColor = Color(0xFF28304B),
    focusedTextColor = Color.White,
    unfocusedTextColor = Color.White,
    focusedLabelColor = accent,
    unfocusedLabelColor = Color(0xFF8A95B5),
    cursorColor = accent
)
