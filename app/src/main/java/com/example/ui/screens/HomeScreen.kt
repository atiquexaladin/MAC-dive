package com.example.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.BatteryStd
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FlashlightOff
import androidx.compose.material.icons.rounded.FlashlightOn
import androidx.compose.material.icons.rounded.RadioButtonChecked
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.example.core.AgentRunState
import com.example.core.AgentStepStatus
import com.example.core.DeviceHardwareSnapshot
import com.example.data.local.CommandLogEntity
import com.example.data.local.MacDiveSettings
import com.example.data.local.ScheduledTaskEntity
import com.example.ui.PendingConfirmation
import com.example.ui.components.MacDiveLogoTitle
import com.example.ui.components.MacDiveSurfaceCard
import com.example.ui.components.VoiceOrbHero
import com.example.ui.theme.AmberTorch
import com.example.ui.theme.BorderStrong
import com.example.ui.theme.BorderSubtle
import com.example.ui.theme.CyanBright
import com.example.ui.theme.CyanContainer
import com.example.ui.theme.CyanPrimary
import com.example.ui.theme.EmeraldGuard
import com.example.ui.theme.EmeraldLight
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.RoseAlert
import com.example.ui.theme.RoseBorder
import com.example.ui.theme.RoseContainer
import com.example.ui.theme.RoseLight
import com.example.ui.theme.SurfaceCard
import com.example.ui.theme.SurfaceElevated
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.voice.VoiceUiState

private val quickPromptChips = listOf(
    "YouTube kholo aur songs search karo",
    "Screen pe kya hai",
    "Scroll down",
    "Next song",
    "Torch on",
    "Brightness up",
    "Help",
)

