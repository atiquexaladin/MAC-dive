package com.example.ui.components

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.core.AutonomousAgent
import com.example.data.local.ActionModePreset
import com.example.data.local.LlmProviderPreset
import com.example.data.local.MacDiveSettings
import com.example.data.local.SttEnginePreset
import com.example.data.local.TtsEnginePreset
import com.example.ui.theme.AmberTorch
import com.example.ui.theme.BorderSubtle
import com.example.ui.theme.CyanBright
import com.example.ui.theme.CyanContainer
import com.example.ui.theme.CyanPrimary
import com.example.ui.theme.EmeraldGuard
import com.example.ui.theme.EmeraldLight
import com.example.ui.theme.SurfaceElevated
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.voice.PipelineTiming

/**
 * 4-Stage Fast Modular Voice Architecture Card:
 * Mic (Hinglish) -> STT (Voice -> Text) -> Brain LLM (Understand & Reply) -> Action Agent -> TTS (Spoken Output)
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VoicePipelineCard(
    settings: MacDiveSettings,
    lastTiming: PipelineTiming?,
    onSelectStt: (SttEnginePreset) -> Unit,
    onSelectActionMode: (ActionModePreset) -> Unit,
    onSelectTts: (TtsEnginePreset) -> Unit,
    onOpenOnlineAiSettings: () -> Unit,
    onInstallOfflineVoice: () -> Unit = {},
) {
    MacDiveSurfaceCard(borderColor = CyanPrimary.copy(alpha = 0.48f)) {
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
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.GraphicEq,
                        contentDescription = null,
                        tint = CyanBright,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = "Fast 4-Stage Voice Pipeline",
                        style = MaterialTheme.typography.titleSmall,
                        color = TextPrimary,
                    )
                }
                StatusPillBadge(label = "MODULAR", color = EmeraldLight)
            }

            Text(
                text = "Har kaam ke liye alag fast engine — voice → text, thinking LLM, phone cursor action, aur Hinglish voice output.",
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
            )

            // Stage 1: Speech-to-Text
            PipelineStageBlock(
                icon = Icons.Rounded.Mic,
                accent = EmeraldLight,
                stageTitle = "1. Speech → Text (ASR)",
                activeBadge = settings.sttEngine.speedBadge,
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    SttEnginePreset.entries.forEach { preset ->
                        val selected = settings.sttEngine == preset
                        val keyReady = preset.requiredKeyProvider == null ||
                            settings.hasSavedKeyFor(preset.requiredKeyProvider)
                        PipelineChip(
                            label = preset.label,
                            selected = selected,
                            readyDot = preset.requiredKeyProvider != null && keyReady,
                            accent = EmeraldLight,
                            tag = "stt_chip_${preset.id}",
                            onClick = { onSelectStt(preset) },
                        )
                    }
                }
                val reqProvider = settings.sttEngine.requiredKeyProvider
                if (reqProvider != null && !settings.hasSavedKeyFor(reqProvider)) {
                    Text(
                        text = "Tip: ${reqProvider.label} API key Settings mein lagayein — tab tak Android Live auto-use hoga.",
                        style = MaterialTheme.typography.labelSmall,
                        color = AmberTorch,
                    )
                }
            }

            PipelineArrow()

            // Stage 2: Brain LLM (Understand & Reply)
            PipelineStageBlock(
                icon = Icons.Rounded.Psychology,
                accent = CyanBright,
                stageTitle = "2. Brain LLM (Understand → Reply)",
                activeBadge = AutonomousAgent.activeBrainLabel(settings),
                onClickHeader = onOpenOnlineAiSettings,
            ) {
                Text(
                    text = "Tap to change online GPT (Gemini / ChatGPT / Claude / Groq / DeepSeek) or use Local Talk GGUF below.",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextMuted,
                )
            }

            PipelineArrow()

            // Stage 3: Action Agent (Cursor & Phone Control)
            PipelineStageBlock(
                icon = Icons.Rounded.Bolt,
                accent = CyanPrimary,
                stageTitle = "3. Action Agent (Phone Control)",
                activeBadge = settings.actionMode.speedBadge,
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    ActionModePreset.entries.forEach { mode ->
                        val selected = settings.actionMode == mode
                        PipelineChip(
                            label = mode.label,
                            selected = selected,
                            readyDot = mode == ActionModePreset.LOCAL_GGUF && settings.actionLocalModelPath.isNotBlank(),
                            accent = CyanPrimary,
                            tag = "action_mode_${mode.id}",
                            onClick = { onSelectActionMode(mode) },
                        )
                    }
                }
            }

            PipelineArrow()

            // Stage 4: Voice Output (TTS)
            PipelineStageBlock(
                icon = Icons.AutoMirrored.Rounded.VolumeUp,
                accent = EmeraldGuard,
                stageTitle = "4. Voice Output (Spoken Hinglish)",
                activeBadge = settings.ttsEngine.speedBadge,
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    TtsEnginePreset.entries.forEach { preset ->
                        val selected = settings.ttsEngine == preset
                        val ready = when (preset) {
                            TtsEnginePreset.GEMINI_MALE_TTS -> settings.hasSavedKeyFor(LlmProviderPreset.GEMINI)
                            TtsEnginePreset.OPENAI_TTS -> settings.hasSavedKeyFor(LlmProviderPreset.OPENAI)
                            else -> false
                        }
                        PipelineChip(
                            label = preset.label,
                            selected = selected,
                            readyDot = ready,
                            accent = EmeraldLight,
                            tag = "tts_chip_${preset.id}",
                            onClick = { onSelectTts(preset) },
                        )
                    }
                }
                if (settings.ttsEngine.subtitle.isNotBlank()) {
                    Text(
                        text = settings.ttsEngine.subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = TextMuted,
                    )
                }
                when (settings.ttsEngine) {
                    TtsEnginePreset.GEMINI_MALE_TTS -> {
                        if (!settings.hasSavedKeyFor(LlmProviderPreset.GEMINI)) {
                            Text(
                                text = "Tip: Gemini API key Settings mein save karein — tab tak offline deep male voice use hogi.",
                                style = MaterialTheme.typography.labelSmall,
                                color = AmberTorch,
                            )
                        }
                    }
                    TtsEnginePreset.OPENAI_TTS -> {
                        if (!settings.hasSavedKeyFor(LlmProviderPreset.OPENAI)) {
                            Text(
                                text = "Tip: ChatGPT (OpenAI) API key Settings mein save karein — tab tak offline deep male voice use hogi.",
                                style = MaterialTheme.typography.labelSmall,
                                color = AmberTorch,
                            )
                        }
                    }
                    TtsEnginePreset.LOCAL_MALE_JARVIS -> {
                        Row(
                            modifier = Modifier
                                .testTag("download_offline_male_voice_btn")
                                .minimumInteractiveComponentSize()
                                .clip(RoundedCornerShape(10.dp))
                                .background(CyanContainer)
                                .border(1.dp, EmeraldLight.copy(alpha = 0.6f), RoundedCornerShape(10.dp))
                                .clickable { onInstallOfflineVoice() }
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.VolumeUp,
                                contentDescription = "Download offline male voice pack",
                                tint = EmeraldLight,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = "Download Offline Male Voice Pack",
                                style = MaterialTheme.typography.labelSmall,
                                color = EmeraldLight,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                        Text(
                            text = "Note: Android ka official offline hi-IN/en-IN voice pack download hota hai; deep male pitch tuning auto-apply hoti hai.",
                            style = MaterialTheme.typography.labelSmall,
                            color = TextMuted,
                        )
                    }
                    else -> Unit
                }
            }

            if (lastTiming != null && (lastTiming.sttMs > 0L || lastTiming.thinkMs > 0L)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(SurfaceElevated)
                        .border(1.dp, EmeraldGuard.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Speed,
                            contentDescription = "Pipeline latency",
                            tint = EmeraldLight,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = buildString {
                                if (lastTiming.sttMs > 0L) append("STT ${lastTiming.sttMs}ms  •  ")
                                append("Brain ${lastTiming.thinkMs}ms")
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = TextPrimary,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    val totalSec = "%.1fs".format(lastTiming.totalMs / 1000f)
                    Text(
                        text = "Total $totalSec",
                        style = MaterialTheme.typography.labelSmall,
                        color = EmeraldLight,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
    }
}

@Composable
private fun PipelineStageBlock(
    icon: ImageVector,
    accent: Color,
    stageTitle: String,
    activeBadge: String,
    onClickHeader: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(SurfaceElevated)
            .border(1.dp, accent.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
            .let { mod ->
                if (onClickHeader != null) mod.clickable { onClickHeader() } else mod
            }
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.weight(1f),
            ) {
                Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(16.dp))
                Text(
                    text = stageTitle,
                    style = MaterialTheme.typography.labelMedium,
                    color = TextPrimary,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            StatusPillBadge(label = activeBadge.take(20), color = accent)
        }
        content()
    }
}

@Composable
private fun PipelineArrow() {
    Box(
        modifier = Modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Rounded.ArrowDownward,
            contentDescription = null,
            tint = TextMuted,
            modifier = Modifier.size(16.dp),
        )
    }
}

@Composable
private fun PipelineChip(
    label: String,
    selected: Boolean,
    readyDot: Boolean,
    accent: Color,
    tag: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .testTag(tag)
            .minimumInteractiveComponentSize()
            .clip(CircleShape)
            .background(if (selected) CyanContainer else Color.Transparent)
            .border(
                1.dp,
                when {
                    selected -> accent
                    readyDot -> EmeraldLight.copy(alpha = 0.65f)
                    else -> BorderSubtle
                },
                CircleShape,
            )
            .clickable { onClick() }
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (readyDot) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(EmeraldLight),
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = if (selected) accent else TextSecondary,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
        )
    }
}
