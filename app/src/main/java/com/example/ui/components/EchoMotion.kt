package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.ui.theme.ForestGreen
import com.example.ui.theme.MutedSlate
import com.example.ui.theme.PureCard
import com.example.ui.theme.SageTint
import com.example.ui.theme.WarmBorder

/**
 * Spring press feedback (scales smoothly to 0.97f on press) for primary CTAs and call cards.
 */
fun Modifier.pressScale(interactionSource: InteractionSource, targetScale: Float = 0.97f): Modifier =
    composed {
        val isPressed by interactionSource.collectIsPressedAsState()
        val scale by animateFloatAsState(
            targetValue = if (isPressed) targetScale else 1f,
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioMediumBouncy,
                stiffness = Spring.StiffnessMediumLow
            ),
            label = "press_scale"
        )
        this.graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
    }

/**
 * Gentle breathing concentric pulse ring around the active AI voice icon.
 */
@Composable
fun BreathingVoiceBadge(
    icon: ImageVector,
    contentDescription: String,
    active: Boolean = true,
    ringColor: Color = ForestGreen,
    circleColor: Color = SageTint,
    iconTint: Color = ForestGreen,
    size: Dp = 64.dp,
    modifier: Modifier = Modifier
) {
    val infinite = rememberInfiniteTransition(label = "voice_breathe")
    val outerScale by infinite.animateFloat(
        initialValue = 1f,
        targetValue = if (active) 1.38f else 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1900, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "outer_scale"
    )
    val outerAlpha by infinite.animateFloat(
        initialValue = if (active) 0.24f else 0f,
        targetValue = 0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1900, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "outer_alpha"
    )
    val innerScale by infinite.animateFloat(
        initialValue = 1f,
        targetValue = if (active) 1.18f else 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1900, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "inner_scale"
    )

    Box(modifier = modifier.size(size * 1.4f), contentAlignment = Alignment.Center) {
        if (active) {
            Box(
                modifier = Modifier
                    .size(size)
                    .graphicsLayer {
                        scaleX = outerScale
                        scaleY = outerScale
                        alpha = outerAlpha
                    }
                    .clip(CircleShape)
                    .background(ringColor)
            )
            Box(
                modifier = Modifier
                    .size(size)
                    .graphicsLayer {
                        scaleX = innerScale
                        scaleY = innerScale
                        alpha = 0.14f
                    }
                    .clip(CircleShape)
                    .background(ringColor)
            )
        }
        Box(
            modifier = Modifier
                .size(size)
                .clip(CircleShape)
                .background(circleColor),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = iconTint,
                modifier = Modifier.size(size * 0.46f)
            )
        }
    }
}

/**
 * Subtle inline auto-save confirmation pill ("Saved ✓").
 */
@Composable
fun AutoSavedIndicator(
    visible: Boolean,
    label: String = "Saved",
    modifier: Modifier = Modifier
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(200)),
        exit = fadeOut(tween(240)),
        modifier = modifier
    ) {
        Surface(
            color = SageTint,
            shape = RoundedCornerShape(999.dp)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = null,
                    tint = ForestGreen,
                    modifier = Modifier.size(13.dp)
                )
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = ForestGreen
                )
            }
        }
    }
}

/**
 * Branded Forest Green switch colors matching UI.md v2.
 */
@Composable
fun echoSwitchColors() = SwitchDefaults.colors(
    checkedThumbColor = PureCard,
    checkedTrackColor = ForestGreen,
    checkedBorderColor = ForestGreen,
    uncheckedThumbColor = PureCard,
    uncheckedTrackColor = WarmBorder,
    uncheckedBorderColor = MutedSlate.copy(alpha = 0.25f)
)
