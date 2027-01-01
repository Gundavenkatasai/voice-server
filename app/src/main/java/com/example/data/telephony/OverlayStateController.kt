package com.example.data.telephony

import com.example.data.model.Speaker
import com.example.data.model.TranscriptTurn

enum class OverlayMode {
    HIDDEN,
    INCOMING,
    LIVE_EXPANDED,
    LIVE_MINIMIZED,
    ENDED
}

data class OverlayState(
    val mode: OverlayMode = OverlayMode.HIDDEN,
    val callId: String? = null,
    val callerNumber: String = "",
    val callerName: String? = null,
    val contextTag: String = "Unknown Caller",
    val aiPickupRequested: Boolean = false,
    val takenOver: Boolean = false,
    val elapsedSec: Int = 0,
    val turns: List<TranscriptTurn> = emptyList(),
    val latestLine: String = "",
    val lastEndReason: String? = null,
    val summaryReadyCallId: String? = null,
    val audioRouteLabel: String = "Speaker",
    val isMicMuted: Boolean = true,
    val isAudioLiveHuman: Boolean = false
) {
    val displayTitle: String
        get() = callerName?.takeIf { it.isNotBlank() } ?: callerNumber.ifBlank { "Incoming Call" }

    val visibleTurns: List<TranscriptTurn>
        get() = turns.takeLast(MAX_VISIBLE_TURNS)

    val formattedTimer: String
        get() {
            val mins = (elapsedSec.coerceAtLeast(0)) / 60
            val secs = (elapsedSec.coerceAtLeast(0)) % 60
            return "%02d:%02d".format(mins, secs)
        }

    companion object {
        const val MAX_VISIBLE_TURNS = 4
    }
}

/**
 * Pure-Kotlin state machine governing EchoAssist's floating incoming & live call overlays.
 * Shared across IncomingCallOverlayService, LiveCallOverlayService, and unit/Robolectric tests.
 */
class OverlayStateController(initial: OverlayState = OverlayState()) {
    var state: OverlayState = initial
        private set

    fun onIncomingCall(
        callerNumber: String,
        callerName: String? = null,
        contextTag: String = "Unknown Caller",
        callId: String? = null
    ): OverlayState {
        state = OverlayState(
            mode = OverlayMode.INCOMING,
            callId = callId,
            callerNumber = callerNumber,
            callerName = callerName,
            contextTag = contextTag,
            aiPickupRequested = false,
            takenOver = false,
            elapsedSec = 0,
            turns = emptyList(),
            latestLine = "Ringing · $contextTag"
        )
        return state
    }

    fun onLetAiAnswerTapped(): OverlayState {
        val current = state
        val seedTurn = TranscriptTurn(
            callId = current.callId ?: "pending",
            speaker = Speaker.SYSTEM,
            message = "Routing call to EchoAssist…"
        )
        state = current.copy(
            mode = OverlayMode.LIVE_EXPANDED,
            aiPickupRequested = true,
            elapsedSec = 0,
            turns = listOf(seedTurn),
            latestLine = seedTurn.message,
            lastEndReason = null,
            summaryReadyCallId = null
        )
        return state
    }

    fun onRemoteAiLive(
        callId: String,
        callerNumber: String? = null,
        callerName: String? = null
    ): OverlayState {
        val current = state
        val nextMode = if (current.mode == OverlayMode.LIVE_MINIMIZED) {
            OverlayMode.LIVE_MINIMIZED
        } else {
            OverlayMode.LIVE_EXPANDED
        }
        state = current.copy(
            mode = nextMode,
            callId = callId,
            callerNumber = callerNumber?.takeIf { it.isNotBlank() } ?: current.callerNumber,
            callerName = callerName?.takeIf { it.isNotBlank() } ?: current.callerName,
            aiPickupRequested = true,
            lastEndReason = null,
            summaryReadyCallId = null,
            latestLine = current.latestLine.ifBlank { "EchoAssist joined the call" }
        )
        return state
    }

