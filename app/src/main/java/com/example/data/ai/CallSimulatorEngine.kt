package com.example.data.ai

import com.example.data.model.CallCategory
import com.example.data.model.CallSummary
import com.example.data.model.Sentiment
import com.example.data.model.Speaker
import com.example.data.model.TranscriptTurn
import com.example.data.model.UserProfile
import com.example.data.model.UserRules

data class AiReplyResult(
    val replyText: String,
    val detectedLanguage: String,
    val shouldEndCall: Boolean = false
)

/**
 * Deterministic, rule-following multilingual AI Call Assistant simulator engine.
 * Supports English (en-IN), Telugu (te-IN), Tenglish code-switching, and Hindi (hi-IN).
 * Obeys userRules (custom instructions, AI disclosure) and generates structured post-call JSON summaries.
 */
object CallSimulatorEngine {

    private val tenglishMarkers = setOf(
        "anna", "garu", "pettandi", "pettesta", "pettestunnanu", "unnanu", "unnaru",
        "cheppandi", "bayata", "intloki", "vaste", "kavalante", "nenu", "meeku",
        "matladutunnanu", "daggara", "ikkada", "ledu", "pettala", "teesi", "tiskondi",
        "saree", "sare", "cheyandi", "pampandi", "vachanu", "vastanu"
    )

    private val hindiMarkers = setOf(
        "namaste", "bhai", "ji", "bataiye", "rakh", "hoon", "hu", "aapka", "mera",
        "bol", "raha", "kya", "theek", "dhanyavaad", "shukriya", "parcel", "darwaze",
        "bhej", "samay", "abhi", "baad", "mein"
    )

    fun detectLanguage(text: String, fallback: String = "en-IN"): String {
        if (text.any { it in '\u0C00'..'\u0C7F' }) return "te-IN"
        if (text.any { it in '\u0900'..'\u097F' }) return "hi-IN"
        val tokens = text.lowercase().split(Regex("[^a-z]+")).filter { it.isNotBlank() }.toSet()
        // Never treat standalone "sir" as Tenglish (gotcha from memory.md)
        if (tokens.any { it in tenglishMarkers }) return "te-IN"
        if (tokens.any { it in hindiMarkers }) return "hi-IN"
        return fallback
    }

    fun buildGreeting(profile: UserProfile, rules: UserRules, preferredLang: String): AiReplyResult {
        val voiceName = profile.voiceId.replaceFirstChar { it.uppercase() }
        val disclosurePrefix = when (preferredLang) {
            "te-IN" -> if (profile.aiDisclosureEnabled) {
                "హలో అండి! నేను $voiceName, వీరి AI అసిస్టెంట్‌ని."
            } else {
                "హలో అండి! నేను వీరి అసిస్టెంట్‌ని."
            }
            "hi-IN" -> if (profile.aiDisclosureEnabled) {
                "Hello ji! Main $voiceName hoon, inka AI assistant."
            } else {
                "Hello ji! Main inka assistant bol raha hoon."
            }
            else -> if (profile.aiDisclosureEnabled) {
                "Hi! I'm $voiceName, an AI call assistant."
            } else {
                "Hi! They can't pick up right now."
            }
        }

        val hint = if (rules.customInstructions.contains("lecture", true) ||
            rules.customInstructions.contains("meeting", true)
        ) {
            when (preferredLang) {
                "te-IN" -> " వారు ఇప్పుడు బిజీగా ఉన్నారు. ఎవరు మాట్లాడుతున్నారు?"
                "hi-IN" -> " Woh abhi busy hain. Aap kaun bol rahe hain?"
                else -> " They're busy right now. Who's calling?"
            }
        } else {
            when (preferredLang) {
                "te-IN" -> " చెప్పండి, ఏం మెసేజ్ చెప్పమంటారు?"
                "hi-IN" -> " Bataiye, kya message dena hai?"
                else -> " How can I help?"
            }
        }

        return AiReplyResult(
            replyText = disclosurePrefix + hint,
            detectedLanguage = preferredLang
        )
    }

