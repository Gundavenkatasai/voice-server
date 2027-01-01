package com.example.data.telephony

import android.content.Context
import android.os.Build
import android.telecom.Call
import android.telecom.CallScreeningService
import android.util.Log
import androidx.annotation.RequiresApi
import com.example.data.local.EchoLocalStore
import com.example.data.model.CallCategory
import com.example.data.model.CallRecord
import com.example.data.model.CallStatus
import com.example.data.model.CallSummary
import com.example.data.model.Sentiment
import com.example.data.model.Speaker
import com.example.data.model.TranscriptTurn
import java.util.UUID

/**
 * Native Android CallScreeningService (API 29+ / Android 10+) running alongside the user's
 * existing default dialer (ROLE_CALL_SCREENING ONLY).
 *
 * Adapted from spam-shield (MIT): reads a fast offline SharedPreferences JSON snapshot via
 * ScreeningRulesBridge so rules execute instantaneously even when the app UI process is killed.
 * Never logs full phone numbers to logcat.
 */
@RequiresApi(Build.VERSION_CODES.Q)
class EchoCallScreeningService : CallScreeningService() {

    override fun onScreenCall(callDetails: Call.Details) {
        if (callDetails.callDirection != Call.Details.DIRECTION_INCOMING) {
            respondToCall(callDetails, allowResponse())
            return
        }

        val callerNumber = callDetails.handle?.schemeSpecificPart?.trim().orEmpty()
        if (callerNumber.isEmpty()) {
            respondToCall(callDetails, allowResponse())
            return
        }

        Log.d(TAG, "Screening incoming call from ${ScreeningRulesBridge.redactNumber(callerNumber)}")

        val outcome = runCatching {
            val snapshot = ScreeningRulesBridge.readSnapshot(applicationContext)
            val isRepeated = if (snapshot.repeatedCallsBypass) {
                ScreeningRulesBridge.recordAndCheckRepeatedCall(applicationContext, callerNumber)
            } else {
                false
            }
            val result = ScreeningRulesBridge.evaluateCall(
                rawNumber = callerNumber,
                snapshot = snapshot,
                isRepeatedWithinWindow = isRepeated
            )
            recordScreeningEvent(applicationContext, callerNumber, result)
            result
        }.getOrElse { err ->
            Log.w(TAG, "Fallback allow due to screening error: ${err.message}")
            LocalScreeningOutcome.Allow("Fallback to normal ring")
        }

        val response = if (outcome.shouldRejectSilently) {
            Log.d(TAG, "Silently rejecting ${ScreeningRulesBridge.redactNumber(callerNumber)} (${outcome.categoryTag})")
            if (outcome.categoryTag in setOf("meeting_forward", "delivery_context")) {
                val contextTag = if (outcome.categoryTag == "delivery_context" || !outcome.deliveryContext.isNullOrBlank()) {
                    "Delivery Active"
                } else {
                    "Meeting Mode"
                }
                val displayName = outcome.deliveryContext?.let { "$it Delivery (likely)" }
                    ?: runCatching {
                        if (DeviceCallDataSync.hasContactsPermission(applicationContext)) {
                            DeviceCallDataSync.lookupContactName(applicationContext, callerNumber)
                        } else null
                    }.getOrNull()
                runCatching {
                    LiveCallOverlayService.startIncomingWatcher(
                        context = applicationContext,
                        callerNumber = callerNumber,
                        callerName = displayName,
                        contextTag = contextTag
                    )
                }.onFailure { err ->
                    Log.w(TAG, "Meeting mode watcher skipped: ${err.message}")
                }
            }
            rejectSilentlyResponse()
        } else {
            val skipOverlay = outcome.categoryTag in setOf("vip", "emergency", "repeated_bypass", "paused")
            if (!skipOverlay) {
                val contextTag = if (!outcome.deliveryContext.isNullOrBlank()) {
                    "Delivery Active"
                } else {
                    "Unknown Caller"
                }
                val displayName = outcome.deliveryContext?.let { "$it Delivery (likely)" }
                    ?: runCatching {
                        if (DeviceCallDataSync.hasContactsPermission(applicationContext)) {
                            DeviceCallDataSync.lookupContactName(applicationContext, callerNumber)
                        } else null
                    }.getOrNull()
                runCatching {
                    if (CallRoleHelper.canDrawOverlays(applicationContext)) {
                        IncomingCallOverlayService.show(
                            context = applicationContext,
                            callerNumber = callerNumber,
                            callerName = displayName,
                            contextTag = contextTag
                        )
                    }
                    LiveCallOverlayService.startIncomingWatcher(
                        context = applicationContext,
                        callerNumber = callerNumber,
                        callerName = displayName,
                        contextTag = contextTag
                    )
                }.onFailure { err ->
                    Log.w(TAG, "Overlay/watcher trigger skipped: ${err.message}")
                }
            }
            allowResponse()
        }
        respondToCall(callDetails, response)
    }

