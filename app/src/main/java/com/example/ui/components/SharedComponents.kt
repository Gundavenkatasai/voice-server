package com.example.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.LocalShipping
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PhoneInTalk
import androidx.compose.material.icons.rounded.PriorityHigh
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material.icons.rounded.Work
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.model.BackendMode
import com.example.data.model.CallCategory
import com.example.data.model.SIMULATION_SCENARIOS
import com.example.data.model.Sentiment
import com.example.data.model.SimulationScenario
import com.example.data.model.UserRules
import com.example.data.model.VipContact
import com.example.data.telephony.MockCallServiceAdapter
import com.example.data.telephony.ScreeningDecision
import com.example.ui.theme.AmberTint
import com.example.ui.theme.CharcoalInk
import com.example.ui.theme.CoralDark
import com.example.ui.theme.CoralTint
import com.example.ui.theme.CreamCanvas
import com.example.ui.theme.CreamSurfaceVariant
import com.example.ui.theme.ForestGreen
import com.example.ui.theme.MutedSlate
import com.example.ui.theme.PureCard
import com.example.ui.theme.SageBorder
import com.example.ui.theme.SageTint
import com.example.ui.theme.SlateBlueInk
import com.example.ui.theme.SlateBlueTint
import com.example.ui.theme.WarmAmber
import com.example.ui.theme.WarmBorder
import com.example.ui.theme.WarmCoral
import com.example.ui.theme.WarmTaupeInk
import com.example.ui.theme.WarmTaupeTint
import kotlin.math.sin

data class CategoryVisual(
    val icon: ImageVector,
    val containerColor: Color,
    val contentColor: Color
)

@Composable
fun categoryVisual(category: CallCategory): CategoryVisual = when (category) {
    CallCategory.DELIVERY -> CategoryVisual(
        icon = Icons.Rounded.LocalShipping,
        containerColor = AmberTint,
        contentColor = WarmAmber
    )
    CallCategory.SPAM, CallCategory.SALES -> CategoryVisual(
        icon = Icons.Rounded.Warning,
        containerColor = CoralTint,
        contentColor = WarmCoral
    )
    CallCategory.IMPORTANT -> CategoryVisual(
        icon = Icons.Rounded.PriorityHigh,
        containerColor = SageTint,
        contentColor = ForestGreen
    )
    CallCategory.SAVED -> CategoryVisual(
        icon = Icons.Rounded.Star,
        containerColor = SageTint,
        contentColor = ForestGreen
    )
    CallCategory.WORK -> CategoryVisual(
        icon = Icons.Rounded.Work,
        containerColor = SlateBlueTint,
        contentColor = SlateBlueInk
    )
    CallCategory.PERSONAL -> CategoryVisual(
        icon = Icons.Rounded.Person,
        containerColor = WarmTaupeTint,
        contentColor = WarmTaupeInk
    )
    else -> CategoryVisual(
        icon = Icons.Rounded.Shield,
        containerColor = CreamSurfaceVariant,
        contentColor = MutedSlate
    )
}

