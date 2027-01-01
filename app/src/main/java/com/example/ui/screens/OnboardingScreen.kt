package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.PhoneForwarded
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Contacts
import androidx.compose.material.icons.rounded.Email
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.LocalShipping
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.PhoneInTalk
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.core.content.ContextCompat
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.model.SUPPORTED_LANGUAGES
import com.example.data.model.VOICE_OPTIONS
import com.example.data.telephony.CallRoleHelper
import com.example.data.telephony.ForwardingHelper
import com.example.ui.EchoUiState
import com.example.ui.components.AiForwardingCard
import com.example.ui.components.pressScale
import com.example.ui.theme.CharcoalInk
import com.example.ui.theme.CoralTint
import com.example.ui.theme.CreamCanvas
import com.example.ui.theme.ForestGreen
import com.example.ui.theme.MutedSlate
import com.example.ui.theme.PureCard
import com.example.ui.theme.SageBorder
import com.example.ui.theme.SageTint
import com.example.ui.theme.WarmBorder
import com.example.ui.theme.WarmCoral
import com.example.ui.theme.scriptFontFamily

@Composable
fun OnboardingScreen(
    state: EchoUiState,
    onSignInEmail: (String, String) -> Unit,
    onSignUpEmail: (String, String) -> Unit,
    onContinueDemo: () -> Unit,
    onSetStep: (Int) -> Unit,
    onToggleLanguage: (String) -> Unit,
    onSelectVoice: (String) -> Unit,
    onPreviewVoice: (String) -> Unit,
    onForwardingNumberChange: (String) -> Unit,
    onActivateForwarding: () -> Unit,
    onDeactivateForwarding: () -> Unit,
    onComplete: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    var emailInput by remember { mutableStateOf(state.profile.phone.takeIf { it.contains("@") } ?: "") }
    var passwordInput by remember { mutableStateOf("") }
    var isCreateAccount by remember { mutableStateOf(false) }
    var nameInput by remember { mutableStateOf(state.profile.displayName.takeIf { it != "EchoAssist User" } ?: "") }
    val context = LocalContext.current
    var callLogPhoneGranted by remember {
        val perms = listOf(
            Manifest.permission.READ_CALL_LOG,
            Manifest.permission.READ_PHONE_STATE
        )
        mutableStateOf(
            perms.all {
                ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
            }
        )
    }
    var contactsGranted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    var micGranted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    var callPhoneGranted by remember {
        mutableStateOf(ForwardingHelper.hasCallPhonePermission(context))
    }
    var notifGranted by remember {
        mutableStateOf(
            Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    var roleAck by remember { mutableStateOf(CallRoleHelper.isCallScreeningRoleHeld(context)) }
    var overlayGranted by remember { mutableStateOf(CallRoleHelper.canDrawOverlays(context)) }
    var answerCallsGranted by remember { mutableStateOf(CallRoleHelper.hasAnswerPhoneCallsPermission(context)) }
    var deliveryListenerGranted by remember {
        mutableStateOf(CallRoleHelper.isNotificationListenerEnabled(context))
    }

    val roleLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        roleAck = CallRoleHelper.isCallScreeningRoleHeld(context)
    }
    val overlayLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        overlayGranted = CallRoleHelper.canDrawOverlays(context)
    }
    val answerCallsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> answerCallsGranted = granted }
    val deliveryListenerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        deliveryListenerGranted = CallRoleHelper.isNotificationListenerEnabled(context)
    }
    val callLogPhoneLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        callLogPhoneGranted = results.values.all { it }
    }
    val contactsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> contactsGranted = granted }
    val micLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> micGranted = granted }
    val callPhoneLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> callPhoneGranted = granted }
    val notifLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> notifGranted = granted }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(CreamCanvas),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 560.dp)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp)
        ) {
            // Brand Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(ForestGreen),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.GraphicEq,
                        contentDescription = "EchoAssist logo",
                        tint = Color.White,
                        modifier = Modifier.size(22.dp)
                    )
                }
                Column {
                    Text(
                        text = "EchoAssist",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = CharcoalInk
                    )
                    Text(
                        text = "Personal Call Assistant",
                        style = MaterialTheme.typography.bodySmall,
                        color = MutedSlate
                    )
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            // 3-step progress bar (UI.md)
            val progress = (state.onboardingStep + 1) / 3f
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = when (state.onboardingStep) {
                        0 -> "Step 1 of 3 · Account"
                        1 -> "Step 2 of 3 · Permissions"
                        else -> "Step 3 of 3 · Languages & Voice"
                    },
                    style = MaterialTheme.typography.labelLarge,
                    color = ForestGreen
                )
                if (state.onboardingStep > 0) {
                    IconButton(
                        onClick = { onSetStep(state.onboardingStep - 1) },
                        modifier = Modifier.testTag("onboarding_back_btn")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Previous step",
                            tint = CharcoalInk
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(99.dp)),
                color = ForestGreen,
                trackColor = SageTint
            )

            Spacer(modifier = Modifier.height(22.dp))

            AnimatedContent(targetState = state.onboardingStep, label = "onboarding_step") { step ->
                when (step) {
                    0 -> EmailAuthStepContent(
                        emailInput = emailInput,
                        onEmailChange = { emailInput = it },
                        passwordInput = passwordInput,
                        onPasswordChange = { passwordInput = it },
                        isCreateAccount = isCreateAccount,
                        onToggleMode = { isCreateAccount = it },
                        state = state,
                        onSubmit = {
                            if (isCreateAccount) onSignUpEmail(emailInput, passwordInput)
                            else onSignInEmail(emailInput, passwordInput)
                        },
                        onContinueDemo = onContinueDemo
                    )
                    1 -> PermissionsStepContent(
                        roleAck = roleAck,
                        overlayGranted = overlayGranted,
                        answerCallsGranted = answerCallsGranted,
                        deliveryListenerGranted = deliveryListenerGranted,
                        callLogPhoneGranted = callLogPhoneGranted,
                        callPhoneGranted = callPhoneGranted,
                        contactsGranted = contactsGranted,
                        micGranted = micGranted,
                        notifGranted = notifGranted,
                        onAckRole = {
                            val roleIntent = CallRoleHelper.createRequestRoleIntent(context)
                            if (roleIntent != null) {
                                runCatching { roleLauncher.launch(roleIntent) }
                            }
                        },
                        onRequestOverlay = {
                            runCatching {
                                overlayLauncher.launch(CallRoleHelper.createOverlayPermissionIntent(context))
                            }
                        },
                        onRequestAnswerCalls = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                answerCallsLauncher.launch(Manifest.permission.ANSWER_PHONE_CALLS)
                            } else {
                                answerCallsGranted = true
                            }
                        },
                        onOpenDeliveryListener = {
                            runCatching {
                                deliveryListenerLauncher.launch(
                                    CallRoleHelper.createNotificationListenerSettingsIntent()
                                )
                            }
                        },
                        onRequestCallLogPhone = {
                            val perms = arrayOf(
                                Manifest.permission.READ_CALL_LOG,
                                Manifest.permission.READ_PHONE_STATE
                            )
                            callLogPhoneLauncher.launch(perms)
                        },
                        onRequestCallPhone = { callPhoneLauncher.launch(Manifest.permission.CALL_PHONE) },
                        onRequestContacts = { contactsLauncher.launch(Manifest.permission.READ_CONTACTS) },
                        onRequestMic = { micLauncher.launch(Manifest.permission.RECORD_AUDIO) },
                        onRequestNotif = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            } else {
                                notifGranted = true
                            }
                        },
                        forwardingNumber = state.forwardingNumber,
                        forwardingStatus = state.forwardingStatus,
                        forwardingInProgress = state.forwardingInProgress,
                        forwardingStep = state.forwardingStep,
                        forwardingTotalSteps = state.forwardingTotalSteps,
                        onForwardingNumberChange = onForwardingNumberChange,
                        onActivateForwarding = onActivateForwarding,
                        onDeactivateForwarding = onDeactivateForwarding,
                        onContinue = { onSetStep(2) }
                    )
                    else -> LanguageVoiceStepContent(
                        nameInput = nameInput,
                        onNameChange = { nameInput = it },
                        selectedLanguages = state.profile.preferredLanguages,
                        selectedVoiceId = state.profile.voiceId,
                        onToggleLanguage = onToggleLanguage,
                        onSelectVoice = onSelectVoice,
                        onPreviewVoice = onPreviewVoice,
                        onFinish = { onComplete(nameInput) }
                    )
                }
            }
        }
    }
}

