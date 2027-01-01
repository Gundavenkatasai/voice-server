package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.model.AppTab
import com.example.ui.EchoUiState
import com.example.ui.EchoViewModel
import com.example.ui.components.AcousticWaveBars
import com.example.ui.components.AskAiCallSheet
import com.example.ui.components.ScenarioPickerSheet
import com.example.ui.screens.AssistantScreen
import com.example.ui.screens.CallDetailScreen
import com.example.ui.screens.CallFeedScreen
import com.example.ui.screens.CarrierForwardingScreen
import com.example.ui.screens.LiveCallScreen
import com.example.ui.screens.OnboardingScreen
import com.example.ui.screens.RulesScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.theme.CreamCanvas
import com.example.ui.theme.EchoAssistTheme
import com.example.ui.theme.ForestGreen
import com.example.ui.theme.MutedSlate
import com.example.ui.theme.PureCard
import com.example.ui.theme.SageTint
import com.example.ui.theme.WarmBorder
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val viewModel: EchoViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleOverlayIntent(intent)
        setContent {
            EchoAssistTheme(darkTheme = false) {
                val state by viewModel.uiState.collectAsStateWithLifecycle()
                EchoAssistRoot(state = state, viewModel = viewModel)
            }
        }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleOverlayIntent(intent)
    }

    private fun handleOverlayIntent(intent: android.content.Intent?) {
        val detailCallId = intent?.getStringExtra(com.example.data.telephony.LiveCallOverlayService.EXTRA_OPEN_CALL_DETAIL_ID)
        if (!detailCallId.isNullOrBlank()) {
            viewModel.openCallDetail(detailCallId)
            return
        }
        val liveCallId = intent?.getStringExtra(com.example.data.telephony.LiveCallOverlayService.EXTRA_OPEN_LIVE_CALL_ID)
        if (!liveCallId.isNullOrBlank()) {
            viewModel.focusLiveCall(liveCallId)
            return
        }
        if (intent?.getBooleanExtra(com.example.data.telephony.IncomingCallOverlayService.EXTRA_OPEN_CARRIER_SETUP, false) == true) {
            viewModel.setShowCarrierSetup(true)
        }
    }
}

