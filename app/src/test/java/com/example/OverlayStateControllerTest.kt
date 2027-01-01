package com.example

import com.example.data.model.Speaker
import com.example.data.model.TranscriptTurn
import com.example.data.telephony.OverlayMode
import com.example.data.telephony.OverlayState
import com.example.data.telephony.OverlayStateController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OverlayStateControllerTest {

    @Test
    fun incomingToLetAiAnswerToLiveTranscriptToMinimizedToEnded() {
        val controller = OverlayStateController()

        val incoming = controller.onIncomingCall(
            callerNumber = "+919876543210",
            callerName = null,
            contextTag = "Delivery Active",
            callId = "call-101"
        )
        assertEquals(OverlayMode.INCOMING, incoming.mode)
        assertEquals("Delivery Active", incoming.contextTag)
        assertFalse(incoming.aiPickupRequested)
        assertEquals("+919876543210", incoming.displayTitle)

        // Tap "Let AI Answer"
        val live = controller.onLetAiAnswerTapped()
        assertEquals(OverlayMode.LIVE_EXPANDED, live.mode)
        assertTrue(live.aiPickupRequested)
        assertEquals(1, live.visibleTurns.size)

        // Stream 5 turns + 1 duplicate — visibleTurns must stay capped at 4 without duplicate
        val t1 = TranscriptTurn(id = "t1", callId = "call-101", speaker = Speaker.CALLER, message = "Swiggy order at gate")
        val t2 = TranscriptTurn(id = "t2", callId = "call-101", speaker = Speaker.AI, message = "Sure, please leave it with security.")
        val t3 = TranscriptTurn(id = "t3", callId = "call-101", speaker = Speaker.CALLER, message = "Any OTP needed?")
        val t4 = TranscriptTurn(id = "t4", callId = "call-101", speaker = Speaker.AI, message = "No OTP required, thank you.")
        val t5 = TranscriptTurn(id = "t5", callId = "call-101", speaker = Speaker.CALLER, message = "Okay leaving now.")
        controller.onTranscriptTurn(t1)
        controller.onTranscriptTurn(t2)
        controller.onTranscriptTurn(t2) // duplicate ignored
        controller.onTranscriptTurn(t3)
        controller.onTranscriptTurn(t4)
        val afterTurns = controller.onTranscriptTurn(t5)

        assertEquals(OverlayState.MAX_VISIBLE_TURNS, afterTurns.visibleTurns.size)
        assertEquals("t2", afterTurns.visibleTurns.first().id)
        assertEquals("t5", afterTurns.visibleTurns.last().id)
        assertEquals("Caller: Okay leaving now.", afterTurns.latestLine)

        // Tick timer and minimize to 56dp pill
        repeat(24) { controller.onTickSecond() }
        val minimized = controller.onMinimize()
        assertEquals(OverlayMode.LIVE_MINIMIZED, minimized.mode)
        assertEquals("00:24", minimized.formattedTimer)

        // Re-expand and take over
        val expanded = controller.onExpand()
        assertEquals(OverlayMode.LIVE_EXPANDED, expanded.mode)
        val takenOver = controller.onTakeOver()
        assertTrue(takenOver.takenOver)

        // Remote call completed → cleanup with summaryReadyCallId
        val ended = controller.onCallEnded(completedCallId = "call-101", reason = "remote_completed")
        assertEquals(OverlayMode.ENDED, ended.mode)
        assertEquals("call-101", ended.summaryReadyCallId)
        assertEquals("remote_completed", ended.lastEndReason)
    }

    @Test
    fun autoDismissesImmediatelyWhenUserAnswersNormallyOnDialer() {
        val controller = OverlayStateController()
        controller.onIncomingCall(
            callerNumber = "+919999988888",
            callerName = "Ravi",
            contextTag = "Unknown Caller"
        )

        val afterOffhook = controller.onPhoneCallStateChanged(OverlayStateController.TELEPHONY_STATE_OFFHOOK)
        assertEquals(OverlayMode.HIDDEN, afterOffhook.mode)
        assertEquals("user_answered_on_dialer", afterOffhook.lastEndReason)
    }

    @Test
    fun autoDismissesWhenCallerHangsUpBeforeAiPickup() {
        val controller = OverlayStateController()
        controller.onIncomingCall(
            callerNumber = "+918888877777",
            contextTag = "Unknown Caller"
        )

        val afterIdle = controller.onPhoneCallStateChanged(OverlayStateController.TELEPHONY_STATE_IDLE)
        assertEquals(OverlayMode.HIDDEN, afterIdle.mode)
        assertEquals("caller_hung_up", afterIdle.lastEndReason)
        assertNull(afterIdle.summaryReadyCallId)
    }

    @Test
    fun remoteAiWakeupOpensLiveOverlayAfterManualDecline() {
        val controller = OverlayStateController()
        controller.onIncomingCall(
            callerNumber = "+917777766666",
            contextTag = "Unknown Caller"
        )

        val live = controller.onRemoteAiLive(
            callId = "call-remote-42",
            callerNumber = "+917777766666",
            callerName = "Courier"
        )
        assertEquals(OverlayMode.LIVE_EXPANDED, live.mode)
        assertTrue(live.aiPickupRequested)
        assertEquals("call-remote-42", live.callId)
        assertEquals("Courier", live.displayTitle)

        // Subsequent OFFHOOK does NOT dismiss because AI pickup is active
        val stillLive = controller.onPhoneCallStateChanged(OverlayStateController.TELEPHONY_STATE_OFFHOOK)
        assertEquals(OverlayMode.LIVE_EXPANDED, stillLive.mode)
    }

    @Test
    fun dismissResetsStateToHidden() {
        val controller = OverlayStateController()
        controller.onIncomingCall(callerNumber = "+919123456789")
        val dismissed = controller.onDismiss()
        assertEquals(OverlayMode.HIDDEN, dismissed.mode)
        assertEquals("dismissed", dismissed.lastEndReason)
    }
}
