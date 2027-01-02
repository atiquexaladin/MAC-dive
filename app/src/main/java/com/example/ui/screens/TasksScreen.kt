package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.core.agent.LearnedRoutine
import com.example.core.agent.MemoryEntry
import com.example.data.local.ScheduledTaskEntity
import com.example.ui.components.MacDiveSurfaceCard
import com.example.ui.components.MacDiveToggle
import com.example.ui.components.StatusPillBadge
import com.example.ui.theme.BorderSubtle
import com.example.ui.theme.CyanBright
import com.example.ui.theme.CyanContainer
import com.example.ui.theme.CyanPrimary
import com.example.ui.theme.EmeraldLight
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.RoseAlert
import com.example.ui.theme.SurfaceCard
import com.example.ui.theme.SurfaceElevated
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TasksScreen(
    tasks: List<ScheduledTaskEntity>,
    memories: List<MemoryEntry> = emptyList(),
    routines: List<LearnedRoutine> = emptyList(),
    onAddTask: (title: String, hour: Int, minute: Int, repeatMode: String, actionType: String, payload: String) -> Unit,
    onToggleTask: (ScheduledTaskEntity) -> Unit,
    onDeleteTask: (ScheduledTaskEntity) -> Unit,
    onRunTaskNow: (ScheduledTaskEntity) -> Unit,
    onAddMemory: (String) -> Unit = {},
    onEditMemory: (String, String) -> Unit = { _, _ -> },
    onDeleteMemory: (String) -> Unit = {},
    onClearMemories: () -> Unit = {},
    onRunRoutine: (LearnedRoutine) -> Unit = {},
    onTriggerBriefing: () -> Unit = {},
    bottomPadding: PaddingValues,
) {
    var showCreateSheet by remember { mutableStateOf(false) }
    var memoryInput by remember { mutableStateOf("") }
    var editingMemory by remember { mutableStateOf<MemoryEntry?>(null) }
    var editMemoryText by remember { mutableStateOf("") }

    editingMemory?.let { target ->
        AlertDialog(
            onDismissRequest = { editingMemory = null },
            containerColor = SurfaceCard,
            title = { Text("Edit Memory", color = TextPrimary) },
            text = {
                OutlinedTextField(
                    value = editMemoryText,
                    onValueChange = { editMemoryText = it },
                    label = { Text("Memory text") },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = CyanPrimary,
                        unfocusedBorderColor = BorderSubtle,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("edit_memory_input_field"),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val trimmed = editMemoryText.trim()
                        if (trimmed.length >= 3) {
                            onEditMemory(target.id, trimmed)
                            editingMemory = null
                        }
                    },
                    modifier = Modifier.testTag("save_edit_memory_button"),
                ) {
                    Text("Save", color = CyanBright)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { editingMemory = null },
                    modifier = Modifier.testTag("cancel_edit_memory_button"),
                ) {
                    Text("Cancel", color = TextSecondary)
                }
            },
        )
    }

    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 620.dp)
                .padding(horizontal = 16.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp, bottom = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Tasks & Memory", style = MaterialTheme.typography.headlineMedium, color = TextPrimary)
                    Text(
                        "${tasks.count { it.enabled }} tasks • ${memories.size} memories • ${routines.size} routines",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextMuted,
                    )
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .testTag("daily_briefing_button")
                            .size(48.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(CyanContainer)
                            .border(1.dp, CyanPrimary.copy(alpha = 0.5f), RoundedCornerShape(16.dp))
                            .clickable { onTriggerBriefing() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.WbSunny,
                            contentDescription = "Run daily briefing",
                            tint = CyanBright,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                    Box(
                        modifier = Modifier
                            .testTag("add_task_button")
                            .size(48.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(CyanPrimary)
                            .clickable { showCreateSheet = true },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = "Create new scheduled task",
                            tint = ObsidianBg,
                            modifier = Modifier.size(24.dp),
                        )
                    }
                }
            }

            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(bottom = bottomPadding.calculateBottomPadding() + 18.dp),
            ) {
                // --- Learned Routines Section ---
                item(key = "routines_section") {
                    MacDiveSurfaceCard(
                        modifier = Modifier.fillMaxWidth(),
                        borderColor = if (routines.isNotEmpty()) EmeraldLight.copy(alpha = 0.35f) else BorderSubtle,
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.AutoAwesome,
                                        contentDescription = null,
                                        tint = EmeraldLight,
                                        modifier = Modifier.size(20.dp),
                                    )
                                    Text("Learned Routines", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                                }
                                StatusPillBadge(
                                    label = if (routines.isEmpty()) "LEARNING" else "${routines.size} READY",
                                    color = if (routines.isEmpty()) TextMuted else EmeraldLight,
                                )
                            }

                            if (routines.isEmpty()) {
                                Text(
                                    "Jaise aap ek app ke baad doosra app 3 baar kholte ho, MACdive us workflow ko yahan one-tap routine bana dega.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TextMuted,
                                )
                            } else {
                                routines.forEach { routine ->
                                    Surface(
                                        shape = RoundedCornerShape(14.dp),
                                        color = SurfaceElevated,
                                        border = BorderStroke(1.dp, BorderSubtle),
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(start = 12.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = routine.label,
                                                    style = MaterialTheme.typography.titleSmall,
                                                    color = TextPrimary,
                                                )
                                                Text(
                                                    text = "${routine.timeHint} • ${routine.count}× observed",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = TextMuted,
                                                )
                                            }
                                            IconButton(
                                                onClick = { onRunRoutine(routine) },
                                                modifier = Modifier.testTag("run_routine_${routine.id}"),
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.PlayArrow,
                                                    contentDescription = "Run routine ${routine.label}",
                                                    tint = EmeraldLight,
                                                    modifier = Modifier.size(22.dp),
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // --- Long-Term Memory Section ---
                item(key = "memory_section") {
                    MacDiveSurfaceCard(
                        modifier = Modifier.fillMaxWidth(),
                        borderColor = if (memories.isNotEmpty()) CyanPrimary.copy(alpha = 0.35f) else BorderSubtle,
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Psychology,
                                        contentDescription = null,
                                        tint = CyanBright,
                                        modifier = Modifier.size(20.dp),
                                    )
                                    Text("Long-Term Memory", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                                }
                                if (memories.isNotEmpty()) {
                                    TextButton(
                                        onClick = onClearMemories,
                                        modifier = Modifier.testTag("clear_memories_button"),
                                    ) {
                                        Text("Clear", color = RoseAlert, style = MaterialTheme.typography.labelMedium)
                                    }
                                } else {
                                    StatusPillBadge("PRIVATE", CyanBright)
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                OutlinedTextField(
                                    value = memoryInput,
                                    onValueChange = { memoryInput = it },
                                    placeholder = { Text("Add a fact (e.g. Gym time 7 AM)") },
                                    singleLine = true,
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedBorderColor = CyanPrimary,
                                        unfocusedBorderColor = BorderSubtle,
                                        focusedTextColor = TextPrimary,
                                        unfocusedTextColor = TextPrimary,
                                        focusedPlaceholderColor = TextMuted,
                                        unfocusedPlaceholderColor = TextMuted,
                                    ),
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("memory_input_field"),
                                )
                                Box(
                                    modifier = Modifier
                                        .testTag("add_memory_button")
                                        .size(48.dp)
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(if (memoryInput.trim().length >= 3) CyanPrimary else SurfaceElevated)
                                        .border(1.dp, if (memoryInput.trim().length >= 3) CyanPrimary else BorderSubtle, RoundedCornerShape(14.dp))
                                        .clickable {
                                            if (memoryInput.trim().length >= 3) {
                                                onAddMemory(memoryInput.trim())
                                                memoryInput = ""
                                            }
                                        },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Add,
                                        contentDescription = "Save memory note",
                                        tint = if (memoryInput.trim().length >= 3) ObsidianBg else TextMuted,
                                        modifier = Modifier.size(22.dp),
                                    )
                                }
                            }

                            if (memories.isEmpty()) {
                                Text(
                                    "Koi saved memory nahi hai. Voice se bolo \"yaad rakh ...\" ya \"screen yaad rakh\" — OTP/PIN automatically redacted rehte hain.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TextMuted,
                                )
                            } else {
                                memories.take(12).forEach { entry ->
                                    Surface(
                                        shape = RoundedCornerShape(14.dp),
                                        color = SurfaceElevated,
                                        border = BorderStroke(1.dp, BorderSubtle),
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                StatusPillBadge(
                                                    label = entry.category.replace("_", " "),
                                                    color = if (entry.category == "SCREEN_NOTE") EmeraldLight else CyanBright,
                                                )
                                                Spacer(modifier = Modifier.height(4.dp))
                                                Text(
                                                    text = entry.text,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = TextPrimary,
                                                )
                                            }
                                            IconButton(
                                                onClick = {
                                                    editingMemory = entry
                                                    editMemoryText = entry.text
                                                },
                                                modifier = Modifier.testTag("edit_memory_${entry.id}"),
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.Edit,
                                                    contentDescription = "Edit memory",
                                                    tint = CyanBright.copy(alpha = 0.85f),
                                                    modifier = Modifier.size(19.dp),
                                                )
                                            }
                                            IconButton(
                                                onClick = { onDeleteMemory(entry.id) },
                                                modifier = Modifier.testTag("delete_memory_${entry.id}"),
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.DeleteOutline,
                                                    contentDescription = "Delete memory",
                                                    tint = RoseAlert.copy(alpha = 0.85f),
                                                    modifier = Modifier.size(19.dp),
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // --- Scheduled Tasks Section Header ---
                item(key = "tasks_header") {
                    Text(
                        text = "Scheduled Tasks (${tasks.size})",
                        style = MaterialTheme.typography.titleMedium,
                        color = TextSecondary,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }

                if (tasks.isEmpty()) {
                    item(key = "tasks_empty") {
                        MacDiveSurfaceCard(
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(Icons.Rounded.Schedule, contentDescription = null, tint = CyanPrimary, modifier = Modifier.size(30.dp))
                                Text("No scheduled tasks yet", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                                Text(
                                    "Tap + or say \"har roz subah 7 baje YouTube kholo\" to automate your phone.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TextMuted,
                                )
                            }
                        }
                    }
                } else {
                    items(items = tasks, key = { it.id }) { task ->
                        MacDiveSurfaceCard(
                            borderColor = if (task.enabled) CyanPrimary.copy(alpha = 0.35f) else BorderSubtle,
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 14.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = task.formattedTime,
                                        style = MaterialTheme.typography.displaySmall,
                                        color = if (task.enabled) TextPrimary else TextMuted,
                                    )
                                    Text(
                                        text = task.title,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = if (task.enabled) TextPrimary else TextSecondary,
                                    )
                                    Spacer(modifier = Modifier.height(6.dp))
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        StatusPillBadge(task.repeatMode, if (task.enabled) EmeraldLight else TextMuted)
                                        StatusPillBadge(task.actionType.replace("_", " "), CyanBright)
                                    }
                                    if (task.payload.isNotBlank()) {
                                        Spacer(modifier = Modifier.height(4.dp))
                                        Text(
                                            text = task.payload,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = TextMuted,
                                            maxLines = 1,
                                        )
                                    }
                                }

                                Column(horizontalAlignment = Alignment.End) {
                                    MacDiveToggle(
                                        checked = task.enabled,
                                        onCheckedChange = { onToggleTask(task) },
                                        testTag = "task_toggle_${task.id}",
                                    )
                                    Row {
                                        IconButton(
                                            onClick = { onRunTaskNow(task) },
                                            modifier = Modifier.testTag("task_run_${task.id}"),
                                        ) {
                                            Icon(
                                                Icons.Rounded.PlayArrow,
                                                contentDescription = "Run task now",
                                                tint = CyanPrimary,
                                                modifier = Modifier.size(20.dp),
                                            )
                                        }
                                        IconButton(
                                            onClick = { onDeleteTask(task) },
                                            modifier = Modifier.testTag("task_delete_${task.id}"),
                                        ) {
                                            Icon(
                                                Icons.Rounded.DeleteOutline,
                                                contentDescription = "Delete task",
                                                tint = RoseAlert.copy(alpha = 0.85f),
                                                modifier = Modifier.size(19.dp),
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

    if (showCreateSheet) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        var title by remember { mutableStateOf("Morning YouTube") }
        var payload by remember { mutableStateOf("YouTube") }
        var actionType by remember { mutableStateOf("OPEN_APP") }
        var repeatMode by remember { mutableStateOf("DAILY") }
        var hour by remember { mutableIntStateOf(7) }
        var minute by remember { mutableIntStateOf(30) }

        val actionOptions = listOf(
            "OPEN_APP" to "Open App",
            "REMINDER" to "Reminder",
            "FLASHLIGHT" to "Torch ON",
            "RINGER_MODE" to "Silent",
        )
        val repeatOptions = listOf("DAILY", "WEEKDAYS", "ONCE")

        ModalBottomSheet(
            onDismissRequest = { showCreateSheet = false },
            sheetState = sheetState,
            containerColor = SurfaceElevated,
            dragHandle = {
                Box(
                    modifier = Modifier
                        .padding(vertical = 10.dp)
                        .size(width = 40.dp, height = 4.dp)
                        .clip(CircleShape)
                        .background(TextMuted),
                )
            },
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("New Scheduled Task", style = MaterialTheme.typography.headlineSmall, color = TextPrimary)

                // Time Stepper
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = SurfaceCard,
                    border = BorderStroke(1.dp, BorderSubtle),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 8.dp, horizontal = 24.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TimeUnitStepper(
                            value = "%02d".format(hour),
                            label = "HOUR",
                            onInc = { hour = (hour + 1) % 24 },
                            onDec = { hour = (hour + 23) % 24 },
                        )
                        Text(
                            ":",
                            style = MaterialTheme.typography.displaySmall,
                            color = CyanPrimary,
                            modifier = Modifier.padding(horizontal = 16.dp),
                        )
                        TimeUnitStepper(
                            value = "%02d".format(minute),
                            label = "MIN",
                            onInc = { minute = (minute + 5) % 60 },
                            onDec = { minute = (minute + 55) % 60 },
                        )
                    }
                }

                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Task title") },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = CyanPrimary,
                        unfocusedBorderColor = BorderSubtle,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary,
                        focusedLabelColor = CyanPrimary,
                        unfocusedLabelColor = TextMuted,
                    ),
                    modifier = Modifier.fillMaxWidth().testTag("task_title_input"),
                )

                Text("Action", style = MaterialTheme.typography.labelMedium, color = TextSecondary)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    actionOptions.forEach { (key, label) ->
                        val selected = actionType == key
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (selected) CyanContainer else SurfaceCard)
                                .border(1.dp, if (selected) CyanPrimary else BorderSubtle, RoundedCornerShape(12.dp))
                                .clickable {
                                    actionType = key
                                    if (key == "RINGER_MODE") payload = "SILENT"
                                    if (key == "FLASHLIGHT") payload = "ON"
                                }
                                .padding(vertical = 10.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(label, style = MaterialTheme.typography.labelMedium, color = if (selected) CyanBright else TextMuted, maxLines = 1)
                        }
                    }
                }

                Text("Repeat", style = MaterialTheme.typography.labelMedium, color = TextSecondary)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    repeatOptions.forEach { mode ->
                        val selected = repeatMode == mode
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(CircleShape)
                                .background(if (selected) CyanContainer else SurfaceCard)
                                .border(1.dp, if (selected) CyanPrimary else BorderSubtle, CircleShape)
                                .clickable { repeatMode = mode }
                                .padding(vertical = 10.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(mode, style = MaterialTheme.typography.labelMedium, color = if (selected) CyanBright else TextMuted)
                        }
                    }
                }

                OutlinedTextField(
                    value = payload,
                    onValueChange = { payload = it },
                    label = { Text(if (actionType == "OPEN_APP") "App name" else "Message / Mode") },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = CyanPrimary,
                        unfocusedBorderColor = BorderSubtle,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary,
                        focusedLabelColor = CyanPrimary,
                        unfocusedLabelColor = TextMuted,
                    ),
                    modifier = Modifier.fillMaxWidth().testTag("task_payload_input"),
                )

                Button(
                    onClick = {
                        onAddTask(title, hour, minute, repeatMode, actionType, payload)
                        showCreateSheet = false
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .testTag("save_task_button"),
                    shape = RoundedCornerShape(18.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = CyanPrimary, contentColor = ObsidianBg),
                ) {
                    Text("Save & Schedule Task", fontWeight = FontWeight.Bold)
                }

                Spacer(modifier = Modifier.height(16.dp))
            }
        }
    }
}

@Composable
private fun TimeUnitStepper(
    value: String,
    label: String,
    onInc: () -> Unit,
    onDec: () -> Unit,
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        IconButton(onClick = onInc) {
            Icon(Icons.Rounded.KeyboardArrowUp, contentDescription = "Increase $label", tint = CyanBright)
        }
        Text(value, style = MaterialTheme.typography.displaySmall, color = TextPrimary)
        Text(label, style = MaterialTheme.typography.labelSmall, color = TextMuted)
        IconButton(onClick = onDec) {
            Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = "Decrease $label", tint = CyanBright)
        }
    }
}
