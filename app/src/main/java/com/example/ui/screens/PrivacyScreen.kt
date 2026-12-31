package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.local.MacDiveSettings
import com.example.data.local.ProtectedAppEntity
import com.example.ui.components.MacDiveSurfaceCard
import com.example.ui.components.MacDiveToggle
import com.example.ui.components.StatusPillBadge
import com.example.ui.theme.AmberTorch
import com.example.ui.theme.BorderSubtle
import com.example.ui.theme.CyanPrimary
import com.example.ui.theme.EmeraldGuard
import com.example.ui.theme.EmeraldLight
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.SurfaceCard
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

@Composable
fun PrivacyScreen(
    settings: MacDiveSettings,
    apps: List<ProtectedAppEntity>,
    searchQuery: String,
    accessibilityEnabled: Boolean,
    onSearchChange: (String) -> Unit,
    onToggleBankingGuard: (Boolean) -> Unit,
    onToggleRedact: (Boolean) -> Unit,
    onTogglePauseMic: (Boolean) -> Unit,
    onToggleHideOrb: (Boolean) -> Unit,
    onToggleConfirmRisky: (Boolean) -> Unit,
    onToggleAppProtected: (ProtectedAppEntity, Boolean) -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    bottomPadding: PaddingValues,
) {
    val filtered = apps.filter {
        searchQuery.isBlank() ||
            it.appName.contains(searchQuery, ignoreCase = true) ||
            it.category.contains(searchQuery, ignoreCase = true) ||
            it.packageName.contains(searchQuery, ignoreCase = true)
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
                Column(modifier = Modifier.padding(bottom = 2.dp)) {
                    Text("Privacy", style = MaterialTheme.typography.headlineMedium, color = TextPrimary)
                    Text("Auto-pause mic & orb on banking and UPI apps", style = MaterialTheme.typography.bodySmall, color = TextMuted)
                }
            }

            if (!accessibilityEnabled) {
                item(key = "access_banner") {
                    MacDiveSurfaceCard(
                        borderColor = AmberTorch.copy(alpha = 0.45f),
                        containerColor = AmberTorch.copy(alpha = 0.08f),
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(Icons.Rounded.Shield, contentDescription = null, tint = AmberTorch, modifier = Modifier.size(18.dp))
                                Text("Foreground app detection inactive", style = MaterialTheme.typography.titleSmall, color = AmberTorch)
                            }
                            Text(
                                "Enable MACdive Voice Control in Accessibility settings to auto-detect banking apps and unlock hands-free screenshot, home, back, and lock commands.",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondary,
                            )
                            Button(
                                onClick = onOpenAccessibilitySettings,
                                colors = ButtonDefaults.buttonColors(containerColor = CyanPrimary, contentColor = ObsidianBg),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.testTag("enable_accessibility_button"),
                            ) {
                                Text("Open Accessibility Settings", fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }

            item(key = "guard_toggles") {
                MacDiveSurfaceCard {
                    Column(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                    ) {
                        GuardToggleRow("Banking App Guard", settings.bankingGuardEnabled, onToggleBankingGuard, "toggle_banking_guard")
                        GuardToggleRow("Mask OTP, Card & Aadhaar", settings.redactSensitiveEnabled, onToggleRedact, "toggle_redact")
                        GuardToggleRow("Stop mic in protected apps", settings.pauseMicInProtected, onTogglePauseMic, "toggle_pause_mic")
                        GuardToggleRow("Hide orb in bank apps", settings.hideOrbInProtected, onToggleHideOrb, "toggle_hide_orb")
                        GuardToggleRow("Confirm calls, SMS & taps", settings.confirmRiskyActions, onToggleConfirmRisky, "toggle_confirm_risky", showDivider = false)
                    }
                }
            }

            item(key = "apps_header") {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "Protected Apps (${apps.count { it.isProtected }})",
                        style = MaterialTheme.typography.titleSmall,
                        color = TextSecondary,
                    )
                    StatusPillBadge(
                        if (accessibilityEnabled) "LIVE GUARD" else "RULE ONLY",
                        if (accessibilityEnabled) EmeraldLight else AmberTorch,
                    )
                }
            }

            item(key = "search") {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = SurfaceCard,
                    border = BorderStroke(1.dp, BorderSubtle),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(Icons.Rounded.Search, contentDescription = null, tint = TextMuted, modifier = Modifier.size(18.dp))
                        Box(modifier = Modifier.weight(1f)) {
                            if (searchQuery.isEmpty()) {
                                Text("Search banking, UPI, or wallet apps…", style = MaterialTheme.typography.bodySmall, color = TextMuted)
                            }
                            BasicTextField(
                                value = searchQuery,
                                onValueChange = onSearchChange,
                                singleLine = true,
                                textStyle = MaterialTheme.typography.bodySmall.copy(color = TextPrimary),
                                cursorBrush = SolidColor(CyanPrimary),
                                modifier = Modifier.fillMaxWidth().testTag("privacy_search_input"),
                            )
                        }
                    }
                }
            }

            items(items = filtered, key = { it.packageName }) { app ->
                MacDiveSurfaceCard(cornerRadius = 18.dp) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(app.appName, style = MaterialTheme.typography.titleSmall, color = TextPrimary, maxLines = 1)
                                StatusPillBadge(app.category, if (app.isProtected) EmeraldLight else TextMuted)
                            }
                            Text(
                                app.packageName,
                                style = MaterialTheme.typography.labelSmall,
                                color = TextMuted,
                                maxLines = 1,
                            )
                        }
                        MacDiveToggle(
                            checked = app.isProtected,
                            onCheckedChange = { onToggleAppProtected(app, it) },
                            testTag = "app_guard_${app.packageName}",
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun GuardToggleRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String,
    showDivider: Boolean = true,
) {
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, style = MaterialTheme.typography.bodyMedium, color = TextPrimary, modifier = Modifier.weight(1f))
            MacDiveToggle(checked = checked, onCheckedChange = onCheckedChange, testTag = testTag)
        }
        if (showDivider) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(BorderSubtle),
            )
        }
    }
}
