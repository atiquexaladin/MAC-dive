package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Mouse
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.core.DeviceHardwareSnapshot
import com.example.data.local.LlmProviderPreset
import com.example.data.local.MacDiveSettings
import com.example.data.local.VoiceLanguage
import com.example.ui.components.MacDiveSurfaceCard
import com.example.ui.components.MacDiveToggle
import com.example.ui.components.StatusPillBadge
import com.example.ui.theme.AmberTorch
import com.example.ui.theme.BorderSubtle
import com.example.ui.theme.CyanBright
import com.example.ui.theme.CyanContainer
import com.example.ui.theme.CyanPrimary
import com.example.ui.theme.EmeraldLight
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.RoseAlert
import com.example.ui.theme.SurfaceElevated
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    settings: MacDiveSettings,
    hardware: DeviceHardwareSnapshot,
    micPermissionGranted: Boolean,
    hindiTtsAvailable: Boolean,
    accessibilityEnabled: Boolean,
    onSelectLanguage: (VoiceLanguage) -> Unit,
    onToggleTts: (Boolean) -> Unit,
    onToggleCursorBubble: (Boolean) -> Unit,
    onToggleContinuousListening: (Boolean) -> Unit,
    onSpeechRateChange: (Float) -> Unit,
    onTestVoice: () -> Unit,
    onInstallHindiVoice: () -> Unit,
    onRequestMicPermission: () -> Unit,
    onOpenOverlaySettings: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onOpenDndSettings: () -> Unit,
    llmTestStatus: String?,
    onSaveLlmProvider: (LlmProviderPreset, String, String, String?) -> Unit,
    onTestLlmProvider: (LlmProviderPreset, String, String, String?) -> Unit,
    onClearHistory: () -> Unit,
    bottomPadding: PaddingValues,
) {
    var selectedProvider by remember(settings.llmProvider) { mutableStateOf(settings.llmProvider) }
    var baseUrlInput by remember(settings.llmProvider, settings.llmBaseUrl) {
        mutableStateOf(settings.llmBaseUrl.ifBlank { settings.llmProvider.defaultBaseUrl })
    }
    var modelIdInput by remember(settings.llmProvider, settings.llmModelId) {
        mutableStateOf(settings.llmModelId.ifBlank { settings.llmProvider.defaultModel })
    }
    var apiKeyInput by remember { mutableStateOf("") }
    val hasSavedKey = settings.encryptedApiKey.isNotBlank()

    LaunchedEffect(selectedProvider) {
        if (selectedProvider != settings.llmProvider) {
            baseUrlInput = selectedProvider.defaultBaseUrl
            modelIdInput = selectedProvider.defaultModel
        }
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
            verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(top = 10.dp, bottom = bottomPadding.calculateBottomPadding() + 16.dp),
        ) {
            item(key = "header") {
                Text("Settings", style = MaterialTheme.typography.headlineMedium, color = TextPrimary)
            }

            item(key = "language") {
                MacDiveSurfaceCard {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text("Voice Language", style = MaterialTheme.typography.titleSmall, color = TextSecondary)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            VoiceLanguage.entries.forEach { lang ->
                                val selected = settings.voiceLanguage == lang
                                Box(
                                    modifier = Modifier
                                        .testTag("lang_${lang.id}")
                                        .clip(CircleShape)
                                        .background(if (selected) CyanContainer else SurfaceElevated)
                                        .border(1.dp, if (selected) CyanPrimary else BorderSubtle, CircleShape)
                                        .clickable { onSelectLanguage(lang) }
                                        .padding(horizontal = 14.dp, vertical = 10.dp),
                                ) {
                                    Text(
                                        text = lang.label,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (selected) CyanBright else TextSecondary,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            item(key = "tts") {
                MacDiveSurfaceCard {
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
                                Icon(Icons.AutoMirrored.Rounded.VolumeUp, contentDescription = null, tint = CyanPrimary, modifier = Modifier.size(18.dp))
                                Text("Spoken Replies (TTS)", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                            }
                            MacDiveToggle(
                                checked = settings.ttsEnabled,
                                onCheckedChange = onToggleTts,
                                testTag = "toggle_tts",
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text("Speech Rate", style = MaterialTheme.typography.bodySmall, color = TextMuted)
                            Text("%.1fx".format(settings.speechRate), style = MaterialTheme.typography.labelSmall, color = CyanBright)
                        }
                        Slider(
                            value = settings.speechRate,
                            onValueChange = onSpeechRateChange,
                            valueRange = 0.7f..1.6f,
                            steps = 8,
                            colors = SliderDefaults.colors(
                                thumbColor = CyanPrimary,
                                activeTrackColor = CyanPrimary,
                                inactiveTrackColor = BorderSubtle,
                            ),
                            modifier = Modifier.testTag("speech_rate_slider"),
                        )
                        Button(
                            onClick = onTestVoice,
                            colors = ButtonDefaults.buttonColors(containerColor = CyanPrimary, contentColor = ObsidianBg),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth().testTag("test_tts_button"),
                        ) {
                            Text("Test Spoken Voice", fontWeight = FontWeight.Bold)
                        }
                        PermissionRow(
                            title = "Hindi / Hinglish voice pack (hi-IN)",
                            granted = hindiTtsAvailable,
                            onAction = onInstallHindiVoice,
                        )
                    }
                }
            }

            item(key = "cursor_handsfree") {
                MacDiveSurfaceCard {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(Icons.Rounded.Mouse, contentDescription = null, tint = CyanPrimary, modifier = Modifier.size(18.dp))
                            Text("Live Cursor & Hands-Free", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                                Text("Text bubble beside cursor", style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
                                Text(
                                    "Show action & spoken text pill next to the live pointer.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TextMuted,
                                )
                            }
                            MacDiveToggle(
                                checked = settings.cursorBubbleEnabled,
                                onCheckedChange = onToggleCursorBubble,
                                testTag = "toggle_cursor_bubble",
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                                Text("Continuous auto-listening", style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
                                Text(
                                    "Keep mic ready after each reply so you don't tap again.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TextMuted,
                                )
                            }
                            MacDiveToggle(
                                checked = settings.continuousListeningEnabled,
                                onCheckedChange = onToggleContinuousListening,
                                testTag = "toggle_continuous_listening",
                            )
                        }
                    }
                }
            }

            item(key = "ai_gateway") {
                MacDiveSurfaceCard {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(Icons.Rounded.Hub, contentDescription = null, tint = CyanPrimary, modifier = Modifier.size(18.dp))
                            Text("AI Agent Provider (OpenDroid Mode)", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                        }
                        Text(
                            "Keep On-Device (default, 0 keys) or connect your own Gemini, OpenAI, Groq, DeepSeek, OpenRouter, or local Ollama endpoint. Keys are encrypted via Android Keystore.",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextMuted,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            LlmProviderPreset.entries.forEach { preset ->
                                val active = selectedProvider == preset
                                Box(
                                    modifier = Modifier
                                        .testTag("provider_${preset.id}")
                                        .minimumInteractiveComponentSize()
                                        .clip(CircleShape)
                                        .background(if (active) CyanContainer else SurfaceElevated)
                                        .border(1.dp, if (active) CyanPrimary else BorderSubtle, CircleShape)
                                        .clickable {
                                            selectedProvider = preset
                                            baseUrlInput = preset.defaultBaseUrl
                                            modelIdInput = preset.defaultModel
                                            apiKeyInput = ""
                                        }
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                ) {
                                    Text(
                                        text = preset.label,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (active) CyanBright else TextSecondary,
                                    )
                                }
                            }
                        }
                        if (selectedProvider != LlmProviderPreset.LOCAL_ONLY) {
                            val fieldColors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = CyanPrimary,
                                unfocusedBorderColor = BorderSubtle,
                                focusedTextColor = TextPrimary,
                                unfocusedTextColor = TextPrimary,
                                focusedLabelColor = CyanBright,
                                unfocusedLabelColor = TextMuted,
                            )
                            OutlinedTextField(
                                value = baseUrlInput,
                                onValueChange = { baseUrlInput = it },
                                label = { Text("Base URL") },
                                singleLine = true,
                                colors = fieldColors,
                                modifier = Modifier.fillMaxWidth().testTag("llm_base_url_input"),
                            )
                            OutlinedTextField(
                                value = modelIdInput,
                                onValueChange = { modelIdInput = it },
                                label = { Text("Model ID") },
                                singleLine = true,
                                colors = fieldColors,
                                modifier = Modifier.fillMaxWidth().testTag("llm_model_id_input"),
                            )
                            if (selectedProvider.requiresApiKey) {
                                OutlinedTextField(
                                    value = apiKeyInput,
                                    onValueChange = { apiKeyInput = it },
                                    label = {
                                        Text(if (hasSavedKey && apiKeyInput.isBlank()) "API Key (saved — leave blank to keep)" else "API Key")
                                    },
                                    singleLine = true,
                                    visualTransformation = PasswordVisualTransformation(),
                                    colors = fieldColors,
                                    modifier = Modifier.fillMaxWidth().testTag("llm_api_key_input"),
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                OutlinedButton(
                                    onClick = {
                                        onTestLlmProvider(
                                            selectedProvider,
                                            baseUrlInput,
                                            modelIdInput,
                                            apiKeyInput.takeIf { it.isNotBlank() },
                                        )
                                    },
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.weight(1f).testTag("llm_test_button"),
                                ) {
                                    Text("Test", color = CyanBright)
                                }
                                Button(
                                    onClick = {
                                        val keyArg = if (apiKeyInput.isNotBlank()) apiKeyInput else if (selectedProvider == settings.llmProvider) null else ""
                                        onSaveLlmProvider(selectedProvider, baseUrlInput, modelIdInput, keyArg)
                                        apiKeyInput = ""
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = CyanPrimary, contentColor = ObsidianBg),
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.weight(1f).testTag("llm_save_button"),
                                ) {
                                    Text("Save", fontWeight = FontWeight.Bold)
                                }
                            }
                        } else if (settings.llmProvider != LlmProviderPreset.LOCAL_ONLY) {
                            Button(
                                onClick = { onSaveLlmProvider(LlmProviderPreset.LOCAL_ONLY, "", "", "") },
                                colors = ButtonDefaults.buttonColors(containerColor = CyanPrimary, contentColor = ObsidianBg),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth().testTag("llm_use_local_button"),
                            ) {
                                Text("Switch to On-Device Only", fontWeight = FontWeight.Bold)
                            }
                        }
                        if (!llmTestStatus.isNullOrBlank()) {
                            Text(
                                text = llmTestStatus,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (llmTestStatus.startsWith("Failed", ignoreCase = true)) RoseAlert else EmeraldLight,
                            )
                        }
                    }
                }
            }

            item(key = "permissions") {
                MacDiveSurfaceCard {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(Icons.Rounded.Security, contentDescription = null, tint = EmeraldLight, modifier = Modifier.size(18.dp))
                            Text("Hands-Free Setup & Permissions", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                        }
                        PermissionRow("Microphone (Voice input)", micPermissionGranted, onRequestMicPermission)
                        PermissionRow("Display over apps (Floating orb)", hardware.canDrawOverlays, onOpenOverlaySettings)
                        PermissionRow("Accessibility (Screenshot/Lock/Guard)", accessibilityEnabled, onOpenAccessibilitySettings)
                        PermissionRow("Do Not Disturb (Silent mode)", hardware.hasDndPolicyAccess, onOpenDndSettings)
                    }
                }
            }

            item(key = "about") {
                MacDiveSurfaceCard {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text("MACdive v1.0.0", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                        Text(
                            "All voice logs, scheduled tasks, banking app guard lists, and preferences stay strictly on this device.",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextMuted,
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        OutlinedButton(
                            onClick = onClearHistory,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth().testTag("settings_clear_logs_button"),
                        ) {
                            Icon(Icons.Rounded.DeleteOutline, contentDescription = null, tint = RoseAlert, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.size(6.dp))
                            Text("Clear Local Command History", color = RoseAlert)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PermissionRow(
    title: String,
    granted: Boolean,
    onAction: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onAction)
            .padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = MaterialTheme.typography.bodySmall, color = TextSecondary, modifier = Modifier.weight(1f))
        StatusPillBadge(
            label = if (granted) "GRANTED" else "ENABLE",
            color = if (granted) EmeraldLight else AmberTorch,
        )
    }
}
