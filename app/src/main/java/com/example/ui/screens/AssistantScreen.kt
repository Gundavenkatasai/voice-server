package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForwardIos
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.PhoneInTalk
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.model.SUPPORTED_LANGUAGES
import com.example.data.model.UserRules
import com.example.data.model.VOICE_OPTIONS
import com.example.ui.EchoUiState
import com.example.ui.components.AutoSavedIndicator
import com.example.ui.components.BreathingVoiceBadge
import com.example.ui.components.pressScale
import com.example.ui.theme.CharcoalInk
import com.example.ui.theme.CreamCanvas
import com.example.ui.theme.ForestGreen
import com.example.ui.theme.ForestGreenMid
import com.example.ui.theme.MutedSlate
import com.example.ui.theme.PureCard
import com.example.ui.theme.SageTint
import com.example.ui.theme.SubtleInk
import com.example.ui.theme.WarmBorder
import com.example.ui.theme.scriptFontFamily
import kotlinx.coroutines.delay

/**
 * Assistant Tab (UI.md v2) — replaces the cluttered QA Live tab.
 * Features a sleek Forest Green hero voice card with breathing pulse, Play Greeting,
 * a subtle "Try a Sample Call" button opening a bottom sheet, language pills,
 * voice selector, and auto-saving custom instructions.
 */
