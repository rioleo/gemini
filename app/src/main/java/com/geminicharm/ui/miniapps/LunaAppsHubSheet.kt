package com.geminicharm.ui.miniapps

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.geminicharm.model.AvatarPalette
import com.geminicharm.model.LunaMiniApp
import com.geminicharm.ui.minigames.CharmMinigamesSheet

private enum class HubSection(val title: String) {
    MINI_APPS("Mini-Apps"),
    ARCADE("Arcade")
}

@Composable
fun LunaAppsHubSheet(
    palette: AvatarPalette,
    miniApps: List<LunaMiniApp>,
    isGeneratingApp: Boolean,
    generationError: String?,
    pinballBest: Int,
    onGenerateMiniApp: (String) -> Unit,
    onLaunchMiniApp: (LunaMiniApp) -> Unit,
    onDeleteMiniApp: (String) -> Unit,
    onHaptic: (Boolean) -> Unit,
    onScoreEarned: (Int, Int) -> Unit,
    onDismiss: () -> Unit
) {
    var section by remember { mutableStateOf(HubSection.MINI_APPS) }
    var prompt by remember { mutableStateOf("") }

    if (section == HubSection.ARCADE) {
        CharmMinigamesSheet(
            palette = palette,
            pinballBest = pinballBest,
            onHaptic = onHaptic,
            onScoreEarned = onScoreEarned,
            onDismiss = { section = HubSection.MINI_APPS }
        )
        return
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF07080D))
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column {
                Text(
                    text = "Luna Mini-Apps",
                    color = Color.White,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Hyper-personal apps built & run on your phone",
                    color = Color(0xFF8B95B2),
                    fontSize = 12.sp
                )
            }
            IconButton(onClick = onDismiss) {
                Icon(Icons.Rounded.Close, contentDescription = "Close", tint = Color.White)
            }
        }

        Spacer(Modifier.height(6.dp))

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HubSection.entries.forEach { s ->
                FilterChip(
                    selected = section == s,
                    onClick = {
                        onHaptic(false)
                        section = s
                    },
                    label = { Text(s.title) }
                )
            }
        }

        Spacer(Modifier.height(10.dp))

        // Prompt composer to conjure a new hyper-personal mini-app with Gemini
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(Color(0xFF101422))
                .border(1.dp, palette.primary.copy(alpha = 0.4f), RoundedCornerShape(20.dp))
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = prompt,
                onValueChange = { prompt = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = {
                    Text(
                        "e.g. Play a song for my kids when a Karuta card appears on camera...",
                        fontSize = 12.sp
                    )
                },
                maxLines = 3,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = palette.primary,
                    unfocusedBorderColor = Color(0xFF282E45),
                    focusedTextColor = Color.White,
                    unfocusedTextColor = Color.White
                )
            )
            if (generationError != null) {
                Text(generationError, color = Color(0xFFFF8A93), fontSize = 11.sp)
            }
            Button(
                onClick = {
                    if (prompt.isNotBlank() && !isGeneratingApp) {
                        onGenerateMiniApp(prompt.trim())
                        prompt = ""
                    }
                },
                enabled = !isGeneratingApp,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = palette.primary)
            ) {
                if (isGeneratingApp) {
                    CircularProgressIndicator(
                        color = Color.Black,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("Generating Mini-App...", color = Color.Black, fontWeight = FontWeight.Bold)
                } else {
                    Icon(
                        Icons.Rounded.AutoAwesome,
                        contentDescription = null,
                        tint = Color.Black,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("Create Mini-App with Gemini", color = Color.Black, fontWeight = FontWeight.Bold)
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            items(miniApps, key = { it.id }) { app ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(Color(0xFF121624))
                        .border(1.dp, Color(0xFF222940), RoundedCornerShape(18.dp))
                        .clickable { onLaunchMiniApp(app) }
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(palette.primary.copy(alpha = 0.18f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(app.iconEmoji, fontSize = 22.sp)
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = app.title,
                                color = Color.White,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold
                            )
                            if (app.usesCamera) {
                                Icon(
                                    Icons.Rounded.CameraAlt,
                                    contentDescription = "Uses Camera",
                                    tint = Color(0xFF3BF0C5),
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                        }
                        Text(
                            text = app.summary,
                            color = Color(0xFF9AA4C2),
                            fontSize = 12.sp,
                            maxLines = 2
                        )
                    }
                    if (!app.isBuiltInSample) {
                        IconButton(onClick = { onDeleteMiniApp(app.id) }) {
                            Icon(
                                Icons.Rounded.DeleteOutline,
                                contentDescription = "Delete",
                                tint = Color(0xFF7A84A2),
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                    Icon(
                        Icons.Rounded.PlayArrow,
                        contentDescription = "Launch",
                        tint = palette.primary
                    )
                }
            }
        }
    }
}
