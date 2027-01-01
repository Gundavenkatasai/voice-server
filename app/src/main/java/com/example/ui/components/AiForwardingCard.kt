package com.example.ui.components

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PhoneForwarded
import androidx.compose.material.icons.rounded.PhoneDisabled
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.data.telephony.ForwardingHelper
import com.example.ui.theme.CharcoalInk
import com.example.ui.theme.CoralTint
import com.example.ui.theme.ForestGreen
import com.example.ui.theme.MutedSlate
import com.example.ui.theme.PureCard
import com.example.ui.theme.SageTint
import com.example.ui.theme.WarmBorder
import com.example.ui.theme.WarmCoral

/**
 * Shared 1-tap Call Forwarding card styled in Cream, Pure White, Forest Green, and Warm Coral.
 * Consumer-friendly copy with zero developer jargon.
 */
@Composable
fun AiForwardingCard(
    virtualNumber: String,
    statusMessage: String?,
    onVirtualNumberChange: (String) -> Unit,
    onActivateForwarding: () -> Unit,
    onDeactivateForwarding: () -> Unit,
    modifier: Modifier = Modifier,
    inProgress: Boolean = false,
    currentStep: Int = 0,
    totalSteps: Int = 0
) {
    val context = LocalContext.current
    var pendingAction by remember { mutableStateOf<String?>(null) }

    val callPhoneLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        when (pendingAction) {
            "activate" -> onActivateForwarding()
            "deactivate" -> onDeactivateForwarding()
        }
        pendingAction = null
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = PureCard,
        border = BorderStroke(1.dp, WarmBorder),
        shadowElevation = 2.dp
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.PhoneForwarded,
                    contentDescription = "Call Forwarding",
                    tint = ForestGreen,
                    modifier = Modifier.size(20.dp)
                )
                Text(
                    text = "Quick Call Forwarding",
                    style = MaterialTheme.typography.titleMedium,
                    color = CharcoalInk
                )
            }
            Text(
                text = "One-time SIM setup — you don't need to repeat this for every call. Forward busy, missed, and unreachable calls automatically in one tap.",
                style = MaterialTheme.typography.bodySmall,
                color = MutedSlate
            )

            OutlinedTextField(
                value = virtualNumber,
                onValueChange = onVirtualNumberChange,
                label = { Text("Assistant Forwarding Number") },
                placeholder = { Text(ForwardingHelper.DEFAULT_EXOPHONE) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("ai_virtual_number_input"),
                shape = RoundedCornerShape(14.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = ForestGreen,
                    unfocusedBorderColor = WarmBorder,
                    focusedContainerColor = PureCard,
                    unfocusedContainerColor = PureCard
                )
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = {
                        if (ForwardingHelper.hasCallPhonePermission(context)) {
                            onActivateForwarding()
                        } else {
                            pendingAction = "activate"
                            callPhoneLauncher.launch(Manifest.permission.CALL_PHONE)
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = ForestGreen,
                        contentColor = Color.White
                    ),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .weight(1.25f)
                        .height(48.dp)
                        .testTag("activate_ai_forwarding_btn")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.PhoneForwarded,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Turn On", maxLines = 1)
                }

                OutlinedButton(
                    onClick = {
                        if (ForwardingHelper.hasCallPhonePermission(context)) {
                            onDeactivateForwarding()
                        } else {
                            pendingAction = "deactivate"
                            callPhoneLauncher.launch(Manifest.permission.CALL_PHONE)
                        }
                    },
                    border = BorderStroke(1.dp, WarmCoral.copy(alpha = 0.65f)),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.outlinedButtonColors(containerColor = CoralTint.copy(alpha = 0.4f)),
                    modifier = Modifier
                        .weight(0.95f)
                        .height(48.dp)
                        .testTag("deactivate_ai_btn")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PhoneDisabled,
                        contentDescription = null,
                        tint = WarmCoral,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Turn Off", color = WarmCoral, maxLines = 1, fontWeight = FontWeight.SemiBold)
                }
            }

            if (inProgress && totalSteps > 0) {
                val frac = (currentStep.toFloat() / totalSteps.toFloat()).coerceIn(0f, 1f)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    LinearProgressIndicator(
                        progress = { frac },
                        modifier = Modifier.fillMaxWidth().height(6.dp),
                        color = ForestGreen,
                        trackColor = SageTint
                    )
                    Text(
                        text = "Step ${currentStep.coerceAtLeast(1)} of $totalSteps",
                        style = MaterialTheme.typography.labelSmall,
                        color = ForestGreen
                    )
                }
            }

            if (!statusMessage.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = SageTint,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = statusMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = ForestGreen,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)
                    )
                }
            }
        }
    }
}