@Composable
fun AssistantScreen(
    state: EchoUiState,
    onSelectVoice: (String) -> Unit,
    onPreviewVoice: (String) -> Unit,
    onToggleLanguage: (String) -> Unit,
    onUpdateRules: ((UserRules) -> UserRules) -> Unit,
    onOpenSampleCallSheet: () -> Unit,
    onOpenAskAiCall: () -> Unit,
    modifier: Modifier = Modifier
) {
    val activeVoice = remember(state.profile.voiceId) {
        VOICE_OPTIONS.firstOrNull { it.id == state.profile.voiceId } ?: VOICE_OPTIONS.first()
    }
    val languageSummary = remember(state.profile.preferredLanguages) {
        state.profile.preferredLanguages.mapNotNull { code ->
            SUPPORTED_LANGUAGES.firstOrNull { it.code == code }?.label?.substringBefore(" ")
        }.ifEmpty { listOf("English") }.joinToString(" · ")
    }

    // Auto-save custom instructions with subtle inline "Saved ✓" indicator
    var draftInstructions by remember { mutableStateOf(state.rules.customInstructions) }
    var showSavedBadge by remember { mutableStateOf(false) }

    LaunchedEffect(state.rules.customInstructions) {
        if (state.rules.customInstructions != draftInstructions && draftInstructions.isBlank()) {
            draftInstructions = state.rules.customInstructions
        }
    }

    LaunchedEffect(draftInstructions) {
        if (draftInstructions.trim() == state.rules.customInstructions.trim()) return@LaunchedEffect
        showSavedBadge = false
        delay(650L)
        onUpdateRules { it.copy(customInstructions = draftInstructions.trim()) }
        showSavedBadge = true
        delay(2000L)
        showSavedBadge = false
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(CreamCanvas),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        // Screen Title
        item {
            Column {
                Text(
                    text = "Assistant",
                    style = MaterialTheme.typography.headlineMedium,
                    color = CharcoalInk
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "Your voice, languages, and answering style.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MutedSlate
                )
            }
        }

        // Hero Forest Green Voice Card with breathing pulse ring
        item {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("assistant_hero_card"),
                shape = RoundedCornerShape(24.dp),
                color = ForestGreen,
                shadowElevation = 4.dp
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(22.dp),
                    verticalArrangement = Arrangement.spacedBy(18.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        BreathingVoiceBadge(
                            icon = Icons.Rounded.GraphicEq,
                            contentDescription = "${activeVoice.name} voice active",
                            active = state.rules.aiScreeningEnabled,
                            ringColor = CreamCanvas,
                            circleColor = ForestGreenMid,
                            iconTint = CreamCanvas,
                            size = 56.dp
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = activeVoice.name,
                                style = MaterialTheme.typography.headlineSmall,
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = languageSummary,
                                style = MaterialTheme.typography.bodyMedium,
                                color = CreamCanvas.copy(alpha = 0.82f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = activeVoice.style,
                                style = MaterialTheme.typography.bodySmall,
                                color = CreamCanvas.copy(alpha = 0.68f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        val playInteraction = remember { MutableInteractionSource() }
                        Button(
                            onClick = { onPreviewVoice(activeVoice.id) },
                            interactionSource = playInteraction,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = CreamCanvas,
                                contentColor = ForestGreen
                            ),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .pressScale(playInteraction, 0.97f)
                                .testTag("assistant_play_greeting_btn")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PlayArrow,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Play Greeting", maxLines = 1)
                        }

                        val sampleInteraction = remember { MutableInteractionSource() }
                        Surface(
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .pressScale(sampleInteraction, 0.97f)
                                .clip(RoundedCornerShape(14.dp))
                                .clickable(
                                    interactionSource = sampleInteraction,
                                    indication = ripple(color = Color.White),
                                    onClick = onOpenSampleCallSheet
                                )
                                .testTag("open_scenario_picker_btn"),
                            shape = RoundedCornerShape(14.dp),
                            color = Color.White.copy(alpha = 0.14f),
                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.28f))
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(horizontal = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.PhoneInTalk,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "Sample Call",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = Color.White,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            }
        }

        // Outbound "Ask AI to Call" Action Card
        item {
            val outboundInteraction = remember { MutableInteractionSource() }
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .pressScale(outboundInteraction, 0.98f)
                    .clip(RoundedCornerShape(20.dp))
                    .clickable(
                        interactionSource = outboundInteraction,
                        indication = ripple(),
                        onClick = onOpenAskAiCall
                    )
                    .testTag("assistant_ask_ai_call_card"),
                shape = RoundedCornerShape(20.dp),
                color = PureCard,
                border = BorderStroke(1.dp, WarmBorder),
                shadowElevation = 2.dp
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(SageTint),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Call,
                            contentDescription = "Ask AI to Call",
                            tint = ForestGreen,
                            modifier = Modifier.size(21.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Ask AI to Call",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = CharcoalInk
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "Give a short task and follow the live transcript.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MutedSlate
                        )
                    }
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowForwardIos,
                        contentDescription = "Open Ask AI to Call",
                        tint = SubtleInk,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }

        // Auto-saving Custom Instructions Card
        item {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                color = PureCard,
                border = BorderStroke(1.dp, WarmBorder),
                shadowElevation = 2.dp
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "How should EchoAssist answer for you?",
                            style = MaterialTheme.typography.titleMedium,
                            color = CharcoalInk,
                            modifier = Modifier.weight(1f)
                        )
                        AutoSavedIndicator(visible = showSavedBadge)
                    }
                    OutlinedTextField(
                        value = draftInstructions,
                        onValueChange = { draftInstructions = it },
                        placeholder = {
                            Text(
                                text = "e.g., I'm in class 9–4. Ask callers to message on WhatsApp unless urgent.",
                                color = SubtleInk
                            )
                        },
                        minLines = 3,
                        maxLines = 5,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("assistant_instructions_input"),
                        shape = RoundedCornerShape(14.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = CreamCanvas,
                            unfocusedContainerColor = CreamCanvas,
                            focusedBorderColor = ForestGreen,
                            unfocusedBorderColor = WarmBorder,
                            cursorColor = ForestGreen
                        )
                    )
                    Text(
                        text = "Changes save automatically.",
                        style = MaterialTheme.typography.bodySmall,
                        color = SubtleInk
                    )
                }
            }
        }

        // Quick Language Pills
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Spoken Languages",
                    style = MaterialTheme.typography.titleMedium,
                    color = CharcoalInk
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    SUPPORTED_LANGUAGES.forEach { lang ->
                        val selected = lang.code in state.profile.preferredLanguages
                        val interaction = remember { MutableInteractionSource() }
                        Surface(
                            modifier = Modifier
                                .weight(1f)
                                .pressScale(interaction, 0.96f)
                                .clip(RoundedCornerShape(16.dp))
                                .clickable(
                                    interactionSource = interaction,
                                    indication = ripple(),
                                    onClick = { onToggleLanguage(lang.code) }
                                )
                                .testTag("assistant_lang_${lang.code}"),
                            color = if (selected) ForestGreen else PureCard,
                            border = BorderStroke(
                                1.dp,
                                if (selected) ForestGreen else WarmBorder
                            ),
                            shape = RoundedCornerShape(16.dp)
                        ) {
                            Column(
                                modifier = Modifier.padding(vertical = 14.dp, horizontal = 8.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(
                                    text = lang.nativeLabel,
                                    style = MaterialTheme.typography.titleSmall.copy(
                                        fontFamily = scriptFontFamily(lang.nativeLabel)
                                    ),
                                    color = if (selected) Color.White else CharcoalInk,
                                    maxLines = 1
                                )
                                Text(
                                    text = lang.label.substringBefore(" "),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (selected) CreamCanvas.copy(alpha = 0.8f) else MutedSlate,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            }
        }

        // Voice Picker Card (clean hairline rows)
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Assistant Voice",
                    style = MaterialTheme.typography.titleMedium,
                    color = CharcoalInk
                )
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    color = PureCard,
                    border = BorderStroke(1.dp, WarmBorder),
                    shadowElevation = 2.dp
                ) {
                    Column {
                        VOICE_OPTIONS.forEachIndexed { index, voice ->
                            val selected = voice.id == state.profile.voiceId
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onSelectVoice(voice.id) }
                                    .background(if (selected) SageTint.copy(alpha = 0.55f) else Color.Transparent)
                                    .padding(horizontal = 16.dp, vertical = 12.dp)
                                    .testTag("assistant_voice_${voice.id}"),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(36.dp)
                                        .clip(CircleShape)
                                        .background(if (selected) ForestGreen else SageTint),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (selected) {
                                        Icon(
                                            imageVector = Icons.Rounded.Check,
                                            contentDescription = "Selected voice",
                                            tint = Color.White,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    } else {
                                        Text(
                                            text = voice.name.take(1),
                                            style = MaterialTheme.typography.labelLarge,
                                            color = ForestGreen,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = voice.name,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = CharcoalInk
                                    )
                                    Text(
                                        text = voice.style,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MutedSlate
                                    )
                                }
                                IconButton(
                                    onClick = { onPreviewVoice(voice.id) },
                                    modifier = Modifier.testTag("assistant_preview_${voice.id}")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.PlayArrow,
                                        contentDescription = "Preview ${voice.name}",
                                        tint = ForestGreen
                                    )
                                }
                            }
                            if (index < VOICE_OPTIONS.lastIndex) {
                                HorizontalDivider(
                                    color = WarmBorder,
                                    modifier = Modifier.padding(horizontal = 16.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        item { Spacer(modifier = Modifier.height(12.dp)) }
    }
}
