package com.example.ui.screens

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.automirrored.rounded.PhoneForwarded
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Contacts
import androidx.compose.material.icons.rounded.DeleteForever
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.LocalShipping
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.PhoneInTalk
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.data.model.BackendMode
import com.example.data.telephony.CallRoleHelper
import com.example.data.telephony.DeviceCallDataSync
import com.example.data.telephony.ForwardingHelper
import com.example.ui.EchoUiState
import com.example.ui.components.BackendModeBadge
import com.example.ui.theme.CharcoalInk
import com.example.ui.theme.CoralDark
import com.example.ui.theme.CoralTint
import com.example.ui.theme.CreamCanvas
import com.example.ui.theme.ForestGreen
import com.example.ui.theme.MutedSlate
import com.example.ui.theme.PureCard
import com.example.ui.theme.SageTint
import com.example.ui.theme.SubtleInk
import com.example.ui.theme.WarmBorder
import com.example.ui.theme.WarmCoral

/**
 * Settings & Privacy Screen (UI.md v2).
 * Zero leaked internals or competitor names on the main screen.
 * Technical status and manual sync tools live inside the collapsed Developer Diagnostics sheet.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    state: EchoUiState,
    onDeleteAllRecordings: () -> Unit,
    onClearHistory: () -> Unit,
    onDeleteAccount: () -> Unit,
    onSignOut: () -> Unit,
    onOpenCarrierSetup: () -> Unit,
    onSyncCallLog: () -> Unit,
    onSyncContacts: () -> Unit,
    onRefreshServerHealth: () -> Unit = {},
    onNotify: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var pendingAction by remember { mutableStateOf<String?>(null) }
    var showDiagnostics by remember { mutableStateOf(false) }
    var screeningRoleHeld by remember { mutableStateOf(CallRoleHelper.isCallScreeningRoleHeld(context)) }
    var overlayGranted by remember { mutableStateOf(CallRoleHelper.canDrawOverlays(context)) }
    var answerCallsGranted by remember { mutableStateOf(CallRoleHelper.hasAnswerPhoneCallsPermission(context)) }
    var micGranted by remember {
        mutableStateOf(com.example.data.audio.LiveAudioBridge.hasRecordAudioPermission(context))
    }
    var callPhoneGranted by remember { mutableStateOf(ForwardingHelper.hasCallPhonePermission(context)) }
    var deliveryListenerEnabled by remember { mutableStateOf(CallRoleHelper.isNotificationListenerEnabled(context)) }

    val roleLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        screeningRoleHeld = CallRoleHelper.isCallScreeningRoleHeld(context)
        onNotify(
            if (screeningRoleHeld) "Caller ID & Spam Protection is active"
            else "Protection setting unchanged"
        )
    }
    val overlayLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        overlayGranted = CallRoleHelper.canDrawOverlays(context)
        onNotify(
            if (overlayGranted) "Display Over Other Apps enabled"
            else "Floating call controls remain off"
        )
    }
    val answerCallsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        answerCallsGranted = granted
        onNotify(
            if (granted) "Quick AI Pickup permission enabled"
            else "You can still decline calls normally to send them to your assistant"
        )
    }
    val micLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        micGranted = granted
        onNotify(
            if (granted) "Microphone enabled for instant Take Over"
            else "Allow Microphone anytime when you tap Take Over"
        )
    }
    val callPhoneLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        callPhoneGranted = granted
        onNotify(
            if (granted) "1-Tap Auto Forwarding permission enabled"
            else "You can still use manual dialer codes in Call Forwarding"
        )
    }
    val deliveryListenerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        deliveryListenerEnabled = CallRoleHelper.isNotificationListenerEnabled(context)
        onNotify(
            if (deliveryListenerEnabled) "Smart Delivery Alerts turned on"
            else "Smart Delivery Alerts remain off"
        )
    }
    val callLogLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) onSyncCallLog()
    }
    val contactsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) onSyncContacts()
    }

    val initial = state.profile.displayName.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "E"

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(CreamCanvas),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        item {
            Column {
                Text(
                    text = "Settings",
                    style = MaterialTheme.typography.headlineMedium,
                    color = CharcoalInk
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "Account, call protection, forwarding, and privacy.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MutedSlate
                )
            }
        }

        // Clean Consumer Profile Card (no backend URLs or engine names!)
        item {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                color = PureCard,
                border = BorderStroke(1.dp, WarmBorder),
                shadowElevation = 2.dp
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(ForestGreen),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = initial,
                            style = MaterialTheme.typography.titleLarge,
                            color = Color.White,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = state.profile.displayName,
                            style = MaterialTheme.typography.titleMedium,
                            color = CharcoalInk
                        )
                        Text(
                            text = state.profile.phone.ifBlank { "Personal account" },
                            style = MaterialTheme.typography.bodySmall,
                            color = MutedSlate
                        )
                    }
                    TextButton(
                        onClick = onSignOut,
                        modifier = Modifier.testTag("sign_out_btn")
                    ) {
                        Text("Sign Out", color = WarmCoral, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        // Caller ID & Spam Protection Status Card
        item {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                color = PureCard,
                border = BorderStroke(1.dp, WarmBorder),
                shadowElevation = 2.dp
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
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
                            Box(
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(CircleShape)
                                    .background(if (screeningRoleHeld) SageTint else CoralTint),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = if (screeningRoleHeld) Icons.Rounded.CheckCircle else Icons.Rounded.Shield,
                                    contentDescription = "Caller ID & Spam Protection",
                                    tint = if (screeningRoleHeld) ForestGreen else WarmCoral,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            Text(
                                text = "Caller ID & Spam Protection",
                                style = MaterialTheme.typography.titleMedium,
                                color = CharcoalInk
                            )
                        }
                        Surface(
                            color = if (screeningRoleHeld) SageTint else CoralTint,
                            shape = RoundedCornerShape(999.dp)
                        ) {
                            Text(
                                text = if (screeningRoleHeld) "Active" else "Setup",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (screeningRoleHeld) ForestGreen else CoralDark,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                            )
                        }
                    }
                    Text(
                        text = if (screeningRoleHeld) {
                            "EchoAssist is quietly screening spam and unknown calls alongside your phone's built-in dialer."
                        } else {
                            "Turn this on so EchoAssist can identify spam callers and apply your rules alongside your normal dialer."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MutedSlate
                    )
                    Button(
                        onClick = {
                            val intent = CallRoleHelper.createRequestRoleIntent(context)
                            if (intent != null) {
                                runCatching { roleLauncher.launch(intent) }
                                    .onFailure { onNotify("Protection setup isn't available on this device") }
                            } else if (screeningRoleHeld) {
                                onNotify("Protection is already active")
                            } else {
                                onNotify("Requires Android 10 or newer")
                            }
                        },
                        enabled = !screeningRoleHeld,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ForestGreen,
                            contentColor = Color.White,
                            disabledContainerColor = SageTint,
                            disabledContentColor = ForestGreen
                        ),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("request_screening_role_btn")
                    ) {
                        Text(if (screeningRoleHeld) "Protection Active" else "Turn On Call Protection")
                    }
                }
            }
        }

        // Display Over Other Apps (Floating "Let AI Answer" & Live Transcript)
        item {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                color = PureCard,
                border = BorderStroke(1.dp, WarmBorder),
                shadowElevation = 2.dp
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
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
                            Box(
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(CircleShape)
                                    .background(if (overlayGranted) SageTint else CoralTint),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = if (overlayGranted) Icons.Rounded.CheckCircle else Icons.Rounded.Layers,
                                    contentDescription = "Display Over Other Apps",
                                    tint = if (overlayGranted) ForestGreen else WarmCoral,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            Text(
                                text = "Display Over Other Apps",
                                style = MaterialTheme.typography.titleMedium,
                                color = CharcoalInk
                            )
                        }
                        Surface(
                            color = if (overlayGranted) SageTint else CoralTint,
                            shape = RoundedCornerShape(999.dp)
                        ) {
                            Text(
                                text = if (overlayGranted) "Enabled" else "Setup",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (overlayGranted) ForestGreen else CoralDark,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                            )
                        }
                    }
                    Text(
                        text = "Shows the 'Let AI Answer' button and Live Transcript over your phone screen.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MutedSlate
                    )
                    OutlinedButton(
                        onClick = {
                            runCatching {
                                overlayLauncher.launch(CallRoleHelper.createOverlayPermissionIntent(context))
                            }.onFailure {
                                onNotify("Overlay settings unavailable on this device")
                            }
                        },
                        border = BorderStroke(1.dp, if (overlayGranted) WarmBorder else ForestGreen),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = ForestGreen),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("settings_overlay_perm_btn")
                    ) {
                        Text(if (overlayGranted) "Manage Overlay Access" else "Allow Display Over Other Apps")
                    }
                    HorizontalDivider(color = WarmBorder)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(if (answerCallsGranted) SageTint else CoralTint),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = if (answerCallsGranted) Icons.Rounded.CheckCircle else Icons.Rounded.PhoneInTalk,
                                contentDescription = "Quick AI Pickup permission",
                                tint = if (answerCallsGranted) ForestGreen else WarmCoral,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Quick AI Pickup",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = CharcoalInk
                            )
                            Text(
                                text = "Lets the 'Let AI Answer' button hand a ringing call straight to your assistant.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MutedSlate
                            )
                        }
                        OutlinedButton(
                            onClick = {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                    answerCallsLauncher.launch(Manifest.permission.ANSWER_PHONE_CALLS)
                                } else {
                                    answerCallsGranted = true
                                }
                            },
                            enabled = !answerCallsGranted,
                            border = BorderStroke(1.dp, if (answerCallsGranted) WarmBorder else ForestGreen),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.testTag("settings_answer_calls_perm_btn")
                        ) {
                            Text(
                                text = if (answerCallsGranted) "Allowed" else "Allow",
                                color = if (answerCallsGranted) MutedSlate else ForestGreen
                            )
                        }
                    }
                    HorizontalDivider(color = WarmBorder)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(if (micGranted) SageTint else CoralTint),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = if (micGranted) Icons.Rounded.CheckCircle else Icons.Rounded.Mic,
                                contentDescription = "Microphone permission",
                                tint = if (micGranted) ForestGreen else WarmCoral,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Microphone",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = CharcoalInk
                            )
                            Text(
                                text = "Needed only when you tap Take Over to speak directly to the caller.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MutedSlate
                            )
                        }
                        OutlinedButton(
                            onClick = { micLauncher.launch(Manifest.permission.RECORD_AUDIO) },
                            enabled = !micGranted,
                            border = BorderStroke(1.dp, if (micGranted) WarmBorder else ForestGreen),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.testTag("settings_mic_perm_btn")
                        ) {
                            Text(
                                text = if (micGranted) "Allowed" else "Allow",
                                color = if (micGranted) MutedSlate else ForestGreen
                            )
                        }
                    }
                }
            }
        }

        // Smart Delivery Alerts (Opt-in)
        item {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                color = PureCard,
                border = BorderStroke(1.dp, WarmBorder),
                shadowElevation = 2.dp
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(SageTint),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = if (deliveryListenerEnabled) Icons.Rounded.CheckCircle else Icons.Rounded.LocalShipping,
                                contentDescription = "Smart Delivery Alerts",
                                tint = ForestGreen,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Text(
                            text = "Smart Delivery Alerts",
                            style = MaterialTheme.typography.titleMedium,
                            color = CharcoalInk
                        )
                    }
                    Text(
                        text = "Optional: notices arrival alerts from Swiggy, Zomato, Amazon, Flipkart & Blinkit so delivery calls get your gate instructions. Never reads messages or OTPs.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MutedSlate
                    )
                    OutlinedButton(
                        onClick = {
                            runCatching {
                                deliveryListenerLauncher.launch(
                                    CallRoleHelper.createNotificationListenerSettingsIntent()
                                )
                            }.onFailure {
                                onNotify("Notification settings unavailable on this device")
                            }
                        },
                        border = BorderStroke(1.dp, WarmBorder),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = ForestGreen),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("open_delivery_listener_settings_btn")
                    ) {
                        Text(if (deliveryListenerEnabled) "Manage Alert Access" else "Enable Delivery Alerts")
                    }
                }
            }
        }

        // Carrier Call Forwarding Row (clean Forest Green accent)
        item {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .clickable(onClick = onOpenCarrierSetup)
                    .testTag("open_carrier_setup_settings_btn"),
                shape = RoundedCornerShape(20.dp),
                color = PureCard,
                border = BorderStroke(1.dp, WarmBorder),
                shadowElevation = 2.dp
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(SageTint),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.PhoneForwarded,
                            contentDescription = "Carrier Call Forwarding",
                            tint = ForestGreen,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Carrier Call Forwarding",
                            style = MaterialTheme.typography.titleMedium,
                            color = CharcoalInk
                        )
                        Text(
                            text = "One-time SIM setup · 1-tap or manual (Jio, Airtel, Vi)",
                            style = MaterialTheme.typography.bodySmall,
                            color = MutedSlate
                        )
                    }
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowForwardIos,
                        contentDescription = "Open forwarding setup",
                        tint = SubtleInk,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }

        // 1-Tap Auto Forwarding Permission Status Card
        item {
            Surface(
                modifier = Modifier.fillMaxWidth(),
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
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(if (callPhoneGranted) SageTint else CoralTint),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (callPhoneGranted) Icons.Rounded.CheckCircle else Icons.AutoMirrored.Rounded.PhoneForwarded,
                            contentDescription = "1-Tap Auto Forwarding Permission",
                            tint = if (callPhoneGranted) ForestGreen else WarmCoral,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "1-Tap Auto Forwarding",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = CharcoalInk
                        )
                        Text(
                            text = if (callPhoneGranted) {
                                "Ready for one-time SIM forwarding setup."
                            } else {
                                "Allow Phone permission so setup runs automatically once per SIM."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MutedSlate
                        )
                    }
                    OutlinedButton(
                        onClick = { callPhoneLauncher.launch(Manifest.permission.CALL_PHONE) },
                        enabled = !callPhoneGranted,
                        border = BorderStroke(1.dp, if (callPhoneGranted) WarmBorder else ForestGreen),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.testTag("settings_call_phone_perm_btn")
                    ) {
                        Text(
                            text = if (callPhoneGranted) "Allowed" else "Allow",
                            color = if (callPhoneGranted) MutedSlate else ForestGreen
                        )
                    }
                }
            }
        }

        // Privacy Controls Card (WarmCoral outline style)
        item {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                color = PureCard,
                border = BorderStroke(1.dp, WarmBorder),
                shadowElevation = 2.dp
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Privacy & Data",
                        style = MaterialTheme.typography.titleMedium,
                        color = CharcoalInk
                    )
                    Text(
                        text = "Your recordings and call summaries are private to your account. Delete them anytime.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MutedSlate
                    )
                    OutlinedButton(
                        onClick = { pendingAction = "recordings" },
                        border = BorderStroke(1.dp, WarmCoral.copy(alpha = 0.55f)),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = CoralTint.copy(alpha = 0.35f),
                            contentColor = CoralDark
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("delete_all_recordings_btn"),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(Icons.Rounded.MicOff, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Delete Recordings")
                    }
                    OutlinedButton(
                        onClick = { pendingAction = "history" },
                        border = BorderStroke(1.dp, WarmCoral.copy(alpha = 0.55f)),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = CoralTint.copy(alpha = 0.35f),
                            contentColor = CoralDark
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("clear_call_history_btn"),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(Icons.Rounded.DeleteSweep, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Clear Call History")
                    }
                    OutlinedButton(
                        onClick = { pendingAction = "account" },
                        border = BorderStroke(1.dp, WarmCoral),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = CoralTint.copy(alpha = 0.65f),
                            contentColor = CoralDark
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("delete_account_btn"),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(Icons.Rounded.DeleteForever, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Delete Account", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        // Hidden Developer Diagnostics Footer Link
        item {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp, bottom = 12.dp),
                contentAlignment = Alignment.Center
            ) {
                TextButton(
                    onClick = {
                        showDiagnostics = true
                        onRefreshServerHealth()
                    },
                    modifier = Modifier.testTag("developer_diagnostics_btn")
                ) {
                    Text(
                        text = "App v1.0 · Developer Diagnostics",
                        style = MaterialTheme.typography.labelMedium,
                        color = SubtleInk,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
    }

    // Collapsed Developer Diagnostics Sheet (all technical internals safely tucked away here)
    if (showDiagnostics) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showDiagnostics = false },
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
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Developer Diagnostics",
                        style = MaterialTheme.typography.titleLarge,
                        color = CharcoalInk
                    )
                    BackendModeBadge(state.backendMode)
                }
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    color = PureCard,
                    border = BorderStroke(1.dp, WarmBorder)
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        DiagnosticRow(
                            label = "Backend",
                            value = when (val mode = state.backendMode) {
                                is BackendMode.SupabaseLive -> "Supabase (${mode.projectUrl})"
                                BackendMode.Demo -> "Local Demo Mode"
                            }
                        )
                        HorizontalDivider(color = WarmBorder)
                        DiagnosticRow(
                            label = "Voice Engine",
                            value = if (state.sarvamConfigured) "Sarvam AI bulbul:v4-flash (16kHz WS)" else "On-device TTS"
                        )
                        HorizontalDivider(color = WarmBorder)
                        DiagnosticRow(
                            label = "Forwarding Line",
                            value = "${ForwardingHelper.DEFAULT_EXOPHONE} (${ForwardingHelper.EXOTEL_REGION})"
                        )
                        HorizontalDivider(color = WarmBorder)
                        DiagnosticRow(
                            label = "Call Screening Role",
                            value = if (screeningRoleHeld) "Held" else "Not granted"
                        )
                        HorizontalDivider(color = WarmBorder)
                        DiagnosticRow(
                            label = "Busy Forwarding (*67*) Confirmed",
                            value = if (state.forwardingConfirmed) "Confirmed active" else "Not confirmed (safety pause on)"
                        )
                        HorizontalDivider(color = WarmBorder)
                        val health = state.voiceServerHealth
                        DiagnosticRow(
                            label = "Voice Server Health",
                            value = when {
                                !state.voiceServerConfigured -> "Not configured (preview mode)"
                                state.voiceServerHealthLoading -> "Checking /health…"
                                health != null && health.outboundReady ->
                                    "Ready · ${health.sttModel} / ${health.ttsModel} / ${health.llmModel}"
                                health != null && !health.outboundReady ->
                                    "Outdated (${health.sttModel} / ${health.ttsModel}) — redeploy /voice-server on Render"
                                !state.voiceServerHealthError.isNullOrBlank() ->
                                    state.voiceServerHealthError
                                else -> "Tap Recheck to probe server"
                            }
                        )
                        if (health != null && health.outboundReady) {
                            HorizontalDivider(color = WarmBorder)
                            DiagnosticRow(
                                label = "Exotel Outbound / PUBLIC_WSS_HOST",
                                value = "Exotel: ${if (health.exotelOutboundReady) "Ready" else "Missing EXOTEL_*"} · Host: ${if (health.publicWssHostSet) "Set" else "Missing PUBLIC_WSS_HOST"}"
                            )
                        }
                    }
                }
                if (state.voiceServerConfigured) {
                    OutlinedButton(
                        onClick = onRefreshServerHealth,
                        enabled = !state.voiceServerHealthLoading,
                        border = BorderStroke(1.dp, WarmBorder),
                        colors = ButtonDefaults.outlinedButtonColors(containerColor = PureCard, contentColor = ForestGreen),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("diagnostics_recheck_server_btn")
                    ) {
                        Text(
                            text = if (state.voiceServerHealthLoading) "Checking Voice Server…" else "Recheck Voice Server",
                            maxLines = 1
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            if (DeviceCallDataSync.hasCallLogPermission(context)) onSyncCallLog()
                            else callLogLauncher.launch(Manifest.permission.READ_CALL_LOG)
                        },
                        border = BorderStroke(1.dp, WarmBorder),
                        colors = ButtonDefaults.outlinedButtonColors(containerColor = PureCard, contentColor = ForestGreen),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("sync_call_log_chip")
                    ) {
                        Icon(Icons.Rounded.History, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Sync Call Log", maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = {
                            if (DeviceCallDataSync.hasContactsPermission(context)) onSyncContacts()
                            else contactsLauncher.launch(Manifest.permission.READ_CONTACTS)
                        },
                        border = BorderStroke(1.dp, WarmBorder),
                        colors = ButtonDefaults.outlinedButtonColors(containerColor = PureCard, contentColor = ForestGreen),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("sync_contacts_chip")
                    ) {
                        Icon(Icons.Rounded.Contacts, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Sync Contacts", maxLines = 1)
                    }
                }
            }
        }
    }

    pendingAction?.let { action ->
        val (title, body, confirmLabel) = when (action) {
            "recordings" -> Triple(
                "Delete Recordings?",
                "This removes all saved call audio permanently. Summaries stay available.",
                "Delete"
            )
            "history" -> Triple(
                "Clear Call History?",
                "This removes your call log, transcripts, and summaries.",
                "Clear"
            )
            else -> Triple(
                "Delete Account?",
                "This permanently deletes your account and all saved data.",
                "Delete Everything"
            )
        }
        AlertDialog(
            onDismissRequest = { pendingAction = null },
            containerColor = CreamCanvas,
            title = { Text(title, color = CharcoalInk) },
            text = { Text(body, color = MutedSlate) },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(containerColor = WarmCoral, contentColor = Color.White),
                    shape = RoundedCornerShape(12.dp),
                    onClick = {
                        when (action) {
                            "recordings" -> onDeleteAllRecordings()
                            "history" -> onClearHistory()
                            "account" -> onDeleteAccount()
                        }
                        pendingAction = null
                    }
                ) {
                    Text(confirmLabel)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingAction = null }) {
                    Text("Cancel", color = MutedSlate)
                }
            }
        )
    }
}

@Composable
private fun DiagnosticRow(label: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MutedSlate)
        Text(value, style = MaterialTheme.typography.bodySmall, color = CharcoalInk, fontWeight = FontWeight.Medium)
    }
}