    fun generateReply(
        callerText: String,
        currentLanguage: String,
        rules: UserRules,
        turnCount: Int
    ): AiReplyResult {
        val lang = detectLanguage(callerText, currentLanguage)
        val lower = callerText.lowercase()
        val instr = rules.customInstructions.lowercase()
        val wantsGate = instr.contains("gate") || instr.contains("security") || instr.contains("reception")
        val wantsWhatsapp = instr.contains("whatsapp") || instr.contains("message")

        val isSpam = containsAny(
            lower, "loan", "pre-approved", "pan number", "credit card", "limited offer",
            "insurance", "lottery", "otp share", "bank verification", "congratulations", "interest"
        )
        val isDelivery = containsAny(
            lower, "swiggy", "zomato", "amazon", "flipkart", "bluedart", "courier",
            "delivery", "parcel", "order", "gate", "security", "reception", "otp"
        )
        val isUrgent = containsAny(
            lower, "urgent", "emergency", "hospital", "doctor", "report", "accident",
            "అర్జెంట్", "హాస్పిటల్", "అమ్మ", "తల్లి", "तुरंत", "अस्पताल"
        )
        val isGoodbye = containsAny(
            lower, "thank you", "thanks", "bye", "okay anna", "theek hai", "dhanyavaad",
            "that is all", "photo teesi", "rakh deta", "సరే"
        )

        val reply = when {
            isSpam -> {
                if (lower.contains("pan") || lower.contains("otp") || lower.contains("cvv")) {
                    "We never share PAN, OTP, or bank details on calls. Please don't call again. Bye."
                } else {
                    "Thanks, they're not interested in loan or promo offers right now. Have a nice day."
                }
            }
            isUrgent -> when (lang) {
                "te-IN" -> if (callerText.any { it in '\u0C00'..'\u0C7F' }) {
                    "అర్థమైంది అండి, అర్జెంట్ అని వెంటనే అలర్ట్ పంపుతున్నాను. వారు ఇప్పుడే కాల్ చేస్తారు."
                } else {
                    "Arthamaindi, urgent ani ventane alert pampistunnanu. Vaaru ippude call back chestaru."
                }
                "hi-IN" -> "Samajh gaya, main turant urgent alert bhej raha hoon. Woh abhi call karenge."
                else -> "Got it, I'm flagging this as urgent and alerting them right now."
            }
            isDelivery && isGoodbye -> when (lang) {
                "te-IN" -> "సరే అండి, థాంక్స్! నేను నోట్ చేసుకున్నాను."
                "hi-IN" -> "Theek hai, thank you! Maine note kar liya."
                else -> "Thanks so much! I've noted the delivery."
            }
            isDelivery -> {
                val dropLocation = if (wantsGate) "at the gate security" else "at the entrance"
                when (lang) {
                    "te-IN" -> if (callerText.any { it in '\u0C00'..'\u0C7F' }) {
                        "సరే అండి, గేట్ సెక్యూరిటీ దగ్గర పెట్టేయండి. థాంక్స్!"
                    } else if (lower.contains("otp")) {
                        "OTP ledu anna, prepaid order ayithe gate security daggara pettandi. Thanks!"
                    } else {
                        "Sare anna, gate security daggara pettandi. Photo pedithe better, thanks!"
                    }
                    "hi-IN" -> "Parcel gate security par rakh dijiye please. Thank you!"
                    else -> "Sure, please leave the parcel $dropLocation. I'll let them know!"
                }
            }
            isGoodbye -> when (lang) {
                "te-IN" -> "సరే అండి, థాంక్స్! నేను చెప్తాను."
                "hi-IN" -> "Theek hai, thank you! Main bata dunga."
                else -> "Thanks for calling! I'll pass that along."
            }
            containsAny(lower, "whatsapp", "link", "github", "email", "submission", "meeting", "deadline") -> {
                "Got it! Please drop the link on WhatsApp too so they see it right away."
            }
            turnCount >= 3 && wantsWhatsapp -> {
                when (lang) {
                    "te-IN" -> "సరే అండి, వివరాలు వాట్సాప్‌లో పంపేయండి. వారు చూసి రిప్లై ఇస్తారు."
                    "hi-IN" -> "Details WhatsApp par bhej dijiye, woh dekhkar reply karenge."
                    else -> "Please drop the details on WhatsApp so they can reply soon."
                }
            }
            else -> when (lang) {
                "te-IN" -> if (callerText.any { it in '\u0C00'..'\u0C7F' }) {
                    "సరే అండి, నోట్ చేసుకున్నాను. ఇంకేదైనా చెప్పమంటారా?"
                } else {
                    "Sare, note chesanu. Inkedaina cheppala?"
                }
                "hi-IN" -> "Note kar liya ji. Aur kuch kehna hai?"
                else -> {
                    val waHint = if (wantsWhatsapp) " Feel free to message on WhatsApp too." else ""
                    "Got it, noted. Anything else I should tell them?$waHint"
                }
            }
        }

        val shouldEnd = isSpam || isGoodbye
        return AiReplyResult(replyText = reply, detectedLanguage = lang, shouldEndCall = shouldEnd)
    }

    fun buildNudgeReply(nudge: String, lang: String): String {
        val n = nudge.lowercase()
        return when {
            n.contains("call back") -> when (lang) {
                "te-IN" -> "వారు కొంచెం సేపట్లో కాల్ బ్యాక్ చేస్తారండి. థాంక్స్!"
                "hi-IN" -> "Woh thodi der mein call back karenge. Thank you!"
                else -> "They said they'll call you back shortly. Thanks!"
            }
            n.contains("gate") -> when (lang) {
                "te-IN" -> "దయచేసి గేట్ దగ్గర సెక్యూరిటీకి ఇచ్చేయండి."
                "hi-IN" -> "Please parcel gate security par rakh dijiye."
                else -> "Please leave it at the gate with security. Thanks!"
            }
            n.contains("whatsapp") -> when (lang) {
                "te-IN" -> "దయచేసి ఆ వివరాలు వాట్సాప్‌లో పంపండి."
                "hi-IN" -> "Please details WhatsApp par bhej dijiye."
                else -> "Could you send those details on WhatsApp please?"
            }
            else -> when (lang) {
                "te-IN" -> "థాంక్స్ అండి, నేను వారికి చెప్తాను. బై!"
                "hi-IN" -> "Call karne ke liye thank you! Bye."
                else -> "Thanks for calling! I'll pass that on. Bye!"
            }
        }
    }

