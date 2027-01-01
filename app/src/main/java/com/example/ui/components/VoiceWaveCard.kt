package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PhoneInTalk
import androidx.compose.material.icons.rounded.SmartToy
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.ui.theme.AmberTint
import com.example.ui.theme.CreamSurfaceVariant
import com.example.ui.theme.ForestGreen
import com.example.ui.theme.ForestGreenMid
import com.example.ui.theme.MutedSlate
import com.example.ui.theme.PureCard
import com.example.ui.theme.SageBorder
import com.example.ui.theme.SageTint
import com.example.ui.theme.WarmAmber
import com.example.ui.theme.WarmBorder
import com.example.ui.theme.WarmCoral
import kotlin.math.abs
import kotlin.math.sin

enum class LiveSpeakerPhase(val badgeText: String) {
    CALLER("Caller speaking"),
    AI("Assistant speaking"),
    TAKEN_OVER("You are live"),
    IDLE("Listening")
}

fun resolveLiveSpeakerPhase(speakingState: String, isTakenOver: Boolean): LiveSpeakerPhase {
    if (isTakenOver) return LiveSpeakerPhase.TAKEN_OVER
    val lower = speakingState.lowercase()
    return when {
        lower.contains("caller") -> LiveSpeakerPhase.CALLER
        lower.contains("ai") || lower.contains("cloud ai") || lower.contains("responding") -> LiveSpeakerPhase.AI
        else -> LiveSpeakerPhase.IDLE
    }
}

/**
 * Calm Forest Green & Cream animated dual-speaker visualizer for the Live AI Call Sheet.
 */
@Composable
fun VoiceSpeakingCard(
    speakingState: String,
    isTakenOver: Boolean,
    isRecording: Boolean,
    realtimeConnected: Boolean,
    lastNudgeStatus: String?,
    modifier: Modifier = Modifier
) {
    val phase = resolveLiveSpeakerPhase(speakingState, isTakenOver)
    val targetAccent = when (phase) {
        LiveSpeakerPhase.CALLER -> WarmAmber
        LiveSpeakerPhase.AI -> ForestGreen
        LiveSpeakerPhase.TAKEN_OVER -> ForestGreenMid
        LiveSpeakerPhase.IDLE -> MutedSlate
    }
    val accent by animateColorAsState(
        targetValue = targetAccent,
        animationSpec = tween(durationMillis = 300, easing = FastOutSlowInEasing),
        label = "speaker_accent"
    )
    val containerColor = when (phase) {
        LiveSpeakerPhase.CALLER -> AmberTint.copy(alpha = 0.55f)
        LiveSpeakerPhase.AI, LiveSpeakerPhase.TAKEN_OVER -> SageTint
        LiveSpeakerPhase.IDLE -> CreamSurfaceVariant
    }
    val borderColor = when (phase) {
        LiveSpeakerPhase.CALLER -> WarmAmber.copy(alpha = 0.35f)
        LiveSpeakerPhase.AI, LiveSpeakerPhase.TAKEN_OVER -> SageBorder
        LiveSpeakerPhase.IDLE -> WarmBorder
    }
    val icon = when (phase) {
        LiveSpeakerPhase.CALLER -> Icons.Rounded.Person
        LiveSpeakerPhase.AI -> Icons.Rounded.SmartToy
        LiveSpeakerPhase.TAKEN_OVER -> Icons.Rounded.PhoneInTalk
        LiveSpeakerPhase.IDLE -> Icons.Rounded.GraphicEq
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("live_speaker_visualizer"),
        shape = RoundedCornerShape(20.dp),
        color = containerColor,
        border = BorderStroke(1.dp, borderColor)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    BreathingVoiceBadge(
                        icon = icon,
                        contentDescription = phase.badgeText,
                        active = phase != LiveSpeakerPhase.IDLE,
                        ringColor = accent,
                        circleColor = PureCard,
                        iconTint = accent,
                        size = 36.dp
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = phase.badgeText,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = accent,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = if (isRecording) "Recording active" else speakingState,
                            style = MaterialTheme.typography.labelSmall,
                            color = MutedSlate,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = PureCard,
                    border = BorderStroke(1.dp, WarmBorder),
                    modifier = Modifier.testTag("realtime_status_badge")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(if (realtimeConnected) ForestGreen else WarmCoral)
                        )
                        Text(
                            text = if (realtimeConnected) "Live" else "Sample",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (realtimeConnected) ForestGreen else MutedSlate,
                            maxLines = 1
                        )
                    }
                }
            }

            AnimatedSpeakerSpectrum(
                phase = phase,
                accent = accent,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(30.dp)
            )

            if (!lastNudgeStatus.isNullOrBlank()) {
                Text(
                    text = lastNudgeStatus,
                    style = MaterialTheme.typography.labelSmall,
                    color = MutedSlate,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("nudge_status_label")
                )
            }
            if (isRecording) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(WarmCoral)
                    )
                    Text(
                        text = "Audio saved privately on call end",
                        style = MaterialTheme.typography.labelSmall,
                        color = MutedSlate
                    )
                }
            }
        }
    }
}

@Composable
private fun AnimatedSpeakerSpectrum(
    phase: LiveSpeakerPhase,
    accent: Color,
    modifier: Modifier = Modifier
) {
    val speedMs = when (phase) {
        LiveSpeakerPhase.CALLER -> 760
        LiveSpeakerPhase.AI -> 1080
        LiveSpeakerPhase.TAKEN_OVER -> 1400
        LiveSpeakerPhase.IDLE -> 2200
    }
    val infinite = rememberInfiniteTransition(label = "spectrum")
    val progress by infinite.animateFloat(
        initialValue = 0f,
        targetValue = (Math.PI * 2).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = speedMs, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "spectrum_phase"
    )
    Canvas(modifier = modifier) {
        val barCount = 26
        val step = size.width / barCount
        val barW = (step * 0.52f).coerceAtLeast(3f)
        val centerIdx = (barCount - 1) / 2f
        for (i in 0 until barCount) {
            val distance = abs(i - centerIdx) / centerIdx
            val envelope = (1f - distance * 0.65f).coerceIn(0.28f, 1f)
            val wave = when (phase) {
                LiveSpeakerPhase.CALLER -> {
                    val primary = (sin(progress * 1.4f + i * 0.85f) + 1f) / 2f
                    val burst = (sin(progress * 0.7f - i * 0.35f) + 1f) / 2f
                    (0.24f + 0.76f * (primary * 0.65f + burst * 0.35f)) * envelope
                }
                LiveSpeakerPhase.AI -> {
                    val smooth = (sin(progress + i * 0.48f) + 1f) / 2f
                    (0.22f + 0.72f * smooth) * envelope
                }
                LiveSpeakerPhase.TAKEN_OVER -> {
                    val steady = (sin(progress + i * 0.30f) + 1f) / 2f
                    (0.25f + 0.45f * steady) * envelope
                }
                LiveSpeakerPhase.IDLE -> 0.16f + 0.08f * ((sin(progress + i * 0.4f) + 1f) / 2f)
            }
            val barH = (size.height * wave).coerceAtLeast(4f)
            val x = i * step + (step - barW) / 2f
            val y = (size.height - barH) / 2f
            drawRoundRect(
                color = accent.copy(alpha = (0.45f + 0.55f * envelope).coerceIn(0.35f, 1f)),
                topLeft = Offset(x, y),
                size = Size(barW, barH),
                cornerRadius = CornerRadius(barW / 2f, barW / 2f)
            )
        }
    }
}
