package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.model.SUPPORTED_LANGUAGES
import com.example.data.model.VipContact
import com.example.ui.theme.CharcoalInk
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

private val QUICK_OUTBOUND_TASKS = listOf(
    "Ask delivery rider to leave parcel at the gate",
    "Book an appointment for tomorrow evening",
    "Confirm today's delivery time and share location",
    "Say I'm busy and will call back in 30 minutes"
)

/**
 * Clean warm-cream bottom sheet for "Ask AI to Call" (Outbound AI calling).
 * Launches the Live AI Call Sheet once the outbound request succeeds so the timer never ticks on failed calls.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AskAiCallSheet(
    contacts: List<VipContact>,
    defaultLanguage: String,
    isVoiceServerConfigured: Boolean = false,
    serverHealth: com.example.data.supabase.VoiceServerHealth? = null,
    serverHealthError: String? = null,
    isPlacingCall: Boolean = false,
    errorMessage: String? = null,
    onClearError: () -> Unit = {},
    onDialDirect: (String) -> Unit = {},
    onDismiss: () -> Unit,
    onPlaceCall: (targetNumber: String, contactName: String?, taskInstructions: String, language: String) -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var phoneInput by remember { mutableStateOf("") }
    var selectedName by remember { mutableStateOf<String?>(null) }
    var taskInput by remember { mutableStateOf(QUICK_OUTBOUND_TASKS.first()) }
    var selectedLang by remember { mutableStateOf(defaultLanguage.ifBlank { "te-IN" }) }
    val callInteraction = remember { MutableInteractionSource() }

    val cleanNumber = phoneInput.trim().filter { it.isDigit() || it == '+' }
    val canSubmit = cleanNumber.length >= 7 && taskInput.trim().isNotEmpty() && !isPlacingCall

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = CreamCanvas
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "Ask AI to Call",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = CharcoalInk
                )
                Text(
                    text = "EchoAssist will call, share your message, and stream the live transcript.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MutedSlate
                )
            }

            if (!isVoiceServerConfigured) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = SageTint,
                    border = BorderStroke(1.dp, SageBorder),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("ask_ai_preview_notice")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Info,
                            contentDescription = null,
                            tint = ForestGreen,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "Preview mode — connect your voice server to dial real phone numbers.",
                            style = MaterialTheme.typography.bodySmall,
                            color = ForestGreen
                        )
                    }
                }
            } else if (serverHealth != null && !serverHealth.outboundReady) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = CoralTint,
                    border = BorderStroke(1.dp, WarmCoral.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("ask_ai_server_outdated_notice")
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ErrorOutline,
                                contentDescription = "Voice server update needed",
                                tint = WarmCoral,
                                modifier = Modifier
                                    .padding(top = 1.dp)
                                    .size(18.dp)
                            )
                            Text(
                                text = "Voice server is outdated (missing outbound calling). Push the latest /voice-server to GitHub and redeploy on Render — or dial directly below.",
                                style = MaterialTheme.typography.bodySmall,
                                color = CharcoalInk
                            )
                        }
                        if (cleanNumber.length >= 7) {
                            OutlinedButton(
                                onClick = { onDialDirect(cleanNumber) },
                                border = BorderStroke(1.dp, WarmCoral.copy(alpha = 0.6f)),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .testTag("ask_ai_outdated_dial_direct_btn")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Call,
                                    contentDescription = null,
                                    tint = WarmCoral,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Call directly instead", color = WarmCoral, fontWeight = FontWeight.Medium)
                            }
                        }
                    }
                }
            } else if (serverHealth != null && serverHealth.outboundReady && !serverHealth.exotelOutboundReady) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = SageTint,
                    border = BorderStroke(1.dp, SageBorder),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("ask_ai_exotel_missing_notice")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Info,
                            contentDescription = null,
                            tint = ForestGreen,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "Exotel outbound keys (EXOTEL_*) aren't set on the server yet — calls will open in preview mode until configured on Render.",
                            style = MaterialTheme.typography.bodySmall,
                            color = ForestGreen
                        )
                    }
                }
            } else if (!serverHealthError.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = CoralTint,
                    border = BorderStroke(1.dp, WarmCoral.copy(alpha = 0.35f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("ask_ai_server_unreachable_notice")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Info,
                            contentDescription = null,
                            tint = WarmCoral,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = serverHealthError,
                            style = MaterialTheme.typography.bodySmall,
                            color = CharcoalInk
                        )
                    }
                }
            }

            OutlinedTextField(
                value = phoneInput,
                onValueChange = {
                    phoneInput = it
                    selectedName = null
                    if (errorMessage != null) onClearError()
                },
                enabled = !isPlacingCall,
                label = { Text("Phone number") },
                placeholder = { Text("+91 98765 43210") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                shape = RoundedCornerShape(16.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = PureCard,
                    unfocusedContainerColor = PureCard,
                    focusedBorderColor = ForestGreen,
                    unfocusedBorderColor = WarmBorder,
                    cursorColor = ForestGreen
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("ask_ai_phone_input")
            )

            if (contacts.isNotEmpty()) {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(horizontal = 0.dp)
                ) {
                    items(contacts.take(8), key = { it.id }) { contact ->
                        val picked = selectedName == contact.name && phoneInput == contact.phone
                        Surface(
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .clickable(enabled = !isPlacingCall) {
                                    phoneInput = contact.phone
                                    selectedName = contact.name
                                    if (errorMessage != null) onClearError()
                                }
                                .testTag("ask_ai_contact_${contact.id}"),
                            color = if (picked) SageTint else PureCard,
                            border = BorderStroke(1.dp, if (picked) SageBorder else WarmBorder),
                            shape = RoundedCornerShape(999.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Person,
                                    contentDescription = null,
                                    tint = ForestGreen,
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(
                                    text = contact.name,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = CharcoalInk,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Quick task",
                    style = MaterialTheme.typography.labelLarge,
                    color = CharcoalInk
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(QUICK_OUTBOUND_TASKS) { task ->
                        val active = taskInput == task
                        Surface(
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .clickable(enabled = !isPlacingCall) {
                                    taskInput = task
                                    if (errorMessage != null) onClearError()
                                },
                            color = if (active) ForestGreen else PureCard,
                            border = BorderStroke(1.dp, if (active) ForestGreen else WarmBorder),
                            shape = RoundedCornerShape(999.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                                Text(
                                    text = task,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (active) Color.White else CharcoalInk,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            }

            OutlinedTextField(
                value = taskInput,
                onValueChange = {
                    taskInput = it
                    if (errorMessage != null) onClearError()
                },
                enabled = !isPlacingCall,
                label = { Text("What should EchoAssist say?") },
                placeholder = { Text("e.g., Ask delivery guy to leave at gate", color = SubtleInk) },
                minLines = 2,
                maxLines = 4,
                shape = RoundedCornerShape(16.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = PureCard,
                    unfocusedContainerColor = PureCard,
                    focusedBorderColor = ForestGreen,
                    unfocusedBorderColor = WarmBorder,
                    cursorColor = ForestGreen
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("ask_ai_task_input")
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SUPPORTED_LANGUAGES.forEach { lang ->
                    val active = selectedLang == lang.code
                    Surface(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable(enabled = !isPlacingCall) { selectedLang = lang.code }
                            .testTag("ask_ai_lang_${lang.code}"),
                        color = if (active) SageTint else PureCard,
                        border = BorderStroke(1.dp, if (active) ForestGreen else WarmBorder),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(vertical = 10.dp, horizontal = 8.dp)) {
                            Text(
                                text = lang.label.substringBefore(" "),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (active) ForestGreen else CharcoalInk,
                                maxLines = 1
                            )
                        }
                    }
                }
            }

            if (!errorMessage.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = CoralTint,
                    border = BorderStroke(1.dp, WarmCoral.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("ask_ai_error_card")
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ErrorOutline,
                                contentDescription = "Call failed",
                                tint = WarmCoral,
                                modifier = Modifier
                                    .padding(top = 1.dp)
                                    .size(18.dp)
                            )
                            Text(
                                text = errorMessage,
                                style = MaterialTheme.typography.bodySmall,
                                color = CharcoalInk
                            )
                        }
                        if (cleanNumber.length >= 7) {
                            OutlinedButton(
                                onClick = { onDialDirect(cleanNumber) },
                                border = BorderStroke(1.dp, WarmCoral.copy(alpha = 0.6f)),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .testTag("ask_ai_dial_direct_btn")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Call,
                                    contentDescription = null,
                                    tint = WarmCoral,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "Call directly instead",
                                    color = WarmCoral,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }
                    }
                }
            }

            Button(
                onClick = {
                    if (canSubmit) {
                        onPlaceCall(cleanNumber, selectedName, taskInput.trim(), selectedLang)
                    }
                },
                enabled = canSubmit,
                interactionSource = callInteraction,
                colors = ButtonDefaults.buttonColors(
                    containerColor = ForestGreen,
                    contentColor = Color.White,
                    disabledContainerColor = WarmBorder,
                    disabledContentColor = MutedSlate
                ),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .pressScale(callInteraction)
                    .testTag("ask_ai_place_call_btn")
            ) {
                if (isPlacingCall) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = ForestGreen
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Connecting call…", fontWeight = FontWeight.SemiBold, color = CharcoalInk)
                } else {
                    Icon(Icons.Rounded.Call, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (isVoiceServerConfigured) "Call with EchoAssist" else "Preview AI Call",
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}
