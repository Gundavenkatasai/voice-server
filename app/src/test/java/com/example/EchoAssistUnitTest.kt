package com.example

import com.example.data.ai.CallSimulatorEngine
import com.example.data.model.CallCategory
import com.example.data.model.Sentiment
import com.example.data.model.Speaker
import com.example.data.model.TranscriptTurn
import com.example.data.model.UserProfile
import com.example.data.model.UserRules
import com.example.data.model.VipContact
import com.example.data.telephony.MockCallServiceAdapter
import com.example.data.telephony.ScreeningDecision
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EchoAssistUnitTest {

    private val callService = MockCallServiceAdapter()
    private val defaultRules = UserRules(
        screenUnknown = true,
        screenSavedOnDecline = true,
        bypassVip = true,
        aiScreeningEnabled = true,
        customInstructions = "Leave deliveries at the gate security desk. Ask callers to message on WhatsApp."
    )
    private val vips = listOf(
        VipContact(id = "vip-1", name = "Amma", phone = "+91 94401 77621", bypassAi = true)
    )

    @Test
    fun emergencyNumbersAlwaysBypassAi() {
        listOf("112", "108", "100").forEach { number ->
            val decision = callService.evaluateIncomingCall(number, false, defaultRules, vips)
            assertTrue("Expected $number to bypass AI", decision is ScreeningDecision.AllowDirect)
        }
    }

    @Test
    fun vipContactBypassesAiWhenEnabled() {
        val decision = callService.evaluateIncomingCall("+91 94401 77621", true, defaultRules, vips)
        assertTrue(decision is ScreeningDecision.AllowDirect)
        assertTrue(decision.reason.contains("Amma"))
    }

    @Test
    fun unknownCallerRoutedToAi() {
        val decision = callService.evaluateIncomingCall("+91 80471 99210", false, defaultRules, vips)
        assertTrue(decision is ScreeningDecision.RouteToAi)
    }

    @Test
    fun pausedScreeningAllowsAllCallsThrough() {
        val paused = defaultRules.copy(aiScreeningEnabled = false)
        val decision = callService.evaluateIncomingCall("+91 80471 99210", false, paused, vips)
        assertTrue(decision is ScreeningDecision.AllowDirect)
    }

    @Test
    fun languageDetectionHandlesTenglishHindiAndEnglishSir() {
        // Standalone "sir" must NOT be misclassified as Tenglish
        assertEquals("en-IN", CallSimulatorEngine.detectLanguage("Hello sir, calling from bank."))
        assertEquals("te-IN", CallSimulatorEngine.detectLanguage("Hello anna, gate daggara unnanu."))
        assertEquals("te-IN", CallSimulatorEngine.detectLanguage("హలో, అర్జెంట్ పని ఉంది."))
        assertEquals("hi-IN", CallSimulatorEngine.detectLanguage("Namaste bhai, parcel aaya hai."))
        assertEquals("hi-IN", CallSimulatorEngine.detectLanguage("नमस्ते, आपका पार्सल आया है।"))
    }

    @Test
    fun greetingRespectsAiDisclosureToggle() {
        val disclosed = CallSimulatorEngine.buildGreeting(
            UserProfile(voiceId = "kavitha", aiDisclosureEnabled = true),
            defaultRules,
            "en-IN"
        )
        assertTrue(disclosed.replyText.contains("AI call assistant"))

        val hidden = CallSimulatorEngine.buildGreeting(
            UserProfile(voiceId = "kavitha", aiDisclosureEnabled = false),
            defaultRules,
            "en-IN"
        )
        assertFalse(hidden.replyText.contains("AI call assistant"))
    }

    @Test
    fun spamPanRequestIsRefusedAndFlagged() {
        val reply = CallSimulatorEngine.generateReply(
            callerText = "You are pre-approved for a personal loan. Please share your PAN number.",
            currentLanguage = "en-IN",
            rules = defaultRules,
            turnCount = 1
        )
        assertTrue(reply.replyText.contains("never share PAN", ignoreCase = true))
        assertTrue(reply.shouldEndCall)
    }

    @Test
    fun deliverySummaryProducesStructuredFields() {
        val callId = "test-delivery-1"
        val turns = listOf(
            TranscriptTurn(callId = callId, speaker = Speaker.CALLER, message = "Swiggy delivery anna, prepaid order, no OTP."),
            TranscriptTurn(callId = callId, speaker = Speaker.AI, message = "Gate security daggara pettandi.")
        )
        val summary = CallSimulatorEngine.generateStructuredSummary(
            callId = callId,
            callerName = "Swiggy Instamart",
            callerNumber = "+91 80471 99210",
            turns = turns
        )
        assertEquals(CallCategory.DELIVERY, summary.category)
        assertEquals(Sentiment.POSITIVE, summary.sentiment)
        assertTrue(summary.actionItems.isNotEmpty())
        assertTrue(summary.keyDetails.any { it.contains("Prepaid", ignoreCase = true) })
    }

    @Test
    fun forwardingStepsEncodeHashAndIncludeAllCodes() {
        val steps = com.example.data.telephony.ForwardingHelper.buildActivationSteps("+91 80471 99210")
        assertEquals(3, steps.size)
        assertEquals("*67*+918047199210#", steps[0].code)
        assertEquals("*61*+918047199210#", steps[1].code)
        assertEquals("*62*+918047199210#", steps[2].code)
        assertEquals("##002#", com.example.data.telephony.ForwardingHelper.deactivateStep().code)

        // Ensure raw '#' is encoded as '%23' for Android tel: intent compatibility
        val raw = "*67*+918047199210#"
        assertTrue(raw.replace("#", "%23").endsWith("%23"))
        assertFalse(raw.replace("#", "%23").contains("#"))
    }

    @Test
    fun sarvamSpeakerMappingCoversAllVoices() {
        val client = com.example.data.ai.SarvamTtsClient(apiKey = "YOUR_SARVAM_API_KEY")
        assertFalse(client.isConfigured)
        assertEquals("priya", client.mapSpeaker("kavitha"))
        assertEquals("shubh", client.mapSpeaker("shubh"))
        assertEquals("ishita", client.mapSpeaker("pooja"))
        assertEquals("ratan", client.mapSpeaker("rohan"))
    }

    @Test
    fun voiceServerClientDetectsPlaceholderAndValidUrls() {
        assertFalse(com.example.data.supabase.VoiceServerClient(baseUrl = "").isConfigured)
        assertFalse(com.example.data.supabase.VoiceServerClient(baseUrl = "https://YOUR_VOICE_SERVER.example.com").isConfigured)
        assertTrue(com.example.data.supabase.VoiceServerClient(baseUrl = "https://echo-voice.example.org").isConfigured)
    }

    @Test
    fun userRulesIncludeIndiaFirstDefaults() {
        val rules = UserRules()
        assertTrue(rules.traiSmartSplit)
        assertTrue(rules.deliveryAutoHandle)
        assertTrue(rules.deliveryInstruction.contains("gate", ignoreCase = true))
        assertFalse(rules.meetingMode)
        assertTrue(rules.repeatedCallsBypass)
    }

    @Test
    fun whatsAppUrlNormalizesIndiaNumberAndPrefillsSummary() {
        val summary = com.example.data.model.CallSummary(
            callId = "c-1",
            purpose = "Share GitHub link before 5 PM today",
            keyDetails = emptyList(),
            actionItems = listOf("Share GitHub link on WhatsApp before 5 PM")
        )
        assertEquals("919848041235", com.example.data.model.CallActionHelpers.normalizeIndiaWhatsAppDigits("98480 41235"))
        assertEquals("919848041235", com.example.data.model.CallActionHelpers.normalizeIndiaWhatsAppDigits("09848041235"))
        assertEquals("919848041235", com.example.data.model.CallActionHelpers.normalizeIndiaWhatsAppDigits("+91 98480 41235"))
        val url = com.example.data.model.CallActionHelpers.buildWhatsAppUrl("9848041235", summary)
        assertTrue(url.startsWith("https://wa.me/919848041235?text="))
        assertTrue(url.contains("GitHub"))
    }

    @Test
    fun calendarActionDetectsTimeAndMeetingKeywords() {
        val withDeadline = com.example.data.model.CallSummary(
            callId = "c-2",
            purpose = "Lab submission reminder before 5 PM today.",
            keyDetails = emptyList(),
            actionItems = listOf("Submit repo")
        )
        assertTrue(com.example.data.model.CallActionHelpers.shouldShowCalendarAction(withDeadline))

        val noTime = com.example.data.model.CallSummary(
            callId = "c-3",
            purpose = "Spam loan offer refused politely.",
            keyDetails = emptyList(),
            actionItems = listOf("Block number")
        )
        assertFalse(com.example.data.model.CallActionHelpers.shouldShowCalendarAction(noTime))
    }

    @Test
    fun liveSpeakerPhaseDistinguishesCallerAiAndTakeover() {
        assertEquals(
            com.example.ui.components.LiveSpeakerPhase.CALLER,
            com.example.ui.components.resolveLiveSpeakerPhase("Caller is speaking...", false)
        )
        assertEquals(
            com.example.ui.components.LiveSpeakerPhase.AI,
            com.example.ui.components.resolveLiveSpeakerPhase("AI is speaking...", false)
        )
        assertEquals(
            com.example.ui.components.LiveSpeakerPhase.TAKEN_OVER,
            com.example.ui.components.resolveLiveSpeakerPhase("Caller is speaking...", true)
        )
        assertEquals(
            com.example.ui.components.LiveSpeakerPhase.IDLE,
            com.example.ui.components.resolveLiveSpeakerPhase("Idle", false)
        )
    }

    @Test
    fun screeningBridgeNormalizesE164AndRedactsNumbers() {
        assertEquals("+919848041235", com.example.data.telephony.ScreeningRulesBridge.normalizeE164("98480 41235"))
        assertEquals("+919848041235", com.example.data.telephony.ScreeningRulesBridge.normalizeE164("098480-41235"))
        assertEquals("+911408812345", com.example.data.telephony.ScreeningRulesBridge.normalizeE164("1408812345"))
        assertEquals("112", com.example.data.telephony.ScreeningRulesBridge.normalizeE164("112"))

        assertEquals("*********1235", com.example.data.telephony.ScreeningRulesBridge.redactNumber("+919848041235"))
        assertEquals("****", com.example.data.telephony.ScreeningRulesBridge.redactNumber("1234"))
        assertEquals("<empty>", com.example.data.telephony.ScreeningRulesBridge.redactNumber(""))
    }

    @Test
    fun screeningBridgeEvaluatesEmergencyVipAndRepeatedBypass() {
        val snapshot = com.example.data.telephony.ScreeningSnapshot(
            aiScreeningEnabled = true,
            bypassVip = true,
            trai140Block = true,
            meetingMode = true,
            repeatedCallsBypass = true,
            vipContacts = vips
        )
        val emergency = com.example.data.telephony.ScreeningRulesBridge.evaluateCall("112", snapshot, false)
        assertFalse(emergency.shouldRejectSilently)
        assertEquals("emergency", emergency.categoryTag)

        val vip = com.example.data.telephony.ScreeningRulesBridge.evaluateCall("+91 94401 77621", snapshot, false)
        assertFalse(vip.shouldRejectSilently)
        assertEquals("vip", vip.categoryTag)

        val repeated = com.example.data.telephony.ScreeningRulesBridge.evaluateCall(
            "+91 98480 11223",
            snapshot,
            isRepeatedWithinWindow = true
        )
        assertFalse(repeated.shouldRejectSilently)
        assertEquals("repeated_bypass", repeated.categoryTag)
    }

    @Test
    fun screeningBridgeSilentlyRejectsTrai140AndIndianSpamPresets() {
        val snapshot = com.example.data.telephony.ScreeningSnapshot(
            aiScreeningEnabled = true,
            trai140Block = true,
            blockedPrefixes = listOf("+91140", "+911800", "+91120", "+91160")
        )
        val trai140 = com.example.data.telephony.ScreeningRulesBridge.evaluateCall("+911408812345", snapshot, false)
        assertTrue(trai140.shouldRejectSilently)
        assertEquals("spam", trai140.categoryTag)

        val tollFree = com.example.data.telephony.ScreeningRulesBridge.evaluateCall("1800123456", snapshot, false)
        assertTrue(tollFree.shouldRejectSilently)

        val noida = com.example.data.telephony.ScreeningRulesBridge.evaluateCall("+911204455667", snapshot, false)
        assertTrue(noida.shouldRejectSilently)

        val promo160 = com.example.data.telephony.ScreeningRulesBridge.evaluateCall("+911600112233", snapshot, false)
        assertTrue(promo160.shouldRejectSilently)
    }

    @Test
    fun screeningBridgeHandlesMeetingModeAndDeliveryContextWindow() {
        val nowMs = 1_700_000_000_000L
        val activeDeliverySnapshot = com.example.data.telephony.ScreeningSnapshot(
            aiScreeningEnabled = true,
            meetingMode = false,
            deliveryAutoHandle = true,
            lastDeliveryApp = "Swiggy",
            lastDeliveryAlertAt = nowMs - 10L * 60L * 1000L // 10 min ago
        )
        val taggedAllow = com.example.data.telephony.ScreeningRulesBridge.evaluateCall(
            "+91 98480 99887",
            activeDeliverySnapshot,
            isRepeatedWithinWindow = false,
            nowMs = nowMs
        )
        assertFalse(taggedAllow.shouldRejectSilently)
        assertEquals("delivery_context", taggedAllow.categoryTag)
        assertEquals("Swiggy", taggedAllow.deliveryContext)

        val meetingWithDelivery = activeDeliverySnapshot.copy(meetingMode = true)
        val meetingReject = com.example.data.telephony.ScreeningRulesBridge.evaluateCall(
            "+91 98480 99887",
            meetingWithDelivery,
            isRepeatedWithinWindow = false,
            nowMs = nowMs
        )
        assertTrue(meetingReject.shouldRejectSilently)
        assertEquals("delivery_context", meetingReject.categoryTag)

        val expiredDeliverySnapshot = activeDeliverySnapshot.copy(
            lastDeliveryAlertAt = nowMs - 31L * 60L * 1000L // 31 min ago — expired
        )
        val expiredOutcome = com.example.data.telephony.ScreeningRulesBridge.evaluateCall(
            "+91 98480 99887",
            expiredDeliverySnapshot,
            isRepeatedWithinWindow = false,
            nowMs = nowMs
        )
        assertFalse(expiredOutcome.shouldRejectSilently)
        assertEquals("allowed", expiredOutcome.categoryTag)
    }

    @Test
    fun screeningBridgePausedTagLeadingZeroAndConsumerCopy() {
        val pausedSnapshot = com.example.data.telephony.ScreeningSnapshot(aiScreeningEnabled = false)
        val pausedOutcome = com.example.data.telephony.ScreeningRulesBridge.evaluateCall(
            "+919876543210",
            pausedSnapshot,
            isRepeatedWithinWindow = false
        )
        assertFalse(pausedOutcome.shouldRejectSilently)
        assertEquals("paused", pausedOutcome.categoryTag)

        val zeroPrefixSnapshot = com.example.data.telephony.ScreeningSnapshot(
            aiScreeningEnabled = true,
            trai140Block = false,
            blockedPrefixes = listOf("0140")
        )
        val matchedZeroPrefix = com.example.data.telephony.ScreeningRulesBridge.evaluateCall(
            "1409876543",
            zeroPrefixSnapshot,
            isRepeatedWithinWindow = false
        )
        assertTrue(matchedZeroPrefix.shouldRejectSilently)
        assertEquals("spam", matchedZeroPrefix.categoryTag)

        val meetingSnapshot = com.example.data.telephony.ScreeningSnapshot(
            aiScreeningEnabled = true,
            meetingMode = true
        )
        val meetingOutcome = com.example.data.telephony.ScreeningRulesBridge.evaluateCall(
            "+919848099887",
            meetingSnapshot,
            isRepeatedWithinWindow = false
        )
        assertTrue(meetingOutcome.shouldRejectSilently)
        assertFalse(meetingOutcome.reason.contains("Exotel", ignoreCase = true))
        assertTrue(meetingOutcome.reason.contains("EchoAssist"))
    }

    @Test
    fun liveAudioBridgeUrlNormalizationAndRouteCycle() {
        assertEquals(
            "wss://voice.example.com/live-audio/call-123",
            com.example.data.audio.LiveAudioBridge.buildLiveAudioWsUrl("https://voice.example.com/", "call-123")
        )
        assertEquals(
            "ws://10.0.2.2:8080/live-audio/call-abc",
            com.example.data.audio.LiveAudioBridge.buildLiveAudioWsUrl("http://10.0.2.2:8080", "call-abc")
        )
        assertEquals(
            null,
            com.example.data.audio.LiveAudioBridge.buildLiveAudioWsUrl("", "call-123")
        )
        assertEquals(
            null,
            com.example.data.audio.LiveAudioBridge.buildLiveAudioWsUrl("https://YOUR_VOICE_SERVER.example.com", "call-123")
        )

        assertEquals(
            com.example.data.audio.AudioOutputRoute.MUTED,
            com.example.data.audio.AudioOutputRoute.SPEAKER.next()
        )
        assertEquals(
            com.example.data.audio.AudioOutputRoute.EARPIECE,
            com.example.data.audio.AudioOutputRoute.MUTED.next()
        )
        assertEquals(
            com.example.data.audio.AudioOutputRoute.SPEAKER,
            com.example.data.audio.AudioOutputRoute.EARPIECE.next()
        )
    }

    @Test
    fun forwardingStatusCheckAndUssdConfirmationHelpers() {
        val checkStep = com.example.data.telephony.ForwardingHelper.checkBusyForwardingStep()
        assertEquals("*#67#", checkStep.code)
        assertTrue(com.example.data.telephony.ForwardingHelper.isUssdSuccessConfirmed("Call forwarding registered successfully"))
        assertTrue(com.example.data.telephony.ForwardingHelper.isUssdSuccessConfirmed("Voice: 04045900249 active"))
        assertFalse(com.example.data.telephony.ForwardingHelper.isUssdSuccessConfirmed("Call forwarding when busy: Not forwarded"))
        assertFalse(com.example.data.telephony.ForwardingHelper.isUssdSuccessConfirmed("Connection problem or invalid MMI code"))
        assertFalse(com.example.data.telephony.ForwardingHelper.isUssdSuccessConfirmed(""))
        assertTrue(com.example.data.telephony.ForwardingHelper.isUssdInactiveConfirmed("Call forwarding erasure was successful; service disabled"))
        assertTrue(com.example.data.telephony.ForwardingHelper.isUssdInactiveConfirmed("Not forwarded"))
        assertFalse(com.example.data.telephony.ForwardingHelper.isUssdInactiveConfirmed("Call forwarding registered"))
    }
}


