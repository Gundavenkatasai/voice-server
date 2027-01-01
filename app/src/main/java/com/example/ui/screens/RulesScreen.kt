package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.LocalShipping
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.unit.dp
import com.example.data.model.INDIAN_SPAM_PRESETS
import com.example.data.model.UserRules
import com.example.ui.EchoUiState
import com.example.ui.components.AutoSavedIndicator
import com.example.ui.components.echoSwitchColors
import com.example.ui.theme.CharcoalInk
import com.example.ui.theme.CoralTint
import com.example.ui.theme.CreamCanvas
import com.example.ui.theme.ForestGreen
import com.example.ui.theme.MutedSlate
import com.example.ui.theme.PureCard
import com.example.ui.theme.SageTint
import com.example.ui.theme.SubtleInk
import com.example.ui.theme.WarmAmber
import com.example.ui.theme.WarmBorder
import com.example.ui.theme.WarmCoral
import kotlinx.coroutines.delay

/**
 * Rules Screen (UI.md v2) — plain-English consumer copy, zero backend/telecom jargon,
 * Forest Green switches, hairline-separated Pure White grouped cards, auto-saving delivery note.
 */
@Composable
fun RulesScreen(
    state: EchoUiState,
    onUpdateRules: ((UserRules) -> UserRules) -> Unit,
    onToggleBlockedPrefix: (String) -> Unit,
    onToggleDisclosure: (Boolean) -> Unit,
    onAddVip: (String, String) -> Unit,
    onToggleVipBypass: (String) -> Unit,
    onRemoveVip: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    var showAddVipDialog by remember { mutableStateOf(false) }

    // Auto-save delivery note smoothly with inline "Saved ✓" indicator
    var draftDeliveryNote by remember { mutableStateOf(state.rules.deliveryInstruction) }
    var showDeliverySaved by remember { mutableStateOf(false) }

    LaunchedEffect(state.rules.deliveryInstruction) {
        if (state.rules.deliveryInstruction != draftDeliveryNote && draftDeliveryNote.isBlank()) {
            draftDeliveryNote = state.rules.deliveryInstruction
        }
    }

    LaunchedEffect(draftDeliveryNote) {
        if (draftDeliveryNote.trim() == state.rules.deliveryInstruction.trim()) return@LaunchedEffect
        showDeliverySaved = false
        delay(650L)
        onUpdateRules { r -> r.copy(deliveryInstruction = draftDeliveryNote.trim()) }
        showDeliverySaved = true
        delay(2000L)
        showDeliverySaved = false
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(CreamCanvas),
        contentPadding = PaddingValues(vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        item {
            Column(modifier = Modifier.padding(horizontal = 20.dp)) {
                Text(
                    text = "Rules",
                    style = MaterialTheme.typography.headlineMedium,
                    color = CharcoalInk
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "Choose how calls are answered, filtered, and allowed through.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MutedSlate
                )
            }
        }

        // Group 1: Call Protection
        item {
            Column(
                modifier = Modifier.padding(horizontal = 20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Call Protection",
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
                    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                        RuleSwitchRow(
                            title = "Screen unknown numbers",
                            subtitle = "Let your assistant politely greet callers not in your contacts.",
                            checked = state.rules.screenUnknown,
                            testTag = "toggle_screen_unknown",
                            onCheckedChange = { onUpdateRules { r -> r.copy(screenUnknown = it) } }
                        )
                        RuleDivider()
                        RuleSwitchRow(
                            title = "Screen declined contacts",
                            subtitle = "When you swipe to decline a saved contact, your assistant picks up.",
                            checked = state.rules.screenSavedOnDecline,
                            testTag = "toggle_screen_saved",
                            onCheckedChange = { onUpdateRules { r -> r.copy(screenSavedOnDecline = it) } }
                        )
                        RuleDivider()
                        RuleSwitchRow(
                            title = "Auto-Block Telemarketing Spam",
                            subtitle = "Silently blocks known promotional & robocall prefixes before your phone rings.",
                            checked = state.rules.traiSmartSplit,
                            testTag = "toggle_trai_smart_split",
                            onCheckedChange = { onUpdateRules { r -> r.copy(traiSmartSplit = it) } }
                        )
                        RuleDivider()
                        RuleSwitchRow(
                            title = "Always let VIP contacts ring",
                            subtitle = "Family, starred, and emergency numbers always reach you directly.",
                            checked = state.rules.bypassVip,
                            testTag = "toggle_bypass_vip",
                            onCheckedChange = { onUpdateRules { r -> r.copy(bypassVip = it) } }
                        )
                        RuleDivider()
                        RuleSwitchRow(
                            title = "Introduce as your assistant",
                            subtitle = "Politely lets callers know an assistant is answering for you.",
                            checked = state.profile.aiDisclosureEnabled,
                            testTag = "toggle_ai_disclosure",
                            onCheckedChange = onToggleDisclosure
                        )
                    }
                }
            }
        }

        // Spam Prefix Presets (clean LazyRow, zero right-edge clipping)
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Blocked Spam Prefixes",
                    style = MaterialTheme.typography.titleMedium,
                    color = CharcoalInk,
                    modifier = Modifier.padding(horizontal = 20.dp)
                )
                LazyRow(
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(INDIAN_SPAM_PRESETS, key = { it.prefix }) { preset ->
                        val enabled = preset.prefix in state.rules.blockedPrefixes
                        Surface(
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .clickable { onToggleBlockedPrefix(preset.prefix) }
                                .testTag("preset_${preset.prefix.removePrefix("+")}"),
                            shape = RoundedCornerShape(999.dp),
                            color = if (enabled) ForestGreen else PureCard,
                            border = BorderStroke(1.dp, if (enabled) ForestGreen else WarmBorder)
                        ) {
                            Text(
                                text = "${preset.label} · ${preset.prefix}",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (enabled) Color.White else CharcoalInk,
                                maxLines = 1,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 14.dp)
                            )
                        }
                    }
                }
                Text(
                    text = "Blocked calls stay silently in your recent calls list so you never miss something unexpected.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MutedSlate,
                    modifier = Modifier.padding(horizontal = 20.dp)
                )
            }
        }

        // Group 2: Smart Routines
        item {
            Column(
                modifier = Modifier.padding(horizontal = 20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Smart Routines",
                    style = MaterialTheme.typography.titleMedium,
                    color = CharcoalInk
                )
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("india_smart_rules_card"),
                    shape = RoundedCornerShape(20.dp),
                    color = PureCard,
                    border = BorderStroke(1.dp, WarmBorder),
                    shadowElevation = 2.dp
                ) {
                    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                        RuleSwitchRow(
                            title = "Smart Delivery Mode",
                            subtitle = "Recognizes Swiggy, Zomato, Amazon & Blinkit orders and shares your gate instructions.",
                            checked = state.rules.deliveryAutoHandle,
                            testTag = "toggle_delivery_auto_handle",
                            onCheckedChange = { onUpdateRules { r -> r.copy(deliveryAutoHandle = it) } }
                        )

                        AnimatedVisibility(visible = state.rules.deliveryAutoHandle) {
                            Column(
                                modifier = Modifier.padding(bottom = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "Gate instruction",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MutedSlate
                                    )
                                    AutoSavedIndicator(visible = showDeliverySaved)
                                }
                                OutlinedTextField(
                                    value = draftDeliveryNote,
                                    onValueChange = { draftDeliveryNote = it },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Rounded.LocalShipping,
                                            contentDescription = null,
                                            tint = WarmAmber,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    },
                                    minLines = 2,
                                    maxLines = 3,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("delivery_instruction_input"),
                                    shape = RoundedCornerShape(14.dp),
                                    placeholder = {
                                        Text("e.g., Leave parcel with security at the main gate.", color = SubtleInk)
                                    },
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedContainerColor = CreamCanvas,
                                        unfocusedContainerColor = CreamCanvas,
                                        focusedBorderColor = ForestGreen,
                                        unfocusedBorderColor = WarmBorder,
                                        cursorColor = ForestGreen
                                    )
                                )
                            }
                        }

                        RuleDivider()
                        RuleSwitchRow(
                            title = "Meeting Mode",
                            subtitle = "Keep replies extra brief and ask callers to message instead of waiting.",
                            checked = state.rules.meetingMode,
                            testTag = "toggle_meeting_mode",
                            onCheckedChange = { onUpdateRules { r -> r.copy(meetingMode = it) } }
                        )
                        RuleDivider()
                        RuleSwitchRow(
                            title = "Urgent Repeat Calls",
                            subtitle = "If the same number calls twice within 3 minutes, ring your phone directly.",
                            checked = state.rules.repeatedCallsBypass,
                            testTag = "toggle_repeated_calls_bypass",
                            onCheckedChange = { onUpdateRules { r -> r.copy(repeatedCallsBypass = it) } }
                        )
                    }
                }
            }
        }

        // VIP Bypass Contacts
        item {
            Column(
                modifier = Modifier.padding(horizontal = 20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "VIP Contacts (${state.vipContacts.size})",
                        style = MaterialTheme.typography.titleMedium,
                        color = CharcoalInk
                    )
                    OutlinedButton(
                        onClick = { showAddVipDialog = true },
                        border = BorderStroke(1.dp, WarmBorder),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = PureCard,
                            contentColor = ForestGreen
                        ),
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("add_vip_btn")
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Add VIP")
                    }
                }

                if (state.vipContacts.isEmpty()) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(20.dp),
                        color = PureCard,
                        border = BorderStroke(1.dp, WarmBorder)
                    ) {
                        Text(
                            text = "Add family or close contacts who should always ring through immediately.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MutedSlate,
                            modifier = Modifier.padding(16.dp)
                        )
                    }
                } else {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(20.dp),
                        color = PureCard,
                        border = BorderStroke(1.dp, WarmBorder),
                        shadowElevation = 2.dp
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)) {
                            state.vipContacts.forEachIndexed { index, vip ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Star,
                                        contentDescription = "VIP Contact",
                                        tint = if (vip.bypassAi) ForestGreen else SubtleInk,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Spacer(modifier = Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(vip.name, style = MaterialTheme.typography.titleSmall, color = CharcoalInk)
                                        Text(vip.phone, style = MaterialTheme.typography.bodySmall, color = MutedSlate)
                                    }
                                    Switch(
                                        checked = vip.bypassAi,
                                        onCheckedChange = { onToggleVipBypass(vip.id) },
                                        colors = echoSwitchColors()
                                    )
                                    IconButton(onClick = { onRemoveVip(vip.id) }) {
                                        Icon(
                                            imageVector = Icons.Rounded.Delete,
                                            contentDescription = "Remove ${vip.name}",
                                            tint = WarmCoral,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                                if (index < state.vipContacts.lastIndex) {
                                    RuleDivider()
                                }
                            }
                        }
                    }
                }
            }
        }

        item { Spacer(modifier = Modifier.height(16.dp)) }
    }

    if (showAddVipDialog) {
        var name by remember { mutableStateOf("") }
        var phone by remember { mutableStateOf("+91 ") }
        AlertDialog(
            onDismissRequest = { showAddVipDialog = false },
            containerColor = CreamCanvas,
            title = { Text("Add VIP Contact", color = CharcoalInk) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text("Name") },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = PureCard,
                            unfocusedContainerColor = PureCard,
                            focusedBorderColor = ForestGreen,
                            unfocusedBorderColor = WarmBorder
                        )
                    )
                    OutlinedTextField(
                        value = phone,
                        onValueChange = { phone = it },
                        label = { Text("Phone Number") },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = PureCard,
                            unfocusedContainerColor = PureCard,
                            focusedBorderColor = ForestGreen,
                            unfocusedBorderColor = WarmBorder
                        )
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onAddVip(name, phone)
                        showAddVipDialog = false
                    },
                    enabled = name.isNotBlank() && phone.filter { it.isDigit() }.length >= 10,
                    colors = ButtonDefaults.buttonColors(containerColor = ForestGreen, contentColor = Color.White),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("Add")
                }
            },
            dismissButton = {
                TextButton(onClick = { showAddVipDialog = false }) {
                    Text("Cancel", color = MutedSlate)
                }
            }
        )
    }
}

@Composable
private fun RuleSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    testTag: String,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = CharcoalInk)
            Spacer(modifier = Modifier.height(2.dp))
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MutedSlate)
        }
        Spacer(modifier = Modifier.width(12.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = echoSwitchColors(),
            modifier = Modifier.testTag(testTag)
        )
    }
}

@Composable
private fun RuleDivider() {
    HorizontalDivider(color = WarmBorder, thickness = 1.dp)
}
