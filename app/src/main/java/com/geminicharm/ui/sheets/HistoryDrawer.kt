package com.geminicharm.ui.sheets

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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.geminicharm.model.AgentRun
import com.geminicharm.model.AgentRunStatus
import com.geminicharm.model.AvatarPalette
import com.geminicharm.model.CapabilityGapStatus
import com.geminicharm.model.CharmTask
import com.geminicharm.model.ChatMessage
import com.geminicharm.model.LunaCapabilityGap
import com.geminicharm.model.LunaSelfRule
import com.geminicharm.model.MemoryFact

private enum class HistoryTab(val title: String) {
    CHAT("Log"),
    AGENTS("Agents"),
    ERRANDS("Tasks"),
    MEMORY("Memory")
}

@Composable
fun HistoryDrawer(
    charmName: String,
    palette: AvatarPalette,
    messages: List<ChatMessage>,
    tasks: List<CharmTask>,
    memories: List<MemoryFact>,
    agentRuns: List<AgentRun>,
    selfRules: List<LunaSelfRule>,
    capabilityGaps: List<LunaCapabilityGap> = emptyList(),
    isSendingText: Boolean,
    onSendText: (String) -> Unit,
    onAddTask: (String) -> Unit,
    onToggleTask: (String) -> Unit,
    onDeleteTask: (String) -> Unit,
    onDeleteMemory: (String) -> Unit,
    onDelegateGoal: (String) -> Unit,
    onCancelAgentRun: (String) -> Unit,
    onDeleteSelfRule: (String) -> Unit,
    onEvolveFromFailures: () -> Unit = {},
    onDeleteCapabilityGap: (String) -> Unit = {},
    onClearHistory: () -> Unit,
    onDismiss: () -> Unit
) {
    var tab by remember { mutableStateOf(HistoryTab.CHAT) }
    var draft by remember { mutableStateOf("") }
    var taskDraft by remember { mutableStateOf("") }
    var goalDraft by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF07080D))
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
            .padding(horizontal = 16.dp, vertical = 14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column {
                Text(
                    text = "$charmName's Mind",
                    color = Color.White,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Transcripts, agent errands & saved memories",
                    color = Color(0xFF8B95B2),
                    fontSize = 12.sp
                )
            }
            IconButton(onClick = onDismiss) {
                Icon(Icons.Rounded.Close, contentDescription = "Close", tint = Color.White)
            }
        }

        Spacer(Modifier.height(8.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            HistoryTab.entries.forEach { t ->
                val count = when (t) {
                    HistoryTab.CHAT -> messages.size
                    HistoryTab.AGENTS -> agentRuns.count { it.status == AgentRunStatus.RUNNING }
                    HistoryTab.ERRANDS -> tasks.count { !it.completed }
                    HistoryTab.MEMORY -> memories.size
                }
                FilterChip(
                    selected = tab == t,
                    onClick = { tab = t },
                    label = { Text("${t.title} ($count)", fontSize = 11.sp) }
                )
            }
        }

        Spacer(Modifier.height(10.dp))

        when (tab) {
            HistoryTab.CHAT -> {
                if (messages.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "No conversations yet.\nTap the Charm button to speak, or type below!",
                            color = Color(0xFF7B85A3),
                            fontSize = 13.sp
                        )
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        TextButton(onClick = onClearHistory) {
                            Text("Clear log", color = Color(0xFF8B95B2), fontSize = 12.sp)
                        }
                    }
                    LazyColumn(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(messages, key = { it.id }) { msg ->
                            val align = if (msg.isUser) Alignment.End else Alignment.Start
                            val bg = when {
                                msg.toolBadge != null -> palette.secondary.copy(alpha = 0.22f)
                                msg.isUser -> palette.primary.copy(alpha = 0.22f)
                                else -> Color(0xFF141724)
                            }
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalAlignment = align
                            ) {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(18.dp))
                                        .background(bg)
                                        .border(
                                            1.dp,
                                            if (msg.isUser) palette.primary.copy(alpha = 0.45f)
                                            else Color(0xFF23283D),
                                            RoundedCornerShape(18.dp)
                                        )
                                        .padding(horizontal = 13.dp, vertical = 9.dp)
                                ) {
                                    Column {
                                        if (msg.toolBadge != null) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                                            ) {
                                                Icon(
                                                    Icons.Rounded.AutoAwesome,
                                                    contentDescription = null,
                                                    tint = palette.core,
                                                    modifier = Modifier.size(13.dp)
                                                )
                                                Text(
                                                    text = msg.toolBadge,
                                                    color = palette.core,
                                                    fontSize = 10.sp,
                                                    fontWeight = FontWeight.SemiBold
                                                )
                                            }
                                            Spacer(Modifier.height(2.dp))
                                        }
                                        Text(
                                            text = msg.text,
                                            color = Color(0xFFF2F5FF),
                                            fontSize = 14.sp
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = draft,
                        onValueChange = { draft = it },
                        modifier = Modifier.weight(1f),
                        placeholder = { Text("Message $charmName...", fontSize = 13.sp) },
                        singleLine = true,
                        shape = RoundedCornerShape(24.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = palette.primary,
                            unfocusedBorderColor = Color(0xFF272D44),
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White
                        )
                    )
                    Spacer(Modifier.width(8.dp))
                    IconButton(
                        onClick = {
                            if (draft.isNotBlank() && !isSendingText) {
                                onSendText(draft)
                                draft = ""
                            }
                        },
                        modifier = Modifier
                            .size(46.dp)
                            .clip(CircleShape)
                            .background(palette.primary)
                    ) {
                        if (isSendingText) {
                            CircularProgressIndicator(
                                color = Color.Black,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(20.dp)
                            )
                        } else {
                            Icon(
                                Icons.AutoMirrored.Rounded.Send,
                                contentDescription = "Send",
                                tint = Color.Black
                            )
                        }
                    }
                }
            }

            HistoryTab.ERRANDS -> {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = taskDraft,
                        onValueChange = { taskDraft = it },
                        modifier = Modifier.weight(1f),
                        placeholder = { Text("Add errand or ask $charmName by voice...", fontSize = 13.sp) },
                        singleLine = true,
                        shape = RoundedCornerShape(18.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = palette.primary,
                            unfocusedBorderColor = Color(0xFF272D44),
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White
                        )
                    )
                    Spacer(Modifier.width(8.dp))
                    IconButton(
                        onClick = {
                            if (taskDraft.isNotBlank()) {
                                onAddTask(taskDraft)
                                taskDraft = ""
                            }
                        },
                        modifier = Modifier
                            .size(46.dp)
                            .clip(CircleShape)
                            .background(palette.primary)
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = "Add", tint = Color.Black)
                    }
                }
                Spacer(Modifier.height(10.dp))
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(tasks, key = { it.id }) { task ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(Color(0xFF131622))
                                .clickable { onToggleTask(task.id) }
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = if (task.completed) Icons.Rounded.CheckCircle
                                else Icons.Rounded.RadioButtonUnchecked,
                                contentDescription = null,
                                tint = if (task.completed) Color(0xFF3BF0C5) else palette.primary
                            )
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = task.title,
                                    color = if (task.completed) Color(0xFF77809B) else Color.White,
                                    textDecoration = if (task.completed) TextDecoration.LineThrough else null,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium
                                )
                                val meta = listOf(task.category, task.dueHint)
                                    .filter { it.isNotBlank() }
                                    .joinToString(" • ")
                                if (meta.isNotBlank()) {
                                    Text(meta, color = Color(0xFF8B95B2), fontSize = 11.sp)
                                }
                            }
                            IconButton(onClick = { onDeleteTask(task.id) }) {
                                Icon(
                                    Icons.Rounded.DeleteOutline,
                                    contentDescription = "Delete",
                                    tint = Color(0xFF7B85A3),
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }

            HistoryTab.MEMORY -> {
                if (memories.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Tell $charmName things like \"Remember I love iced oat lattes\" and it will store them here.",
                            color = Color(0xFF7B85A3),
                            fontSize = 13.sp
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(memories, key = { it.key }) { mem ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(Color(0xFF131622))
                                    .padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = mem.key.replace("_", " ").uppercase(),
                                        color = palette.primary,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = mem.value,
                                        color = Color.White,
                                        fontSize = 14.sp
                                    )
                                }
                                IconButton(onClick = { onDeleteMemory(mem.key) }) {
                                    Icon(
                                        Icons.Rounded.DeleteOutline,
                                        contentDescription = "Forget",
                                        tint = Color(0xFF7B85A3),
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            HistoryTab.AGENTS -> {
                Column(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // Direct Autonomous Goal Delegation input
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(Color(0xFF131622))
                            .border(1.dp, palette.primary.copy(alpha = 0.35f), RoundedCornerShape(16.dp))
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Autonomous Multi-Agent Orchestrator",
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                        OutlinedTextField(
                            value = goalDraft,
                            onValueChange = { goalDraft = it },
                            modifier = Modifier.fillMaxWidth(),
                            placeholder = { Text("Delegate any multi-step goal across apps, web & workspace...", fontSize = 12.sp) },
                            maxLines = 2,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = palette.primary,
                                unfocusedBorderColor = Color(0xFF272D44),
                                focusedTextColor = Color.White,
                                unfocusedTextColor = Color.White
                            )
                        )
                        Button(
                            onClick = {
                                if (goalDraft.isNotBlank()) {
                                    onDelegateGoal(goalDraft.trim())
                                    goalDraft = ""
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(containerColor = palette.primary)
                        ) {
                            Text("Run Autonomous Goal", color = Color.Black, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                        }
                    }

                    LazyColumn(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val openGaps = capabilityGaps.filter { it.status != CapabilityGapStatus.RESOLVED }
                        if (openGaps.isNotEmpty()) {
                            item {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(16.dp))
                                        .background(Color(0xFF171324))
                                        .border(1.dp, Color(0xFFFFB84D).copy(alpha = 0.45f), RoundedCornerShape(16.dp))
                                        .padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "Self-Improvement Queue (${openGaps.size})",
                                            color = Color(0xFFFFCA6A),
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                        OutlinedButton(onClick = onEvolveFromFailures) {
                                            Text("Evolve & Fix", fontSize = 11.sp)
                                        }
                                    }
                                    openGaps.take(5).forEach { gap ->
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = "[${gap.category.label}] ${gap.summary}",
                                                    color = Color.White,
                                                    fontSize = 12.sp
                                                )
                                                if (gap.errorDetail.isNotBlank()) {
                                                    Text(
                                                        text = gap.errorDetail,
                                                        color = Color(0xFF939DB8),
                                                        fontSize = 11.sp
                                                    )
                                                }
                                            }
                                            IconButton(onClick = { onDeleteCapabilityGap(gap.id) }) {
                                                Icon(
                                                    Icons.Rounded.DeleteOutline,
                                                    contentDescription = "Dismiss gap",
                                                    tint = Color(0xFF7B85A3),
                                                    modifier = Modifier.size(16.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        items(agentRuns, key = { it.id }) { run ->
                            val statusColor = when (run.status) {
                                AgentRunStatus.RUNNING -> Color(0xFFFFCA3A)
                                AgentRunStatus.COMPLETED -> Color(0xFF3BF0C5)
                                AgentRunStatus.FAILED -> Color(0xFFFF6B7A)
                                AgentRunStatus.CANCELLED -> Color(0xFF8B95B2)
                            }
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(Color(0xFF131622))
                                    .border(1.dp, statusColor.copy(alpha = 0.35f), RoundedCornerShape(16.dp))
                                    .padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "${run.role} • ${run.status.name}",
                                        color = statusColor,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    if (run.status == AgentRunStatus.RUNNING) {
                                        TextButton(onClick = { onCancelAgentRun(run.id) }) {
                                            Text("Stop", color = Color(0xFFFF6B7A), fontSize = 11.sp)
                                        }
                                    }
                                }
                                Text(run.goal, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                run.steps.takeLast(3).forEach { st ->
                                    Text("› ${st.summary}", color = Color(0xFF939DB8), fontSize = 11.sp)
                                }
                                if (run.finalSummary.isNotBlank()) {
                                    Text(
                                        text = run.finalSummary,
                                        color = Color(0xFFE3EAFF),
                                        fontSize = 12.sp
                                    )
                                }
                            }
                        }

                        if (selfRules.isNotEmpty()) {
                            item {
                                Text(
                                    text = "Self-Authored Operating Rules (${selfRules.size})",
                                    color = Color(0xFFA0AAC5),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(top = 6.dp)
                                )
                            }
                            items(selfRules, key = { it.id }) { rule ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(Color(0xFF131622))
                                        .padding(10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = rule.rule,
                                        color = Color.White,
                                        fontSize = 12.sp,
                                        modifier = Modifier.weight(1f)
                                    )
                                    IconButton(onClick = { onDeleteSelfRule(rule.id) }) {
                                        Icon(
                                            Icons.Rounded.DeleteOutline,
                                            contentDescription = "Remove rule",
                                            tint = Color(0xFF7B85A3),
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
