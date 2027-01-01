package com.example.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PhoneInTalk
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.model.CallCategory
import com.example.data.model.CallRecord
import com.example.ui.EchoUiState
import com.example.ui.EchoViewModel
import com.example.ui.components.CategoryBadge
import com.example.ui.components.categoryVisual
import com.example.ui.components.formatRelativeTime
import com.example.ui.components.pressScale
import com.example.ui.theme.CharcoalInk
import com.example.ui.theme.CoralDark
import com.example.ui.theme.CoralTint
import com.example.ui.theme.CreamCanvas
import com.example.ui.theme.ForestGreen
import com.example.ui.theme.MutedSlate
import com.example.ui.theme.PureCard
import com.example.ui.theme.SageBorder
import com.example.ui.theme.SageTint
import com.example.ui.theme.SubtleInk
import com.example.ui.theme.WarmBorder
import com.example.ui.theme.WarmCoral
import com.example.ui.theme.scriptFontFamily

/**
 * Home — Calls Feed (UI.md v2).
 * Clean Cream & Pure White layout: no backend badge, no simulator hero card, no manual sync buttons.
 */
@Composable
fun CallFeedScreen(
    state: EchoUiState,
    onSearchChange: (String) -> Unit,
    onFilterSelect: (CallCategory) -> Unit,
    onToggleScreening: () -> Unit,
    onCallClick: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val filters = listOf(
        CallCategory.ALL,
        CallCategory.IMPORTANT,
        CallCategory.DELIVERY,
        CallCategory.SPAM,
        CallCategory.SAVED
    )
    val voiceLabel = state.profile.voiceId.replaceFirstChar { it.uppercase() }
    val isOn = state.rules.aiScreeningEnabled

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(CreamCanvas),
        contentPadding = PaddingValues(top = 18.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Calm Consumer Header: EchoAssist + single AI On / Paused pill
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "EchoAssist",
                        style = MaterialTheme.typography.headlineMedium,
                        color = CharcoalInk
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = if (isOn) "Protected · $voiceLabel voice" else "Paused · $voiceLabel voice",
                        style = MaterialTheme.typography.bodySmall,
                        color = MutedSlate
                    )
                }
                val toggleInteraction = remember { MutableInteractionSource() }
                Surface(
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .pressScale(toggleInteraction, 0.95f)
                        .clip(RoundedCornerShape(999.dp))
                        .clickable(
                            interactionSource = toggleInteraction,
                            indication = ripple(),
                            onClick = onToggleScreening
                        )
                        .testTag("ai_screening_toggle_pill"),
                    color = if (isOn) SageTint else CoralTint,
                    border = BorderStroke(
                        1.dp,
                        if (isOn) SageBorder else WarmCoral.copy(alpha = 0.35f)
                    ),
                    shape = RoundedCornerShape(999.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(if (isOn) ForestGreen else WarmCoral)
                        )
                        Text(
                            text = if (isOn) "AI On" else "Paused",
                            style = MaterialTheme.typography.labelLarge,
                            color = if (isOn) ForestGreen else CoralDark,
                            maxLines = 1
                        )
                    }
                }
            }
        }

        // Clean Pure White Search Bar
        item {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
                shape = RoundedCornerShape(16.dp),
                color = PureCard,
                border = BorderStroke(1.dp, WarmBorder),
                shadowElevation = 2.dp
            ) {
                OutlinedTextField(
                    value = state.searchQuery,
                    onValueChange = onSearchChange,
                    placeholder = {
                        Text(
                            text = "Search calls or summaries…",
                            color = SubtleInk,
                            style = MaterialTheme.typography.bodyMedium
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.Search,
                            contentDescription = "Search calls",
                            tint = MutedSlate
                        )
                    },
                    trailingIcon = {
                        if (state.searchQuery.isNotEmpty()) {
                            IconButton(onClick = { onSearchChange("") }) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "Clear search",
                                    tint = MutedSlate
                                )
                            }
                        }
                    },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("search_calls_input"),
                    shape = RoundedCornerShape(16.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = Color.Transparent,
                        unfocusedContainerColor = Color.Transparent,
                        focusedBorderColor = Color.Transparent,
                        unfocusedBorderColor = Color.Transparent,
                        focusedTextColor = CharcoalInk,
                        unfocusedTextColor = CharcoalInk,
                        cursorColor = ForestGreen
                    )
                )
            }
        }

        // Edge-to-edge LazyRow Filter Chips with 20.dp horizontal contentPadding (never clips "Saved")
        item {
            LazyRow(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(filters, key = { it.name }) { category ->
                    val selected = state.selectedFilter == category
                    val interaction = remember { MutableInteractionSource() }
                    Surface(
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .pressScale(interaction, 0.96f)
                            .clip(RoundedCornerShape(999.dp))
                            .clickable(
                                interactionSource = interaction,
                                indication = ripple(),
                                onClick = { onFilterSelect(category) }
                            )
                            .testTag("filter_chip_${category.name.lowercase()}"),
                        shape = RoundedCornerShape(999.dp),
                        color = if (selected) ForestGreen else PureCard,
                        border = BorderStroke(
                            1.dp,
                            if (selected) ForestGreen else WarmBorder
                        )
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                        ) {
                            Text(
                                text = category.label,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (selected) Color.White else CharcoalInk,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }

        // Smooth AnimatedContent transition when filter chips change (220ms)
        item {
            AnimatedContent(
                targetState = state.selectedFilter to state.filteredCalls,
                transitionSpec = {
                    fadeIn(tween(220)) togetherWith fadeOut(tween(160))
                },
                label = "call_feed_transition"
            ) { (_, calls) ->
                if (calls.isEmpty()) {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 8.dp),
                        shape = RoundedCornerShape(20.dp),
                        color = PureCard,
                        border = BorderStroke(1.dp, WarmBorder)
                    ) {
                        Column(
                            modifier = Modifier.padding(32.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(56.dp)
                                    .clip(CircleShape)
                                    .background(SageTint),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.PhoneInTalk,
                                    contentDescription = "No calls",
                                    tint = ForestGreen,
                                    modifier = Modifier.size(26.dp)
                                )
                            }
                            Spacer(modifier = Modifier.height(14.dp))
                            Text(
                                text = "All quiet here",
                                style = MaterialTheme.typography.titleMedium,
                                color = CharcoalInk
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "No calls match this filter yet. You can try a sample call anytime in the Assistant tab.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MutedSlate
                            )
                        }
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        calls.forEach { call ->
                            CallFeedCard(
                                call = call,
                                onClick = { onCallClick(call.id) }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CallFeedCard(
    call: CallRecord,
    onClick: () -> Unit
) {
    val visual = categoryVisual(call.category)
    val snippet = call.summary?.purpose
        ?: call.turns.lastOrNull { it.speaker.dbValue == "caller" }?.message
        ?: call.turns.lastOrNull()?.message
        ?: "Screened call"
    val interaction = remember { MutableInteractionSource() }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .pressScale(interaction, 0.98f)
            .clip(RoundedCornerShape(20.dp))
            .clickable(
                interactionSource = interaction,
                indication = ripple(),
                onClick = onClick
            )
            .testTag("call_card_${call.id}"),
        shape = RoundedCornerShape(20.dp),
        color = PureCard,
        border = BorderStroke(1.dp, WarmBorder),
        shadowElevation = 2.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.Top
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
                    contentDescription = call.category.label,
                    tint = visual.contentColor,
                    modifier = Modifier.size(21.dp)
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = call.callerName?.takeIf { it.isNotBlank() } ?: call.callerNumber,
                        style = MaterialTheme.typography.titleMedium,
                        color = CharcoalInk,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = formatRelativeTime(call.createdAt),
                        style = MaterialTheme.typography.labelMedium,
                        color = MutedSlate
                    )
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = snippet,
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontFamily = scriptFontFamily(snippet)
                    ),
                    color = MutedSlate,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CategoryBadge(call.category)
                        Text(
                            text = EchoViewModel.formatDuration(call.durationSec),
                            style = MaterialTheme.typography.labelMedium,
                            color = MutedSlate
                        )
                    }
                    if (call.recordingPath != null) {
                        Surface(
                            color = SageTint,
                            shape = RoundedCornerShape(999.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.PlayArrow,
                                    contentDescription = "Has audio recording",
                                    tint = ForestGreen,
                                    modifier = Modifier.size(13.dp)
                                )
                                Text(
                                    text = "Play",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = ForestGreen
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