@Composable
private fun EchoAssistRoot(
    state: EchoUiState,
    viewModel: EchoViewModel
) {
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var liveCallMinimized by remember { mutableStateOf(false) }

    // Automatically reopen full-screen Live Call Sheet whenever a new call starts
    LaunchedEffect(state.activeLiveCallId) {
        if (state.activeLiveCallId != null) {
            liveCallMinimized = false
        }
    }

    LaunchedEffect(state.statusBanner) {
        val msg = state.statusBanner ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.clearBanner()
    }

    if ((state.session == null || !state.profile.onboardingComplete) && state.activeLiveCall == null) {
        Scaffold(
            containerColor = CreamCanvas,
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(snackbarHostState) }
        ) { innerPadding ->
            OnboardingScreen(
                state = state,
                onSignInEmail = viewModel::signInEmail,
                onSignUpEmail = viewModel::signUpEmail,
                onContinueDemo = viewModel::continueAsDemoUser,
                onSetStep = viewModel::setOnboardingStep,
                onToggleLanguage = viewModel::togglePreferredLanguage,
                onSelectVoice = viewModel::selectVoice,
                onPreviewVoice = viewModel::previewVoice,
                onForwardingNumberChange = viewModel::setForwardingNumber,
                onActivateForwarding = viewModel::activateAiForwarding,
                onDeactivateForwarding = viewModel::deactivateAiForwarding,
                onComplete = viewModel::completeOnboarding,
                modifier = Modifier.padding(innerPadding)
            )
        }
        return
    }

    val showingLiveCallFullScreen = state.activeLiveCall != null && !liveCallMinimized && state.selectedCallDetail == null

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val isExpanded = maxWidth >= 700.dp

        Scaffold(
            containerColor = CreamCanvas,
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            floatingActionButton = {
                val showFab = state.activeTab == AppTab.CALLS &&
                    state.selectedCallDetail == null &&
                    !state.showCarrierSetup &&
                    !showingLiveCallFullScreen
                if (showFab) {
                    ExtendedFloatingActionButton(
                        onClick = { viewModel.setShowOutboundCallSheet(true) },
                        containerColor = ForestGreen,
                        contentColor = Color.White,
                        icon = { Icon(Icons.Rounded.Call, contentDescription = null) },
                        text = { Text("Ask AI to Call", fontWeight = FontWeight.SemiBold) },
                        modifier = Modifier.testTag("calls_ask_ai_fab")
                    )
                }
            },
            bottomBar = {
                if (!isExpanded && state.selectedCallDetail == null && !state.showCarrierSetup && !showingLiveCallFullScreen) {
                    EchoBottomNavBar(
                        activeTab = state.activeTab,
                        onSelectTab = viewModel::selectTab
                    )
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (isExpanded && state.selectedCallDetail == null && !state.showCarrierSetup && !showingLiveCallFullScreen) {
                    EchoNavRail(
                        activeTab = state.activeTab,
                        onSelectTab = viewModel::selectTab
                    )
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .background(CreamCanvas),
                    contentAlignment = Alignment.TopCenter
                ) {
                    Column(
                        modifier = Modifier
                            .widthIn(max = 680.dp)
                            .fillMaxSize()
                    ) {
                        // Sleek Forest Green floating banner when user minimizes an active call
                        val liveCall = state.activeLiveCall
                        AnimatedVisibility(
                            visible = liveCall != null && (liveCallMinimized || state.selectedCallDetail != null)
                        ) {
                            if (liveCall != null) {
                                Surface(
                                    color = ForestGreen,
                                    contentColor = Color.White,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            viewModel.closeCallDetail()
                                            liveCallMinimized = false
                                        }
                                        .testTag("active_call_banner")
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 20.dp, vertical = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            AcousticWaveBars(
                                                active = true,
                                                color = CreamCanvas,
                                                modifier = Modifier.size(width = 24.dp, height = 14.dp)
                                            )
                                            Text(
                                                text = "Active Call · ${liveCall.callerName ?: liveCall.callerNumber} (${EchoViewModel.formatDuration(state.liveCallSeconds)})",
                                                style = MaterialTheme.typography.labelLarge,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                        }
                                        Text(
                                            text = "Open →",
                                            style = MaterialTheme.typography.labelLarge,
                                            color = CreamCanvas
                                        )
                                    }
                                }
                            }
                        }

                        val detailCall = state.selectedCallDetail
                        when {
                            detailCall != null -> CallDetailScreen(
                                call = detailCall,
                                onBack = viewModel::closeCallDetail,
                                onMarkSpam = { viewModel.markCallAsSpam(detailCall.id) },
                                onSaveContact = { viewModel.saveCallerAsContact(detailCall.id) },
                                onDeleteRecording = { viewModel.deleteCallRecording(detailCall.id) },
                                onPlaySummaryAudio = { viewModel.speakTranscriptSummary(detailCall) },
                                onStopAudio = viewModel::stopSpeaking,
                                onResolveRecordingUrl = viewModel::resolveRecordingPlaybackUrl,
                                modifier = Modifier.weight(1f)
                            )
                            state.showCarrierSetup -> CarrierForwardingScreen(
                                exophone = state.forwardingNumber,
                                forwardingConfirmed = state.forwardingConfirmed,
                                forwardingStatus = state.forwardingStatus,
                                forwardingInProgress = state.forwardingInProgress,
                                forwardingStep = state.forwardingStep,
                                forwardingTotalSteps = state.forwardingTotalSteps,
                                onActivateAutoForwarding = viewModel::activateAiForwarding,
                                onDeactivateAutoForwarding = viewModel::deactivateAiForwarding,
                                onCheckForwardingStatus = viewModel::checkBusyForwardingStatus,
                                onToggleForwardingConfirmed = viewModel::setForwardingConfirmed,
                                onBack = { viewModel.setShowCarrierSetup(false) },
                                onNotify = { msg -> scope.launch { snackbarHostState.showSnackbar(msg) } },
                                modifier = Modifier.weight(1f)
                            )
                            showingLiveCallFullScreen -> LiveCallScreen(
                                state = state,
                                onMinimize = { liveCallMinimized = true },
                                onSendCallerMessage = viewModel::sendCallerMessage,
                                onSendNudge = viewModel::sendQuickNudge,
                                onToggleTts = viewModel::toggleTtsEnabled,
                                onTakeOver = viewModel::takeOverCall,
                                onEndCall = viewModel::endLiveCall,
                                onCycleAudioRoute = viewModel::cycleLiveAudioRoute,
                                onToggleMicMute = viewModel::toggleLiveMicMute,
                                modifier = Modifier.weight(1f)
                            )
                            else -> AnimatedContent(
                                targetState = state.activeTab,
                                transitionSpec = {
                                    fadeIn(tween(220)) togetherWith fadeOut(tween(160))
                                },
                                label = "main_tab_transition",
                                modifier = Modifier.weight(1f)
                            ) { tab ->
                                when (tab) {
                                    AppTab.CALLS -> CallFeedScreen(
                                        state = state,
                                        onSearchChange = viewModel::setSearchQuery,
                                        onFilterSelect = viewModel::setFilter,
                                        onToggleScreening = viewModel::toggleAiScreening,
                                        onCallClick = viewModel::openCallDetail,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                    AppTab.ASSISTANT -> AssistantScreen(
                                        state = state,
                                        onSelectVoice = viewModel::selectVoice,
                                        onPreviewVoice = viewModel::previewVoice,
                                        onToggleLanguage = viewModel::togglePreferredLanguage,
                                        onUpdateRules = viewModel::updateRules,
                                        onOpenSampleCallSheet = { viewModel.setShowScenarioPicker(true) },
                                        onOpenAskAiCall = { viewModel.setShowOutboundCallSheet(true) },
                                        modifier = Modifier.fillMaxSize()
                                    )
                                    AppTab.RULES -> RulesScreen(
                                        state = state,
                                        onUpdateRules = viewModel::updateRules,
                                        onToggleBlockedPrefix = viewModel::toggleBlockedPrefix,
                                        onToggleDisclosure = viewModel::toggleAiDisclosure,
                                        onAddVip = viewModel::addVipContact,
                                        onToggleVipBypass = viewModel::toggleVipBypass,
                                        onRemoveVip = viewModel::removeVipContact,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                    AppTab.SETTINGS -> SettingsScreen(
                                        state = state,
                                        onDeleteAllRecordings = viewModel::deleteAllRecordings,
                                        onClearHistory = viewModel::clearCallHistory,
                                        onDeleteAccount = viewModel::deleteAccountData,
                                        onSignOut = viewModel::signOut,
                                        onOpenCarrierSetup = { viewModel.setShowCarrierSetup(true) },
                                        onSyncCallLog = viewModel::syncDeviceCallLog,
                                        onSyncContacts = viewModel::syncDeviceContacts,
                                        onRefreshServerHealth = viewModel::refreshVoiceServerHealth,
                                        onNotify = { msg -> scope.launch { snackbarHostState.showSnackbar(msg) } },
                                        modifier = Modifier.fillMaxSize()
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (state.showScenarioPicker) {
        ScenarioPickerSheet(
            rules = state.rules,
            vipContacts = state.vipContacts,
            onDismiss = { viewModel.setShowScenarioPicker(false) },
            onSelectScenario = viewModel::startSimulatedCall
        )
    }

    if (state.showOutboundCallSheet) {
        AskAiCallSheet(
            contacts = state.vipContacts,
            defaultLanguage = state.profile.preferredLanguages.firstOrNull() ?: "te-IN",
            isVoiceServerConfigured = state.voiceServerConfigured,
            serverHealth = state.voiceServerHealth,
            serverHealthError = state.voiceServerHealthError,
            isPlacingCall = state.outboundCallLoading,
            errorMessage = state.outboundCallError,
            onClearError = viewModel::clearOutboundCallError,
            onDialDirect = { number ->
                viewModel.setShowOutboundCallSheet(false)
                viewModel.dialNumberDirectly(number)
            },
            onDismiss = { viewModel.setShowOutboundCallSheet(false) },
            onPlaceCall = viewModel::startOutboundAiCall
        )
    }
}

@Composable
private fun EchoBottomNavBar(
    activeTab: AppTab,
    onSelectTab: (AppTab) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        HorizontalDivider(color = WarmBorder, thickness = 1.dp)
        NavigationBar(
            windowInsets = WindowInsets.navigationBars,
            containerColor = PureCard,
            tonalElevation = 0.dp
        ) {
            AppTab.entries.forEach { tab ->
                val selected = activeTab == tab
                NavigationBarItem(
                    selected = selected,
                    onClick = { onSelectTab(tab) },
                    icon = { Icon(tabIcon(tab, selected), contentDescription = tab.label) },
                    label = {
                        Text(
                            text = tab.label,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            maxLines = 1
                        )
                    },
                    colors = NavigationBarItemDefaults.colors(
                        selectedIconColor = ForestGreen,
                        selectedTextColor = ForestGreen,
                        indicatorColor = SageTint,
                        unselectedIconColor = MutedSlate,
                        unselectedTextColor = MutedSlate
                    ),
                    modifier = Modifier.testTag("nav_tab_${tab.name.lowercase()}")
                )
            }
        }
    }
}

@Composable
private fun EchoNavRail(
    activeTab: AppTab,
    onSelectTab: (AppTab) -> Unit
) {
    NavigationRail(containerColor = PureCard) {
        Spacer(modifier = Modifier.weight(0.2f))
        AppTab.entries.forEach { tab ->
            val selected = activeTab == tab
            NavigationRailItem(
                selected = selected,
                onClick = { onSelectTab(tab) },
                icon = { Icon(tabIcon(tab, selected), contentDescription = tab.label) },
                label = { Text(tab.label) },
                colors = NavigationRailItemDefaults.colors(
                    selectedIconColor = ForestGreen,
                    selectedTextColor = ForestGreen,
                    indicatorColor = SageTint,
                    unselectedIconColor = MutedSlate,
                    unselectedTextColor = MutedSlate
                ),
                modifier = Modifier.testTag("rail_tab_${tab.name.lowercase()}")
            )
        }
        Spacer(modifier = Modifier.weight(1f))
    }
}

private fun tabIcon(tab: AppTab, selected: Boolean) = when (tab) {
    AppTab.CALLS -> if (selected) Icons.Rounded.Call else Icons.Outlined.Call
    AppTab.ASSISTANT -> if (selected) Icons.Rounded.AutoAwesome else Icons.Outlined.AutoAwesome
    AppTab.RULES -> if (selected) Icons.Rounded.Tune else Icons.Outlined.Tune
    AppTab.SETTINGS -> if (selected) Icons.Rounded.Settings else Icons.Outlined.Settings
}