@Composable
fun CategoryBadge(category: CallCategory, modifier: Modifier = Modifier) {
    val visual = categoryVisual(category)
    Surface(
        modifier = modifier,
        color = visual.containerColor,
        contentColor = visual.contentColor,
        shape = RoundedCornerShape(999.dp)
    ) {
        Text(
            text = category.label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun SentimentPill(sentiment: Sentiment, modifier: Modifier = Modifier) {
    val (bg, fg) = when (sentiment) {
        Sentiment.POSITIVE -> SageTint to ForestGreen
        Sentiment.URGENT -> AmberTint to WarmAmber
        Sentiment.SUSPICIOUS, Sentiment.NEGATIVE -> CoralTint to CoralDark
        Sentiment.NEUTRAL -> CreamSurfaceVariant to MutedSlate
    }
    Surface(modifier = modifier, color = bg, contentColor = fg, shape = RoundedCornerShape(999.dp)) {
        Text(
            text = sentiment.label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
        )
    }
}

/**
 * Only used inside the collapsed Developer Diagnostics modal — never shown on consumer screens.
 */
@Composable
fun BackendModeBadge(mode: BackendMode, modifier: Modifier = Modifier) {
    val isLive = mode is BackendMode.SupabaseLive
    val bg = if (isLive) SageTint else AmberTint
    val fg = if (isLive) ForestGreen else WarmAmber
    Surface(modifier = modifier, color = bg, contentColor = fg, shape = RoundedCornerShape(999.dp)) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(fg)
            )
            Text(
                text = if (isLive) "Cloud Connected" else "Local Mode",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

@Composable
fun AcousticWaveBars(
    active: Boolean,
    color: Color = ForestGreen,
    barCount: Int = 5,
    modifier: Modifier = Modifier
) {
    val infiniteTransition = rememberInfiniteTransition(label = "wave")
    val phase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = (Math.PI * 2).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1100, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "wave_phase"
    )
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val barWidth = (w / (barCount * 2f - 1f)).coerceAtLeast(3f)
        val gap = (w - barWidth * barCount) / (barCount - 1).coerceAtLeast(1)
        for (i in 0 until barCount) {
            val amplitude = if (active) {
                (0.32f + 0.62f * ((sin(phase + i * 0.9f) + 1f) / 2f))
            } else 0.25f
            val barH = (h * amplitude).coerceAtLeast(4f)
            val x = i * (barWidth + gap)
            val y = (h - barH) / 2f
            drawRoundRect(
                color = color,
                topLeft = Offset(x, y),
                size = Size(barWidth, barH),
                cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScenarioPickerSheet(
    rules: UserRules = UserRules(),
    vipContacts: List<VipContact> = emptyList(),
    onDismiss: () -> Unit,
    onSelectScenario: (SimulationScenario) -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var customName by remember { mutableStateOf("") }
    var customNumber by remember { mutableStateOf("+91 98765 43210") }
    var customLang by remember { mutableStateOf("en-IN") }
    val previewDecision = remember(customNumber, rules, vipContacts) {
        MockCallServiceAdapter().evaluateIncomingCall(
            callerNumber = customNumber,
            isSavedContact = vipContacts.any {
                val v = it.phone.filter { ch -> ch.isDigit() }
                val c = customNumber.filter { ch -> ch.isDigit() }
                v.length >= 7 && c.endsWith(v.takeLast(10))
            },
            rules = rules,
            vipContacts = vipContacts
        )
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = CreamCanvas
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp)
        ) {
            Text(
                text = "Try a Sample Call",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
                color = CharcoalInk
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Preview how your assistant greets, screens, and summarizes calls in Telugu, Hindi, or English.",
                style = MaterialTheme.typography.bodyMedium,
                color = MutedSlate
            )
            Spacer(modifier = Modifier.height(16.dp))
            SIMULATION_SCENARIOS.forEach { scenario ->
                val visual = categoryVisual(scenario.categoryHint)
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 5.dp)
                        .clip(RoundedCornerShape(20.dp))
                        .clickable { onSelectScenario(scenario) }
                        .testTag("scenario_${scenario.id}"),
                    color = PureCard,
                    border = BorderStroke(1.dp, WarmBorder),
                    shape = RoundedCornerShape(20.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .background(visual.containerColor),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = visual.icon,
                                contentDescription = scenario.categoryHint.label,
                                tint = visual.contentColor,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = scenario.title,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = CharcoalInk,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                CategoryBadge(scenario.categoryHint)
                            }
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = scenario.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = MutedSlate,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(SageTint),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PhoneInTalk,
                                contentDescription = "Start sample call",
                                tint = ForestGreen,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
            HorizontalDivider(color = WarmBorder)
            Spacer(modifier = Modifier.height(16.dp))

            Text(
                text = "Test a Specific Number",
                style = MaterialTheme.typography.titleMedium,
                color = CharcoalInk
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Check whether a contact, unknown caller, or emergency number rings directly.",
                style = MaterialTheme.typography.bodySmall,
                color = MutedSlate
            )
            Spacer(modifier = Modifier.height(10.dp))
            OutlinedTextField(
                value = customName,
                onValueChange = { customName = it },
                label = { Text("Name (optional)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = PureCard,
                    unfocusedContainerColor = PureCard,
                    focusedBorderColor = ForestGreen,
                    unfocusedBorderColor = WarmBorder
                )
            )
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedTextField(
                value = customNumber,
                onValueChange = { customNumber = it },
                label = { Text("Phone Number") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("custom_caller_number_input"),
                shape = RoundedCornerShape(14.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = PureCard,
                    unfocusedContainerColor = PureCard,
                    focusedBorderColor = ForestGreen,
                    unfocusedBorderColor = WarmBorder
                )
            )
            Spacer(modifier = Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("en-IN" to "English", "te-IN" to "Telugu", "hi-IN" to "Hindi").forEach { (code, label) ->
                    val selected = customLang == code
                    FilterChip(
                        selected = selected,
                        onClick = { customLang = code },
                        label = { Text(label) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = ForestGreen,
                            selectedLabelColor = Color.White,
                            containerColor = PureCard,
                            labelColor = CharcoalInk
                        ),
                        border = FilterChipDefaults.filterChipBorder(
                            enabled = true,
                            selected = selected,
                            borderColor = WarmBorder,
                            selectedBorderColor = ForestGreen
                        )
                    )
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            val isBypass = previewDecision is ScreeningDecision.AllowDirect
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("screening_decision_preview"),
                shape = RoundedCornerShape(14.dp),
                color = if (isBypass) SageTint else CoralTint,
                border = BorderStroke(1.dp, if (isBypass) SageBorder else WarmCoral.copy(alpha = 0.35f))
            ) {
                Text(
                    text = (if (isBypass) "Rings directly · " else "Screened by assistant · ") + previewDecision.reason,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (isBypass) ForestGreen else CoralDark,
                    modifier = Modifier.padding(12.dp)
                )
            }
            Spacer(modifier = Modifier.height(12.dp))
            Button(
                onClick = {
                    val number = customNumber.trim().ifBlank { "+91 98765 43210" }
                    onSelectScenario(
                        SimulationScenario(
                            id = "custom_${System.currentTimeMillis()}",
                            title = "Custom Call",
                            callerName = customName.trim().ifBlank { number },
                            callerNumber = number,
                            language = customLang,
                            categoryHint = CallCategory.UNKNOWN,
                            sampleLines = listOf(
                                "Hello, I am calling about an important update.",
                                "Can you ask them to call me back this evening?"
                            ),
                            description = "Custom caller preview"
                        )
                    )
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = ForestGreen,
                    contentColor = Color.White
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .testTag("start_custom_call_btn"),
                shape = RoundedCornerShape(14.dp)
            ) {
                Icon(Icons.Rounded.PhoneInTalk, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Start Sample Call")
            }
        }
    }
}

fun formatRelativeTime(timestampMs: Long): String {
    val diffMin = ((System.currentTimeMillis() - timestampMs) / 60_000L).coerceAtLeast(0L)
    return when {
        diffMin < 1 -> "Just now"
        diffMin < 60 -> "${diffMin}m ago"
        diffMin < 24 * 60 -> "${diffMin / 60}h ago"
        else -> "${diffMin / (24 * 60)}d ago"
    }
}
