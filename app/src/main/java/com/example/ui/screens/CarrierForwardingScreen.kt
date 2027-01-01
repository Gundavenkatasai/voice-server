package com.example.ui.screens

import android.Manifest
import androidx.activity.compose.BackHandler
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
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.PhoneForwarded
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.PhoneDisabled
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SimCard
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.interaction.MutableInteractionSource
import com.example.data.telephony.ForwardingHelper
import com.example.ui.components.pressScale
import com.example.ui.theme.AmberTint
import com.example.ui.theme.CharcoalInk
import com.example.ui.theme.CoralTint
import com.example.ui.theme.CreamCanvas
import com.example.ui.theme.CreamSurfaceVariant
import com.example.ui.theme.ForestGreen
import com.example.ui.theme.MutedSlate
import com.example.ui.theme.PureCard
import com.example.ui.theme.SageBorder
import com.example.ui.theme.SageTint
import com.example.ui.theme.WarmBorder
import com.example.ui.theme.WarmCoral

private enum class IndianCarrier(
    val displayName: String,
    val tip: String
) {
    JIO(
        displayName = "Jio",
        tip = "On Jio, tap each code below to open your phone dialer and press Call on your Jio SIM. You'll see a confirmation toast like 'Call forwarding registered'."
    ),
    AIRTEL(
        displayName = "Airtel",
        tip = "On Airtel, select your Airtel SIM when pressing Call. If *67* fails on VoLTE, dial *67*04045900249# manually or check Settings → Call Forwarding."
    ),
    VI(
        displayName = "Vi",
        tip = "On Vi (Vodafone Idea), standard GSM conditional forwarding codes (*67*, *61*, *62*) work directly over VoLTE and 4G."
    )
}

private data class CarrierCodeItem(
    val title: String,
    val subtitle: String,
    val code: String,
    val testTag: String,
    val isReset: Boolean = false
)

/**
 * Guided 3-step Indian Carrier Conditional Call Forwarding setup screen (Jio / Airtel / Vi).
 * Uses standard Intent.ACTION_DIAL with URI-encoded %23 so the user's normal dialer places the MMI code.
 */