    fun generateStructuredSummary(
        callId: String,
        callerName: String?,
        callerNumber: String,
        turns: List<TranscriptTurn>,
        hintCategory: CallCategory? = null
    ): CallSummary {
        val callerText = turns.filter { it.speaker == Speaker.CALLER }.joinToString(" ") { it.message }
        val lower = callerText.lowercase()
        val displayCaller = callerName?.takeIf { it.isNotBlank() } ?: callerNumber

        val category = when {
            containsAny(lower, "loan", "pre-approved", "pan number", "credit card", "offer", "insurance") ->
                CallCategory.SPAM
            containsAny(lower, "urgent", "hospital", "report", "emergency", "అర్జెంట్", "హాస్పిటల్") ->
                CallCategory.IMPORTANT
            containsAny(lower, "swiggy", "zomato", "bluedart", "delivery", "parcel", "courier", "order") ->
                CallCategory.DELIVERY
            containsAny(lower, "professor", "lab", "submission", "github", "meeting", "project", "deadline") ->
                CallCategory.IMPORTANT
            hintCategory != null && hintCategory != CallCategory.UNKNOWN -> hintCategory
            else -> CallCategory.PERSONAL
        }

        val sentiment = when (category) {
            CallCategory.SPAM -> Sentiment.SUSPICIOUS
            CallCategory.IMPORTANT -> Sentiment.URGENT
            CallCategory.DELIVERY -> Sentiment.POSITIVE
            else -> Sentiment.NEUTRAL
        }

        val purpose = when (category) {
            CallCategory.SPAM -> "Unsolicited promotional / loan telemarketing call requesting sensitive details."
            CallCategory.DELIVERY -> "$displayCaller called regarding a parcel delivery waiting at the gate/reception."
            CallCategory.IMPORTANT -> if (containsAny(lower, "hospital", "report", "హాస్పిటల్", "అమ్మ")) {
                "Urgent family request to pick up hospital reports on the way home this evening."
            } else {
                "Follow-up from $displayCaller regarding an upcoming deadline or submission."
            }
            else -> if (callerText.isNotBlank()) {
                "$displayCaller left a message: \"${callerText.take(120)}\""
            } else {
                "Short screened call from $displayCaller with no voice message left."
            }
        }

        val keyDetails = buildList {
            add("Caller: $displayCaller ($callerNumber)")
            if (containsAny(lower, "prepaid", "otp")) {
                add("Prepaid order — no OTP required; photo drop-off requested at security desk.")
            }
            if (containsAny(lower, "5 pm", "github", "whatsapp")) {
                add("Requested GitHub link shared via WhatsApp before 5:00 PM today.")
            }
            if (containsAny(lower, "pan", "loan", "10.5%")) {
                add("Claimed 10.5% pre-approved loan; AI blocked PAN/OTP disclosure.")
            }
            if (containsAny(lower, "hospital", "report", "హాస్పిటల్")) {
                add("Hospital reports need to be picked up before returning home tonight.")
            }
            if (size == 1 && callerText.isNotBlank()) {
                add("Summary excerpt: ${callerText.take(140)}")
            }
            add("Handled turns: ${turns.count { it.speaker == Speaker.CALLER }} caller · ${turns.count { it.speaker == Speaker.AI }} AI")
        }

        val actionItems = when (category) {
            CallCategory.SPAM -> listOf(
                "No callback needed",
                "Block & report number as Spam"
            )
            CallCategory.DELIVERY -> listOf(
                "Collect parcel from gate security / reception",
                "Verify delivery photo if shared"
            )
            CallCategory.IMPORTANT -> if (containsAny(lower, "hospital", "హాస్పిటల్")) {
                listOf(
                    "Call back Amma immediately",
                    "Pick up hospital reports this evening"
                )
            } else {
                listOf(
                    "Send submission link on WhatsApp before 5:00 PM",
                    "Confirm receipt with $displayCaller"
                )
            }
            else -> listOf(
                "Review full transcript",
                "Call back if needed"
            )
        }

        return CallSummary(
            callId = callId,
            category = category,
            purpose = purpose,
            keyDetails = keyDetails,
            actionItems = actionItems,
            sentiment = sentiment
        )
    }

    private fun containsAny(haystack: String, vararg needles: String): Boolean =
        needles.any { haystack.contains(it) }
}