@Composable
private fun EmailAuthStepContent(
    emailInput: String,
    onEmailChange: (String) -> Unit,
    passwordInput: String,
    onPasswordChange: (String) -> Unit,
    isCreateAccount: Boolean,
    onToggleMode: (Boolean) -> Unit,
    state: EchoUiState,
    onSubmit: () -> Unit,
    onContinueDemo: () -> Unit
) {
    var showPassword by remember { mutableStateOf(false) }
    val demoInteraction = remember { MutableInteractionSource() }
    val submitInteraction = remember { MutableInteractionSource() }

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        // Hero card
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(24.dp),
            color = ForestGreen
        ) {
            Column(modifier = Modifier.padding(22.dp)) {
                Text(
                    text = "Answer smartly when you're busy.",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "Screen unknown & delivery calls in Telugu, Hindi, and English with live transcripts and one-tap takeover.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.White.copy(alpha = 0.86f)
                )
            }
        }

        // Instant Demo / Skip Login button
        Button(
            onClick = onContinueDemo,
            interactionSource = demoInteraction,
            colors = ButtonDefaults.buttonColors(containerColor = ForestGreen, contentColor = Color.White),
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
                .pressScale(demoInteraction)
                .testTag("continue_demo_user_btn"),
            shape = RoundedCornerShape(16.dp)
        ) {
            Text("Continue as Demo User (Skip Login)", fontWeight = FontWeight.SemiBold)
            Spacer(modifier = Modifier.width(8.dp))
            Icon(Icons.AutoMirrored.Rounded.ArrowForward, contentDescription = null, modifier = Modifier.size(18.dp))
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            HorizontalDivider(modifier = Modifier.weight(1f))
            Text(
                text = "or use Email & Password",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            HorizontalDivider(modifier = Modifier.weight(1f))
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = !isCreateAccount,
                onClick = { onToggleMode(false) },
                label = { Text("Sign In") },
                modifier = Modifier.testTag("auth_mode_signin")
            )
            FilterChip(
                selected = isCreateAccount,
                onClick = { onToggleMode(true) },
                label = { Text("Create Account") },
                modifier = Modifier.testTag("auth_mode_signup")
            )
        }

        OutlinedTextField(
            value = emailInput,
            onValueChange = onEmailChange,
            label = { Text("Email Address") },
            placeholder = { Text("you@example.com") },
            leadingIcon = { Icon(Icons.Rounded.Email, contentDescription = null) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("email_input"),
            shape = RoundedCornerShape(14.dp)
        )

        OutlinedTextField(
            value = passwordInput,
            onValueChange = onPasswordChange,
            label = { Text("Password") },
            placeholder = { Text("At least 6 characters") },
            leadingIcon = { Icon(Icons.Rounded.Lock, contentDescription = null) },
            trailingIcon = {
                IconButton(onClick = { showPassword = !showPassword }) {
                    Icon(
                        imageVector = if (showPassword) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                        contentDescription = if (showPassword) "Hide password" else "Show password"
                    )
                }
            },
            visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("password_input"),
            shape = RoundedCornerShape(14.dp)
        )

        Button(
            onClick = onSubmit,
            enabled = !state.authLoading,
            interactionSource = submitInteraction,
            colors = ButtonDefaults.buttonColors(containerColor = ForestGreen, contentColor = Color.White),
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
                .pressScale(submitInteraction)
                .testTag("email_auth_submit_btn"),
            shape = RoundedCornerShape(16.dp)
        ) {
            if (state.authLoading) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), color = Color.White, strokeWidth = 2.dp)
            } else {
                Text(if (isCreateAccount) "Create Account & Continue" else "Sign In & Continue")
            }
        }

        state.authMessage?.let { msg ->
            Surface(
                color = SageTint,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, SageBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = msg,
                    style = MaterialTheme.typography.bodySmall,
                    color = ForestGreen,
                    modifier = Modifier.padding(12.dp)
                )
            }
        }
        state.authError?.let { err ->
            Surface(
                color = CoralTint,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = err,
                    style = MaterialTheme.typography.bodySmall,
                    color = WarmCoral,
                    modifier = Modifier.padding(12.dp)
                )
            }
        }

        Text(
            text = "Sign in with your email and password, or tap \"Continue as Demo User\" to explore right away.",
            style = MaterialTheme.typography.bodySmall,
            color = MutedSlate
        )
    }
}

