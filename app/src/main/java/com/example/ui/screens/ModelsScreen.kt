package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.core.DeviceHardwareSnapshot
import com.example.data.local.MacDiveSettings
import com.example.data.local.ParserEngine
import com.example.ui.components.MacDiveSurfaceCard
import com.example.ui.components.StatusPillBadge
import com.example.ui.theme.AmberTorch
import com.example.ui.theme.BorderSubtle
import com.example.ui.theme.CyanBright
import com.example.ui.theme.CyanContainer
import com.example.ui.theme.CyanPrimary
import com.example.ui.theme.EmeraldGuard
import com.example.ui.theme.EmeraldLight
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.SurfaceElevated
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

private data class ReferenceModelSpec(
    val id: String,
    val name: String,
    val sizeLabel: String,
    val minRamGb: Float,
    val note: String,
)

private val openWeightCatalog = listOf(
    ReferenceModelSpec("smol", "SmolLM2 360M Instruct", "271 MB", 2f, "Ultra-lightweight"),
    ReferenceModelSpec("q05", "Qwen2.5 0.5B Instruct", "398 MB", 3f, "Fast • Hinglish"),
    ReferenceModelSpec("l32", "Llama 3.2 1B Instruct", "808 MB", 4f, "Meta open weights"),
    ReferenceModelSpec("q15", "Qwen2.5 1.5B Instruct", "1.12 GB", 4f, "Best balance"),
    ReferenceModelSpec("g22", "Gemma 2 2B Instruct", "1.71 GB", 6f, "Google open weights"),
)

@Composable
fun ModelsScreen(
    settings: MacDiveSettings,
    hardware: DeviceHardwareSnapshot,
    ttsReady: Boolean,
    accessibilityEnabled: Boolean,
    onSelectEngine: (ParserEngine) -> Unit,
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
                    Text("Models & Engines", style = MaterialTheme.typography.headlineMedium, color = TextPrimary)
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
                    "On-Device Command Engines",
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
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable { onSelectEngine(engine) },
                            shape = RoundedCornerShape(14.dp),
                            color = if (active) EmeraldGuard else SurfaceElevated,
                        ) {
                            Row(
                                modifier = Modifier.padding(vertical = 10.dp),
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

            item(key = "catalog_label") {
                Column(modifier = Modifier.padding(top = 8.dp)) {
                    Text("Open-Weight Compatibility Catalog", style = MaterialTheme.typography.titleSmall, color = TextSecondary)
                    Text(
                        "Hardware check against your phone's real RAM. On-device LLM execution is not bundled in this build.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextMuted,
                    )
                }
            }

            items(items = openWeightCatalog, key = { it.id }) { spec ->
                val compatible = hardware.totalRamGb == 0f || hardware.totalRamGb >= spec.minRamGb
                MacDiveSurfaceCard {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(spec.name, style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                            Text(
                                "${spec.sizeLabel} • ${spec.minRamGb.toInt()} GB RAM • ${spec.note}",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextMuted,
                            )
                        }
                        Spacer(modifier = Modifier.size(8.dp))
                        StatusPillBadge(
                            label = if (compatible) "RAM OK" else "${spec.minRamGb.toInt()} GB+",
                            color = if (compatible) EmeraldLight else AmberTorch,
                        )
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
                if (onClick != null) Modifier.clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick).padding(vertical = 4.dp)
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