@Composable
fun CarrierForwardingScreen(
    exophone: String = ForwardingHelper.DEFAULT_EXOPHONE,
    forwardingConfirmed: Boolean = false,
    forwardingStatus: String? = null,
    forwardingInProgress: Boolean = false,
    forwardingStep: Int = 0,
    forwardingTotalSteps: Int = 0,
    onActivateAutoForwarding: () -> Unit = {},
    onDeactivateAutoForwarding: () -> Unit = {},
    onCheckForwardingStatus: () -> Unit = {},
    onToggleForwardingConfirmed: (Boolean) -> Unit = {},
    onBack: () -> Unit,
    onNotify: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    BackHandler(onBack = onBack)

    val context = LocalContext.current
    val cleanNumber = ForwardingHelper.sanitizeNumber(exophone).ifBlank { ForwardingHelper.DEFAULT_EXOPHONE }
    var selectedCarrier by remember { mutableStateOf(IndianCarrier.JIO) }
    var tappedCodes by remember { mutableStateOf(setOf<String>()) }
    var callPhoneGranted by remember { mutableStateOf(ForwardingHelper.hasCallPhonePermission(context)) }
    var pendingAutoAction by remember { mutableStateOf<String?>(null) }

    val callPhoneLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        callPhoneGranted = granted
        when (pendingAutoAction) {
            "activate" -> onActivateAutoForwarding()
            "deactivate" -> onDeactivateAutoForwarding()
            "check" -> onCheckForwardingStatus()
        }
        pendingAutoAction = null
    }

    val forwardingCodes = remember(cleanNumber) {
        listOf(
            CarrierCodeItem(
                title = "Forward when Busy",
                subtitle = "Routes calls you decline or silence during Meeting Mode straight to your assistant.",
                code = "*67*$cleanNumber#",
                testTag = "carrier_dial_busy_67"
            ),
            CarrierCodeItem(
                title = "Forward when Unanswered",
                subtitle = "Routes missed calls after ~20 seconds to EchoAssist.",
                code = "*61*$cleanNumber#",
                testTag = "carrier_dial_unanswered_61"
            ),
            CarrierCodeItem(
                title = "Forward when Unreachable",
                subtitle = "Covers switched-off phone, airplane mode, or low-signal basements.",
                code = "*62*$cleanNumber#",
                testTag = "carrier_dial_unreachable_62"
            )
        )
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(CreamCanvas)
    ) {
        // Header
        Surface(color = PureCard, border = BorderStroke(1.dp, WarmBorder)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier.testTag("carrier_setup_back_btn")
                ) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = CharcoalInk)
                }
                Spacer(modifier = Modifier.width(4.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Call Forwarding Setup",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = CharcoalInk
                    )
                    Text(
                        text = "3-step Jio / Airtel / Vi setup · $cleanNumber",
                        style = MaterialTheme.typography.bodySmall,
                        color = MutedSlate
                    )
                }
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // 1-Tap Automatic Forwarding Card (sendUssdRequest + ACTION_DIAL fallback)
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    color = PureCard,
                    shadowElevation = 2.dp,
                    border = BorderStroke(1.dp, SageBorder)
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "1-Tap Auto Setup",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = CharcoalInk
                            )
                            Surface(
                                color = SageTint,
                                shape = RoundedCornerShape(999.dp)
                            ) {
                                Text(
                                    text = "One-time SIM setup",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = ForestGreen,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                )
                            }
                        }
                        Text(
                            text = "You only need to do this once per SIM — not for every call. EchoAssist automatically activates busy (*67*), unanswered (*61*), and unreachable (*62*) forwarding to $cleanNumber. If your carrier restricts auto setup, we open your dialer pre-filled.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MutedSlate
                        )

                        if (!callPhoneGranted) {
                            OutlinedButton(
                                onClick = {
                                    pendingAutoAction = null
                                    callPhoneLauncher.launch(Manifest.permission.CALL_PHONE)
                                },
                                border = BorderStroke(1.dp, ForestGreen),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("carrier_grant_call_phone_btn")
                            ) {
                                Text("Allow Phone Permission for 1-Tap Setup", color = ForestGreen)
                            }
                        }

                        if (forwardingInProgress && forwardingTotalSteps > 0) {
                            val progress = (forwardingStep.toFloat() / forwardingTotalSteps.toFloat()).coerceIn(0f, 1f)
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                LinearProgressIndicator(
                                    progress = { progress },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(6.dp)
                                        .clip(RoundedCornerShape(99.dp)),
                                    color = ForestGreen,
                                    trackColor = SageTint
                                )
                                Text(
                                    text = "Applying step ${forwardingStep.coerceAtLeast(1)} of $forwardingTotalSteps…",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = ForestGreen
                                )
                            }
                        }

                        Button(
                            onClick = {
                                if (ForwardingHelper.hasCallPhonePermission(context)) {
                                    onActivateAutoForwarding()
                                } else {
                                    pendingAutoAction = "activate"
                                    callPhoneLauncher.launch(Manifest.permission.CALL_PHONE)
                                }
                            },
                            enabled = !forwardingInProgress,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = ForestGreen,
                                contentColor = Color.White
                            ),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp)
                                .testTag("carrier_auto_activate_all_btn")
                        ) {
                            Icon(Icons.AutoMirrored.Rounded.PhoneForwarded, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = if (forwardingInProgress) "Setting up…" else "1-Tap Activate All (*67*, *61*, *62*)",
                                maxLines = 1
                            )
                        }

                        OutlinedButton(
                            onClick = {
                                if (ForwardingHelper.hasCallPhonePermission(context)) {
                                    onDeactivateAutoForwarding()
                                } else {
                                    pendingAutoAction = "deactivate"
                                    callPhoneLauncher.launch(Manifest.permission.CALL_PHONE)
                                }
                            },
                            enabled = !forwardingInProgress,
                            border = BorderStroke(1.dp, WarmCoral.copy(alpha = 0.7f)),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("carrier_auto_deactivate_btn")
                        ) {
                            Icon(Icons.Rounded.PhoneDisabled, contentDescription = null, tint = WarmCoral, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Turn Off Forwarding (##002#)", color = WarmCoral)
                        }

                        OutlinedButton(
                            onClick = {
                                if (ForwardingHelper.hasCallPhonePermission(context)) {
                                    onCheckForwardingStatus()
                                } else {
                                    pendingAutoAction = "check"
                                    callPhoneLauncher.launch(Manifest.permission.CALL_PHONE)
                                }
                            },
                            enabled = !forwardingInProgress,
                            border = BorderStroke(1.dp, SageBorder),
                            colors = ButtonDefaults.outlinedButtonColors(containerColor = SageTint, contentColor = ForestGreen),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("carrier_check_status_67")
                        ) {
                            Icon(Icons.Rounded.Search, contentDescription = null, tint = ForestGreen, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Check Status (*#67#)", color = ForestGreen, fontWeight = FontWeight.Medium)
                        }

                        HorizontalDivider(color = WarmBorder)

                        Surface(
                            color = if (forwardingConfirmed) SageTint else CoralTint,
                            border = BorderStroke(
                                1.dp,
                                if (forwardingConfirmed) SageBorder else WarmCoral.copy(alpha = 0.45f)
                            ),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Text(
                                        text = "I confirmed *67* forwarding is Active on my SIM",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = CharcoalInk
                                    )
                                    Text(
                                        text = if (forwardingConfirmed) {
                                            "Let AI Answer will busy-forward calls to $cleanNumber."
                                        } else {
                                            "Safety pause on — tapping Let AI Answer won't cut incoming calls until you confirm *67* is active. Dual-SIM: enable *67* on the SIM where you receive calls."
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MutedSlate
                                    )
                                }
                                Switch(
                                    checked = forwardingConfirmed,
                                    onCheckedChange = onToggleForwardingConfirmed,
                                    colors = SwitchDefaults.colors(
                                        checkedThumbColor = Color.White,
                                        checkedTrackColor = ForestGreen,
                                        uncheckedThumbColor = Color.White,
                                        uncheckedTrackColor = WarmBorder
                                    ),
                                    modifier = Modifier.testTag("carrier_confirm_forwarding_switch")
                                )
                            }
                        }

                        if (!forwardingStatus.isNullOrBlank()) {
                            Surface(
                                color = SageTint,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = forwardingStatus,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = ForestGreen,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)
                                )
                            }
                        }
                    }
                }
            }

            // Step 1: Select Indian Carrier
            item {
                StepContainer(
                    stepNumber = 1,
                    title = "Select your SIM carrier (Manual Fallback)",
                    subtitle = "EchoAssist works alongside your normal dialer — conditional forwarding sends unanswered or busy calls to your assistant."
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        IndianCarrier.entries.forEach { carrier ->
                            val selected = selectedCarrier == carrier
                            Surface(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(14.dp))
                                    .clickable { selectedCarrier = carrier }
                                    .testTag("carrier_chip_${carrier.name.lowercase()}"),
                                color = if (selected) SageTint else CreamSurfaceVariant,
                                border = BorderStroke(
                                    width = 1.dp,
                                    color = if (selected) ForestGreen else WarmBorder
                                ),
                                shape = RoundedCornerShape(14.dp)
                            ) {
                                Row(
                                    modifier = Modifier.padding(vertical = 12.dp, horizontal = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.SimCard,
                                        contentDescription = carrier.displayName,
                                        tint = if (selected) ForestGreen else MutedSlate,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = carrier.displayName,
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                        color = if (selected) ForestGreen else CharcoalInk
                                    )
                                }
                            }
                        }
                    }
                    Surface(
                        color = AmberTint,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = selectedCarrier.tip,
                            style = MaterialTheme.typography.bodySmall,
                            color = CharcoalInk,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }
            }

            // Step 2: One-tap tel: dialer buttons for *67*, *61*, *62*
            item {
                StepContainer(
                    stepNumber = 2,
                    title = "Enable forwarding in your dialer",
                    subtitle = "Tap each button to open your phone dialer prefilled with $cleanNumber, then press Call."
                ) {
                    forwardingCodes.forEach { item ->
                        val isTapped = item.code in tappedCodes
                        val dialInteraction = remember(item.code) { MutableInteractionSource() }
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(16.dp),
                            color = CreamCanvas,
                            border = BorderStroke(
                                1.dp,
                                if (isTapped) SageBorder else WarmBorder
                            )
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = item.title,
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = CharcoalInk
                                        )
                                        Text(
                                            text = item.code,
                                            style = MaterialTheme.typography.bodyMedium.copy(
                                                fontFamily = FontFamily.Monospace,
                                                fontWeight = FontWeight.Bold
                                            ),
                                            color = ForestGreen
                                        )
                                    }
                                    if (isTapped) {
                                        Icon(
                                            imageVector = Icons.Rounded.CheckCircle,
                                            contentDescription = "Opened in dialer",
                                            tint = ForestGreen,
                                            modifier = Modifier.size(22.dp)
                                        )
                                    }
                                }
                                Text(
                                    text = item.subtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MutedSlate
                                )
                                Button(
                                    onClick = {
                                        val ok = ForwardingHelper.openCarrierDialer(context, item.code)
                                        if (ok) {
                                            tappedCodes = tappedCodes + item.code
                                            onNotify("Opened ${item.code} in your dialer — press Call on ${selectedCarrier.displayName} SIM")
                                        } else {
                                            onNotify("Could not open dialer for ${item.code}")
                                        }
                                    },
                                    interactionSource = dialInteraction,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = ForestGreen,
                                        contentColor = Color.White
                                    ),
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                        .pressScale(dialInteraction)
                                        .testTag(item.testTag)
                                ) {
                                    Icon(Icons.AutoMirrored.Rounded.PhoneForwarded, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text("Dial ${item.code}", maxLines = 1)
                                }
                            }
                        }
                    }
                }
            }

            // Step 3: Test AI Line & One-Tap Reset All Forwarding (##002#)
            item {
                StepContainer(
                    stepNumber = 3,
                    title = "Test or reset anytime",
                    subtitle = "Verify your EchoAssist line answers cleanly, or turn off all forwarding in one tap."
                ) {
                    OutlinedButton(
                        onClick = {
                            ForwardingHelper.placeCall(context, cleanNumber)
                            onNotify("Opening $cleanNumber in your default dialer")
                        },
                        border = BorderStroke(1.dp, ForestGreen),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("carrier_test_call_exophone"),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(Icons.Rounded.Call, contentDescription = null, tint = ForestGreen, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Test Call Assistant Line ($cleanNumber)", color = ForestGreen)
                    }
                    OutlinedButton(
                        onClick = {
                            val ok = ForwardingHelper.openCarrierDialer(context, "##002#")
                            if (ok) {
                                onNotify("Opened ##002# in your dialer — press Call to reset all forwarding")
                            } else {
                                onNotify("Could not open dialer for ##002#")
                            }
                        },
                        border = BorderStroke(1.dp, WarmCoral.copy(alpha = 0.7f)),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("carrier_reset_all_002")
                    ) {
                        Icon(Icons.Rounded.PhoneDisabled, contentDescription = null, tint = WarmCoral, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Reset All Forwarding (##002#)", color = WarmCoral)
                    }
                }
            }

            item { Spacer(modifier = Modifier.height(16.dp)) }
        }
    }
}

@Composable
private fun StepContainer(
    stepNumber: Int,
    title: String,
    subtitle: String,
    content: @Composable () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = PureCard,
        shadowElevation = 2.dp,
        border = BorderStroke(1.dp, WarmBorder)
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(ForestGreen),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = stepNumber.toString(),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White
                    )
                }
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = CharcoalInk
                )
            }
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MutedSlate
            )
            content()
        }
    }
}
