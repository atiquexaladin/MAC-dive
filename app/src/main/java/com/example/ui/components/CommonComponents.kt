package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.MacDiveTab
import com.example.ui.theme.BorderStrong
import com.example.ui.theme.BorderSubtle
import com.example.ui.theme.CyanBright
import com.example.ui.theme.CyanContainer
import com.example.ui.theme.CyanGlow
import com.example.ui.theme.CyanOrbCore
import com.example.ui.theme.CyanPrimary
import com.example.ui.theme.EmeraldGuard
import com.example.ui.theme.NavInactive
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.SurfaceCard
import com.example.ui.theme.SurfaceNav
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import kotlin.math.sin

@Composable
fun MacDiveSurfaceCard(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 24.dp,
    borderColor: Color = BorderSubtle,
    containerColor: Color = SurfaceCard,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(cornerRadius)
    Surface(
        modifier = modifier
            .then(
                if (onClick != null) Modifier.clip(shape).clickable(onClick = onClick) else Modifier
            ),
        shape = shape,
        color = containerColor,
        border = BorderStroke(1.dp, borderColor),
    ) {
        Column(content = content)
    }
}

@Composable
fun MacDiveToggle(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    testTag: String? = null,
) {
    val trackColor by animateColorAsState(
        targetValue = if (checked) EmeraldGuard else Color(0xFF283244),
        animationSpec = tween(200),
        label = "toggle_track",
    )
    val thumbOffset by animateDpAsState(
        targetValue = if (checked) 18.dp else 0.dp,
        animationSpec = spring(dampingRatio = 0.7f, stiffness = 500f),
        label = "toggle_thumb",
    )

    Box(
        modifier = modifier
            .then(if (testTag != null) Modifier.testTag(testTag) else Modifier)
            .size(width = 48.dp, height = 48.dp)
            .clip(CircleShape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) { onCheckedChange(!checked) },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .width(42.dp)
                .height(24.dp)
                .clip(CircleShape)
                .background(trackColor)
                .padding(3.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            Box(
                modifier = Modifier
                    .offset(x = thumbOffset)
                    .size(18.dp)
                    .clip(CircleShape)
                    .background(Color.White),
            )
        }
    }
}

