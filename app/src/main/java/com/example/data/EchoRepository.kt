package com.example.data

import com.example.data.local.EchoLocalStore
import com.example.data.model.AuthSession
import com.example.data.model.BackendMode
import com.example.data.model.CallCategory
import com.example.data.model.CallRecord
import com.example.data.model.CallStatus
import com.example.data.model.CallSummary
import com.example.data.model.Sentiment
import com.example.data.model.Speaker
import com.example.data.model.TranscriptTurn
import com.example.data.model.UserProfile
import com.example.data.model.UserRules
import com.example.data.model.VipContact
import com.example.data.supabase.SupabaseClient
import com.example.data.supabase.TakeoverResult
import com.example.data.supabase.VoiceServerClient
import com.example.data.supabase.VoiceServerHealth
import kotlinx.coroutines.flow.Flow
import java.io.File
import java.util.UUID

/**
 * Unified Supabase-first repository with clean Demo Mode fallback (OTP: 123456 + localStorage/SharedPreferences).
 */
class EchoRepository(
    private val localStore: EchoLocalStore,
    private val supabase: SupabaseClient = SupabaseClient(),
    private val voiceServer: VoiceServerClient = VoiceServerClient()
) {
    val backendMode: BackendMode get() = supabase.backendMode
    val isLiveSupabase: Boolean get() = supabase.isConfigured
    val isVoiceServerConfigured: Boolean get() = voiceServer.isConfigured

    fun loadSession(): AuthSession? = localStore.loadSession()

    fun loadProfile(): UserProfile = localStore.loadProfile() ?: UserProfile()

    fun loadRules(): UserRules = localStore.loadRules() ?: UserRules()

    fun loadVipContacts(): List<VipContact> = localStore.loadVipContacts() ?: defaultDemoVips()

    fun loadCalls(): List<CallRecord> = localStore.loadCalls() ?: defaultDemoCalls()

    fun loadForwardingNumber(): String = localStore.loadForwardingNumber()

    fun saveForwardingNumber(number: String) = localStore.saveForwardingNumber(number)

    fun isForwardingConfirmed(): Boolean = localStore.isForwardingConfirmed()

    fun setForwardingConfirmed(confirmed: Boolean) = localStore.saveForwardingConfirmed(confirmed)

    fun loadForwardingConfirmedAt(): Long = localStore.loadForwardingConfirmedAt()

    suspend fun signInWithEmail(email: String, password: String): Result<AuthSession> {
        val cleanEmail = email.trim()
        return if (supabase.isConfigured) {
            val res = supabase.signInWithEmailPassword(cleanEmail, password)
            res.onSuccess { session ->
                localStore.saveSession(session)
                val existing = loadProfile().copy(id = session.userId, phone = session.phone)
                localStore.saveProfile(existing)
                supabase.upsertProfile(session, existing)
            }
            res
        } else {
            createLocalDemoSession(cleanEmail)
        }
    }

    suspend fun signUpWithEmail(email: String, password: String): Result<AuthSession> {
        val cleanEmail = email.trim()
        return if (supabase.isConfigured) {
            val res = supabase.signUpWithEmailPassword(cleanEmail, password)
            res.onSuccess { session ->
                localStore.saveSession(session)
                val existing = loadProfile().copy(id = session.userId, phone = session.phone)
                localStore.saveProfile(existing)
                supabase.upsertProfile(session, existing)
            }
            res
        } else {
            createLocalDemoSession(cleanEmail)
        }
    }

    fun continueAsDemoUser(): AuthSession {
        val session = AuthSession(
            userId = loadProfile().id,
            phone = "demo@echoassist.local",
            accessToken = "demo-local-token",
            refreshToken = "",
            isDemoMode = true
        )
        localStore.saveSession(session)
        val profile = loadProfile().copy(
            phone = "demo@echoassist.local",
            displayName = loadProfile().displayName.ifBlank { "Demo User" }
        )
        localStore.saveProfile(profile)
        return session
    }

    private fun createLocalDemoSession(email: String): Result<AuthSession> {
        val session = AuthSession(
            userId = loadProfile().id,
            phone = email.ifBlank { "demo@echoassist.local" },
            accessToken = "demo-local-token",
            refreshToken = "",
            isDemoMode = true
        )
        localStore.saveSession(session)
        val profile = loadProfile().copy(phone = session.phone)
        localStore.saveProfile(profile)
        return Result.success(session)
    }

    suspend fun saveProfile(session: AuthSession?, profile: UserProfile) {
        localStore.saveProfile(profile)
        if (session != null) {
            supabase.upsertProfile(session, profile)
        }
    }

    suspend fun saveRules(session: AuthSession?, rules: UserRules) {
        localStore.saveRules(rules)
        if (session != null) {
            supabase.upsertRules(session, rules)
        }
    }

    suspend fun saveVipContacts(session: AuthSession?, contacts: List<VipContact>, changed: VipContact? = null) {
        localStore.saveVipContacts(contacts)
        if (session != null && changed != null) {
            supabase.upsertVipContact(session, changed)
        }
    }

    suspend fun saveAddedVipContacts(session: AuthSession?, allContacts: List<VipContact>, added: List<VipContact>) {
        localStore.saveVipContacts(allContacts)
        if (session != null) {
            added.forEach { supabase.upsertVipContact(session, it) }
        }
    }

    suspend fun removeVipContact(session: AuthSession?, contacts: List<VipContact>, removedId: String) {
        localStore.saveVipContacts(contacts)
        if (session != null) {
            supabase.deleteVipContact(session, removedId)
        }
    }

    suspend fun saveCall(session: AuthSession?, call: CallRecord, allCalls: List<CallRecord>) {
        localStore.saveCalls(allCalls)
        if (session != null) {
            supabase.upsertCall(session, call)
            call.summary?.let { supabase.upsertCallSummary(session, it) }
        }
    }

    suspend fun saveAddedCalls(session: AuthSession?, allCalls: List<CallRecord>, addedCalls: List<CallRecord>) {
        localStore.saveCalls(allCalls)
        if (session != null) {
            addedCalls.forEach { call ->
                supabase.upsertCall(session, call)
                call.summary?.let { supabase.upsertCallSummary(session, it) }
            }
        }
    }

    suspend fun uploadRecordingFile(session: AuthSession?, callId: String, localFile: File): String? {
        if (!localFile.exists() || localFile.length() == 0L) return null
        if (session != null && supabase.isConfigured && !session.isDemoMode) {
            val remotePath = "${session.userId}/$callId.m4a"
            val uploaded = supabase.uploadRecording(session, localFile, remotePath)
            if (uploaded.isSuccess) {
                return localFile.absolutePath
            }
        }
        return localFile.absolutePath
    }

    suspend fun persistTranscriptTurn(session: AuthSession?, turn: TranscriptTurn, allCalls: List<CallRecord>) {
        localStore.saveCalls(allCalls)
        if (session != null) {
            supabase.insertTranscriptTurn(session, turn)
        }
    }

    fun observeLiveTurns(
        session: AuthSession?,
        callId: String,
        onConnectionChanged: (Boolean) -> Unit = {}
    ): Flow<TranscriptTurn>? {
        if (session == null || !supabase.isConfigured || session.isDemoMode) {
            onConnectionChanged(false)
            return null
        }
        return supabase.observeTranscriptTurns(session, callId, onConnectionChanged)
    }

    suspend fun publishLiveNudge(session: AuthSession?, callId: String, nudge: String): Result<Unit> {
        if (session == null || !supabase.isConfigured || session.isDemoMode) {
            return Result.failure(IllegalStateException("Demo Mode active"))
        }
        return supabase.publishCallNudge(session, callId, nudge)
    }

    suspend fun requestCloudTakeover(callId: String, targetPhone: String): Result<TakeoverResult> =
        voiceServer.requestTakeover(callId, targetPhone)

    suspend fun startOutboundAiCall(
        targetNumber: String,
        taskInstructions: String,
        language: String,
        ownerUserId: String?,
        callId: String
    ) = voiceServer.startOutboundCall(
        targetNumber = targetNumber,
        taskInstructions = taskInstructions,
        language = language,
        ownerUserId = ownerUserId,
        callId = callId
    )

    suspend fun checkVoiceServerHealth(): Result<VoiceServerHealth> =
        voiceServer.checkHealth()

    suspend fun getSignedRecordingUrl(session: AuthSession?, recordingPath: String?): String? {
        if (session == null || !supabase.isConfigured || session.isDemoMode) return null
        val path = recordingPath?.trim().orEmpty()
        if (path.isBlank() || path.startsWith("demo/")) return null
        if (File(path).exists()) return null
        return supabase.createSignedRecordingUrl(session, path).getOrNull()
    }

    suspend fun syncCallsFromSupabase(session: AuthSession?): List<CallRecord>? {
        if (session == null || !supabase.isConfigured || session.isDemoMode) return null
        val remote = supabase.fetchCallsWithDetails(session).getOrNull() ?: return null
        localStore.saveCalls(remote)
        return remote
    }

    suspend fun deleteRecording(session: AuthSession?, call: CallRecord, updatedCalls: List<CallRecord>) {
        localStore.saveCalls(updatedCalls)
        val path = call.recordingPath
        if (!path.isNullOrBlank()) {
            val localFile = File(path)
            if (localFile.exists()) runCatching { localFile.delete() }
            if (session != null) {
                supabase.deleteRecording(session, "${session.userId}/${call.id}.m4a")
                supabase.deleteRecording(session, path)
                supabase.upsertCall(session, call.copy(recordingPath = null))
            }
        }
    }

    suspend fun deleteAllRecordings(session: AuthSession?, calls: List<CallRecord>): List<CallRecord> {
        val cleared = calls.map { c ->
            val path = c.recordingPath
            if (!path.isNullOrBlank()) {
                val localFile = File(path)
                if (localFile.exists()) runCatching { localFile.delete() }
                if (session != null) {
                    supabase.deleteRecording(session, "${session.userId}/${c.id}.m4a")
                    supabase.deleteRecording(session, path)
                }
            }
            c.copy(recordingPath = null)
        }
        localStore.saveCalls(cleared)
        return cleared
    }

    suspend fun clearCallHistory(session: AuthSession?) {
        localStore.clearCallsOnly()
        if (session != null) {
            supabase.deleteAllUserCalls(session)
        }
    }

    suspend fun deleteAccountData(session: AuthSession?) {
        if (session != null) {
            supabase.deleteAccountDataRpc(session)
        }
        localStore.clearAll()
    }

    fun signOut() {
        localStore.saveSession(null)
    }

    private fun defaultDemoVips(): List<VipContact> = listOf(
        VipContact(id = "vip-1", name = "Amma (Home)", phone = "+91 94401 77621", bypassAi = true),
        VipContact(id = "vip-2", name = "Nanna", phone = "+91 94401 77622", bypassAi = true)
    )

    private fun defaultDemoCalls(): List<CallRecord> {
        val now = System.currentTimeMillis()
        val c1 = "demo-call-1"
        val c2 = "demo-call-2"
        val c3 = "demo-call-3"
        val c4 = "demo-call-4"
        return listOf(
            CallRecord(
                id = c1,
                callerName = "Swiggy Instamart",
                callerNumber = "+91 80471 99210",
                category = CallCategory.DELIVERY,
                status = CallStatus.COMPLETED,
                durationSec = 42,
                recordingPath = "demo/recordings/$c1.wav",
                language = "te-IN",
                createdAt = now - 14 * 60_000L,
                turns = listOf(
                    TranscriptTurn(UUID.randomUUID().toString(), c1, Speaker.AI, "నమస్కారం! నేను Kavitha, వీరి AI కాల్ అసిస్టెంట్‌ని. వారు ప్రస్తుతం బిజీగా ఉన్నారు. ఎవరు కాల్ చేస్తున్నారు?", now - 14 * 60_000L),
                    TranscriptTurn(UUID.randomUUID().toString(), c1, Speaker.CALLER, "Hello anna, Swiggy delivery nunchi matladutunnanu, gate daggara unnanu. Prepaid order, gate security daggara pettala?", now - 13 * 60_000L - 48_000L),
                    TranscriptTurn(UUID.randomUUID().toString(), c1, Speaker.AI, "Sare anna, dayachesi parcel ni gate security daggara pettandi. Photo pampisthe better, thank you!", now - 13 * 60_000L - 36_000L),
                    TranscriptTurn(UUID.randomUUID().toString(), c1, Speaker.CALLER, "Okay anna, photo teesi pettestunnanu. Thank you!", now - 13 * 60_000L - 22_000L)
                ),
                summary = CallSummary(
                    callId = c1,
                    category = CallCategory.DELIVERY,
                    purpose = "Swiggy Instamart courier arrived at the gate with a prepaid grocery order.",
                    keyDetails = listOf(
                        "Prepaid order — no OTP needed",
                        "Instructed to leave parcel at gate security desk per your rules",
                        "Caller agreed to share drop-off photo"
                    ),
                    actionItems = listOf("Collect parcel from gate security"),
                    sentiment = Sentiment.POSITIVE
                )
            ),
            CallRecord(
                id = c2,
                callerName = "Prof. Ramesh Kumar",
                callerNumber = "+91 98480 41235",
                category = CallCategory.IMPORTANT,
                status = CallStatus.COMPLETED,
                durationSec = 58,
                recordingPath = "demo/recordings/$c2.wav",
                language = "en-IN",
                createdAt = now - 65 * 60_000L,
                isSaved = true,
                turns = listOf(
                    TranscriptTurn(UUID.randomUUID().toString(), c2, Speaker.AI, "Hello! I'm Kavitha, an AI call assistant answering on the user's behalf. They're currently busy. How can I help?", now - 65 * 60_000L),
                    TranscriptTurn(UUID.randomUUID().toString(), c2, Speaker.CALLER, "This is Professor Ramesh calling about the AI lab submission. Please ask him to share the GitHub link on WhatsApp before 5 PM today.", now - 64 * 60_000L - 40_000L),
                    TranscriptTurn(UUID.randomUUID().toString(), c2, Speaker.AI, "Noted! I'll flag this deadline right away and remind them to message the GitHub link on WhatsApp before 5 PM.", now - 64 * 60_000L - 22_000L)
                ),
                summary = CallSummary(
                    callId = c2,
                    category = CallCategory.IMPORTANT,
                    purpose = "Reminder to submit AI lab GitHub repository link before 5:00 PM today.",
                    keyDetails = listOf(
                        "Caller: Prof. Ramesh Kumar",
                        "Deadline: 5:00 PM today",
                        "Preferred channel: WhatsApp"
                    ),
                    actionItems = listOf("Share GitHub link on WhatsApp before 5 PM"),
                    sentiment = Sentiment.URGENT
                )
            ),
            CallRecord(
                id = c3,
                callerName = "QuickLoan Offers",
                callerNumber = "+91 14098 22104",
                category = CallCategory.SPAM,
                status = CallStatus.COMPLETED,
                durationSec = 24,
                recordingPath = null,
                language = "en-IN",
                createdAt = now - 3 * 3600_000L,
                turns = listOf(
                    TranscriptTurn(UUID.randomUUID().toString(), c3, Speaker.AI, "Hello! I'm Kavitha, an AI call assistant. How can I help you today?", now - 3 * 3600_000L),
                    TranscriptTurn(UUID.randomUUID().toString(), c3, Speaker.CALLER, "Congratulations! Pre-approved personal loan at 10.5%. Just confirm your PAN number.", now - 3 * 3600_000L + 9_000L),
                    TranscriptTurn(UUID.randomUUID().toString(), c3, Speaker.AI, "We never share PAN, OTP, or banking details over a call. Please remove this number from your marketing list. Goodbye.", now - 3 * 3600_000L + 16_000L)
                ),
                summary = CallSummary(
                    callId = c3,
                    category = CallCategory.SPAM,
                    purpose = "Suspicious telemarketing loan call attempting to collect PAN number.",
                    keyDetails = listOf(
                        "Pitched 10.5% instant personal loan",
                        "AI refused to disclose PAN/OTP and ended call politely"
                    ),
                    actionItems = listOf("Block & report number as Spam"),
                    sentiment = Sentiment.SUSPICIOUS
                )
            ),
            CallRecord(
                id = c4,
                callerName = "Amma (Home)",
                callerNumber = "+91 94401 77621",
                category = CallCategory.SAVED,
                status = CallStatus.BYPASSED,
                durationSec = 94,
                recordingPath = null,
                language = "te-IN",
                createdAt = now - 5 * 3600_000L,
                isSaved = true,
                turns = listOf(
                    TranscriptTurn(UUID.randomUUID().toString(), c4, Speaker.SYSTEM, "VIP bypass active — call rang directly on your phone without AI screening.", now - 5 * 3600_000L)
                ),
                summary = CallSummary(
                    callId = c4,
                    category = CallCategory.SAVED,
                    purpose = "Direct VIP call bypassed AI screening immediately.",
                    keyDetails = listOf("Matched starred VIP contact: Amma (Home)"),
                    actionItems = listOf("No action needed"),
                    sentiment = Sentiment.POSITIVE
                )
            )
        )
    }

    companion object {
        const val DEMO_OTP = "123456"
    }
}
