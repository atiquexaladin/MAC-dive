package com.example.ui.screens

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
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import com.example.data.HfModelItem
import com.example.data.local.MacDiveSettings
import com.example.data.local.ParserEngine
import com.example.ui.components.MacDiveSurfaceCard
import com.example.ui.components.StatusPillBadge
import com.example.ui.theme.AmberTorch
import com.example.ui.theme.BorderStrong
import com.example.ui.theme.BorderSubtle
import com.example.ui.theme.CyanBright
import com.example.ui.theme.CyanContainer
import com.example.ui.theme.CyanPrimary
import com.example.ui.theme.EmeraldGuard
import com.example.ui.theme.EmeraldLight
import com.example.ui.theme.ObsidianBg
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
    accessibilityEnabled: Boolean,
    hfQuery: String,
    hfModels: List<HfModelItem>,
    hfIsLive: Boolean,
    hfLoading: Boolean,
    hfError: String?,
    onSelectEngine: (ParserEngine) -> Unit,
    onHfQueryChange: (String) -> Unit,
    onSearchHf: (String) -> Unit,
    onOpenHfModel: (String) -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onOpenOverlaySettings: () -> Unit,
    bottomPadding: PaddingValues,
) {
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
                        "Active: ${settings.activeEngine.fullName}",
                        style = MaterialTheme.typography.bodySmall,
                        color = CyanBright,
                    )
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
                            label = "Launchable Apps Indexed",
                            value = "${hardware.installedAppCount} apps",
                            ok = hardware.installedAppCount > 0,
                        )
                        DiagnosticRow(
                            label = "Speech Recognizer",
                            value = if (hardware.speechAvailable) "Available" else "Missing",
                            ok = hardware.speechAvailable,
                        )
                        DiagnosticRow(
                            label = "On-Device Speech AI",
                            value = if (hardware.onDeviceSpeechAvailable) "Active (Offline)" else "Cloud Fallback",
                            ok = hardware.onDeviceSpeechAvailable,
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
                        "Search real GGUF models & check RAM fit. Tap any card to open on huggingface.co. Runtime local LLM binaries are not downloaded inside the app.",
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
                    onClick = { onOpenHfModel(model.id) },
                    modifier = Modifier.testTag("hf_model_${model.name}"),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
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
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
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
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text("Open Hub", style = MaterialTheme.typography.labelSmall, color = CyanBright)
                                Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = "Open Hugging Face model page", tint = CyanBright, modifier = Modifier.size(14.dp))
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
