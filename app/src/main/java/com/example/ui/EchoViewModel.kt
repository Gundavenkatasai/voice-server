package com.example.ui

import android.app.Application
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaPlayer
import android.speech.tts.TextToSpeech
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.EchoRepository
import com.example.data.ai.CallSimulatorEngine
import com.example.data.ai.SarvamTtsClient
import com.example.data.audio.LiveAudioBridge
import com.example.data.audio.LiveAudioState
import com.example.data.local.EchoLocalStore
import com.example.data.model.AppTab
import com.example.data.model.AuthSession
import com.example.data.model.BackendMode
import com.example.data.model.CallCategory
import com.example.data.model.CallRecord
import com.example.data.model.CallStatus
import com.example.data.model.SimulationScenario
import com.example.data.model.Speaker
import com.example.data.model.TranscriptTurn
import com.example.data.model.UserProfile
import com.example.data.model.UserRules
import com.example.data.model.VOICE_OPTIONS
import com.example.data.model.VipContact
import com.example.data.telephony.CallAudioRecorder
import com.example.data.telephony.CallService
import com.example.data.telephony.DeviceCallDataSync
import com.example.data.telephony.ForwardingHelper
import com.example.data.telephony.MockCallServiceAdapter
import com.example.data.telephony.ScreeningRulesBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.UUID

data class EchoUiState(
    val backendMode: BackendMode = BackendMode.Demo,
    val session: AuthSession? = null,
    val profile: UserProfile = UserProfile(),
    val rules: UserRules = UserRules(),
    val vipContacts: List<VipContact> = emptyList(),
    val calls: List<CallRecord> = emptyList(),
    val activeTab: AppTab = AppTab.CALLS,
    val selectedCallDetailId: String? = null,
    val activeLiveCallId: String? = null,
    val liveCallSeconds: Int = 0,
    val liveSpeakingState: String = "Idle",
    val activeScenario: SimulationScenario? = null,
    val searchQuery: String = "",
    val selectedFilter: CallCategory = CallCategory.ALL,
    val onboardingStep: Int = 0,
    val otpSent: Boolean = false,
    val authLoading: Boolean = false,
    val authMessage: String? = null,
    val authError: String? = null,
    val ttsEnabled: Boolean = false,
    val statusBanner: String? = null,
    val showScenarioPicker: Boolean = false,
    val showOutboundCallSheet: Boolean = false,
    val outboundCallLoading: Boolean = false,
    val outboundCallError: String? = null,
    val showCarrierSetup: Boolean = false,
    val forwardingNumber: String = "",
    val forwardingConfirmed: Boolean = false,
    val forwardingStatus: String? = null,
    val forwardingInProgress: Boolean = false,
    val forwardingStep: Int = 0,
    val forwardingTotalSteps: Int = 0,
    val sarvamConfigured: Boolean = false,
    val voiceServerConfigured: Boolean = false,
    val voiceServerHealth: com.example.data.supabase.VoiceServerHealth? = null,
    val voiceServerHealthLoading: Boolean = false,
    val voiceServerHealthError: String? = null,
    val realtimeConnected: Boolean = false,
    val lastNudgeStatus: String? = null,
    val isRecordingAudio: Boolean = false,
    val liveAudioState: LiveAudioState = LiveAudioState()
) {
    val activeLiveCall: CallRecord?
        get() = activeLiveCallId?.let { id -> calls.firstOrNull { it.id == id } }

    val selectedCallDetail: CallRecord?
        get() = selectedCallDetailId?.let { id -> calls.firstOrNull { it.id == id } }

    val filteredCalls: List<CallRecord>
        get() = calls.filter { call ->
            val matchesFilter = when (selectedFilter) {
                CallCategory.ALL -> true
                CallCategory.SAVED -> call.isSaved || call.category == CallCategory.SAVED
                else -> call.category == selectedFilter
            }
            val q = searchQuery.trim().lowercase()
            val matchesQuery = q.isEmpty() ||
                (call.callerName?.lowercase()?.contains(q) == true) ||
                call.callerNumber.lowercase().contains(q) ||
                (call.summary?.purpose?.lowercase()?.contains(q) == true) ||
                call.category.label.lowercase().contains(q)
            matchesFilter && matchesQuery
        }.sortedByDescending { it.createdAt }
}

class EchoViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = EchoRepository(EchoLocalStore(application))
    private val sarvamTts = SarvamTtsClient()
    private val audioRecorder = CallAudioRecorder(application)
    private val liveAudioBridge = LiveAudioBridge(application)
    val callService: CallService = MockCallServiceAdapter()

    private val _uiState = MutableStateFlow(
        EchoUiState(
            backendMode = repository.backendMode,
            session = repository.loadSession(),
            profile = repository.loadProfile(),
            rules = repository.loadRules(),
            vipContacts = repository.loadVipContacts(),
            calls = repository.loadCalls(),
            forwardingNumber = repository.loadForwardingNumber(),
            forwardingConfirmed = repository.isForwardingConfirmed(),
            sarvamConfigured = sarvamTts.isConfigured,
            voiceServerConfigured = repository.isVoiceServerConfigured
        )
    )
    val uiState: StateFlow<EchoUiState> = _uiState.asStateFlow()

    private var timerJob: Job? = null
    private var realtimeJob: Job? = null
    private var ttsJob: Job? = null
    private var mediaPlayer: MediaPlayer? = null
    private var activeAudioTrack: AudioTrack? = null
    private var activeRecordingFile: File? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false

    init {
        tts = TextToSpeech(application) { status ->
            ttsReady = status == TextToSpeech.SUCCESS
        }
        // Keep the offline CallScreeningService SharedPreferences snapshot warm immediately.
        ScreeningRulesBridge.writeSnapshot(application, _uiState.value.rules, _uiState.value.vipContacts)
        viewModelScope.launch {
            liveAudioBridge.state.collect { audioState ->
                _uiState.update { it.copy(liveAudioState = audioState) }
            }
        }
        viewModelScope.launch {
            val remote = repository.syncCallsFromSupabase(_uiState.value.session)
            if (remote != null) {
                _uiState.update { it.copy(calls = remote) }
            }
            // Silent background device sync if user already granted permissions (no Home buttons needed).
            if (DeviceCallDataSync.hasCallLogPermission(application)) {
                val recent = withContext(Dispatchers.IO) { DeviceCallDataSync.readRecentCallLog(application, limit = 30) }
                if (recent.isNotEmpty()) {
                    val existingIds = _uiState.value.calls.map { it.id }.toSet()
                    val newOnes = recent.filterNot { it.id in existingIds }
                    if (newOnes.isNotEmpty()) {
                        val merged = (newOnes + _uiState.value.calls).sortedByDescending { it.createdAt }
                        repository.saveAddedCalls(_uiState.value.session, merged, newOnes)
                        _uiState.update { it.copy(calls = merged) }
                    }
                }
            }
            if (DeviceCallDataSync.hasContactsPermission(application)) {
                val contacts = withContext(Dispatchers.IO) { DeviceCallDataSync.readDeviceContacts(application, limit = 150) }
                if (contacts.isNotEmpty()) {
                    val existingDigits = _uiState.value.vipContacts.map { it.phone.filter(Char::isDigit).takeLast(10) }.toSet()
                    val additions = contacts.filterNot { it.phone.filter(Char::isDigit).takeLast(10) in existingDigits }
                    if (additions.isNotEmpty()) {
                        val merged = _uiState.value.vipContacts + additions
                        repository.saveAddedVipContacts(_uiState.value.session, merged, additions)
                        _uiState.update { it.copy(vipContacts = merged) }
                        ScreeningRulesBridge.writeSnapshot(application, _uiState.value.rules, merged)
                    }
                }
            }
        }
    }

    fun setShowCarrierSetup(show: Boolean) {
        _uiState.update { it.copy(showCarrierSetup = show) }
    }

    fun setForwardingNumber(number: String) {
        repository.saveForwardingNumber(number)
        _uiState.update { it.copy(forwardingNumber = number) }
    }

    fun setShowOutboundCallSheet(show: Boolean) {
        _uiState.update {
            it.copy(
                showOutboundCallSheet = show,
                outboundCallLoading = false,
                outboundCallError = null
            )
        }
        if (show && repository.isVoiceServerConfigured) {
            refreshVoiceServerHealth()
        }
    }

    fun refreshVoiceServerHealth() {
        if (!repository.isVoiceServerConfigured || _uiState.value.voiceServerHealthLoading) return
        _uiState.update { it.copy(voiceServerHealthLoading = true, voiceServerHealthError = null) }
        viewModelScope.launch {
            repository.checkVoiceServerHealth()
                .onSuccess { health ->
                    _uiState.update {
                        it.copy(
                            voiceServerHealth = health,
                            voiceServerHealthLoading = false,
                            voiceServerHealthError = null
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            voiceServerHealthLoading = false,
                            voiceServerHealthError = err.message ?: "Voice server unreachable"
                        )
                    }
                }
        }
    }

    fun setForwardingConfirmed(confirmed: Boolean) {
        repository.setForwardingConfirmed(confirmed)
        val clean = ForwardingHelper.sanitizeNumber(_uiState.value.forwardingNumber)
            .ifBlank { ForwardingHelper.DEFAULT_EXOPHONE }
        val note = if (confirmed) {
            "Busy forwarding confirmed — Let AI Answer will route calls to $clean."
        } else {
            "Safety pause enabled — Let AI Answer won't cut incoming calls until *67* is active."
        }
        _uiState.update {
            it.copy(
                forwardingConfirmed = confirmed,
                forwardingStatus = note,
                statusBanner = note
            )
        }
    }

    fun checkBusyForwardingStatus() {
        val ctx = getApplication<Application>()
        val clean = ForwardingHelper.sanitizeNumber(_uiState.value.forwardingNumber)
            .ifBlank { ForwardingHelper.DEFAULT_EXOPHONE }
        _uiState.update {
            it.copy(
                forwardingInProgress = true,
                forwardingStatus = "Checking Busy Forwarding (*#67#)…"
            )
        }
        ForwardingHelper.checkBusyForwarding(
            context = ctx,
            expectedNumber = clean,
            onProgress = { progress ->
                _uiState.update { it.copy(forwardingStatus = progress) }
            },
            onComplete = { message, carrierConfirmed ->
                if (carrierConfirmed != null) {
                    repository.setForwardingConfirmed(carrierConfirmed)
                }
                _uiState.update {
                    it.copy(
                        forwardingInProgress = false,
                        forwardingConfirmed = carrierConfirmed ?: it.forwardingConfirmed,
                        forwardingStatus = message,
                        statusBanner = message
                    )
                }
            }
        )
    }

    fun clearOutboundCallError() {
        _uiState.update { it.copy(outboundCallError = null) }
    }

    fun dialNumberDirectly(phoneNumber: String) {
        ForwardingHelper.placeCall(getApplication(), phoneNumber)
    }

    fun activateAiForwarding() {
        val ctx = getApplication<Application>()
        val raw = ForwardingHelper.sanitizeNumber(_uiState.value.forwardingNumber)
        val clean = if (raw.length >= 7) raw else ForwardingHelper.DEFAULT_EXOPHONE
        repository.saveForwardingNumber(clean)
        val steps = ForwardingHelper.buildActivationSteps(clean)
        _uiState.update {
            it.copy(
                forwardingNumber = clean,
                forwardingInProgress = true,
                forwardingStep = 0,
                forwardingTotalSteps = steps.size,
                forwardingStatus = "Starting one-time SIM forwarding setup…"
            )
        }
        ForwardingHelper.runForwardingSequence(
            context = ctx,
            steps = steps,
            onProgress = { progress ->
                _uiState.update { it.copy(forwardingStatus = progress) }
            },
            onComplete = { result ->
                _uiState.update {
                    it.copy(
                        forwardingInProgress = false,
                        forwardingStep = steps.size,
                        forwardingTotalSteps = steps.size,
                        forwardingStatus = result,
                        statusBanner = result
                    )
                }
            },
            onStepProgress = { current, total ->
                _uiState.update { it.copy(forwardingStep = current, forwardingTotalSteps = total) }
            },
            onCarrierConfirmed = { confirmed ->
                repository.setForwardingConfirmed(confirmed)
                _uiState.update { it.copy(forwardingConfirmed = confirmed) }
            }
        )
    }

    fun deactivateAiForwarding() {
        val ctx = getApplication<Application>()
        val steps = listOf(ForwardingHelper.deactivateStep())
        _uiState.update {
            it.copy(
                forwardingInProgress = true,
                forwardingStep = 0,
                forwardingTotalSteps = steps.size,
                forwardingStatus = "Turning off all call forwarding (##002#)…"
            )
        }
        ForwardingHelper.runForwardingSequence(
            context = ctx,
            steps = steps,
            onProgress = { progress ->
                _uiState.update { it.copy(forwardingStatus = progress) }
            },
            onComplete = { result ->
                _uiState.update {
                    it.copy(
                        forwardingInProgress = false,
                        forwardingStep = steps.size,
                        forwardingTotalSteps = steps.size,
                        forwardingStatus = result,
                        statusBanner = result
                    )
                }
            },
            onStepProgress = { current, total ->
                _uiState.update { it.copy(forwardingStep = current, forwardingTotalSteps = total) }
            },
            onCarrierConfirmed = { confirmed ->
                repository.setForwardingConfirmed(confirmed)
                _uiState.update { it.copy(forwardingConfirmed = confirmed) }
            }
        )
    }

    fun syncDeviceCallLog() {
        val ctx = getApplication<Application>()
        if (!DeviceCallDataSync.hasCallLogPermission(ctx)) {
            _uiState.update { it.copy(statusBanner = "Grant Call Log permission to sync recent calls") }
            return
        }
        val synced = DeviceCallDataSync.readRecentCallLog(ctx, limit = 40)
        if (synced.isEmpty()) {
            _uiState.update { it.copy(statusBanner = "No recent calls found on device") }
            return
        }
        _uiState.update { state ->
            val existingIds = state.calls.map { it.id }.toSet()
            val newOnes = synced.filterNot { it.id in existingIds }
            val merged = (newOnes + state.calls).sortedByDescending { it.createdAt }
            viewModelScope.launch {
                repository.saveAddedCalls(state.session, merged, newOnes)
            }
            state.copy(
                calls = merged,
                statusBanner = "Synced ${synced.size} recent calls (${newOnes.size} new saved)"
            )
        }
    }

    fun syncDeviceContacts() {
        val ctx = getApplication<Application>()
        if (!DeviceCallDataSync.hasContactsPermission(ctx)) {
            _uiState.update { it.copy(statusBanner = "Grant Contacts permission to sync phonebook") }
            return
        }
        val synced = DeviceCallDataSync.readDeviceContacts(ctx, limit = 150)
        if (synced.isEmpty()) {
            _uiState.update { it.copy(statusBanner = "No contacts found on device") }
            return
        }
        _uiState.update { state ->
            val existingDigits = state.vipContacts.map { it.phone.filter { c -> c.isDigit() }.takeLast(10) }.toSet()
            val additions = synced.filterNot { it.phone.filter { c -> c.isDigit() }.takeLast(10) in existingDigits }
            val merged = state.vipContacts + additions
            viewModelScope.launch { repository.saveAddedVipContacts(state.session, merged, additions) }
            state.copy(
                vipContacts = merged,
                statusBanner = "Synced ${additions.size} new contacts (${synced.size} total)"
            )
        }
    }

    override fun onCleared() {
        super.onCleared()
        timerJob?.cancel()
        realtimeJob?.cancel()
        ttsJob?.cancel()
        audioRecorder.stopRecording()
        liveAudioBridge.release()
        stopAudioTrack()
        stopMediaPlayer()
        runCatching {
            tts?.stop()
            tts?.shutdown()
        }
    }

    // ------------------------------------------------------------------------
    // NAVIGATION
    // ------------------------------------------------------------------------
    fun selectTab(tab: AppTab) {
        _uiState.update { it.copy(activeTab = tab, selectedCallDetailId = null) }
    }

    fun openCallDetail(callId: String) {
        _uiState.update { it.copy(selectedCallDetailId = callId) }
    }

    fun closeCallDetail() {
        _uiState.update { it.copy(selectedCallDetailId = null) }
    }

    fun focusLiveCall(callId: String) {
        _uiState.update { state ->
            val exists = state.calls.any { it.id == callId }
            if (exists) {
                state.copy(activeLiveCallId = callId, selectedCallDetailId = null, showCarrierSetup = false)
            } else {
                state.copy(selectedCallDetailId = null, showCarrierSetup = false)
            }
        }
    }

    fun setShowScenarioPicker(show: Boolean) {
        _uiState.update { it.copy(showScenarioPicker = show) }
    }

    fun clearBanner() {
        _uiState.update { it.copy(statusBanner = null) }
    }

    fun setSearchQuery(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
    }

    fun setFilter(category: CallCategory) {
        _uiState.update { it.copy(selectedFilter = category) }
    }

    fun toggleTtsEnabled() {
        _uiState.update { it.copy(ttsEnabled = !it.ttsEnabled) }
    }

    fun cycleLiveAudioRoute() {
        liveAudioBridge.cycleAudioRoute()
    }

    fun toggleLiveMicMute() {
        liveAudioBridge.toggleMicMute()
    }

    // ------------------------------------------------------------------------
    // ONBOARDING & AUTH (Email + Password or Instant Demo User — No Twilio/OTP)
    // ------------------------------------------------------------------------
    fun signInEmail(emailRaw: String, password: String) {
        val email = emailRaw.trim()
        if (!email.contains("@") || email.length < 5) {
            _uiState.update { it.copy(authError = "Please enter a valid email address.") }
            return
        }
        if (password.length < 6) {
            _uiState.update { it.copy(authError = "Password must be at least 6 characters.") }
            return
        }
        _uiState.update { it.copy(authLoading = true, authError = null, authMessage = null) }
        viewModelScope.launch {
            val result = repository.signInWithEmail(email, password)
            result.onSuccess { session ->
                _uiState.update {
                    it.copy(
                        authLoading = false,
                        session = session,
                        profile = it.profile.copy(id = session.userId, phone = session.phone),
                        onboardingStep = 1,
                        authMessage = if (session.isDemoMode) "Signed in locally (Demo Mode)" else "Signed in with Supabase Auth"
                    )
                }
            }.onFailure { err ->
                _uiState.update { it.copy(authLoading = false, authError = err.message) }
            }
        }
    }

    fun signUpEmail(emailRaw: String, password: String) {
        val email = emailRaw.trim()
        if (!email.contains("@") || email.length < 5) {
            _uiState.update { it.copy(authError = "Please enter a valid email address.") }
            return
        }
        if (password.length < 6) {
            _uiState.update { it.copy(authError = "Password must be at least 6 characters.") }
            return
        }
        _uiState.update { it.copy(authLoading = true, authError = null, authMessage = null) }
        viewModelScope.launch {
            val result = repository.signUpWithEmail(email, password)
            result.onSuccess { session ->
                _uiState.update {
                    it.copy(
                        authLoading = false,
                        session = session,
                        profile = it.profile.copy(id = session.userId, phone = session.phone),
                        onboardingStep = 1,
                        authMessage = if (session.isDemoMode) "Account created locally (Demo Mode)" else "Account created with Supabase Auth"
                    )
                }
            }.onFailure { err ->
                _uiState.update { it.copy(authLoading = false, authError = err.message) }
            }
        }
    }

    fun continueAsDemoUser() {
        val session = repository.continueAsDemoUser()
        _uiState.update {
            it.copy(
                authLoading = false,
                authError = null,
                session = session,
                profile = it.profile.copy(
                    id = session.userId,
                    phone = session.phone,
                    onboardingComplete = true
                ),
                activeTab = AppTab.CALLS,
                statusBanner = "Entered Demo Mode — no login required"
            )
        }
    }

    fun setOnboardingStep(step: Int) {
        _uiState.update { it.copy(onboardingStep = step.coerceIn(0, 2)) }
    }

    fun togglePreferredLanguage(code: String) {
        _uiState.update { state ->
            val current = state.profile.preferredLanguages.toMutableList()
            if (code in current) {
                if (current.size > 1) current.remove(code)
            } else if (current.size < 3) {
                current.add(code)
            }
            val updated = state.profile.copy(preferredLanguages = current)
            viewModelScope.launch { repository.saveProfile(state.session, updated) }
            state.copy(profile = updated)
        }
    }

    fun selectVoice(voiceId: String) {
        _uiState.update { state ->
            val updated = state.profile.copy(voiceId = voiceId)
            viewModelScope.launch { repository.saveProfile(state.session, updated) }
            state.copy(profile = updated)
        }
    }

    fun previewVoice(voiceId: String) {
        val option = VOICE_OPTIONS.firstOrNull { it.id == voiceId } ?: return
        speakText(option.sampleText, option.localeTag, option.pitch, option.rate)
    }

    fun completeOnboarding(displayName: String) {
        val trimmed = displayName.trim().ifBlank { "EchoAssist User" }
        _uiState.update { state ->
            val updated = state.profile.copy(displayName = trimmed, onboardingComplete = true)
            viewModelScope.launch {
                repository.saveProfile(state.session, updated)
                repository.saveRules(state.session, state.rules.copy(userId = updated.id))
            }
            state.copy(
                profile = updated,
                activeTab = AppTab.CALLS,
                statusBanner = if (state.session?.isDemoMode == true) {
                    "EchoAssist ready in Demo Mode (local persistence)"
                } else {
                    "Synced with Supabase"
                }
            )
        }
    }

    // ------------------------------------------------------------------------
    // LIVE AI CALL SIMULATOR (Wired to Supabase Realtime + CallSimulatorEngine)
    // ------------------------------------------------------------------------
    fun startSimulatedCall(scenario: SimulationScenario) {
        val state = _uiState.value
        val decision = callService.evaluateIncomingCall(
            callerNumber = scenario.callerNumber,
            isSavedContact = false,
            rules = state.rules,
            vipContacts = state.vipContacts
        )
        val callId = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        val systemTurn = TranscriptTurn(
            callId = callId,
            speaker = Speaker.SYSTEM,
            message = "CallScreeningService → ${decision.reason}",
            createdAt = now
        )
        val greeting = CallSimulatorEngine.buildGreeting(
            profile = state.profile,
            rules = state.rules,
            preferredLang = scenario.language
        )
        val aiTurn = TranscriptTurn(
            callId = callId,
            speaker = Speaker.AI,
            message = greeting.replyText,
            createdAt = now + 450L
        )
        val recordedFile = audioRecorder.startRecording(callId)
        activeRecordingFile = recordedFile
        val newCall = CallRecord(
            id = callId,
            userId = state.profile.id,
            callerName = scenario.callerName,
            callerNumber = scenario.callerNumber,
            category = scenario.categoryHint,
            status = CallStatus.SCREENING,
            durationSec = 0,
            recordingPath = recordedFile?.absolutePath,
            language = scenario.language,
            createdAt = now,
            turns = listOf(systemTurn, aiTurn)
        )
        val updatedCalls = listOf(newCall) + state.calls
        _uiState.update {
            it.copy(
                calls = updatedCalls,
                activeLiveCallId = callId,
                activeScenario = scenario,
                liveCallSeconds = 0,
                liveSpeakingState = "AI is speaking...",
                isRecordingAudio = recordedFile != null,
                activeTab = AppTab.ASSISTANT,
                selectedCallDetailId = null,
                showScenarioPicker = false
            )
        }

        startCallTimer()
        subscribeRealtime(callId)
        liveAudioBridge.connectMonitor(callId)
        if (state.ttsEnabled) {
            speakText(greeting.replyText, scenario.language)
        }
        viewModelScope.launch {
            repository.saveCall(state.session, newCall, updatedCalls)
            repository.persistTranscriptTurn(state.session, systemTurn, updatedCalls)
            repository.persistTranscriptTurn(state.session, aiTurn, updatedCalls)
        }
    }

    fun startOutboundAiCall(
        targetNumber: String,
        contactName: String?,
        taskInstructions: String,
        language: String
    ) {
        if (_uiState.value.outboundCallLoading) return
        val cleanNumber = targetNumber.trim().filter { it.isDigit() || it == '+' }
        val cleanTask = taskInstructions.trim()
        if (cleanNumber.length < 7 || cleanTask.isEmpty()) {
            _uiState.update {
                it.copy(
                    outboundCallError = "Enter a valid phone number and message for EchoAssist.",
                    statusBanner = "Enter a valid phone number and message for EchoAssist."
                )
            }
            return
        }

        val state = _uiState.value
        val clientCallId = UUID.randomUUID().toString()
        val displayCallerName = contactName?.takeIf { it.isNotBlank() } ?: "Outbound Call"

        // Live voice server configured: wait for the call to actually be placed BEFORE opening
        // LiveCallScreen, starting the timer, or playing any AI audio.
        if (repository.isVoiceServerConfigured) {
            _uiState.update { it.copy(outboundCallLoading = true, outboundCallError = null) }
            viewModelScope.launch {
                val res = repository.startOutboundAiCall(
                    targetNumber = cleanNumber,
                    taskInstructions = cleanTask,
                    language = language,
                    ownerUserId = state.session?.userId ?: state.profile.id,
                    callId = clientCallId
                )
                res.onSuccess { ok ->
                    if (!ok.ok) {
                        val reason = ok.message.ifBlank { "Couldn't place the call. Please try again." }
                        _uiState.update {
                            it.copy(
                                outboundCallLoading = false,
                                outboundCallError = reason,
                                statusBanner = reason
                            )
                        }
                        return@onSuccess
                    }
                    val resolvedCallId = ok.callId.ifBlank { clientCallId }
                    val isDevMode = ok.mode.equals("dev", ignoreCase = true)
                    val now = System.currentTimeMillis()
                    val openingLine = when (language) {
                        "te-IN" -> "నమస్కారం, నేను ${state.profile.displayName} గారి అసిస్టెంట్ మాట్లాడుతున్నాను. $cleanTask"
                        "hi-IN" -> "नमस्ते, मैं ${state.profile.displayName} का असिस्टेंट बोल रहा हूँ। $cleanTask"
                        else -> "Hello, this is ${state.profile.displayName}'s assistant calling. $cleanTask"
                    }
                    val systemTurn = TranscriptTurn(
                        callId = resolvedCallId,
                        speaker = Speaker.SYSTEM,
                        message = if (isDevMode) {
                            "Preview mode — phone dialing isn't enabled on the voice server yet."
                        } else {
                            "Dialing $cleanNumber…"
                        },
                        createdAt = now
                    )
                    val initialTurns = if (isDevMode) {
                        listOf(
                            systemTurn,
                            TranscriptTurn(
                                callId = resolvedCallId,
                                speaker = Speaker.AI,
                                message = openingLine,
                                createdAt = now + 300L
                            )
                        )
                    } else {
                        listOf(systemTurn)
                    }
                    val newCall = CallRecord(
                        id = resolvedCallId,
                        userId = state.profile.id,
                        callerName = displayCallerName,
                        callerNumber = cleanNumber,
                        category = CallCategory.IMPORTANT,
                        status = CallStatus.SCREENING,
                        durationSec = 0,
                        language = language,
                        createdAt = now,
                        turns = initialTurns
                    )
                    val currentCalls = _uiState.value.calls
                    val updatedCalls = listOf(newCall) + currentCalls.filterNot { it.id == resolvedCallId }
                    _uiState.update {
                        it.copy(
                            calls = updatedCalls,
                            activeLiveCallId = resolvedCallId,
                            activeScenario = null,
                            liveCallSeconds = 0,
                            liveSpeakingState = if (isDevMode) "Preview mode" else "Ringing $cleanNumber…",
                            showOutboundCallSheet = false,
                            outboundCallLoading = false,
                            outboundCallError = null,
                            selectedCallDetailId = null,
                            activeTab = AppTab.ASSISTANT,
                            statusBanner = ok.message.ifBlank {
                                if (isDevMode) "Preview started — connect phone line for live dialing" else "Dialing $cleanNumber…"
                            }
                        )
                    }
                    startCallTimer()
                    subscribeRealtime(resolvedCallId)
                    liveAudioBridge.connectMonitor(resolvedCallId)
                    if (isDevMode && _uiState.value.ttsEnabled) {
                        speakText(openingLine, language)
                    }
                    repository.saveCall(_uiState.value.session, newCall, updatedCalls)
                    initialTurns.forEach { turn ->
                        repository.persistTranscriptTurn(_uiState.value.session, turn, updatedCalls)
                    }
                }.onFailure { err ->
                    val reason = err.message?.takeIf { it.isNotBlank() }
                        ?: "Couldn't reach the calling service. Please try again."
                    _uiState.update {
                        it.copy(
                            outboundCallLoading = false,
                            outboundCallError = reason,
                            statusBanner = reason
                        )
                    }
                }
            }
            return
        }

        // Offline / Demo preview when VOICE_SERVER_URL is not configured.
        val now = System.currentTimeMillis()
        val openingLine = when (language) {
            "te-IN" -> "నమస్కారం, నేను ${state.profile.displayName} గారి అసిస్టెంట్ మాట్లాడుతున్నాను. $cleanTask"
            "hi-IN" -> "नमस्ते, मैं ${state.profile.displayName} का असिस्टेंट बोल रहा हूँ। $cleanTask"
            else -> "Hello, this is ${state.profile.displayName}'s assistant calling. $cleanTask"
        }
        val systemTurn = TranscriptTurn(
            callId = clientCallId,
            speaker = Speaker.SYSTEM,
            message = "Preview call — connect voice server for real phone calls",
            createdAt = now
        )
        val aiTurn = TranscriptTurn(
            callId = clientCallId,
            speaker = Speaker.AI,
            message = openingLine,
            createdAt = now + 350L
        )
        val newCall = CallRecord(
            id = clientCallId,
            userId = state.profile.id,
            callerName = displayCallerName,
            callerNumber = cleanNumber,
            category = CallCategory.IMPORTANT,
            status = CallStatus.SCREENING,
            durationSec = 0,
            language = language,
            createdAt = now,
            turns = listOf(systemTurn, aiTurn)
        )
        val updatedCalls = listOf(newCall) + state.calls
        _uiState.update {
            it.copy(
                calls = updatedCalls,
                activeLiveCallId = clientCallId,
                activeScenario = null,
                liveCallSeconds = 0,
                liveSpeakingState = "AI is speaking...",
                showOutboundCallSheet = false,
                outboundCallLoading = false,
                outboundCallError = null,
                selectedCallDetailId = null,
                activeTab = AppTab.ASSISTANT
            )
        }
        startCallTimer()
        subscribeRealtime(clientCallId)
        liveAudioBridge.connectMonitor(clientCallId)
        if (state.ttsEnabled) {
            speakText(openingLine, language)
        }
        viewModelScope.launch {
            repository.saveCall(state.session, newCall, updatedCalls)
            repository.persistTranscriptTurn(state.session, systemTurn, updatedCalls)
            repository.persistTranscriptTurn(state.session, aiTurn, updatedCalls)
        }
    }

    fun sendCallerMessage(message: String) {
        val text = message.trim()
        if (text.isEmpty()) return
        val state = _uiState.value
        val call = state.activeLiveCall ?: return

        val callerTurn = TranscriptTurn(callId = call.id, speaker = Speaker.CALLER, message = text)
        appendTurn(call.id, callerTurn, "Caller is speaking...")

        viewModelScope.launch {
            val current = _uiState.value
            val liveCall = current.activeLiveCall ?: return@launch
            if (liveCall.status == CallStatus.TAKEN_OVER) {
                _uiState.update { it.copy(liveSpeakingState = "You are on the call") }
                return@launch
            }
            val reply = CallSimulatorEngine.generateReply(
                callerText = text,
                currentLanguage = liveCall.language,
                rules = current.rules,
                turnCount = liveCall.turns.count { it.speaker == Speaker.CALLER }
            )
            val aiTurn = TranscriptTurn(callId = liveCall.id, speaker = Speaker.AI, message = reply.replyText)
            appendTurn(liveCall.id, aiTurn, "AI is speaking...", newLanguage = reply.detectedLanguage)
            if (current.ttsEnabled) {
                speakText(reply.replyText, reply.detectedLanguage)
            }
            if (reply.shouldEndCall) {
                delay(1400L)
                _uiState.update { it.copy(liveSpeakingState = "Ready to wrap up") }
            }
        }
    }

    fun sendQuickNudge(nudge: String) {
        val state = _uiState.value
        val call = state.activeLiveCall ?: return
        val sysTurn = TranscriptTurn(callId = call.id, speaker = Speaker.SYSTEM, message = "Nudge sent: \"$nudge\"")
        appendTurn(call.id, sysTurn, "AI is responding...")

        viewModelScope.launch {
            val isLive = state.session != null && repository.isLiveSupabase && !state.session.isDemoMode
            if (isLive) {
                val pubResult = repository.publishLiveNudge(state.session, call.id, nudge)
                _uiState.update {
                    it.copy(
                        lastNudgeStatus = if (pubResult.isSuccess) {
                            "Sent live to assistant"
                        } else {
                            "Queued locally (reconnecting)"
                        }
                    )
                }
            } else {
                _uiState.update { it.copy(lastNudgeStatus = "Applied locally (Demo Mode)") }
            }
            val replyText = CallSimulatorEngine.buildNudgeReply(nudge, call.language)
            val aiTurn = TranscriptTurn(callId = call.id, speaker = Speaker.AI, message = replyText)
            appendTurn(call.id, aiTurn, "AI is speaking...")
            if (_uiState.value.ttsEnabled) {
                speakText(replyText, call.language)
            }
        }
    }

    fun takeOverCall() {
        val state = _uiState.value
        val call = state.activeLiveCall ?: return
        ttsJob?.cancel()
        stopAudioTrack()
        stopMediaPlayer()
        runCatching { tts?.stop() }
        val inAppStarted = liveAudioBridge.takeOver(call.id)
        val audioConnected = liveAudioBridge.state.value.isConnected || liveAudioBridge.state.value.isDemo
        val sysTurn = TranscriptTurn(
            callId = call.id,
            speaker = Speaker.SYSTEM,
            message = "You joined the call — EchoAssist AI muted cleanly."
        )
        updateCall(call.id) {
            it.copy(status = CallStatus.TAKEN_OVER, turns = it.turns + sysTurn)
        }
        _uiState.update {
            it.copy(
                liveSpeakingState = "You are Live",
                statusBanner = when {
                    liveAudioBridge.state.value.isDemo ->
                        "You are Live (Demo Mode — connect voice server for real audio)"
                    inAppStarted ->
                        "You are Live with ${call.callerName ?: call.callerNumber} — AI muted"
                    else ->
                        "Allow Microphone permission to speak directly to the caller."
                }
            )
        }
        viewModelScope.launch {
            callService.bridgeTakeover(call.id, state.profile.phone)
            // Keep HTTP takeover fallback only if the voice server is configured and WS bridge isn't live.
            if (repository.isVoiceServerConfigured && !audioConnected && inAppStarted) {
                val result = repository.requestCloudTakeover(call.id, state.profile.phone)
                result.onSuccess { res ->
                    _uiState.update { it.copy(statusBanner = res.message) }
                }.onFailure { err ->
                    _uiState.update {
                        it.copy(statusBanner = "Taken over locally (${err.message ?: "server unreachable"})")
                    }
                }
            }
        }
    }

    fun endLiveCall() {
        val state = _uiState.value
        val call = state.activeLiveCall ?: return
        timerJob?.cancel()
        realtimeJob?.cancel()
        ttsJob?.cancel()
        liveAudioBridge.endCall()
        stopAudioTrack()
        stopMediaPlayer()
        runCatching { tts?.stop() }
        val savedAudioFile = audioRecorder.stopRecording() ?: activeRecordingFile?.takeIf { it.exists() && it.length() > 0L }
        activeRecordingFile = null

        val endTurn = TranscriptTurn(
            callId = call.id,
            speaker = Speaker.SYSTEM,
            message = "Call ended (${formatDuration(state.liveCallSeconds)}). Generating AI summary…"
        )
        val allTurns = call.turns + endTurn
        val summary = CallSimulatorEngine.generateStructuredSummary(
            callId = call.id,
            callerName = call.callerName,
            callerNumber = call.callerNumber,
            turns = allTurns,
            hintCategory = state.activeScenario?.categoryHint
        )
        val finished = call.copy(
            status = CallStatus.COMPLETED,
            durationSec = state.liveCallSeconds.coerceAtLeast(8),
            recordingPath = savedAudioFile?.absolutePath ?: call.recordingPath,
            category = summary.category,
            turns = allTurns,
            summary = summary
        )
        val updatedCalls = state.calls.map { if (it.id == call.id) finished else it }
        _uiState.update {
            it.copy(
                calls = updatedCalls,
                activeLiveCallId = null,
                activeScenario = null,
                liveSpeakingState = "Idle",
                realtimeConnected = false,
                lastNudgeStatus = null,
                isRecordingAudio = false,
                activeTab = AppTab.CALLS,
                selectedCallDetailId = call.id,
                statusBanner = if (savedAudioFile != null) {
                    "Saved audio + AI Summary (${summary.category.label})"
                } else {
                    "AI Summary saved (${summary.category.label})"
                }
            )
        }
        viewModelScope.launch {
            callService.terminateCall(call.id)
            if (savedAudioFile != null) {
                repository.uploadRecordingFile(state.session, call.id, savedAudioFile)
            }
            repository.saveCall(state.session, finished, updatedCalls)
        }
    }

    private fun appendTurn(
        callId: String,
        turn: TranscriptTurn,
        speakingState: String,
        newLanguage: String? = null
    ) {
        updateCall(callId) { call ->
            if (call.turns.any { it.id == turn.id }) call
            else call.copy(
                turns = call.turns + turn,
                language = newLanguage ?: call.language
            )
        }
        _uiState.update { it.copy(liveSpeakingState = speakingState) }
        viewModelScope.launch {
            repository.persistTranscriptTurn(_uiState.value.session, turn, _uiState.value.calls)
        }
    }

    private fun updateCall(callId: String, transform: (CallRecord) -> CallRecord) {
        _uiState.update { state ->
            state.copy(calls = state.calls.map { if (it.id == callId) transform(it) else it })
        }
    }

    private fun startCallTimer() {
        timerJob?.cancel()
        timerJob = viewModelScope.launch {
            while (true) {
                delay(1000L)
                _uiState.update { it.copy(liveCallSeconds = it.liveCallSeconds + 1) }
            }
        }
    }

    private fun subscribeRealtime(callId: String) {
        realtimeJob?.cancel()
        val flow = repository.observeLiveTurns(
            session = _uiState.value.session,
            callId = callId,
            onConnectionChanged = { connected ->
                _uiState.update { it.copy(realtimeConnected = connected) }
            }
        ) ?: run {
            _uiState.update { it.copy(realtimeConnected = false) }
            return
        }
        realtimeJob = viewModelScope.launch {
            flow.collect { turn ->
                updateCall(callId) { call ->
                    if (call.turns.any { it.id == turn.id }) call
                    else {
                        val speakerLabel = when (turn.speaker) {
                            Speaker.CALLER -> "Caller is speaking..."
                            Speaker.AI -> "AI is speaking..."
                            Speaker.USER -> "You are live on call"
                            Speaker.SYSTEM -> _uiState.value.liveSpeakingState
                        }
                        _uiState.update { it.copy(liveSpeakingState = speakerLabel) }
                        call.copy(turns = call.turns + turn)
                    }
                }
            }
        }
    }

    suspend fun resolveRecordingPlaybackUrl(call: CallRecord): String? =
        repository.getSignedRecordingUrl(_uiState.value.session, call.recordingPath)

    // ------------------------------------------------------------------------
    // POST-CALL ACTIONS
    // ------------------------------------------------------------------------
    fun markCallAsSpam(callId: String) {
        val state = _uiState.value
        val target = state.calls.firstOrNull { it.id == callId } ?: return
        val updated = target.copy(category = CallCategory.SPAM)
        val all = state.calls.map { if (it.id == callId) updated else it }
        _uiState.update { it.copy(calls = all, statusBanner = "Marked ${updated.callerNumber} as Spam") }
        viewModelScope.launch { repository.saveCall(state.session, updated, all) }
    }

    fun saveCallerAsContact(callId: String) {
        val state = _uiState.value
        val target = state.calls.firstOrNull { it.id == callId } ?: return
        val name = target.callerName?.takeIf { it.isNotBlank() } ?: target.callerNumber
        val updated = target.copy(isSaved = true)
        val all = state.calls.map { if (it.id == callId) updated else it }
        val exists = state.vipContacts.any {
            it.phone.filter(Char::isDigit).takeLast(10) == target.callerNumber.filter(Char::isDigit).takeLast(10)
        }
        val createdVip = if (exists) null else VipContact(
            userId = state.profile.id,
            name = name,
            phone = target.callerNumber,
            bypassAi = false
        )
        val newVips = if (createdVip != null) state.vipContacts + createdVip else state.vipContacts
        _uiState.update { it.copy(calls = all, vipContacts = newVips, statusBanner = "Saved $name") }
        ForwardingHelper.openInsertContact(getApplication(), name, target.callerNumber)
        viewModelScope.launch {
            repository.saveCall(state.session, updated, all)
            repository.saveVipContacts(state.session, newVips, createdVip)
        }
    }

    fun deleteCallRecording(callId: String) {
        val state = _uiState.value
        val target = state.calls.firstOrNull { it.id == callId } ?: return
        val all = state.calls.map { if (it.id == callId) it.copy(recordingPath = null) else it }
        _uiState.update { it.copy(calls = all, statusBanner = "Recording permanently deleted") }
        viewModelScope.launch { repository.deleteRecording(state.session, target, all) }
    }

    fun speakTranscriptSummary(call: CallRecord) {
        val text = call.summary?.purpose ?: call.turns.joinToString(". ") { it.message }
        speakText(text, call.language)
    }

    fun stopSpeaking() {
        ttsJob?.cancel()
        stopAudioTrack()
        stopMediaPlayer()
        runCatching { tts?.stop() }
    }

    // ------------------------------------------------------------------------
    // RULES, VIP & PRIVACY
    // ------------------------------------------------------------------------
    fun updateRules(transform: (UserRules) -> UserRules) {
        _uiState.update { state ->
            val updated = transform(state.rules).copy(
                userId = state.profile.id,
                updatedAt = System.currentTimeMillis()
            )
            ScreeningRulesBridge.writeSnapshot(getApplication(), updated, state.vipContacts)
            viewModelScope.launch { repository.saveRules(state.session, updated) }
            state.copy(rules = updated)
        }
    }

    fun toggleBlockedPrefix(prefix: String) {
        updateRules { rules ->
            val next = if (prefix in rules.blockedPrefixes) {
                rules.blockedPrefixes.filterNot { it == prefix }
            } else {
                rules.blockedPrefixes + prefix
            }
            rules.copy(blockedPrefixes = next)
        }
    }

    fun toggleAiScreening() {
        updateRules { it.copy(aiScreeningEnabled = !it.aiScreeningEnabled) }
        val enabled = _uiState.value.rules.aiScreeningEnabled
        _uiState.update {
            it.copy(statusBanner = if (enabled) "AI Screening turned ON" else "AI Screening paused")
        }
    }

    fun toggleAiDisclosure(enabled: Boolean) {
        _uiState.update { state ->
            val updated = state.profile.copy(aiDisclosureEnabled = enabled)
            viewModelScope.launch { repository.saveProfile(state.session, updated) }
            state.copy(profile = updated)
        }
    }

    fun addVipContact(name: String, phone: String) {
        if (name.isBlank() || phone.isBlank()) return
        val state = _uiState.value
        val vip = VipContact(
            userId = state.profile.id,
            name = name.trim(),
            phone = phone.trim(),
            bypassAi = true
        )
        val updated = state.vipContacts + vip
        ScreeningRulesBridge.writeSnapshot(getApplication(), state.rules, updated)
        _uiState.update { it.copy(vipContacts = updated, statusBanner = "Added ${vip.name} to VIP bypass list") }
        viewModelScope.launch { repository.saveVipContacts(state.session, updated, vip) }
    }

    fun toggleVipBypass(contactId: String) {
        val state = _uiState.value
        var changed: VipContact? = null
        val updated = state.vipContacts.map {
            if (it.id == contactId) {
                val toggled = it.copy(bypassAi = !it.bypassAi)
                changed = toggled
                toggled
            } else it
        }
        ScreeningRulesBridge.writeSnapshot(getApplication(), state.rules, updated)
        _uiState.update { it.copy(vipContacts = updated) }
        viewModelScope.launch { repository.saveVipContacts(state.session, updated, changed) }
    }

    fun removeVipContact(contactId: String) {
        val state = _uiState.value
        val updated = state.vipContacts.filterNot { it.id == contactId }
        ScreeningRulesBridge.writeSnapshot(getApplication(), state.rules, updated)
        _uiState.update { it.copy(vipContacts = updated) }
        viewModelScope.launch { repository.removeVipContact(state.session, updated, contactId) }
    }

    fun deleteAllRecordings() {
        val state = _uiState.value
        viewModelScope.launch {
            val cleared = repository.deleteAllRecordings(state.session, state.calls)
            _uiState.update { it.copy(calls = cleared, statusBanner = "All recordings deleted") }
        }
    }

    fun clearCallHistory() {
        val state = _uiState.value
        viewModelScope.launch {
            repository.clearCallHistory(state.session)
            _uiState.update {
                it.copy(calls = emptyList(), selectedCallDetailId = null, statusBanner = "Call history cleared")
            }
        }
    }

    fun deleteAccountData() {
        val state = _uiState.value
        viewModelScope.launch {
            repository.deleteAccountData(state.session)
            _uiState.update {
                EchoUiState(
                    backendMode = repository.backendMode,
                    calls = repository.loadCalls(),
                    vipContacts = repository.loadVipContacts(),
                    statusBanner = "Account data deleted per DPDP controls"
                )
            }
        }
    }

    fun signOut() {
        repository.signOut()
        _uiState.update {
            it.copy(
                session = null,
                profile = it.profile.copy(onboardingComplete = false),
                onboardingStep = 0,
                otpSent = false,
                authMessage = null,
                authError = null
            )
        }
    }

    private fun speakText(text: String, localeTag: String, pitch: Float? = null, rate: Float? = null) {
        ttsJob?.cancel()
        stopAudioTrack()
        stopMediaPlayer()
        runCatching { tts?.stop() }
        val cleanText = sarvamTts.sanitizeForSpeech(text)
        if (cleanText.isEmpty()) return

        val voiceId = _uiState.value.profile.voiceId
        if (sarvamTts.isConfigured) {
            ttsJob = viewModelScope.launch {
                val streamed = streamSarvamToAudioTrack(cleanText, localeTag, voiceId)
                if (streamed || !isActive) return@launch

                // Fallback to cached/REST WAV if streaming endpoint fails
                val wavResult = sarvamTts.synthesizeToWav(
                    context = getApplication(),
                    text = cleanText,
                    languageCode = localeTag,
                    voiceId = voiceId
                )
                wavResult.onSuccess { wavFile ->
                    if (isActive) playAudioFile(wavFile)
                }.onFailure {
                    if (isActive) speakLocalTts(cleanText, localeTag, pitch, rate)
                }
            }
            return
        }
        speakLocalTts(cleanText, localeTag, pitch, rate)
    }

    private suspend fun streamSarvamToAudioTrack(
        text: String,
        localeTag: String,
        voiceId: String
    ): Boolean = withContext(Dispatchers.IO) {
        val streamJob = kotlin.coroutines.coroutineContext[Job]
        val sampleRate = SarvamTtsClient.DEFAULT_SAMPLE_RATE
        val minBuf = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(4096)
        var track: AudioTrack? = null
        try {
            val result = sarvamTts.streamRawPcm(
                text = text,
                languageCode = localeTag,
                voiceId = voiceId,
                sampleRate = sampleRate,
                isCancelled = { streamJob?.isActive != true },
                onPcmChunk = { chunk ->
                    if (streamJob?.isActive != true) return@streamRawPcm
                    val current = track ?: AudioTrack.Builder()
                        .setAudioAttributes(
                            AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_MEDIA)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                                .build()
                        )
                        .setAudioFormat(
                            AudioFormat.Builder()
                                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                                .setSampleRate(sampleRate)
                                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                                .build()
                        )
                        .setBufferSizeInBytes(minBuf * 2)
                        .setTransferMode(AudioTrack.MODE_STREAM)
                        .build()
                        .also { created ->
                            track = created
                            activeAudioTrack = created
                            created.play()
                        }
                    current.write(chunk, 0, chunk.size, AudioTrack.WRITE_BLOCKING)
                }
            )
            result.isSuccess
        } catch (_: Throwable) {
            false
        } finally {
            track?.let { finished ->
                runCatching {
                    finished.stop()
                    finished.release()
                }
                if (activeAudioTrack === finished) {
                    activeAudioTrack = null
                }
            }
        }
    }

    private fun stopAudioTrack() {
        val current = activeAudioTrack ?: return
        activeAudioTrack = null
        runCatching {
            current.pause()
            current.flush()
            current.stop()
            current.release()
        }
    }

    private fun playAudioFile(file: File) {
        stopAudioTrack()
        stopMediaPlayer()
        runCatching {
            tts?.stop()
            mediaPlayer = MediaPlayer().apply {
                setDataSource(file.absolutePath)
                setOnCompletionListener {
                    stopMediaPlayer()
                }
                setOnPreparedListener { mp -> mp.start() }
                prepareAsync()
            }
        }
    }

    private fun stopMediaPlayer() {
        runCatching {
            mediaPlayer?.stop()
        }
        runCatching {
            mediaPlayer?.release()
        }
        mediaPlayer = null
    }

    private fun speakLocalTts(text: String, localeTag: String, pitch: Float? = null, rate: Float? = null) {
        if (!ttsReady) return
        val voiceOpt = VOICE_OPTIONS.firstOrNull { it.id == _uiState.value.profile.voiceId }
        val engine = tts ?: return
        runCatching {
            val locale = Locale.forLanguageTag(localeTag)
            engine.language = locale
            val bestVoice = engine.voices
                ?.filter { v -> v.locale.language.equals(locale.language, ignoreCase = true) }
                ?.sortedWith(
                    compareByDescending<android.speech.tts.Voice> {
                        it.locale.country.equals("IN", ignoreCase = true)
                    }.thenByDescending {
                        it.name.contains("network", ignoreCase = true) ||
                            it.name.contains("wavenet", ignoreCase = true)
                    }.thenByDescending { it.quality }
                        .thenBy { it.latency }
                )
                ?.firstOrNull()
            if (bestVoice != null) {
                engine.voice = bestVoice
            }
            engine.setPitch(pitch ?: voiceOpt?.pitch ?: 1.0f)
            engine.setSpeechRate(rate ?: voiceOpt?.rate ?: 0.96f)
            engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, UUID.randomUUID().toString())
        }
    }

    companion object {
        fun formatDuration(seconds: Int): String {
            val mins = seconds / 60
            val secs = seconds % 60
            return "%02d:%02d".format(mins, secs)
        }
    }
}