@Composable
fun HomeScreen(
    settings: MacDiveSettings,
    hardware: DeviceHardwareSnapshot,
    voiceState: VoiceUiState,
    tasks: List<ScheduledTaskEntity>,
    logs: List<CommandLogEntity>,
    commandInput: String,
    orbRunning: Boolean,
    micPermissionGranted: Boolean,
    accessibilityEnabled: Boolean,
    phoneMapSummary: com.example.core.PhoneMapSummary,
    activeProtectedPackage: String?,
    agentRunState: AgentRunState,
    pendingConfirmation: PendingConfirmation?,
    bannerMessage: String?,
    onMicClick: () -> Unit,
    onRequestMic: () -> Unit,
    onCommandInputChange: (String) -> Unit,
    onSubmitCommand: () -> Unit,
    onQuickCommand: (String) -> Unit,
    onToggleTorch: () -> Unit,
    onOpenWifi: () -> Unit,
    onCheckBattery: () -> Unit,
    onToggleOrb: () -> Unit,
    onScanPhoneMap: () -> Unit,
    onToggleCursorBubble: (Boolean) -> Unit,
    onToggleContinuousListening: (Boolean) -> Unit,
    onCancelAgent: () -> Unit,
    onClearAgentPlan: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onOpenOverlaySettings: () -> Unit,
    onOpenModels: () -> Unit,
    onOpenTasks: () -> Unit,
    onClearLogs: () -> Unit,
    onDismissBanner: () -> Unit,
    onConfirmPending: () -> Unit,
    onCancelPending: () -> Unit,
    bottomPadding: PaddingValues,
) {
    val listState = rememberLazyListState()
    val nextTask = tasks.firstOrNull { it.enabled }
    val guardPaused = activeProtectedPackage != null && settings.bankingGuardEnabled && settings.pauseMicInProtected
    var previousLogCount by remember { mutableIntStateOf(logs.size) }

    LaunchedEffect(logs.size) {
        if (logs.size > previousLogCount && previousLogCount > 0) {
            listState.animateScrollToItem((listState.layoutInfo.totalItemsCount - 1).coerceAtLeast(0))
        }
        previousLogCount = logs.size
    }

    if (pendingConfirmation != null) {
        AlertDialog(
            onDismissRequest = onCancelPending,
            containerColor = SurfaceElevated,
            title = {
                Text(
                    text = when (pendingConfirmation) {
                        is PendingConfirmation.DialCall -> "Confirm Call Action"
                        is PendingConfirmation.SendSms -> "Confirm SMS Action"
                        is PendingConfirmation.AgentRiskyAction -> "Confirm Action"
                    },
                    color = TextPrimary,
                )
            },
            text = {
                Text(
                    text = when (pendingConfirmation) {
                        is PendingConfirmation.DialCall -> "Open phone dialer for ${pendingConfirmation.target.ifBlank { "a contact" }}?"
                        is PendingConfirmation.SendSms -> "Open SMS composer${if (pendingConfirmation.recipient.isNotBlank()) " to ${pendingConfirmation.recipient}" else ""}?"
                        is PendingConfirmation.AgentRiskyAction -> pendingConfirmation.prompt
                    },
                    color = TextSecondary,
                )
            },
            confirmButton = {
                Button(
                    onClick = onConfirmPending,
                    colors = ButtonDefaults.buttonColors(containerColor = CyanPrimary, contentColor = ObsidianBg),
                ) {
                    Text("Confirm", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = onCancelPending) {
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
            // Fixed Brand Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp, bottom = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    MacDiveLogoTitle()
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        val dotColor = when {
                            guardPaused -> RoseAlert
                            settings.bankingGuardEnabled -> EmeraldLight
                            else -> AmberTorch
                        }
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(dotColor),
                        )
                        Text(
                            text = when {
                                guardPaused -> "Protected app active"
                                settings.bankingGuardEnabled -> "Banking guard on"
                                else -> "Guard paused"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = dotColor,
                        )
                    }
                }
                Surface(
                    modifier = Modifier
                        .testTag("active_engine_chip")
                        .clip(CircleShape)
                        .clickable(onClick = onOpenModels),
                    shape = CircleShape,
                    color = SurfaceCard,
                    border = BorderStroke(1.dp, BorderSubtle),
                ) {
                    Text(
                        text = settings.activeEngine.shortLabel,
                        style = MaterialTheme.typography.labelMedium,
                        color = CyanBright,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    )
                }
            }

            // Scrollable Hub Content
            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(bottom = 12.dp),
            ) {
                item(key = "hero") {
                    VoiceOrbHero(
                        isListening = voiceState.isListening || voiceState.isTranscribing,
                        rmsNormalized = voiceState.rmsNormalized,
                        partialText = voiceState.partialText,
                        guardPaused = guardPaused,
                        onMicClick = onMicClick,
                    )
                }

                item(key = "hardware_tiles") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        QuickHardwareTile(
                            icon = if (hardware.torchOn) Icons.Rounded.FlashlightOn else Icons.Rounded.FlashlightOff,
                            label = if (hardware.torchOn) "Torch ON" else "Torch",
                            active = hardware.torchOn,
                            activeColor = AmberTorch,
                            onClick = onToggleTorch,
                            testTag = "tile_torch",
                            modifier = Modifier.weight(1f),
                        )
                        QuickHardwareTile(
                            icon = if (hardware.wifiConnected) Icons.Rounded.Wifi else Icons.Rounded.WifiOff,
                            label = hardware.networkLabel.take(10),
                            active = hardware.wifiConnected,
                            activeColor = CyanPrimary,
                            onClick = onOpenWifi,
                            testTag = "tile_wifi",
                            modifier = Modifier.weight(1f),
                        )
                        QuickHardwareTile(
                            icon = if (hardware.isCharging) Icons.Rounded.BatteryChargingFull else Icons.Rounded.BatteryStd,
                            label = "${hardware.batteryPercent}%",
                            active = hardware.isCharging,
                            activeColor = EmeraldLight,
                            onClick = onCheckBattery,
                            testTag = "tile_battery",
                            modifier = Modifier.weight(1f),
                        )
                        QuickHardwareTile(
                            icon = Icons.Rounded.RadioButtonChecked,
                            label = if (orbRunning) "Orb ON" else "Orb",
                            active = orbRunning,
                            activeColor = CyanBright,
                            onClick = onToggleOrb,
                            testTag = "tile_orb",
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                if (agentRunState.isRunning || agentRunState.steps.isNotEmpty()) {
                    item(key = "agent_plan") {
                        val planBorder by animateColorAsState(
                            targetValue = if (agentRunState.isRunning) CyanPrimary else BorderSubtle,
                            animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                            label = "agent_plan_border",
                        )
                        val planContainer by animateColorAsState(
                            targetValue = if (agentRunState.isRunning) CyanContainer else SurfaceCard,
                            animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                            label = "agent_plan_container",
                        )
                        MacDiveSurfaceCard(
                            borderColor = planBorder,
                            containerColor = planContainer,
                            modifier = Modifier.fillMaxWidth().testTag("agent_plan_card"),
                        ) {
                            Column(
                                modifier = Modifier
                                    .animateContentSize(
                                        animationSpec = spring(
                                            dampingRatio = Spring.DampingRatioNoBouncy,
                                            stiffness = Spring.StiffnessMediumLow,
                                        ),
                                    )
                                    .padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = if (agentRunState.isRunning) "Agent Running • ${agentRunState.brainLabel}" else "Agent Plan • ${agentRunState.brainLabel}",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = if (agentRunState.isRunning) CyanBright else TextSecondary,
                                        )
                                        Text(
                                            text = agentRunState.goal,
                                            style = MaterialTheme.typography.titleSmall,
                                            color = TextPrimary,
                                            maxLines = 2,
                                        )
                                    }
                                    if (agentRunState.isRunning) {
                                        IconButton(
                                            onClick = onCancelAgent,
                                            modifier = Modifier.testTag("stop_agent_button"),
                                        ) {
                                            Icon(Icons.Rounded.Stop, contentDescription = "Stop agent", tint = RoseAlert)
                                        }
                                    } else {
                                        IconButton(
                                            onClick = onClearAgentPlan,
                                            modifier = Modifier.testTag("dismiss_agent_plan_button"),
                                        ) {
                                            Icon(Icons.Rounded.Close, contentDescription = "Dismiss plan", tint = TextMuted)
                                        }
                                    }
                                }
                                agentRunState.steps.forEach { step ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        when (step.status) {
                                            AgentStepStatus.RUNNING -> CircularProgressIndicator(
                                                modifier = Modifier.size(16.dp),
                                                strokeWidth = 2.dp,
                                                color = CyanBright,
                                            )
                                            AgentStepStatus.DONE -> Icon(
                                                Icons.Rounded.CheckCircle,
                                                contentDescription = null,
                                                tint = EmeraldLight,
                                                modifier = Modifier.size(16.dp),
                                            )
                                            AgentStepStatus.BLOCKED -> Icon(
                                                Icons.Rounded.Shield,
                                                contentDescription = null,
                                                tint = RoseAlert,
                                                modifier = Modifier.size(16.dp),
                                            )
                                            AgentStepStatus.FAILED -> Icon(
                                                Icons.Rounded.ErrorOutline,
                                                contentDescription = null,
                                                tint = RoseAlert,
                                                modifier = Modifier.size(16.dp),
                                            )
                                            AgentStepStatus.PENDING -> Icon(
                                                Icons.Rounded.Schedule,
                                                contentDescription = null,
                                                tint = TextMuted,
                                                modifier = Modifier.size(16.dp),
                                            )
                                        }
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = "${step.index}. ${step.title}",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = if (step.status == AgentStepStatus.PENDING) TextMuted else TextPrimary,
                                            )
                                            if (step.detail.isNotBlank() && step.status != AgentStepStatus.RUNNING) {
                                                Text(
                                                    text = step.detail,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = TextMuted,
                                                    maxLines = 1,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                item(key = "cursor_agent_card") {
                    val cursorBorder by animateColorAsState(
                        targetValue = if (orbRunning) CyanPrimary.copy(alpha = 0.65f) else BorderSubtle,
                        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                        label = "cursor_card_border",
                    )
                    val cursorContainer by animateColorAsState(
                        targetValue = if (orbRunning) CyanContainer else SurfaceCard,
                        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                        label = "cursor_card_container",
                    )
                    MacDiveSurfaceCard(
                        borderColor = cursorBorder,
                        containerColor = cursorContainer,
                        modifier = Modifier.fillMaxWidth().testTag("live_cursor_card"),
                    ) {
                        Column(
                            modifier = Modifier
                                .animateContentSize(spring(stiffness = Spring.StiffnessMediumLow))
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = if (orbRunning) "Live Cursor Active" else "Live Voice Cursor",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = if (orbRunning) CyanBright else TextPrimary,
                                    )
                                    Text(
                                        text = "Control any app by voice: tap buttons, type, scroll & speak back.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = TextSecondary,
                                    )
                                }
                                Spacer(modifier = Modifier.width(8.dp))
                                Button(
                                    onClick = onToggleOrb,
                                    shape = RoundedCornerShape(14.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = if (orbRunning) RoseAlert else CyanPrimary,
                                        contentColor = if (orbRunning) Color.White else ObsidianBg,
                                    ),
                                    modifier = Modifier.testTag("start_cursor_button"),
                                ) {
                                    Text(
                                        text = if (orbRunning) "Stop" else "Start",
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("perm_mic_chip")
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(if (micPermissionGranted) EmeraldGuard.copy(alpha = 0.14f) else AmberTorch.copy(alpha = 0.12f))
                                        .border(
                                            1.dp,
                                            if (micPermissionGranted) EmeraldGuard.copy(alpha = 0.4f) else AmberTorch.copy(alpha = 0.4f),
                                            RoundedCornerShape(12.dp),
                                        )
                                        .clickable(onClick = onRequestMic)
                                        .padding(horizontal = 8.dp, vertical = 8.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = if (micPermissionGranted) "Mic: ON" else "Allow Mic",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (micPermissionGranted) EmeraldLight else AmberTorch,
                                        maxLines = 1,
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("perm_overlay_chip")
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(if (hardware.canDrawOverlays) EmeraldGuard.copy(alpha = 0.14f) else AmberTorch.copy(alpha = 0.12f))
                                        .border(
                                            1.dp,
                                            if (hardware.canDrawOverlays) EmeraldGuard.copy(alpha = 0.4f) else AmberTorch.copy(alpha = 0.4f),
                                            RoundedCornerShape(12.dp),
                                        )
                                        .clickable(onClick = onOpenOverlaySettings)
                                        .padding(horizontal = 8.dp, vertical = 8.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = if (hardware.canDrawOverlays) "Overlay: ON" else "Overlay",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (hardware.canDrawOverlays) EmeraldLight else AmberTorch,
                                        maxLines = 1,
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("perm_control_chip")
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(if (accessibilityEnabled) EmeraldGuard.copy(alpha = 0.14f) else AmberTorch.copy(alpha = 0.12f))
                                        .border(
                                            1.dp,
                                            if (accessibilityEnabled) EmeraldGuard.copy(alpha = 0.4f) else AmberTorch.copy(alpha = 0.4f),
                                            RoundedCornerShape(12.dp),
                                        )
                                        .clickable(onClick = onOpenAccessibilitySettings)
                                        .padding(horizontal = 8.dp, vertical = 8.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = if (accessibilityEnabled) "Control: ON" else "Control",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (accessibilityEnabled) EmeraldLight else AmberTorch,
                                        maxLines = 1,
                                    )
                                }
                            }
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .testTag("scan_phone_map_button")
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable(enabled = !phoneMapSummary.isScanning, onClick = onScanPhoneMap),
                                shape = RoundedCornerShape(12.dp),
                                color = if (phoneMapSummary.totalApps > 0) EmeraldGuard.copy(alpha = 0.12f) else CyanPrimary.copy(alpha = 0.12f),
                                border = BorderStroke(
                                    1.dp,
                                    if (phoneMapSummary.totalApps > 0) EmeraldGuard.copy(alpha = 0.45f) else CyanPrimary.copy(alpha = 0.45f),
                                ),
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = if (phoneMapSummary.isScanning) "Scanning Home screens…" else "Phone App Map",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = TextPrimary,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                        Text(
                                            text = phoneMapSummary.statusText,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = if (phoneMapSummary.totalApps > 0) EmeraldLight else CyanBright,
                                            maxLines = 1,
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = if (phoneMapSummary.isScanning) "…" else if (phoneMapSummary.totalApps > 0) "Re-scan" else "Scan",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (phoneMapSummary.totalApps > 0) EmeraldLight else CyanBright,
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("home_toggle_cursor_bubble")
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(if (settings.cursorBubbleEnabled) CyanPrimary.copy(alpha = 0.16f) else SurfaceElevated)
                                        .border(
                                            1.dp,
                                            if (settings.cursorBubbleEnabled) CyanPrimary.copy(alpha = 0.55f) else BorderSubtle,
                                            RoundedCornerShape(12.dp),
                                        )
                                        .clickable { onToggleCursorBubble(!settings.cursorBubbleEnabled) }
                                        .padding(horizontal = 10.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = if (settings.cursorBubbleEnabled) "Cursor Text: ON" else "Cursor Text: OFF",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (settings.cursorBubbleEnabled) CyanBright else TextMuted,
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("home_toggle_continuous_listen")
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(if (settings.continuousListeningEnabled) CyanPrimary.copy(alpha = 0.16f) else SurfaceElevated)
                                        .border(
                                            1.dp,
                                            if (settings.continuousListeningEnabled) CyanPrimary.copy(alpha = 0.55f) else BorderSubtle,
                                            RoundedCornerShape(12.dp),
                                        )
                                        .clickable { onToggleContinuousListening(!settings.continuousListeningEnabled) }
                                        .padding(horizontal = 10.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = if (settings.continuousListeningEnabled) "Auto-Listen: ON" else "Auto-Listen: OFF",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (settings.continuousListeningEnabled) CyanBright else TextMuted,
                                    )
                                }
                            }
                        }
                    }
                }

                val notice = bannerMessage ?: voiceState.lastError
                if (!notice.isNullOrBlank()) {
                    item(key = "notice") {
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(onClick = onDismissBanner),
                            shape = RoundedCornerShape(16.dp),
                            color = RoseContainer,
                            border = BorderStroke(1.dp, RoseBorder),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(Icons.Rounded.Shield, contentDescription = null, tint = RoseLight, modifier = Modifier.size(16.dp))
                                Text(notice, style = MaterialTheme.typography.bodySmall, color = RoseLight, modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }

                if (nextTask != null) {
                    item(key = "next_task") {
                        MacDiveSurfaceCard(
                            onClick = onOpenTasks,
                            cornerRadius = 18.dp,
                            modifier = Modifier.fillMaxWidth().testTag("next_task_card"),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column {
                                    Text("Next scheduled task", style = MaterialTheme.typography.labelSmall, color = TextMuted)
                                    Text(
                                        "${nextTask.formattedTime} • ${nextTask.title}",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = TextPrimary,
                                    )
                                }
                                Text(
                                    text = nextTask.repeatMode,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = EmeraldLight,
                                )
                            }
                        }
                    }
                }

                item(key = "chips") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        quickPromptChips.forEach { chip ->
                            Box(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(SurfaceCard)
                                    .border(1.dp, BorderSubtle, CircleShape)
                                    .clickable { onQuickCommand(chip) }
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                            ) {
                                Text(chip, style = MaterialTheme.typography.labelMedium, color = TextSecondary)
                            }
                        }
                    }
                }

                item(key = "log_header") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Command Feed", style = MaterialTheme.typography.titleSmall, color = TextSecondary)
                        IconButton(
                            onClick = onClearLogs,
                            modifier = Modifier.testTag("clear_logs_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.DeleteSweep,
                                contentDescription = "Clear command feed",
                                tint = TextMuted,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }

                items(items = logs, key = { it.id }) { entry ->
                    CommandChatBubble(entry)
                }
            }

            // Bottom Pill Input Bar sitting cleanly above the non-overlapping floating nav dock
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 4.dp, top = 6.dp)
                    .clip(CircleShape)
                    .background(SurfaceElevated)
                    .border(1.dp, BorderStrong, CircleShape)
                    .padding(start = 16.dp, end = 6.dp, top = 5.dp, bottom = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(modifier = Modifier.weight(1f)) {
                    if (commandInput.isEmpty()) {
                        Text(
                            text = "Ask or command MACdive…",
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextMuted,
                        )
                    }
                    BasicTextField(
                        value = commandInput,
                        onValueChange = onCommandInputChange,
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = TextPrimary),
                        cursorBrush = SolidColor(CyanPrimary),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = { onSubmitCommand() }),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("command_input_field"),
                    )
                }
                Box(
                    modifier = Modifier
                        .testTag("send_command_button")
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(if (commandInput.isNotBlank()) CyanPrimary else CyanContainer)
                        .clickable(onClick = onSubmitCommand),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.Send,
                        contentDescription = "Send command",
                        tint = if (commandInput.isNotBlank()) ObsidianBg else CyanBright,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun QuickHardwareTile(
    icon: ImageVector,
    label: String,
    active: Boolean,
    activeColor: Color,
    onClick: () -> Unit,
    testTag: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier
            .testTag(testTag)
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(18.dp),
        color = if (active) activeColor.copy(alpha = 0.14f) else SurfaceCard,
        border = BorderStroke(1.dp, if (active) activeColor.copy(alpha = 0.45f) else BorderSubtle),
    ) {
        Column(
            modifier = Modifier.padding(vertical = 12.dp, horizontal = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (active) activeColor else TextSecondary,
                modifier = Modifier.size(19.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = if (active) activeColor else TextSecondary,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun CommandChatBubble(entry: CommandLogEntity) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (entry.isUser) Arrangement.End else Arrangement.Start,
    ) {
        val bg = when {
            entry.isBlocked -> RoseContainer
            entry.isUser -> CyanContainer
            else -> SurfaceCard
        }
        val border = when {
            entry.isBlocked -> RoseBorder
            entry.isUser -> CyanPrimary.copy(alpha = 0.40f)
            else -> BorderSubtle
        }
        val textColor = when {
            entry.isBlocked -> RoseLight
            else -> TextPrimary
        }

        Column(
            modifier = Modifier
                .widthIn(max = 320.dp)
                .clip(
                    RoundedCornerShape(
                        topStart = 18.dp,
                        topEnd = 18.dp,
                        bottomStart = if (entry.isUser) 18.dp else 6.dp,
                        bottomEnd = if (entry.isUser) 6.dp else 18.dp,
                    )
                )
                .background(bg)
                .border(
                    1.dp,
                    border,
                    RoundedCornerShape(
                        topStart = 18.dp,
                        topEnd = 18.dp,
                        bottomStart = if (entry.isUser) 18.dp else 6.dp,
                        bottomEnd = if (entry.isUser) 6.dp else 18.dp,
                    ),
                )
                .padding(horizontal = 13.dp, vertical = 10.dp),
        ) {
            if (!entry.isUser && !entry.actionLabel.isNullOrBlank()) {
                Text(
                    text = entry.actionLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (entry.isBlocked) RoseAlert else CyanBright,
                )
                Spacer(modifier = Modifier.height(2.dp))
            }
            Text(
                text = entry.text,
                style = MaterialTheme.typography.bodySmall,
                color = textColor,
            )
        }
    }
}