@Composable
private fun PermissionsStepContent(
    roleAck: Boolean,
    overlayGranted: Boolean,
    answerCallsGranted: Boolean,
    deliveryListenerGranted: Boolean,
    callLogPhoneGranted: Boolean,
    callPhoneGranted: Boolean,
    contactsGranted: Boolean,
    micGranted: Boolean,
    notifGranted: Boolean,
    onAckRole: () -> Unit,
    onRequestOverlay: () -> Unit,
    onRequestAnswerCalls: () -> Unit,
    onOpenDeliveryListener: () -> Unit,
    onRequestCallLogPhone: () -> Unit,
    onRequestCallPhone: () -> Unit,
    onRequestContacts: () -> Unit,
    onRequestMic: () -> Unit,
    onRequestNotif: () -> Unit,
    forwardingNumber: String,
    forwardingStatus: String?,
    forwardingInProgress: Boolean,
    forwardingStep: Int,
    forwardingTotalSteps: Int,
    onForwardingNumberChange: (String) -> Unit,
    onActivateForwarding: () -> Unit,
    onDeactivateForwarding: () -> Unit,
    onContinue: () -> Unit
) {
    val continueInteraction = remember { MutableInteractionSource() }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            text = "Keep your built-in dialer",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.SemiBold,
            color = CharcoalInk
        )
        Text(
            text = "EchoAssist works quietly alongside your phone's built-in dialer. Only Caller ID & Spam permission is needed to screen calls.",
            style = MaterialTheme.typography.bodyMedium,
            color = MutedSlate
        )

        PermissionExplainCard(
            icon = Icons.Rounded.Shield,
            title = "Caller ID & Spam Protection",
            reason = "Screens unknown calls, silently blocks telemarketing spam on-device, and routes busy calls to your assistant — without replacing your dialer.",
            actionLabel = if (roleAck) "Active" else "Enable",
            granted = roleAck,
            testTag = "perm_role_btn",
            onAction = onAckRole
        )
        PermissionExplainCard(
            icon = Icons.Rounded.Layers,
            title = "Display Over Other Apps",
            reason = "Shows the 'Let AI Answer' button and Live Transcript over your phone screen.",
            actionLabel = if (overlayGranted) "Enabled" else "Allow",
            granted = overlayGranted,
            testTag = "perm_overlay_btn",
            onAction = onRequestOverlay
        )
        PermissionExplainCard(
            icon = Icons.Rounded.PhoneInTalk,
            title = "Quick AI Pickup",
            reason = "Lets the 'Let AI Answer' button hand a ringing call straight to your assistant.",
            actionLabel = if (answerCallsGranted) "Granted" else "Allow",
            granted = answerCallsGranted,
            testTag = "perm_answer_calls_btn",
            onAction = onRequestAnswerCalls
        )
        PermissionExplainCard(
            icon = Icons.AutoMirrored.Rounded.PhoneForwarded,
            title = "1-Tap Auto Forwarding",
            reason = "Lets EchoAssist set up busy, missed, and unreachable forwarding in one tap. This is a one-time SIM setup — not needed for every call.",
            actionLabel = if (callPhoneGranted) "Granted" else "Allow",
            granted = callPhoneGranted,
            testTag = "perm_call_phone_btn",
            onAction = onRequestCallPhone
        )
        PermissionExplainCard(
            icon = Icons.Rounded.LocalShipping,
            title = "Smart Delivery Alerts (Optional)",
            reason = "Notices Swiggy, Zomato, Amazon, Flipkart, or Blinkit arrival alerts to recognize delivery calls faster. Never reads message bodies or OTPs.",
            actionLabel = if (deliveryListenerGranted) "Enabled" else "Opt In",
            granted = deliveryListenerGranted,
            testTag = "perm_delivery_notif_listener_btn",
            onAction = onOpenDeliveryListener
        )
        PermissionExplainCard(
            icon = Icons.Rounded.History,
            title = "Call History Sync (Optional)",
            reason = "Shows recent incoming and missed calls inside your EchoAssist feed alongside handled calls.",
            actionLabel = if (callLogPhoneGranted) "Granted" else "Allow",
            granted = callLogPhoneGranted,
            testTag = "perm_call_log_phone_btn",
            onAction = onRequestCallLogPhone
        )
        PermissionExplainCard(
            icon = Icons.Rounded.Contacts,
            title = "Contacts Access",
            reason = "Shows caller names and lets VIP family contacts ring straight through.",
            actionLabel = if (contactsGranted) "Granted" else "Allow",
            granted = contactsGranted,
            testTag = "perm_contacts_btn",
            onAction = onRequestContacts
        )
        PermissionExplainCard(
            icon = Icons.Rounded.Mic,
            title = "Microphone",
            reason = "Needed only when you tap Take Over to speak directly to the caller.",
            actionLabel = if (micGranted) "Granted" else "Allow",
            granted = micGranted,
            testTag = "perm_mic_btn",
            onAction = onRequestMic
        )
        PermissionExplainCard(
            icon = Icons.Rounded.NotificationsActive,
            title = "Notifications",
            reason = "Delivers live call banners, blocked spam digests, and instant call summaries.",
            actionLabel = if (notifGranted) "Granted" else "Allow",
            granted = notifGranted,
            testTag = "perm_notif_btn",
            onAction = onRequestNotif
        )

        Spacer(modifier = Modifier.height(4.dp))
        AiForwardingCard(
            virtualNumber = forwardingNumber,
            statusMessage = forwardingStatus,
            inProgress = forwardingInProgress,
            currentStep = forwardingStep,
            totalSteps = forwardingTotalSteps,
            onVirtualNumberChange = onForwardingNumberChange,
            onActivateForwarding = onActivateForwarding,
            onDeactivateForwarding = onDeactivateForwarding
        )

        Spacer(modifier = Modifier.height(6.dp))
        Button(
            onClick = onContinue,
            interactionSource = continueInteraction,
            colors = ButtonDefaults.buttonColors(containerColor = ForestGreen, contentColor = Color.White),
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
                .pressScale(continueInteraction)
                .testTag("permissions_continue_btn"),
            shape = RoundedCornerShape(16.dp)
        ) {
            Text("Continue to Voice Setup")
            Spacer(modifier = Modifier.width(8.dp))
            Icon(Icons.AutoMirrored.Rounded.ArrowForward, contentDescription = null, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
private fun PermissionExplainCard(
    icon: ImageVector,
    title: String,
    reason: String,
    actionLabel: String,
    granted: Boolean,
    testTag: String,
    onAction: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = PureCard,
        shadowElevation = 2.dp,
        border = BorderStroke(1.dp, if (granted) SageBorder else WarmBorder)
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(SageTint),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (granted) Icons.Rounded.CheckCircle else icon,
                    contentDescription = title,
                    tint = ForestGreen,
                    modifier = Modifier.size(22.dp)
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = CharcoalInk)
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = reason,
                    style = MaterialTheme.typography.bodySmall,
                    color = MutedSlate
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            OutlinedButton(
                onClick = onAction,
                enabled = !granted,
                border = BorderStroke(1.dp, if (granted) SageBorder else ForestGreen),
                modifier = Modifier.testTag(testTag),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text(actionLabel, maxLines = 1, color = ForestGreen)
            }
        }
    }
}

