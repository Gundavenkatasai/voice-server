package com.example.data.supabase

import com.example.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class TakeoverResult(
    val ok: Boolean,
    val sessionActive: Boolean,
    val status: String,
    val message: String
)

data class OutboundCallResult(
    val ok: Boolean,
    val callId: String,
    val mode: String,
    val message: String
)

data class VoiceServerHealth(
    val ok: Boolean,
    val exophone: String,
    val sampleRate: Int,
    val sttModel: String,
    val ttsModel: String,
    val llmModel: String,
    val sarvamReady: Boolean,
    val llmReady: Boolean,
    val supabaseReady: Boolean,
    val outboundReady: Boolean,
    val takeoverReady: Boolean,
    val liveAudioBridgeReady: Boolean,
    val exotelOutboundReady: Boolean,
    val publicWssHostSet: Boolean
)

/**
 * Lightweight client for the Node.js /voice-server HTTP control API.
 * Strictly zero secrets embedded in the APK — reads BuildConfig.VOICE_SERVER_URL from .env.
 */
class VoiceServerClient(
    private val baseUrl: String = BuildConfig.VOICE_SERVER_URL.trim().removeSuffix("/")
) {
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()

    val isConfigured: Boolean
        get() = (baseUrl.startsWith("https://") || baseUrl.startsWith("http://")) &&
            !baseUrl.contains("YOUR_") &&
            baseUrl.length > 10

    suspend fun checkHealth(): Result<VoiceServerHealth> = withContext(Dispatchers.IO) {
        if (!isConfigured) {
            return@withContext Result.failure(IllegalStateException("Voice server URL not configured"))
        }
        runCatching {
            val quickClient = httpClient.newBuilder()
                .connectTimeout(8, TimeUnit.SECONDS)
                .readTimeout(10, TimeUnit.SECONDS)
                .build()
            val request = Request.Builder()
                .url("$baseUrl/health")
                .get()
                .build()
            try {
                quickClient.newCall(request).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        throw IllegalStateException("Health check failed (${resp.code})")
                    }
                    parseHealthJson(body)
                }
            } catch (e: java.io.IOException) {
                throw IllegalStateException("Couldn't reach the voice server (${e.message ?: "network error"}).", e)
            }
        }
    }

    internal fun parseHealthJson(body: String): VoiceServerHealth {
        val obj = runCatching { JSONObject(body) }.getOrDefault(JSONObject())
        val hasBridge = obj.optBoolean("liveAudioBridgeReady", false)
        return VoiceServerHealth(
            ok = obj.optBoolean("ok", false),
            exophone = obj.optString("exophone", ""),
            sampleRate = obj.optInt("sampleRate", 8000),
            sttModel = obj.optString("sttModel", "unknown"),
            ttsModel = obj.optString("ttsModel", "unknown"),
            llmModel = obj.optString("llmModel", "unknown"),
            sarvamReady = obj.optBoolean("sarvamReady", false),
            llmReady = obj.optBoolean("llmReady", false),
            supabaseReady = obj.optBoolean("supabaseReady", false),
            outboundReady = obj.optBoolean("outboundReady", hasBridge),
            takeoverReady = obj.optBoolean("takeoverReady", hasBridge),
            liveAudioBridgeReady = hasBridge,
            exotelOutboundReady = obj.optBoolean("exotelOutboundReady", false),
            publicWssHostSet = obj.optBoolean("publicWssHostSet", false)
        )
    }

    suspend fun requestTakeover(callId: String, targetPhone: String): Result<TakeoverResult> =
        withContext(Dispatchers.IO) {
            if (!isConfigured) {
                return@withContext Result.failure(IllegalStateException("Voice server URL not configured"))
            }
            runCatching {
                val payload = JSONObject().apply {
                    put("targetPhone", targetPhone.trim())
                }.toString()
                val request = Request.Builder()
                    .url("$baseUrl/api/calls/${callId.trim()}/takeover")
                    .addHeader("Content-Type", "application/json")
                    .post(payload.toRequestBody(jsonMediaType))
                    .build()
                httpClient.newCall(request).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        throw IllegalStateException(
                            extractErrorMessage(body, resp.code, "Takeover request failed")
                        )
                    }
                    val obj = runCatching { JSONObject(body) }.getOrDefault(JSONObject())
                    val ok = obj.optBoolean("ok", true)
                    val sessionActive = obj.optBoolean("sessionActive", true)
                    val status = obj.optString("status", if (ok) "transfer_requested" else "failed")
                    val message = obj.optString("reason")
                        .ifBlank { obj.optString("message") }
                        .ifBlank {
                            when {
                                !ok -> "Cloud takeover could not be completed"
                                sessionActive -> "Takeover signal sent to active voice session"
                                else -> "Takeover transfer queued"
                            }
                        }
                    TakeoverResult(
                        ok = ok,
                        sessionActive = sessionActive,
                        status = status,
                        message = message
                    )
                }
            }
        }

    suspend fun startOutboundCall(
        targetNumber: String,
        taskInstructions: String,
        language: String,
        ownerUserId: String? = null,
        callId: String? = null
    ): Result<OutboundCallResult> = withContext(Dispatchers.IO) {
        if (!isConfigured) {
            return@withContext Result.failure(IllegalStateException("Voice server URL not configured"))
        }
        runCatching {
            val payload = JSONObject().apply {
                put("targetNumber", targetNumber.trim())
                put("taskInstructions", taskInstructions.trim())
                put("language", language.trim())
                if (!ownerUserId.isNullOrBlank()) put("ownerUserId", ownerUserId.trim())
                if (!callId.isNullOrBlank()) put("callId", callId.trim())
            }.toString()
            val request = Request.Builder()
                .url("$baseUrl/api/calls/outbound")
                .addHeader("Content-Type", "application/json")
                .post(payload.toRequestBody(jsonMediaType))
                .build()
            try {
                httpClient.newCall(request).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    val obj = runCatching { JSONObject(body) }.getOrDefault(JSONObject())
                    if (!resp.isSuccessful) {
                        throw IllegalStateException(
                            extractErrorMessage(body, resp.code, "Could not place outbound call")
                        )
                    }
                    val ok = obj.optBoolean("ok", true)
                    val resolvedCallId = obj.optString("callId").ifBlank { callId.orEmpty() }
                    val mode = obj.optString("mode", "dev")
                    val message = obj.optString("message")
                        .ifBlank { obj.optString("error") }
                        .ifBlank {
                            if (ok) "EchoAssist is calling $targetNumber…" else "Could not place outbound call."
                        }
                    OutboundCallResult(
                        ok = ok,
                        callId = resolvedCallId,
                        mode = mode,
                        message = message
                    )
                }
            } catch (e: java.io.IOException) {
                throw IllegalStateException("Couldn't reach the voice server. Check your internet and try again.", e)
            }
        }
    }

    internal fun extractErrorMessage(body: String, code: Int, fallback: String): String {
        val obj = runCatching { JSONObject(body) }.getOrNull()
        val direct = obj?.optString("message").orEmpty().ifBlank {
            obj?.optString("error").orEmpty()
        }
        val nestedExotel = obj?.optJSONObject("exotel")
        val nestedMsg = nestedExotel?.optString("message").orEmpty().ifBlank {
            nestedExotel?.optString("error").orEmpty()
        }.ifBlank {
            nestedExotel?.optJSONObject("raw")
                ?.optJSONObject("RestException")
                ?.optString("Message").orEmpty()
        }
        val cleanDirect = direct.trim().takeUnless {
            it.isEmpty() || it.equals("Failed to place outbound call.", ignoreCase = true)
        }.orEmpty()
        val best = cleanDirect.ifBlank { nestedMsg.trim() }
        if (best.isNotEmpty()) {
            return best
        }
        return when (code) {
            404 -> "Voice server endpoint not found (outdated deploy). Push the latest /voice-server to GitHub and redeploy on Render."
            502, 503, 504 -> "Calling service couldn't connect the call ($code). Please check your phone-line setup and try again."
            else -> "$fallback ($code)"
        }
    }
}
