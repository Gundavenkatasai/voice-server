package com.example.data.supabase

import com.example.BuildConfig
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * Pure Supabase client (PostgreSQL REST + Phone OTP Auth + Storage + Realtime WebSocket).
 * Strictly zero Firebase dependencies.
 * Reads BuildConfig.SUPABASE_URL & BuildConfig.SUPABASE_ANON_KEY injected via .env / Secrets.
 */
class SupabaseClient(
    private val supabaseUrl: String = BuildConfig.SUPABASE_URL.trim().removeSuffix("/"),
    private val supabaseAnonKey: String = BuildConfig.SUPABASE_ANON_KEY.trim()
) {
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .build()

    val isConfigured: Boolean
        get() = supabaseUrl.startsWith("https://") &&
            !supabaseUrl.contains("YOUR_") &&
            supabaseAnonKey.length > 20 &&
            !supabaseAnonKey.contains("YOUR_")

    val backendMode: BackendMode
        get() = if (isConfigured) BackendMode.SupabaseLive(supabaseUrl) else BackendMode.Demo

    // ------------------------------------------------------------------------
    // AUTH — Email & Password (No Twilio / SMS OTP required)
    // ------------------------------------------------------------------------
    suspend fun signInWithEmailPassword(email: String, password: String): Result<AuthSession> =
        withContext(Dispatchers.IO) {
            if (!isConfigured) return@withContext Result.failure(IllegalStateException("Demo Mode active"))
            runCatching {
                val payload = JSONObject().apply {
                    put("email", email.trim())
                    put("password", password)
                }.toString()
                val request = Request.Builder()
                    .url("$supabaseUrl/auth/v1/token?grant_type=password")
                    .addHeader("apikey", supabaseAnonKey)
                    .addHeader("Content-Type", "application/json")
                    .post(payload.toRequestBody(jsonMediaType))
                    .build()
                httpClient.newCall(request).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        throw IllegalStateException("Sign in failed (${resp.code}): $body")
                    }
                    parseAuthSession(body, fallbackIdentifier = email.trim())
                }
            }
        }

    suspend fun signUpWithEmailPassword(email: String, password: String): Result<AuthSession> =
        withContext(Dispatchers.IO) {
            if (!isConfigured) return@withContext Result.failure(IllegalStateException("Demo Mode active"))
            runCatching {
                val payload = JSONObject().apply {
                    put("email", email.trim())
                    put("password", password)
                }.toString()
                val request = Request.Builder()
                    .url("$supabaseUrl/auth/v1/signup")
                    .addHeader("apikey", supabaseAnonKey)
                    .addHeader("Content-Type", "application/json")
                    .post(payload.toRequestBody(jsonMediaType))
                    .build()
                httpClient.newCall(request).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        throw IllegalStateException("Sign up failed (${resp.code}): $body")
                    }
                    val obj = JSONObject(body)
                    if (!obj.has("access_token") || obj.isNull("access_token")) {
                        throw IllegalStateException("Account created. Please confirm your email in Supabase or disable email confirmation in Auth settings, then Sign In.")
                    }
                    parseAuthSession(body, fallbackIdentifier = email.trim())
                }
            }
        }

    private fun parseAuthSession(body: String, fallbackIdentifier: String): AuthSession {
        val obj = JSONObject(body)
        val user = obj.getJSONObject("user")
        return AuthSession(
            userId = user.getString("id"),
            phone = user.optString("email", fallbackIdentifier).ifBlank { fallbackIdentifier },
            accessToken = obj.getString("access_token"),
            refreshToken = obj.optString("refresh_token", ""),
            isDemoMode = false
        )
    }

    // ------------------------------------------------------------------------
    // POSTGREST CRUD (profiles, user_rules, vip_contacts, calls, transcript_turns, call_summaries)
    // ------------------------------------------------------------------------
    suspend fun upsertProfile(session: AuthSession, profile: UserProfile): Result<Unit> =
        withContext(Dispatchers.IO) {
            if (!isConfigured || session.isDemoMode) return@withContext Result.success(Unit)
            runCatching {
                val payload = JSONObject().apply {
                    put("id", session.userId)
                    put("phone", profile.phone)
                    put("display_name", profile.displayName)
                    put("preferred_languages", JSONArray(profile.preferredLanguages))
                    put("voice_id", profile.voiceId)
                    put("ai_disclosure_enabled", profile.aiDisclosureEnabled)
                }
                executePostgrest(
                    path = "profiles?on_conflict=id",
                    method = "POST",
                    accessToken = session.accessToken,
                    body = payload.toString(),
                    prefer = "resolution=merge-duplicates"
                )
                Unit
            }
        }

    suspend fun upsertRules(session: AuthSession, rules: UserRules): Result<Unit> =
        withContext(Dispatchers.IO) {
            if (!isConfigured || session.isDemoMode) return@withContext Result.success(Unit)
            runCatching {
                val payload = JSONObject().apply {
                    put("user_id", session.userId)
                    put("screen_unknown", rules.screenUnknown)
                    put("screen_saved_on_decline", rules.screenSavedOnDecline)
                    put("bypass_vip", rules.bypassVip)
                    put("ai_screening_enabled", rules.aiScreeningEnabled)
                    put("custom_instructions", rules.customInstructions)
                }
                executePostgrest(
                    path = "user_rules?on_conflict=user_id",
                    method = "POST",
                    accessToken = session.accessToken,
                    body = payload.toString(),
                    prefer = "resolution=merge-duplicates"
                )
                Unit
            }
        }

    suspend fun upsertVipContact(session: AuthSession, contact: VipContact): Result<Unit> =
        withContext(Dispatchers.IO) {
            if (!isConfigured || session.isDemoMode) return@withContext Result.success(Unit)
            runCatching {
                val payload = JSONObject().apply {
                    put("id", contact.id)
                    put("user_id", session.userId)
                    put("name", contact.name)
                    put("phone", contact.phone)
                    put("bypass_ai", contact.bypassAi)
                }
                executePostgrest(
                    path = "vip_contacts?on_conflict=id",
                    method = "POST",
                    accessToken = session.accessToken,
                    body = payload.toString(),
                    prefer = "resolution=merge-duplicates"
                )
                Unit
            }
        }

    suspend fun deleteVipContact(session: AuthSession, contactId: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            if (!isConfigured || session.isDemoMode) return@withContext Result.success(Unit)
            runCatching {
                executePostgrest(
                    path = "vip_contacts?id=eq.$contactId",
                    method = "DELETE",
                    accessToken = session.accessToken
                )
                Unit
            }
        }

    suspend fun upsertCall(session: AuthSession, call: CallRecord): Result<Unit> =
        withContext(Dispatchers.IO) {
            if (!isConfigured || session.isDemoMode) return@withContext Result.success(Unit)
            runCatching {
                val payload = JSONObject().apply {
                    put("id", call.id)
                    put("user_id", session.userId)
                    put("caller_name", call.callerName ?: JSONObject.NULL)
                    put("caller_number", call.callerNumber)
                    put("category", call.category.label)
                    put("status", call.status.dbValue)
                    put("duration_sec", call.durationSec)
                    put("recording_path", call.recordingPath ?: JSONObject.NULL)
                    put("language", call.language)
                }
                executePostgrest(
                    path = "calls?on_conflict=id",
                    method = "POST",
                    accessToken = session.accessToken,
                    body = payload.toString(),
                    prefer = "resolution=merge-duplicates"
                )
                Unit
            }
        }

    suspend fun insertTranscriptTurn(session: AuthSession, turn: TranscriptTurn): Result<Unit> =
        withContext(Dispatchers.IO) {
            if (!isConfigured || session.isDemoMode) return@withContext Result.success(Unit)
            runCatching {
                val payload = JSONObject().apply {
                    put("id", turn.id)
                    put("call_id", turn.callId)
                    put("speaker", turn.speaker.dbValue)
                    put("message", turn.message)
                }
                executePostgrest(
                    path = "transcript_turns",
                    method = "POST",
                    accessToken = session.accessToken,
                    body = payload.toString()
                )
                Unit
            }
        }

    suspend fun upsertCallSummary(session: AuthSession, summary: CallSummary): Result<Unit> =
        withContext(Dispatchers.IO) {
            if (!isConfigured || session.isDemoMode) return@withContext Result.success(Unit)
            runCatching {
                val payload = JSONObject().apply {
                    put("id", summary.id)
                    put("call_id", summary.callId)
                    put("purpose", summary.purpose)
                    put("key_details", JSONArray(summary.keyDetails))
                    put("action_items", JSONArray(summary.actionItems))
                    put("sentiment", summary.sentiment.dbValue)
                }
                executePostgrest(
                    path = "call_summaries?on_conflict=call_id",
                    method = "POST",
                    accessToken = session.accessToken,
                    body = payload.toString(),
                    prefer = "resolution=merge-duplicates"
                )
                Unit
            }
        }

    suspend fun fetchCallsWithDetails(session: AuthSession): Result<List<CallRecord>> =
        withContext(Dispatchers.IO) {
            if (!isConfigured || session.isDemoMode) return@withContext Result.success(emptyList())
            runCatching {
                val body = executePostgrest(
                    path = "calls?select=*,transcript_turns(*),call_summaries(*)&order=created_at.desc",
                    method = "GET",
                    accessToken = session.accessToken
                )
                val arr = JSONArray(body)
                buildList {
                    for (i in 0 until arr.length()) {
                        val obj = arr.getJSONObject(i)
                        val callId = obj.getString("id")
                        val turnsArr = obj.optJSONArray("transcript_turns")
                        val turns = if (turnsArr != null) {
                            buildList {
                                for (j in 0 until turnsArr.length()) {
                                    val t = turnsArr.getJSONObject(j)
                                    add(
                                        TranscriptTurn(
                                            id = t.optString("id", UUID.randomUUID().toString()),
                                            callId = callId,
                                            speaker = Speaker.fromString(t.optString("speaker", "system")),
                                            message = t.optString("message", ""),
                                            createdAt = System.currentTimeMillis()
                                        )
                                    )
                                }
                            }
                        } else emptyList()
                        val summariesArr = obj.optJSONArray("call_summaries")
                        val summaryObj = if (summariesArr != null && summariesArr.length() > 0) {
                            summariesArr.getJSONObject(0)
                        } else null
                        val category = CallCategory.fromString(obj.optString("category", "Unknown"))
                        val summary = summaryObj?.let { s ->
                            CallSummary(
                                id = s.optString("id", UUID.randomUUID().toString()),
                                callId = callId,
                                category = category,
                                purpose = s.optString("purpose", ""),
                                keyDetails = jsonArrayToList(s.optJSONArray("key_details")),
                                actionItems = jsonArrayToList(s.optJSONArray("action_items")),
                                sentiment = Sentiment.fromString(s.optString("sentiment", "neutral"))
                            )
                        }
                        add(
                            CallRecord(
                                id = callId,
                                userId = obj.optString("user_id", session.userId),
                                callerName = if (obj.isNull("caller_name")) null else obj.optString("caller_name"),
                                callerNumber = obj.optString("caller_number", ""),
                                category = category,
                                status = CallStatus.fromString(obj.optString("status", "completed")),
                                durationSec = obj.optInt("duration_sec", 0),
                                recordingPath = if (obj.isNull("recording_path")) null else obj.optString("recording_path"),
                                language = obj.optString("language", "en-IN"),
                                createdAt = System.currentTimeMillis(),
                                turns = turns,
                                summary = summary,
                                isSaved = category == CallCategory.SAVED
                            )
                        )
                    }
                }
            }
        }

    // ------------------------------------------------------------------------
    // STORAGE — Upload & Delete Call Recording
    // ------------------------------------------------------------------------
    suspend fun uploadRecording(
        session: AuthSession,
        localFile: File,
        remotePath: String
    ): Result<String> = withContext(Dispatchers.IO) {
        if (!isConfigured || session.isDemoMode) return@withContext Result.success(localFile.absolutePath)
        if (!localFile.exists() || localFile.length() == 0L) {
            return@withContext Result.failure(IllegalArgumentException("Recording file missing or empty"))
        }
        runCatching {
            val request = Request.Builder()
                .url("$supabaseUrl/storage/v1/object/recordings/$remotePath")
                .addHeader("apikey", supabaseAnonKey)
                .addHeader("Authorization", "Bearer ${session.accessToken}")
                .addHeader("x-upsert", "true")
                .post(localFile.asRequestBody("audio/mp4".toMediaType()))
                .build()
            httpClient.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) {
                    val err = resp.body?.string().orEmpty()
                    throw IllegalStateException("Upload failed (${resp.code}): $err")
                }
            }
            remotePath
        }
    }

    suspend fun createSignedRecordingUrl(
        session: AuthSession,
        objectPath: String,
        expiresInSec: Int = 3600
    ): Result<String> = withContext(Dispatchers.IO) {
        if (!isConfigured || session.isDemoMode) {
            return@withContext Result.failure(IllegalStateException("Signed URLs require live Supabase"))
        }
        val cleanPath = objectPath.trim().removePrefix("/").removePrefix("recordings/")
        if (cleanPath.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Empty recording path"))
        }
        runCatching {
            val body = JSONObject().apply {
                put("expiresIn", expiresInSec.coerceIn(60, 86400))
            }.toString()
            val request = Request.Builder()
                .url("$supabaseUrl/storage/v1/object/sign/recordings/$cleanPath")
                .addHeader("apikey", supabaseAnonKey)
                .addHeader("Authorization", "Bearer ${session.accessToken}")
                .addHeader("Content-Type", "application/json")
                .post(body.toRequestBody(jsonMediaType))
                .build()
            httpClient.newCall(request).execute().use { resp ->
                val respBody = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw IllegalStateException("Signed URL failed (${resp.code})")
                }
                val obj = JSONObject(respBody)
                val signedRelative = obj.optString("signedURL")
                    .ifBlank { obj.optString("signedUrl") }
                if (signedRelative.isBlank()) {
                    throw IllegalStateException("Missing signedURL in response")
                }
                if (signedRelative.startsWith("http://") || signedRelative.startsWith("https://")) {
                    signedRelative
                } else {
                    val normalized = if (signedRelative.startsWith("/")) signedRelative else "/$signedRelative"
                    if (normalized.startsWith("/storage/v1")) {
                        "$supabaseUrl$normalized"
                    } else {
                        "$supabaseUrl/storage/v1$normalized"
                    }
                }
            }
        }
    }

    suspend fun deleteRecording(session: AuthSession, recordingPath: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            if (!isConfigured || session.isDemoMode) return@withContext Result.success(Unit)
            runCatching {
                val request = Request.Builder()
                    .url("$supabaseUrl/storage/v1/object/recordings/$recordingPath")
                    .addHeader("apikey", supabaseAnonKey)
                    .addHeader("Authorization", "Bearer ${session.accessToken}")
                    .delete()
                    .build()
                httpClient.newCall(request).execute().use { /* tolerate already-deleted objects */ }
            }
        }

    suspend fun deleteAllUserCalls(session: AuthSession): Result<Unit> =
        withContext(Dispatchers.IO) {
            if (!isConfigured || session.isDemoMode) return@withContext Result.success(Unit)
            runCatching {
                executePostgrest(
                    path = "calls?user_id=eq.${session.userId}",
                    method = "DELETE",
                    accessToken = session.accessToken
                )
                Unit
            }
        }

    suspend fun deleteAccountDataRpc(session: AuthSession): Result<Unit> =
        withContext(Dispatchers.IO) {
            if (!isConfigured || session.isDemoMode) return@withContext Result.success(Unit)
            runCatching {
                executePostgrest(
                    path = "rpc/delete_my_echoassist_data",
                    method = "POST",
                    accessToken = session.accessToken,
                    body = "{}"
                )
                Unit
            }
        }

    // ------------------------------------------------------------------------
    // REALTIME — Subscribe to transcript_turns & publish call_nudges:<callId>
    // ------------------------------------------------------------------------
    @Volatile
    private var activeLiveSocket: WebSocket? = null

    @Volatile
    private var activeLiveCallId: String? = null

    @Volatile
    private var socketRefCounter: Int = 10

    fun observeTranscriptTurns(
        session: AuthSession,
        callId: String,
        onConnectionChanged: (Boolean) -> Unit = {}
    ): Flow<TranscriptTurn> =
        callbackFlow {
            if (!isConfigured || session.isDemoMode) {
                onConnectionChanged(false)
                awaitClose { }
                return@callbackFlow
            }
            val wsBase = supabaseUrl
                .replaceFirst("https://", "wss://")
                .replaceFirst("http://", "ws://")
            val wsUrl = "$wsBase/realtime/v1/websocket?apikey=$supabaseAnonKey&vsn=1.0.0"

            val request = Request.Builder().url(wsUrl).build()
            val socket = httpClient.newWebSocket(request, object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    activeLiveSocket = webSocket
                    activeLiveCallId = callId
                    val joinTranscripts = JSONObject().apply {
                        put("topic", "realtime:public:transcript_turns:call_id=eq.$callId")
                        put("event", "phx_join")
                        put("ref", "1")
                        put(
                            "payload",
                            JSONObject().apply {
                                put(
                                    "config",
                                    JSONObject().apply {
                                        put(
                                            "postgres_changes",
                                            JSONArray().put(
                                                JSONObject().apply {
                                                    put("event", "INSERT")
                                                    put("schema", "public")
                                                    put("table", "transcript_turns")
                                                    put("filter", "call_id=eq.$callId")
                                                }
                                            )
                                        )
                                    }
                                )
                                put("access_token", session.accessToken)
                            }
                        )
                    }
                    // Also join the broadcast channel used by /voice-server subscribeCallNudges()
                    val joinNudges = JSONObject().apply {
                        put("topic", "realtime:call_nudges:$callId")
                        put("event", "phx_join")
                        put("ref", "2")
                        put(
                            "payload",
                            JSONObject().apply {
                                put(
                                    "config",
                                    JSONObject().apply {
                                        put(
                                            "broadcast",
                                            JSONObject().apply {
                                                put("self", false)
                                                put("ack", false)
                                            }
                                        )
                                    }
                                )
                                put("access_token", session.accessToken)
                            }
                        )
                    }
                    webSocket.send(joinTranscripts.toString())
                    webSocket.send(joinNudges.toString())
                    onConnectionChanged(true)
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    runCatching {
                        val root = JSONObject(text)
                        if (root.optString("event") == "postgres_changes") {
                            val record = root
                                .optJSONObject("payload")
                                ?.optJSONObject("data")
                                ?.optJSONObject("record") ?: return
                            val turn = TranscriptTurn(
                                id = record.optString("id", UUID.randomUUID().toString()),
                                callId = record.optString("call_id", callId),
                                speaker = Speaker.fromString(record.optString("speaker", "system")),
                                message = record.optString("message", ""),
                                createdAt = System.currentTimeMillis()
                            )
                            trySend(turn)
                        }
                    }
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    if (activeLiveSocket === webSocket) {
                        activeLiveSocket = null
                        activeLiveCallId = null
                    }
                    onConnectionChanged(false)
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    if (activeLiveSocket === webSocket) {
                        activeLiveSocket = null
                        activeLiveCallId = null
                    }
                    onConnectionChanged(false)
                }
            })

            awaitClose {
                if (activeLiveSocket === socket) {
                    activeLiveSocket = null
                    activeLiveCallId = null
                }
                onConnectionChanged(false)
                runCatching { socket.close(1000, "Call screen closed") }
            }
        }

    sealed class LiveCallEvent {
        data class CallBecameLive(
            val callId: String,
            val callerNumber: String,
            val callerName: String?,
            val status: String
        ) : LiveCallEvent()

        data class CallCompleted(
            val callId: String,
            val callerNumber: String
        ) : LiveCallEvent()

        data class TranscriptInserted(val turn: TranscriptTurn) : LiveCallEvent()
    }

    /**
     * Subscribes to Supabase Realtime for background auto-wakeup when Exotel opens a live AI
     * session (`status = 'live'` or `'screening'`), streams `transcript_turns`, and emits
     * `CallCompleted` when the call ends so overlays clean up automatically.
     */
    fun observeLiveCalls(
        session: AuthSession,
        userId: String = session.userId,
        onConnectionChanged: (Boolean) -> Unit = {}
    ): Flow<LiveCallEvent> =
        callbackFlow {
            if (!isConfigured || session.isDemoMode) {
                onConnectionChanged(false)
                awaitClose { }
                return@callbackFlow
            }
            val wsBase = supabaseUrl
                .replaceFirst("https://", "wss://")
                .replaceFirst("http://", "ws://")
            val wsUrl = "$wsBase/realtime/v1/websocket?apikey=$supabaseAnonKey&vsn=1.0.0"

            val request = Request.Builder().url(wsUrl).build()
            val socket = httpClient.newWebSocket(request, object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    val joinCalls = JSONObject().apply {
                        put("topic", "realtime:public:calls:user_id=eq.$userId")
                        put("event", "phx_join")
                        put("ref", "1")
                        put(
                            "payload",
                            JSONObject().apply {
                                put(
                                    "config",
                                    JSONObject().apply {
                                        put(
                                            "postgres_changes",
                                            JSONArray().put(
                                                JSONObject().apply {
                                                    put("event", "*")
                                                    put("schema", "public")
                                                    put("table", "calls")
                                                    put("filter", "user_id=eq.$userId")
                                                }
                                            )
                                        )
                                    }
                                )
                                put("access_token", session.accessToken)
                            }
                        )
                    }
                    val joinTurns = JSONObject().apply {
                        put("topic", "realtime:public:transcript_turns")
                        put("event", "phx_join")
                        put("ref", "2")
                        put(
                            "payload",
                            JSONObject().apply {
                                put(
                                    "config",
                                    JSONObject().apply {
                                        put(
                                            "postgres_changes",
                                            JSONArray().put(
                                                JSONObject().apply {
                                                    put("event", "INSERT")
                                                    put("schema", "public")
                                                    put("table", "transcript_turns")
                                                }
                                            )
                                        )
                                    }
                                )
                                put("access_token", session.accessToken)
                            }
                        )
                    }
                    webSocket.send(joinCalls.toString())
                    webSocket.send(joinTurns.toString())
                    onConnectionChanged(true)
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    runCatching {
                        val root = JSONObject(text)
                        if (root.optString("event") != "postgres_changes") return
                        val data = root.optJSONObject("payload")?.optJSONObject("data") ?: return
                        val table = data.optString("table")
                        val record = data.optJSONObject("record") ?: return
                        when (table) {
                            "calls" -> {
                                val status = record.optString("status").lowercase()
                                val callId = record.optString("id")
                                val number = record.optString("caller_number")
                                val name = if (record.isNull("caller_name")) null else record.optString("caller_name")
                                if (callId.isBlank()) return
                                if (status == "live" || status == "screening") {
                                    trySend(LiveCallEvent.CallBecameLive(callId, number, name, status))
                                } else if (status == "completed") {
                                    trySend(LiveCallEvent.CallCompleted(callId, number))
                                }
                            }
                            "transcript_turns" -> {
                                val turn = TranscriptTurn(
                                    id = record.optString("id", UUID.randomUUID().toString()),
                                    callId = record.optString("call_id"),
                                    speaker = Speaker.fromString(record.optString("speaker", "system")),
                                    message = record.optString("message", ""),
                                    createdAt = System.currentTimeMillis()
                                )
                                if (turn.callId.isNotBlank() && turn.message.isNotBlank()) {
                                    trySend(LiveCallEvent.TranscriptInserted(turn))
                                }
                            }
                        }
                    }
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    onConnectionChanged(false)
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    onConnectionChanged(false)
                }
            })

            awaitClose {
                onConnectionChanged(false)
                runCatching { socket.close(1000, "Overlay watch closed") }
            }
        }

    /**
     * Publishes a quick nudge message to Supabase Realtime channel `call_nudges:<callId>`
     * matching /voice-server/services.js subscribeCallNudges().
     * Sends via the open Phoenix WebSocket when available, with REST broadcast fallback.
     */
    suspend fun publishCallNudge(
        session: AuthSession,
        callId: String,
        message: String
    ): Result<Unit> = withContext(Dispatchers.IO) {
        if (!isConfigured || session.isDemoMode) {
            return@withContext Result.failure(IllegalStateException("Demo Mode active"))
        }
        val cleanMsg = message.trim()
        if (cleanMsg.isEmpty()) return@withContext Result.success(Unit)

        val liveSocket = activeLiveSocket
        if (liveSocket != null && activeLiveCallId == callId) {
            val frame = JSONObject().apply {
                put("topic", "realtime:call_nudges:$callId")
                put("event", "broadcast")
                put("ref", (socketRefCounter++).toString())
                put(
                    "payload",
                    JSONObject().apply {
                        put("type", "broadcast")
                        put("event", "nudge")
                        put("payload", JSONObject().put("message", cleanMsg))
                    }
                )
            }
            val sent = runCatching { liveSocket.send(frame.toString()) }.getOrDefault(false)
            if (sent) return@withContext Result.success(Unit)
        }

        // Stateless Supabase Realtime HTTP Broadcast API fallback
        runCatching {
            val payload = JSONObject().apply {
                put(
                    "messages",
                    JSONArray().put(
                        JSONObject().apply {
                            put("topic", "call_nudges:$callId")
                            put("event", "nudge")
                            put("payload", JSONObject().put("message", cleanMsg))
                        }
                    )
                )
            }.toString()
            val request = Request.Builder()
                .url("$supabaseUrl/realtime/v1/api/broadcast")
                .addHeader("apikey", supabaseAnonKey)
                .addHeader("Authorization", "Bearer ${session.accessToken}")
                .addHeader("Content-Type", "application/json")
                .post(payload.toRequestBody(jsonMediaType))
                .build()
            httpClient.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw IllegalStateException("Realtime broadcast failed (${resp.code})")
                }
            }
            Unit
        }
    }

    private fun executePostgrest(
        path: String,
        method: String,
        accessToken: String,
        body: String? = null,
        prefer: String? = null
    ): String {
        val builder = Request.Builder()
            .url("$supabaseUrl/rest/v1/$path")
            .addHeader("apikey", supabaseAnonKey)
            .addHeader("Authorization", "Bearer $accessToken")
            .addHeader("Content-Type", "application/json")
        if (prefer != null) {
            builder.addHeader("Prefer", prefer)
        }
        when (method) {
            "GET" -> builder.get()
            "POST" -> builder.post((body ?: "{}").toRequestBody(jsonMediaType))
            "PATCH" -> builder.patch((body ?: "{}").toRequestBody(jsonMediaType))
            "DELETE" -> builder.delete()
        }
        httpClient.newCall(builder.build()).execute().use { resp ->
            val respBody = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IllegalStateException("Supabase $method $path failed (${resp.code}): $respBody")
            }
            return respBody
        }
    }

    private fun jsonArrayToList(arr: JSONArray?): List<String> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) add(arr.optString(i))
        }
    }
}
