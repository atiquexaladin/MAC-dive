package com.example.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.draw.rotate
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.DeviceHardwareSnapshot
import com.example.core.LocalLlmStatus
import com.example.data.DownloadProgress
import com.example.data.HfModelItem
import com.example.data.HfRepoFile
import com.example.data.HuggingFaceRepository
import com.example.data.InstalledLocalModel
import com.example.data.ModelRole
import com.example.data.RecommendedGgufModel
import com.example.data.local.ActionModePreset
import com.example.data.local.MacDiveSettings
import com.example.data.local.ParserEngine
import com.example.data.local.SttEnginePreset
import com.example.data.local.TtsEnginePreset
import com.example.ui.components.MacDiveSurfaceCard
import com.example.ui.components.StatusPillBadge
import com.example.ui.components.VoicePipelineCard
import com.example.voice.PipelineTiming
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
import com.example.ui.theme.SurfaceCard
import com.example.ui.theme.SurfaceElevated
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

private val hfPresetChips = listOf("Qwen", "Llama", "Gemma", "SmolLM", "Mistral")

@Composable
fun ModelsScreen(
    settings: MacDiveSettings,
    hardware: DeviceHardwareSnapshot,
    ttsReady: Boolean,
    hindiTtsAvailable: Boolean,
    accessibilityEnabled: Boolean,
    hfQuery: String,
    hfModels: List<HfModelItem>,
    hfIsLive: Boolean,
    hfLoading: Boolean,
    hfError: String?,
    installedModels: List<InstalledLocalModel>,
    llmStatus: LocalLlmStatus,
    freeStorageLabel: String,
    downloadProgress: DownloadProgress?,
    isImportingModel: Boolean,
    modelStatusMessage: String?,
    selectedRepoForFiles: HfModelItem?,
    repoFiles: List<HfRepoFile>,
    repoFilesLoading: Boolean,
    onSelectEngine: (ParserEngine) -> Unit,
    onHfQueryChange: (String) -> Unit,
    onSearchHf: (String) -> Unit,
    onOpenHfModel: (String) -> Unit,
    onImportLocalModel: () -> Unit,
    onOpenRepoFiles: (HfModelItem) -> Unit,
    onDismissRepoFiles: () -> Unit,
    onDownloadRepoFile: (String, HfRepoFile) -> Unit,
    onDownloadRecommended: (RecommendedGgufModel) -> Unit,
    onAssignTalkModel: (InstalledLocalModel) -> Unit,
    onAssignActionModel: (InstalledLocalModel) -> Unit,
    onClearTalkModel: () -> Unit,
    onClearActionModel: () -> Unit,
    onCancelDownload: () -> Unit,
    onSelectLocalModel: (String) -> Unit,
    onLoadLocalModel: (InstalledLocalModel) -> Unit,
    onUnloadLocalModel: () -> Unit,
    onDeleteLocalModel: (InstalledLocalModel) -> Unit,
    onClearModelStatus: () -> Unit,
    onInstallHindiVoice: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onOpenOverlaySettings: () -> Unit,
    lastPipelineTiming: PipelineTiming?,
    onSelectSttEngine: (SttEnginePreset) -> Unit,
    onSelectActionMode: (ActionModePreset) -> Unit,
    onSelectTtsEngine: (TtsEnginePreset) -> Unit,
    onOpenOnlineAiSettings: () -> Unit,
    bottomPadding: PaddingValues,
) {
    var selectedRecFilter by remember { mutableStateOf<ModelRole?>(null) }
    var showOfflineModels by remember { mutableStateOf(!com.example.core.RemoteLlmClient.isConfigured(settings)) }
    if (selectedRepoForFiles != null) {
        AlertDialog(
            onDismissRequest = onDismissRepoFiles,
            containerColor = SurfaceElevated,
            title = {
                Column {
                    Text(
                        text = selectedRepoForFiles.name,
                        style = MaterialTheme.typography.titleMedium,
                        color = TextPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "Pick a .gguf file to download locally",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextMuted,
                    )
                }
            },
            text = {
                if (repoFilesLoading) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 18.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(22.dp), color = CyanPrimary, strokeWidth = 2.dp)
                        Spacer(modifier = Modifier.size(10.dp))
                        Text("Fetching files from Hugging Face…", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                    }
                } else if (repoFiles.isEmpty()) {
                    Text(
                        "No direct .gguf files found in this repository. Try opening it on Hugging Face or importing manually.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary,
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(items = repoFiles, key = { it.fileName }) { file ->
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable { onDownloadRepoFile(selectedRepoForFiles.id, file) },
                                shape = RoundedCornerShape(12.dp),
                                color = SurfaceCard,
                                border = BorderStroke(1.dp, BorderSubtle),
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
                                            text = file.fileName,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = TextPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = "${file.formattedSize} • ${file.quantHint}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = TextMuted,
                                        )
                                    }
                                    Spacer(modifier = Modifier.size(8.dp))
                                    Icon(
                                        imageVector = Icons.Rounded.CloudDownload,
                                        contentDescription = "Download ${file.fileName}",
                                        tint = CyanPrimary,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { onOpenHfModel(selectedRepoForFiles.id) }) {
                    Text("Open Web", color = CyanBright)
                }
            },
            dismissButton = {
                TextButton(onClick = onDismissRepoFiles) {
                    Text("Close", color = TextSecondary)
                }
            },
        )
    }

    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 620.dp)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(top = 10.dp, bottom = bottomPadding.calculateBottomPadding() + 16.dp),
        ) {
            item(key = "header") {
                Column(modifier = Modifier.padding(bottom = 4.dp)) {
                    Text("Models & Hub", style = MaterialTheme.typography.headlineMedium, color = TextPrimary)
                    Text(
                        "Active: ${com.example.core.AutonomousAgent.activeBrainLabel(settings)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = CyanBright,
                    )
                }
            }

            item(key = "online_ai_shortcut") {
                val isOnlineActive = com.example.core.RemoteLlmClient.isConfigured(settings)
                val savedCount = com.example.data.local.LlmProviderPreset.entries.count {
                    it != com.example.data.local.LlmProviderPreset.LOCAL_ONLY && settings.hasSavedKeyFor(it)
                }
                val visionReady = isOnlineActive && accessibilityEnabled
                val onlineBorder by animateColorAsState(
                    targetValue = if (isOnlineActive) EmeraldGuard.copy(alpha = 0.65f) else CyanPrimary.copy(alpha = 0.5f),
                    animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                    label = "online_ai_border",
                )
                MacDiveSurfaceCard(
                    borderColor = onlineBorder,
                ) {
                    Column(
                        modifier = Modifier
                            .animateContentSize(
                                animationSpec = spring(
                                    dampingRatio = Spring.DampingRatioLowBouncy,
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
                            Text(
                                text = "Online AI Agent",
                                style = MaterialTheme.typography.titleSmall,
                                color = TextPrimary,
                                modifier = Modifier.weight(1f),
                            )
                            StatusPillBadge(
                                label = if (isOnlineActive) "ACTIVE" else if (savedCount > 0) "$savedCount SAVED" else "API KEY",
                                color = if (isOnlineActive) EmeraldLight else CyanBright,
                            )
                        }
                        Text(
                            text = if (isOnlineActive) {
                                "Sirf ${settings.llmProvider.label} (${com.example.core.RemoteLlmClient.effectiveModel(settings)}) chalega — no silent model switch. ${if (visionReady) "Live Screenshot Vision + Self-Planning ON." else "Live Vision ke liye Accessibility ON karein."}"
                            } else {
                                "Ek API key connect karein (Gemini, ChatGPT, Claude, Groq, etc.) — chat, multi-step planning, aur live screen vision sab online se auto-chalega."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary,
                        )
                        if (isOnlineActive) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                StatusPillBadge(
                                    label = if (visionReady) "VISION ON" else "VISION OFF",
                                    color = if (visionReady) EmeraldLight else AmberTorch,
                                )
                                StatusPillBadge(label = "SELF-PLAN", color = CyanBright)
                                StatusPillBadge(label = "EXACT MODEL", color = CyanBright)
                            }
                        }
                        Button(
                            onClick = onOpenOnlineAiSettings,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (isOnlineActive) EmeraldGuard else CyanPrimary,
                                contentColor = ObsidianBg,
                            ),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("open_online_ai_settings_button"),
                        ) {
                            Text(
                                text = if (isOnlineActive) "Switch / Manage Online AI" else "Connect Online AI (API Key)",
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }
            }

            item(key = "voice_pipeline_card") {
                VoicePipelineCard(
                    settings = settings,
                    lastTiming = lastPipelineTiming,
                    onSelectStt = onSelectSttEngine,
                    onSelectActionMode = onSelectActionMode,
                    onSelectTts = onSelectTtsEngine,
                    onOpenOnlineAiSettings = onOpenOnlineAiSettings,
                    onInstallOfflineVoice = onInstallHindiVoice,
                )
            }

            if (!modelStatusMessage.isNullOrBlank()) {
                item(key = "status_banner") {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .animateContentSize(spring(stiffness = Spring.StiffnessMediumLow)),
                        shape = RoundedCornerShape(14.dp),
                        color = CyanContainer,
                        border = BorderStroke(1.dp, CyanPrimary.copy(alpha = 0.5f)),
                    ) {
                        Row(
                            modifier = Modifier.padding(start = 14.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = modelStatusMessage,
                                style = MaterialTheme.typography.bodySmall,
                                color = CyanBright,
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(onClick = onClearModelStatus) {
                                Icon(Icons.Rounded.Close, contentDescription = "Dismiss", tint = CyanBright, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }

            if (downloadProgress != null) {
                item(key = "download_progress") {
                    MacDiveSurfaceCard(borderColor = CyanPrimary.copy(alpha = 0.65f)) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Downloading ${downloadProgress.fileName}",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = TextPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = downloadProgress.label,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = CyanBright,
                                    )
                                }
                                TextButton(onClick = onCancelDownload) {
                                    Text("Cancel", color = RoseAlert)
                                }
                            }
                            if (downloadProgress.percent >= 0) {
                                LinearProgressIndicator(
                                    progress = { downloadProgress.percent / 100f },
                                    modifier = Modifier.fillMaxWidth().height(6.dp).clip(CircleShape),
                                    color = CyanPrimary,
                                    trackColor = SurfaceElevated,
                                )
                            } else {
                                LinearProgressIndicator(
                                    modifier = Modifier.fillMaxWidth().height(6.dp).clip(CircleShape),
                                    color = CyanPrimary,
                                    trackColor = SurfaceElevated,
                                )
                            }
                        }
                    }
                }
            }

            item(key = "offline_models_toggle") {
                val chevronRotation by animateFloatAsState(
                    targetValue = if (showOfflineModels) 180f else 0f,
                    animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                    label = "offline_chevron",
                )
                val toggleBorder by animateColorAsState(
                    targetValue = if (showOfflineModels) CyanPrimary.copy(alpha = 0.45f) else BorderSubtle,
                    animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                    label = "offline_toggle_border",
                )
                MacDiveSurfaceCard(borderColor = toggleBorder) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("toggle_offline_models_btn")
                            .heightIn(min = 48.dp)
                            .clickable { showOfflineModels = !showOfflineModels }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .animateContentSize(spring(stiffness = Spring.StiffnessMediumLow)),
                        ) {
                            Text(
                                text = "Offline Local Models (Optional)",
                                style = MaterialTheme.typography.titleSmall,
                                color = TextPrimary,
                            )
                            Text(
                                text = if (showOfflineModels) "Tap to hide .gguf & Hugging Face tools" else "Only needed if you want offline AI without internet",
                                style = MaterialTheme.typography.labelSmall,
                                color = TextMuted,
                            )
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            StatusPillBadge(
                                label = if (showOfflineModels) "HIDE" else "SHOW",
                                color = if (showOfflineModels) CyanBright else TextSecondary,
                            )
                            Icon(
                                imageVector = Icons.Rounded.ExpandMore,
                                contentDescription = if (showOfflineModels) "Collapse offline models" else "Expand offline models",
                                tint = if (showOfflineModels) CyanBright else TextSecondary,
                                modifier = Modifier
                                    .size(20.dp)
                                    .rotate(chevronRotation),
                            )
                        }
                    }
                }
            }

            if (showOfflineModels) {
            item(key = "local_library") {
                MacDiveSurfaceCard(borderColor = if (installedModels.isNotEmpty()) EmeraldGuard.copy(alpha = 0.45f) else BorderSubtle) {
                    Column(
                        modifier = Modifier.padding(16.dp),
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
                                Icon(Icons.Rounded.FolderOpen, contentDescription = null, tint = CyanPrimary, modifier = Modifier.size(18.dp))
                                Text("Local GGUF Library", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                            }
                            if (freeStorageLabel.isNotBlank()) {
                                StatusPillBadge("$freeStorageLabel free", EmeraldLight)
                            }
                        }

                        Text(
                            "Powered by offline llama.cpp — UNLIMITED forever, zero daily quota, zero internet needed after downloading any Hinglish-ready .gguf model (try Qwen2.5 0.5B / 1.5B or Llama 3.2 1B).",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextMuted,
                        )

                        // Live llama.cpp runtime status pill
                        val (llmLabel, llmColor) = when (llmStatus) {
                            is LocalLlmStatus.Ready -> "ACTIVE: ${llmStatus.modelName}" to EmeraldLight
                            is LocalLlmStatus.Loading -> "Loading ${llmStatus.modelName}…" to CyanBright
                            is LocalLlmStatus.Generating -> "Thinking (${llmStatus.modelName})…" to CyanBright
                            is LocalLlmStatus.Error -> llmStatus.message to RoseAlert
                            LocalLlmStatus.Idle -> "Engine idle — tap Load AI on a .gguf model below" to TextSecondary
                        }
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            color = SurfaceElevated,
                            border = BorderStroke(1.dp, llmColor.copy(alpha = 0.45f)),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = llmLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = llmColor,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (llmStatus is LocalLlmStatus.Ready || llmStatus is LocalLlmStatus.Generating) {
                                    TextButton(onClick = onUnloadLocalModel) {
                                        Text("Unload", color = RoseAlert)
                                    }
                                }
                            }
                        }

                        Button(
                            onClick = onImportLocalModel,
                            enabled = !isImportingModel,
                            colors = ButtonDefaults.buttonColors(containerColor = CyanPrimary, contentColor = ObsidianBg),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("import_local_model_button"),
                        ) {
                            if (isImportingModel) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), color = ObsidianBg, strokeWidth = 2.dp)
                                Spacer(modifier = Modifier.size(8.dp))
                                Text("Importing…", fontWeight = FontWeight.Bold)
                            } else {
                                Icon(Icons.Rounded.FileUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.size(8.dp))
                                Text("Import .gguf / .bin File", fontWeight = FontWeight.Bold)
                            }
                        }

                        if (installedModels.isNotEmpty()) {
                            installedModels.forEach { model ->
                                val isLoaded = llmStatus is LocalLlmStatus.Ready && llmStatus.modelPath == model.path
                                val isLoadingThis = llmStatus is LocalLlmStatus.Loading && llmStatus.modelName == model.shortName
                                val issue = model.compatibilityIssue
                                Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(12.dp),
                                    color = when {
                                        isLoaded -> EmeraldGuard.copy(alpha = 0.14f)
                                        issue != null -> RoseAlert.copy(alpha = 0.10f)
                                        else -> SurfaceElevated
                                    },
                                    border = BorderStroke(
                                        1.dp,
                                        when {
                                            isLoaded -> EmeraldGuard.copy(alpha = 0.55f)
                                            issue != null -> RoseAlert.copy(alpha = 0.55f)
                                            else -> BorderSubtle
                                        },
                                    ),
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = model.shortName,
                                                    style = MaterialTheme.typography.labelLarge,
                                                    color = TextPrimary,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                                Row(
                                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                ) {
                                                    Text(model.formattedSize, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                                                    if (issue != null) {
                                                        Text("• Not standalone", style = MaterialTheme.typography.labelSmall, color = RoseAlert)
                                                    } else if (model.isGgufVerified) {
                                                        Text("• GGUF OK", style = MaterialTheme.typography.labelSmall, color = EmeraldLight)
                                                    }
                                                }
                                            }
                                            IconButton(onClick = { onDeleteLocalModel(model) }) {
                                                Icon(
                                                    imageVector = Icons.Rounded.DeleteOutline,
                                                    contentDescription = "Delete ${model.fileName}",
                                                    tint = RoseAlert,
                                                    modifier = Modifier.size(20.dp),
                                                )
                                            }
                                        }
                                        if (issue != null) {
                                            Text(
                                                text = issue,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = RoseAlert,
                                            )
                                        } else {
                                            val isTalkSlot = settings.talkLocalModelPath == model.path
                                            val isActionSlot = settings.actionLocalModelPath == model.path
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            ) {
                                                OutlinedButton(
                                                    onClick = { onAssignTalkModel(model) },
                                                    shape = RoundedCornerShape(10.dp),
                                                    border = BorderStroke(
                                                        1.dp,
                                                        if (isTalkSlot) EmeraldGuard else BorderStrong,
                                                    ),
                                                    colors = ButtonDefaults.outlinedButtonColors(
                                                        containerColor = if (isTalkSlot) EmeraldGuard.copy(alpha = 0.16f) else SurfaceCard,
                                                        contentColor = if (isTalkSlot) EmeraldLight else TextSecondary,
                                                    ),
                                                    modifier = Modifier
                                                        .weight(1f)
                                                        .heightIn(min = 48.dp)
                                                        .testTag("assign_talk_${model.fileName}"),
                                                ) {
                                                    Text(
                                                        text = if (isTalkSlot) "Talk ✓" else "Set Talk",
                                                        style = MaterialTheme.typography.labelMedium,
                                                        fontWeight = FontWeight.SemiBold,
                                                        maxLines = 1,
                                                    )
                                                }
                                                OutlinedButton(
                                                    onClick = { onAssignActionModel(model) },
                                                    shape = RoundedCornerShape(10.dp),
                                                    border = BorderStroke(
                                                        1.dp,
                                                        if (isActionSlot) CyanPrimary else BorderStrong,
                                                    ),
                                                    colors = ButtonDefaults.outlinedButtonColors(
                                                        containerColor = if (isActionSlot) CyanContainer else SurfaceCard,
                                                        contentColor = if (isActionSlot) CyanBright else TextSecondary,
                                                    ),
                                                    modifier = Modifier
                                                        .weight(1f)
                                                        .heightIn(min = 48.dp)
                                                        .testTag("assign_action_${model.fileName}"),
                                                ) {
                                                    Text(
                                                        text = if (isActionSlot) "Action ✓" else "Set Action",
                                                        style = MaterialTheme.typography.labelMedium,
                                                        fontWeight = FontWeight.SemiBold,
                                                        maxLines = 1,
                                                    )
                                                }
                                            }
                                        }
                                        Button(
                                            onClick = {
                                                if (issue != null) onDeleteLocalModel(model)
                                                else if (isLoaded) onUnloadLocalModel()
                                                else onLoadLocalModel(model)
                                            },
                                            enabled = !isLoadingThis,
                                            shape = RoundedCornerShape(10.dp),
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = when {
                                                    issue != null -> RoseAlert.copy(alpha = 0.2f)
                                                    isLoaded -> EmeraldGuard
                                                    else -> CyanContainer
                                                },
                                                contentColor = when {
                                                    issue != null -> RoseAlert
                                                    isLoaded -> ObsidianBg
                                                    else -> CyanBright
                                                },
                                            ),
                                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                                        ) {
                                            if (isLoadingThis) {
                                                CircularProgressIndicator(modifier = Modifier.size(16.dp), color = CyanBright, strokeWidth = 2.dp)
                                                Spacer(modifier = Modifier.size(8.dp))
                                                Text("Loading…")
                                            } else {
                                                Text(
                                                    text = when {
                                                        issue != null -> "Delete Incompatible File"
                                                        isLoaded -> "Active • Tap to Unload"
                                                        else -> "Load AI (Unlimited Offline)"
                                                    },
                                                    fontWeight = FontWeight.Bold,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        } else {
                            Text(
                                "No .gguf models downloaded yet — neeche se Talk aur Action models 1-tap mein download karein!",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondary,
                            )
                        }
                    }
                }
            }

            item(key = "dual_model_slots") {
                val talkModelName = installedModels.firstOrNull { it.path == settings.talkLocalModelPath }?.shortName
                    ?: settings.talkLocalModelPath.substringAfterLast('/').removeSuffix(".gguf").takeIf { it.isNotBlank() }
                val actionModelName = installedModels.firstOrNull { it.path == settings.actionLocalModelPath }?.shortName
                    ?: settings.actionLocalModelPath.substringAfterLast('/').removeSuffix(".gguf").takeIf { it.isNotBlank() }
                MacDiveSurfaceCard(borderColor = EmeraldGuard.copy(alpha = 0.45f)) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("Dual-Model Setup", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                            StatusPillBadge("AUTO SWAP", EmeraldLight)
                        }
                        Text(
                            "Baat karne (Hindi / Hinglish / English) ke liye alag aur phone control karne ke liye alag model select karein. RAM safe rakhne ke liye ek waqt mein ek model auto-swap hota hai.",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextMuted,
                        )
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            color = SurfaceElevated,
                            border = BorderStroke(1.dp, if (talkModelName != null) EmeraldGuard.copy(alpha = 0.5f) else BorderSubtle),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Talk Model (Hindi • Hinglish • Eng)", style = MaterialTheme.typography.labelSmall, color = EmeraldLight)
                                    Text(
                                        text = talkModelName ?: "Auto (same as Action / loaded model)",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (talkModelName != null) TextPrimary else TextMuted,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                if (talkModelName != null) {
                                    IconButton(onClick = onClearTalkModel) {
                                        Icon(Icons.Rounded.Close, contentDescription = "Clear Talk model", tint = TextSecondary, modifier = Modifier.size(18.dp))
                                    }
                                }
                            }
                        }
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            color = SurfaceElevated,
                            border = BorderStroke(1.dp, if (actionModelName != null) CyanPrimary.copy(alpha = 0.5f) else BorderSubtle),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Action Model (Phone Control • JSON)", style = MaterialTheme.typography.labelSmall, color = CyanBright)
                                    Text(
                                        text = actionModelName ?: "Auto (same as Talk / loaded model)",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (actionModelName != null) TextPrimary else TextMuted,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                if (actionModelName != null) {
                                    IconButton(onClick = onClearActionModel) {
                                        Icon(Icons.Rounded.Close, contentDescription = "Clear Action model", tint = TextSecondary, modifier = Modifier.size(18.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }

            item(key = "recommended_hinglish_models") {
                val filteredRecs = HuggingFaceRepository.recommendedMobileModels.filter {
                    selectedRecFilter == null || it.role == selectedRecFilter
                }
                MacDiveSurfaceCard(borderColor = CyanPrimary.copy(alpha = 0.55f)) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "Recommended Models",
                                style = MaterialTheme.typography.titleSmall,
                                color = TextPrimary,
                            )
                            StatusPillBadge("1-TAP GGUF", CyanBright)
                        }
                        Text(
                            "Sirf standalone Q4_K_M models (no LoRA / no 35B!). Talk (Hindi/English) aur Action (Control) ke liye alag-alag download kar sakte hain.",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextMuted,
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            listOf(
                                null to "All (${HuggingFaceRepository.recommendedMobileModels.size})",
                                ModelRole.TALK to "Talk (Hi/En)",
                                ModelRole.ACTION to "Action (Control)",
                            ).forEach { (role, label) ->
                                val selected = selectedRecFilter == role
                                Surface(
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .clickable { selectedRecFilter = role }
                                        .testTag("filter_rec_${role?.id ?: "ALL"}"),
                                    shape = RoundedCornerShape(12.dp),
                                    color = if (selected) CyanContainer else SurfaceElevated,
                                    border = BorderStroke(1.dp, if (selected) CyanPrimary else BorderSubtle),
                                ) {
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                                    ) {
                                        Text(
                                            text = label,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = if (selected) CyanBright else TextSecondary,
                                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                        )
                                    }
                                }
                            }
                        }
                        filteredRecs.forEach { rec ->
                            val alreadyInstalled = installedModels.firstOrNull {
                                it.fileName.equals(rec.fileName, ignoreCase = true)
                            }
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(12.dp),
                                color = SurfaceElevated,
                                border = BorderStroke(
                                    1.dp,
                                    if (alreadyInstalled != null) EmeraldGuard.copy(alpha = 0.55f) else BorderSubtle,
                                ),
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = rec.title,
                                            style = MaterialTheme.typography.titleSmall,
                                            color = TextPrimary,
                                            modifier = Modifier.weight(1f),
                                        )
                                        StatusPillBadge(
                                            rec.badge,
                                            when {
                                                alreadyInstalled != null -> EmeraldLight
                                                rec.role == ModelRole.TALK -> EmeraldLight
                                                else -> CyanBright
                                            },
                                        )
                                    }
                                    Text(
                                        text = "${rec.formattedSize} • ${rec.subtitle}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = TextSecondary,
                                    )
                                    Button(
                                        onClick = {
                                            if (alreadyInstalled != null) {
                                                if (rec.role == ModelRole.TALK) onAssignTalkModel(alreadyInstalled)
                                                else onAssignActionModel(alreadyInstalled)
                                                onLoadLocalModel(alreadyInstalled)
                                            } else {
                                                onDownloadRecommended(rec)
                                            }
                                        },
                                        enabled = downloadProgress == null || alreadyInstalled != null,
                                        shape = RoundedCornerShape(10.dp),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = if (alreadyInstalled != null) EmeraldGuard else CyanPrimary,
                                            contentColor = ObsidianBg,
                                        ),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 48.dp)
                                            .testTag("download_rec_${rec.id}"),
                                    ) {
                                        Icon(
                                            imageVector = if (alreadyInstalled != null) Icons.Rounded.CheckCircle else Icons.Rounded.CloudDownload,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp),
                                        )
                                        Spacer(modifier = Modifier.size(6.dp))
                                        Text(
                                            text = if (alreadyInstalled != null) {
                                                "Use as ${if (rec.role == ModelRole.TALK) "Talk" else "Action"} & Load"
                                            } else {
                                                "Download for ${if (rec.role == ModelRole.TALK) "Talk" else "Action"} (${rec.formattedSize})"
                                            },
                                            fontWeight = FontWeight.Bold,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            }

            item(key = "diagnostics") {
                MacDiveSurfaceCard {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(Icons.Rounded.Memory, contentDescription = null, tint = CyanPrimary, modifier = Modifier.size(18.dp))
                            Text("Live Device Diagnostics", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                        }
                        DiagnosticRow(
                            label = "System RAM",
                            value = if (hardware.totalRamGb > 0f) {
                                "%.1f GB total • %.1f GB free".format(hardware.totalRamGb, hardware.availableRamGb)
                            } else "Checking…",
                            ok = hardware.totalRamGb >= 3f,
                        )
                        DiagnosticRow(
                            label = "Hindi Voice (hi-IN TTS)",
                            value = if (hindiTtsAvailable) "Installed" else "Tap to install",
                            ok = hindiTtsAvailable,
                            onClick = onInstallHindiVoice,
                        )
                        DiagnosticRow(
                            label = "On-Device Speech AI",
                            value = if (hardware.onDeviceSpeechAvailable) "Ready (Hybrid)" else "Standard Voice",
                            ok = hardware.speechAvailable,
                        )
                        DiagnosticRow(
                            label = "Gemini Nano / AICore",
                            value = if (hardware.aiCoreInstalled) "Installed" else "Not on device",
                            ok = hardware.aiCoreInstalled,
                        )
                        DiagnosticRow(
                            label = "Text-to-Speech (TTS)",
                            value = if (ttsReady) "Ready" else "Initializing",
                            ok = ttsReady,
                        )
                        DiagnosticRow(
                            label = "Accessibility Guard",
                            value = if (accessibilityEnabled) "Connected" else "Tap to enable",
                            ok = accessibilityEnabled,
                            onClick = onOpenAccessibilitySettings,
                        )
                        DiagnosticRow(
                            label = "Floating Orb Overlay",
                            value = if (hardware.canDrawOverlays) "Granted" else "Tap to grant",
                            ok = hardware.canDrawOverlays,
                            onClick = onOpenOverlaySettings,
                        )
                    }
                }
            }

            if (showOfflineModels) {
            item(key = "active_label") {
                Text(
                    "Bundled Zero-Lag Engines",
                    style = MaterialTheme.typography.titleSmall,
                    color = TextSecondary,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }

            items(items = ParserEngine.entries, key = { it.id }) { engine ->
                val active = settings.activeEngine == engine
                MacDiveSurfaceCard(
                    borderColor = if (active) EmeraldGuard.copy(alpha = 0.65f) else BorderSubtle,
                    onClick = { onSelectEngine(engine) },
                    modifier = Modifier.testTag("engine_${engine.id}"),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(Icons.Rounded.Bolt, contentDescription = null, tint = if (active) EmeraldLight else CyanPrimary, modifier = Modifier.size(18.dp))
                                Text(engine.fullName, style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                            }
                            StatusPillBadge(if (active) "ACTIVE" else "READY", if (active) EmeraldLight else CyanBright)
                        }
                        Text(engine.description, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            StatusPillBadge(engine.latencyLabel, CyanBright)
                            StatusPillBadge(engine.recommendedRam, EmeraldLight)
                        }
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .clickable { onSelectEngine(engine) },
                            shape = RoundedCornerShape(14.dp),
                            color = if (active) EmeraldGuard else SurfaceElevated,
                        ) {
                            Row(
                                modifier = Modifier.padding(vertical = 12.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (active) {
                                    Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = ObsidianBg, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.size(6.dp))
                                }
                                Text(
                                    text = if (active) "Active Engine (0 MB • Offline)" else "Switch to ${engine.shortLabel}",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = if (active) ObsidianBg else CyanBright,
                                )
                            }
                        }
                    }
                }
            }

            item(key = "hf_header") {
                Column(
                    modifier = Modifier.padding(top = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Hugging Face GGUF Hub", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                        StatusPillBadge(
                            label = if (hfLoading) "SYNCING" else if (hfIsLive) "LIVE HUB" else "OFFLINE LIST",
                            color = if (hfLoading) CyanBright else if (hfIsLive) EmeraldLight else AmberTorch,
                        )
                    }
                    Text(
                        "Search Hugging Face GGUF repos, tap Download to pick a quant file (.gguf) directly onto your phone.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextMuted,
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(CircleShape)
                            .background(SurfaceElevated)
                            .border(1.dp, BorderStrong, CircleShape)
                            .padding(start = 16.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(modifier = Modifier.weight(1f)) {
                            if (hfQuery.isEmpty()) {
                                Text("Search GGUF (e.g. Qwen, Llama)…", style = MaterialTheme.typography.bodySmall, color = TextMuted)
                            }
                            BasicTextField(
                                value = hfQuery,
                                onValueChange = onHfQueryChange,
                                singleLine = true,
                                textStyle = MaterialTheme.typography.bodyMedium.copy(color = TextPrimary),
                                cursorBrush = SolidColor(CyanPrimary),
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                keyboardActions = KeyboardActions(onSearch = { onSearchHf(hfQuery) }),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("hf_search_input"),
                            )
                        }
                        Box(
                            modifier = Modifier
                                .testTag("hf_search_button")
                                .size(48.dp)
                                .clip(CircleShape)
                                .background(CyanPrimary)
                                .clickable { onSearchHf(hfQuery) },
                            contentAlignment = Alignment.Center,
                        ) {
                            if (hfLoading) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    color = ObsidianBg,
                                    strokeWidth = 2.dp,
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Rounded.Search,
                                    contentDescription = "Search Hugging Face",
                                    tint = ObsidianBg,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        hfPresetChips.forEach { preset ->
                            val selected = hfQuery.equals(preset, ignoreCase = true)
                            Box(
                                modifier = Modifier
                                    .testTag("hf_chip_${preset.lowercase()}")
                                    .heightIn(min = 48.dp)
                                    .clip(CircleShape)
                                    .background(if (selected) CyanContainer else SurfaceCard)
                                    .border(1.dp, if (selected) CyanPrimary else BorderSubtle, CircleShape)
                                    .clickable { onSearchHf(preset) }
                                    .padding(horizontal = 14.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = preset,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (selected) CyanBright else TextSecondary,
                                )
                            }
                        }
                    }

                    if (!hfError.isNullOrBlank()) {
                        Text(hfError, style = MaterialTheme.typography.bodySmall, color = AmberTorch)
                    }
                }
            }

            items(items = hfModels, key = { it.id }) { model ->
                val compatible = hardware.totalRamGb == 0f || hardware.totalRamGb >= model.minRamGb
                MacDiveSurfaceCard(
                    modifier = Modifier.testTag("hf_model_${model.name}"),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.Top,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = model.name,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = TextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "${model.author} • ${model.paramHint}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TextMuted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Spacer(modifier = Modifier.size(8.dp))
                            StatusPillBadge(
                                label = if (compatible) "RAM OK" else "${model.minRamGb.toInt()} GB+",
                                color = if (compatible) EmeraldLight else AmberTorch,
                            )
                        }

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (model.downloads > 0L) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Icon(Icons.Rounded.CloudDownload, contentDescription = null, tint = CyanBright, modifier = Modifier.size(14.dp))
                                    Text(model.formattedDownloads, style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                                }
                            }
                            if (model.likes > 0) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Icon(Icons.Rounded.FavoriteBorder, contentDescription = null, tint = TextMuted, modifier = Modifier.size(14.dp))
                                    Text("${model.likes}", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Button(
                                onClick = { onOpenRepoFiles(model) },
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = CyanPrimary, contentColor = ObsidianBg),
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                            ) {
                                Icon(Icons.Rounded.CloudDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.size(6.dp))
                                Text("Download", fontWeight = FontWeight.Bold)
                            }
                            OutlinedButton(
                                onClick = { onOpenHfModel(model.id) },
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, BorderStrong),
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) {
                                Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = "Open Hugging Face page", tint = CyanBright, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.size(4.dp))
                                Text("Web", color = CyanBright)
                            }
                        }
                    }
                }
            }
            }
        }
    }
}

@Composable
private fun DiagnosticRow(
    label: String,
    value: String,
    ok: Boolean,
    onClick: (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (onClick != null) Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick).padding(vertical = 4.dp)
                else Modifier.padding(vertical = 2.dp)
            ),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
        Surface(
            shape = RoundedCornerShape(8.dp),
            color = if (ok) EmeraldGuard.copy(alpha = 0.14f) else AmberTorch.copy(alpha = 0.14f),
            border = BorderStroke(1.dp, if (ok) EmeraldGuard.copy(alpha = 0.35f) else AmberTorch.copy(alpha = 0.35f)),
        ) {
            Text(
                text = value,
                style = MaterialTheme.typography.labelSmall,
                color = if (ok) EmeraldLight else AmberTorch,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            )
        }
    }
}