    private fun allowResponse(): CallResponse =
        CallResponse.Builder()
            .setDisallowCall(false)
            .setRejectCall(false)
            .setSkipCallLog(false)
            .setSkipNotification(false)
            .build()

    /**
     * Silently rejects spam / Meeting Mode calls while keeping `setSkipCallLog(false)`
     * so blocked calls remain transparently visible in the phone's native call history.
     */
    private fun rejectSilentlyResponse(): CallResponse =
        CallResponse.Builder()
            .setDisallowCall(true)
            .setRejectCall(true)
            .setSkipCallLog(false)
            .setSkipNotification(true)
            .build()

    private fun recordScreeningEvent(
        context: Context,
        callerNumber: String,
        outcome: LocalScreeningOutcome
    ) {
        val now = System.currentTimeMillis()
        val callId = UUID.randomUUID().toString()
        val category = when (outcome.categoryTag) {
            "spam" -> CallCategory.SPAM
            "delivery_context" -> CallCategory.DELIVERY
            "vip", "emergency", "repeated_bypass" -> CallCategory.SAVED
            else -> CallCategory.UNKNOWN
        }
        val status = when {
            outcome.shouldRejectSilently && outcome.categoryTag == "meeting_forward" -> CallStatus.SCREENING
            outcome.shouldRejectSilently -> CallStatus.COMPLETED
            outcome.categoryTag in setOf("vip", "emergency", "repeated_bypass") -> CallStatus.BYPASSED
            else -> CallStatus.COMPLETED
        }
        val keyDetails = buildList {
            add("Evaluated offline by EchoCallScreeningService (ROLE_CALL_SCREENING)")
            if (!outcome.deliveryContext.isNullOrBlank()) {
                add("delivery_context: ${outcome.deliveryContext} notification within 30 min")
            }
            if (outcome is LocalScreeningOutcome.RejectSilently) {
                add("Matched rule: ${outcome.matchedRule}")
            }
        }
        val actionItems = when {
            outcome.shouldRejectSilently && outcome.categoryTag == "spam" -> listOf("Blocked on-device (saved AI minutes)")
            outcome.shouldRejectSilently -> listOf("Check live transcript / AI summary from Exotel forward")
            !outcome.deliveryContext.isNullOrBlank() -> listOf("Likely delivery call from ${outcome.deliveryContext}")
            else -> listOf("Rang directly on device dialer")
        }

        val record = CallRecord(
            id = callId,
            callerName = outcome.deliveryContext?.let { "$it Delivery (likely)" },
            callerNumber = ScreeningRulesBridge.normalizeE164(callerNumber).ifBlank { callerNumber },
            category = category,
            status = status,
            durationSec = 0,
            recordingPath = null,
            language = "en-IN",
            createdAt = now,
            turns = listOf(
                TranscriptTurn(
                    callId = callId,
                    speaker = Speaker.SYSTEM,
                    message = "CallScreeningService → ${outcome.reason}",
                    createdAt = now
                )
            ),
            summary = CallSummary(
                callId = callId,
                category = category,
                purpose = outcome.reason,
                keyDetails = keyDetails,
                actionItems = actionItems,
                sentiment = if (category == CallCategory.SPAM) Sentiment.SUSPICIOUS else Sentiment.NEUTRAL
            )
        )
        runCatching {
            val store = EchoLocalStore(context)
            val existing = store.loadCalls().orEmpty()
            store.saveCalls(listOf(record) + existing.take(99))
        }
    }

    companion object {
        private const val TAG = "EchoCallScreening"
    }
}