@Composable
fun VoiceOrbHero(
    isListening: Boolean,
    rmsNormalized: Float,
    partialText: String,
    guardPaused: Boolean,
    onMicClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val infinite = rememberInfiniteTransition(label = "orb_transition")
    val ringRotation by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = if (isListening) 8000 else 22000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "ring_rotation",
    )
    val pulse by infinite.animateFloat(
        initialValue = 0.92f,
        targetValue = 1.08f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = if (isListening) 900 else 2800, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "orb_pulse",
    )
    val wavePhase by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 6.28318f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 850, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "wave_phase",
    )
    val orbScale by animateFloatAsState(
        targetValue = if (isListening) 1.04f + (rmsNormalized * 0.08f) else 1f,
        animationSpec = spring(dampingRatio = 0.65f, stiffness = 400f),
        label = "orb_scale",
    )

    MacDiveSurfaceCard(
        modifier = modifier.fillMaxWidth(),
        borderColor = if (isListening) CyanPrimary.copy(alpha = 0.55f) else BorderSubtle,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 14.dp, horizontal = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier.size(116.dp),
                contentAlignment = Alignment.Center,
            ) {
                // Rotating dashed orbital sonar ring
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val strokeColor = if (isListening) CyanBright else CyanPrimary.copy(alpha = 0.52f)
                    rotate(ringRotation) {
                        drawCircle(
                            color = strokeColor,
                            radius = size.minDimension / 2f - 4.dp.toPx(),
                            style = Stroke(
                                width = 1.6.dp.toPx(),
                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(28f, 18f), 0f),
                            ),
                        )
                    }
                    rotate(-ringRotation * 0.6f) {
                        drawCircle(
                            color = CyanPrimary.copy(alpha = if (isListening) 0.35f else 0.16f),
                            radius = size.minDimension / 2f - 14.dp.toPx(),
                            style = Stroke(
                                width = 1.dp.toPx(),
                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 20f), 6f),
                            ),
                        )
                    }
                }

                // Ambient glowing aura
                Box(
                    modifier = Modifier
                        .size(82.dp)
                        .scale(pulse)
                        .blur(24.dp)
                        .clip(CircleShape)
                        .background(
                            Brush.radialGradient(
                                colors = listOf(
                                    CyanGlow.copy(alpha = if (isListening) 0.65f else 0.30f),
                                    Color.Transparent,
                                )
                            )
                        ),
                )

                // Interactive core mic button
                val coreBg by animateColorAsState(
                    targetValue = if (isListening) CyanPrimary else CyanOrbCore,
                    animationSpec = tween(220),
                    label = "core_bg",
                )
                val coreBorder by animateColorAsState(
                    targetValue = if (isListening) Color(0xFFE0F2FE) else CyanPrimary.copy(alpha = 0.72f),
                    animationSpec = tween(220),
                    label = "core_border",
                )
                val iconTint by animateColorAsState(
                    targetValue = if (isListening) ObsidianBg else CyanBright,
                    animationSpec = tween(220),
                    label = "icon_tint",
                )

                Box(
                    modifier = Modifier
                        .testTag("mic_orb_button")
                        .scale(orbScale)
                        .size(74.dp)
                        .clip(CircleShape)
                        .background(coreBg)
                        .border(1.5.dp, coreBorder, CircleShape)
                        .clickable(onClick = onMicClick),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Mic,
                        contentDescription = if (isListening) "Stop listening" else "Start voice command",
                        tint = iconTint,
                        modifier = Modifier.size(30.dp),
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // 12-bar live waveform driven by microphone RMS level
            Row(
                modifier = Modifier.height(26.dp),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                for (i in 0 until 12) {
                    val waveAmp = if (isListening) {
                        val s = (sin(wavePhase + i * 0.55f) + 1f) * 0.5f
                        6f + (s * 14f) + (rmsNormalized * 8f)
                    } else {
                        5f + (if (i % 3 == 0) 2f else 0f)
                    }
                    Box(
                        modifier = Modifier
                            .width(3.dp)
                            .height(waveAmp.coerceIn(4f, 26f).dp)
                            .clip(CircleShape)
                            .background(if (isListening) CyanBright else Color(0xFF334155)),
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = when {
                    guardPaused -> "Protected banking app open — mic paused"
                    isListening && partialText.isNotEmpty() -> "\"$partialText\""
                    isListening -> "Sun raha hoon… Hindi, Hinglish ya English mein bolo"
                    else -> "Ek baar mic tap karo — continuous baat sunega"
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (isListening) CyanBright else TextMuted,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            )
        }
    }
}

private fun tabIcon(tab: MacDiveTab, selected: Boolean): ImageVector = when (tab) {
    MacDiveTab.HOME -> if (selected) Icons.Rounded.Home else Icons.Outlined.Home
    MacDiveTab.TASKS -> if (selected) Icons.Rounded.Schedule else Icons.Outlined.Schedule
    MacDiveTab.MODELS -> if (selected) Icons.Rounded.AutoAwesome else Icons.Outlined.AutoAwesome
    MacDiveTab.PRIVACY -> if (selected) Icons.Rounded.Shield else Icons.Outlined.Shield
    MacDiveTab.SETTINGS -> if (selected) Icons.Rounded.Settings else Icons.Outlined.Settings
}

@Composable
fun MacDiveFloatingNavBar(
    currentTab: MacDiveTab,
    onSelect: (MacDiveTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 8.dp),
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(26.dp),
            color = SurfaceNav,
            border = BorderStroke(1.dp, BorderStrong),
            shadowElevation = 12.dp,
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MacDiveTab.entries.forEach { tab ->
                    val selected = tab == currentTab
                    val bgColor by animateColorAsState(
                        targetValue = if (selected) CyanContainer else Color.Transparent,
                        animationSpec = tween(180),
                        label = "nav_bg_${tab.route}",
                    )
                    val tint by animateColorAsState(
                        targetValue = if (selected) CyanPrimary else NavInactive,
                        animationSpec = tween(180),
                        label = "nav_tint_${tab.route}",
                    )
                    Column(
                        modifier = Modifier
                            .testTag("nav_${tab.route}")
                            .weight(1f)
                            .clip(RoundedCornerShape(18.dp))
                            .background(bgColor)
                            .clickable { onSelect(tab) }
                            .padding(vertical = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Icon(
                            imageVector = tabIcon(tab, selected),
                            contentDescription = tab.label,
                            tint = tint,
                            modifier = Modifier.size(20.dp),
                        )
                        Text(
                            text = tab.label,
                            fontSize = 10.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            color = tint,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun MacDiveNavigationRail(
    currentTab: MacDiveTab,
    onSelect: (MacDiveTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.padding(12.dp),
        shape = RoundedCornerShape(26.dp),
        color = SurfaceNav,
        border = BorderStroke(1.dp, BorderStrong),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            MacDiveTab.entries.forEach { tab ->
                val selected = tab == currentTab
                val bgColor = if (selected) CyanContainer else Color.Transparent
                val tint = if (selected) CyanPrimary else NavInactive
                Column(
                    modifier = Modifier
                        .testTag("rail_${tab.route}")
                        .width(68.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(bgColor)
                        .clickable { onSelect(tab) }
                        .padding(vertical = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        imageVector = tabIcon(tab, selected),
                        contentDescription = tab.label,
                        tint = tint,
                        modifier = Modifier.size(22.dp),
                    )
                    Text(
                        text = tab.label,
                        fontSize = 11.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        color = tint,
                    )
                }
            }
        }
    }
}

@Composable
fun StatusPillBadge(
    label: String,
    color: Color,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .clip(CircleShape)
            .background(color.copy(alpha = 0.14f))
            .border(1.dp, color.copy(alpha = 0.35f), CircleShape)
            .padding(horizontal = 8.dp, vertical = 2.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = color,
        )
    }
}

@Composable
fun MacDiveLogoTitle() {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = "MAC",
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
            color = CyanPrimary,
        )
        Text(
            text = "dive",
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Normal,
            color = TextPrimary,
        )
    }
}