@Composable
private fun LanguageVoiceStepContent(
    nameInput: String,
    onNameChange: (String) -> Unit,
    selectedLanguages: List<String>,
    selectedVoiceId: String,
    onToggleLanguage: (String) -> Unit,
    onSelectVoice: (String) -> Unit,
    onPreviewVoice: (String) -> Unit,
    onFinish: () -> Unit
) {
    val launchInteraction = remember { MutableInteractionSource() }
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(
            text = "Pick your assistant voice & languages",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.SemiBold,
            color = CharcoalInk
        )
        OutlinedTextField(
            value = nameInput,
            onValueChange = onNameChange,
            label = { Text("Your Display Name (optional)") },
            placeholder = { Text("e.g., Sai") },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("display_name_input"),
            shape = RoundedCornerShape(16.dp)
        )

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Preferred Languages (up to 3)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = CharcoalInk)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SUPPORTED_LANGUAGES.forEach { lang ->
                    val selected = lang.code in selectedLanguages
                    Surface(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(16.dp))
                            .clickable { onToggleLanguage(lang.code) }
                            .testTag("lang_${lang.code}"),
                        color = if (selected) SageTint else PureCard,
                        border = BorderStroke(
                            1.dp,
                            if (selected) ForestGreen else WarmBorder
                        ),
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Column(
                            modifier = Modifier.padding(vertical = 12.dp, horizontal = 8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = lang.nativeLabel,
                                style = MaterialTheme.typography.titleSmall.copy(
                                    fontFamily = scriptFontFamily(lang.nativeLabel)
                                ),
                                fontWeight = FontWeight.SemiBold,
                                color = if (selected) ForestGreen else CharcoalInk,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = lang.label.substringBefore(" "),
                                style = MaterialTheme.typography.labelSmall,
                                color = MutedSlate
                            )
                        }
                    }
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Assistant Voice", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = CharcoalInk)
            VOICE_OPTIONS.forEach { voice ->
                val selected = voice.id == selectedVoiceId
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .clickable { onSelectVoice(voice.id) }
                        .testTag("voice_${voice.id}"),
                    color = if (selected) SageTint else PureCard,
                    border = BorderStroke(
                        1.dp,
                        if (selected) ForestGreen else WarmBorder
                    ),
                    shape = RoundedCornerShape(18.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(voice.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = CharcoalInk)
                            Text(
                                text = voice.style,
                                style = MaterialTheme.typography.bodySmall,
                                color = MutedSlate
                            )
                        }
                        IconButton(
                            onClick = { onPreviewVoice(voice.id) },
                            modifier = Modifier.testTag("preview_voice_${voice.id}")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PlayArrow,
                                contentDescription = "Play ${voice.name} voice sample",
                                tint = ForestGreen
                            )
                        }
                    }
                }
            }
        }

        Button(
            onClick = onFinish,
            interactionSource = launchInteraction,
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp)
                .pressScale(launchInteraction)
                .testTag("finish_onboarding_btn"),
            colors = ButtonDefaults.buttonColors(containerColor = ForestGreen, contentColor = Color.White),
            shape = RoundedCornerShape(16.dp)
        ) {
            Text("Launch EchoAssist", fontWeight = FontWeight.SemiBold)
        }
        Spacer(modifier = Modifier.height(12.dp))
    }
}