    fun onTranscriptTurn(turn: TranscriptTurn): OverlayState {
        val current = state
        if (current.turns.any { it.id == turn.id }) return current
        val nextTurns = (current.turns + turn).takeLast(MAX_HISTORY_TURNS)
        val prefix = when (turn.speaker) {
            Speaker.AI -> "AI: "
            Speaker.CALLER -> "Caller: "
            Speaker.USER -> "You: "
            Speaker.SYSTEM -> ""
        }
        state = current.copy(
            callId = current.callId ?: turn.callId,
            turns = nextTurns,
            latestLine = "$prefix${turn.message}".trim()
        )
        return state
    }

    fun onTickSecond(): OverlayState {
        val current = state
        if (current.mode == OverlayMode.LIVE_EXPANDED || current.mode == OverlayMode.LIVE_MINIMIZED) {
            state = current.copy(elapsedSec = current.elapsedSec + 1)
        }
        return state
    }

    fun onMinimize(): OverlayState {
        if (state.mode == OverlayMode.LIVE_EXPANDED) {
            state = state.copy(mode = OverlayMode.LIVE_MINIMIZED)
        }
        return state
    }

    fun onExpand(): OverlayState {
        if (state.mode == OverlayMode.LIVE_MINIMIZED) {
            state = state.copy(mode = OverlayMode.LIVE_EXPANDED)
        }
        return state
    }

    fun onTakeOver(): OverlayState {
        val current = state
        val sysTurn = TranscriptTurn(
            callId = current.callId ?: "pending",
            speaker = Speaker.SYSTEM,
            message = "Connecting you to the call…"
        )
        state = current.copy(
            takenOver = true,
            turns = (current.turns + sysTurn).takeLast(MAX_HISTORY_TURNS),
            latestLine = sysTurn.message
        )
        return state
    }

    fun onAudioStateChanged(
        audioRouteLabel: String,
        isMicMuted: Boolean,
        isAudioLiveHuman: Boolean
    ): OverlayState {
        state = state.copy(
            audioRouteLabel = audioRouteLabel,
            isMicMuted = isMicMuted,
            isAudioLiveHuman = isAudioLiveHuman,
            takenOver = state.takenOver || isAudioLiveHuman
        )
        return state
    }

    /**
     * Auto-dismiss guard tied to TelephonyManager call state integers:
     * 0 = CALL_STATE_IDLE, 1 = CALL_STATE_RINGING, 2 = CALL_STATE_OFFHOOK.
     */
    fun onPhoneCallStateChanged(telephonyState: Int): OverlayState {
        val current = state
        when (telephonyState) {
            TELEPHONY_STATE_OFFHOOK -> {
                // User answered normally on stock dialer — immediately hide overlay & stop watcher
                if (!current.aiPickupRequested && current.mode != OverlayMode.ENDED && current.mode != OverlayMode.HIDDEN) {
                    state = current.copy(
                        mode = OverlayMode.HIDDEN,
                        lastEndReason = "user_answered_on_dialer"
                    )
                }
            }
            TELEPHONY_STATE_IDLE -> {
                // Caller hung up before AI pickup was requested — never leave overlay stuck on screen
                if (current.mode == OverlayMode.INCOMING && !current.aiPickupRequested) {
                    state = current.copy(
                        mode = OverlayMode.HIDDEN,
                        lastEndReason = "caller_hung_up"
                    )
                }
            }
        }
        return state
    }

    fun onCallEnded(completedCallId: String? = null, reason: String = "call_completed"): OverlayState {
        val current = state
        state = current.copy(
            mode = OverlayMode.ENDED,
            summaryReadyCallId = completedCallId ?: current.callId,
            lastEndReason = reason
        )
        return state
    }

    fun onDismiss(): OverlayState {
        state = OverlayState(mode = OverlayMode.HIDDEN, lastEndReason = "dismissed")
        return state
    }

    companion object {
        const val TELEPHONY_STATE_IDLE = 0
        const val TELEPHONY_STATE_RINGING = 1
        const val TELEPHONY_STATE_OFFHOOK = 2
        const val MAX_HISTORY_TURNS = 30
    }
}
