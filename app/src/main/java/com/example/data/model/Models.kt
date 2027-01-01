package com.example.data.model

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * Mirrors public.profiles in supabase/schema.sql.
 */
data class UserProfile(
    val id: String = UUID.randomUUID().toString(),
    val phone: String = "",
    val displayName: String = "EchoAssist User",
    val preferredLanguages: List<String> = listOf("en-IN", "te-IN", "hi-IN"),
    val voiceId: String = "kavitha",
    val aiDisclosureEnabled: Boolean = true,
    val onboardingComplete: Boolean = false,
    val createdAt: Long = System.currentTimeMillis()
)

/**
 * Mirrors public.user_rules in supabase/schema.sql.
 */
data class SpamPrefixPreset(
    val prefix: String,
    val label: String,
    val description: String,
    val defaultEnabled: Boolean
)

val INDIAN_SPAM_PRESETS = listOf(
    SpamPrefixPreset("+91140", "Telemarketers", "Promotional & sales calls (recommended)", defaultEnabled = true),
    SpamPrefixPreset("+911800", "Toll-Free", "Automated & survey toll-free calls", defaultEnabled = false),
    SpamPrefixPreset("+91120", "Robo Lines", "High-volume promotional trunks", defaultEnabled = false),
    SpamPrefixPreset("+91160", "Service Lines", "Bank & service alerts (off by default)", defaultEnabled = false)
)

val DEFAULT_BLOCKED_PREFIXES = INDIAN_SPAM_PRESETS.filter { it.defaultEnabled }.map { it.prefix }

data class UserRules(
    val id: String = UUID.randomUUID().toString(),
    val userId: String = "",
    val screenUnknown: Boolean = true,
    val screenSavedOnDecline: Boolean = true,
    val bypassVip: Boolean = true,
    val aiScreeningEnabled: Boolean = true,
    val traiSmartSplit: Boolean = true,
    val deliveryAutoHandle: Boolean = true,
    val deliveryInstruction: String = "If prepaid delivery, ask to leave parcel at the gate security desk.",
    val meetingMode: Boolean = false,
    val repeatedCallsBypass: Boolean = true,
    val blockedPrefixes: List<String> = DEFAULT_BLOCKED_PREFIXES,
    val customInstructions: String = "I am usually in college lectures 9 AM – 4 PM. If it is a delivery, ask them to leave it at the gate. Ask callers to message on WhatsApp unless urgent.",
    val updatedAt: Long = System.currentTimeMillis()
)

/**
 * Mirrors public.vip_contacts in supabase/schema.sql.
 */
data class VipContact(
    val id: String = UUID.randomUUID().toString(),
    val userId: String = "",
    val name: String,
    val phone: String,
    val bypassAi: Boolean = true
)

enum class CallCategory(val label: String) {
    ALL("All"),
    IMPORTANT("Important"),
    DELIVERY("Delivery"),
    SPAM("Spam"),
    SAVED("Saved"),
    WORK("Work"),
    PERSONAL("Personal"),
    SALES("Sales"),
    UNKNOWN("Unknown");

    companion object {
        fun fromString(value: String): CallCategory =
            entries.firstOrNull { it.name.equals(value, true) || it.label.equals(value, true) }
                ?: UNKNOWN
    }
}

enum class CallStatus(val dbValue: String, val displayLabel: String) {
    RINGING("ringing", "Ringing"),
    SCREENING("screening", "AI Screening"),
    TAKEN_OVER("taken_over", "Taken Over"),
    COMPLETED("completed", "Completed"),
    MISSED("missed", "Missed"),
    BYPASSED("bypassed", "VIP Bypassed");

    companion object {
        fun fromString(value: String): CallStatus =
            entries.firstOrNull { it.dbValue.equals(value, true) || it.name.equals(value, true) }
                ?: COMPLETED
    }
}

enum class Speaker(val dbValue: String) {
    CALLER("caller"),
    AI("ai"),
    USER("user"),
    SYSTEM("system");

    companion object {
        fun fromString(value: String): Speaker =
            entries.firstOrNull { it.dbValue.equals(value, true) } ?: SYSTEM
    }
}

enum class Sentiment(val dbValue: String, val label: String) {
    POSITIVE("positive", "Positive"),
    NEUTRAL("neutral", "Neutral"),
    URGENT("urgent", "Urgent"),
    NEGATIVE("negative", "Negative"),
    SUSPICIOUS("suspicious", "Suspicious");

    companion object {
        fun fromString(value: String): Sentiment =
            entries.firstOrNull { it.dbValue.equals(value, true) } ?: NEUTRAL
    }
}

/**
 * Mirrors public.transcript_turns in supabase/schema.sql (Realtime enabled).
 */
data class TranscriptTurn(
    val id: String = UUID.randomUUID().toString(),
    val callId: String,
    val speaker: Speaker,
    val message: String,
    val createdAt: Long = System.currentTimeMillis()
)

/**
 * Mirrors public.call_summaries in supabase/schema.sql.
 */
data class CallSummary(
    val id: String = UUID.randomUUID().toString(),
    val callId: String,
    val category: CallCategory = CallCategory.UNKNOWN,
    val purpose: String,
    val keyDetails: List<String>,
    val actionItems: List<String>,
    val sentiment: Sentiment = Sentiment.NEUTRAL
) {
    fun toPrettyJson(): String = JSONObject().apply {
        put("category", category.label)
        put("purpose", purpose)
        put("key_details", JSONArray(keyDetails))
        put("action_items", JSONArray(actionItems))
        put("sentiment", sentiment.dbValue)
    }.toString(2)
}

/**
 * Mirrors public.calls in supabase/schema.sql with joined turns & summary.
 */
data class CallRecord(
    val id: String = UUID.randomUUID().toString(),
    val userId: String = "",
    val callerName: String?,
    val callerNumber: String,
    val category: CallCategory = CallCategory.UNKNOWN,
    val status: CallStatus = CallStatus.COMPLETED,
    val durationSec: Int = 0,
    val recordingPath: String? = null,
    val language: String = "en-IN",
    val createdAt: Long = System.currentTimeMillis(),
    val turns: List<TranscriptTurn> = emptyList(),
    val summary: CallSummary? = null,
    val isSaved: Boolean = false
)

data class VoiceOption(
    val id: String,
    val name: String,
    val style: String,
    val sampleLanguage: String,
    val localeTag: String,
    val sampleText: String,
    val pitch: Float,
    val rate: Float
)

data class LanguageOption(
    val code: String,
    val label: String,
    val nativeLabel: String,
    val localeTag: String
)

data class AuthSession(
    val userId: String,
    val phone: String,
    val accessToken: String,
    val refreshToken: String,
    val isDemoMode: Boolean
)

val SUPPORTED_LANGUAGES = listOf(
    LanguageOption("en-IN", "English (India)", "English", "en-IN"),
    LanguageOption("te-IN", "Telugu", "తెలుగు", "te-IN"),
    LanguageOption("hi-IN", "Hindi", "हिन्दी", "hi-IN")
)

val VOICE_OPTIONS = listOf(
    VoiceOption(
        id = "kavitha",
        name = "Kavitha",
        style = "Warm & polite · Telugu / English",
        sampleLanguage = "Telugu / EN",
        localeTag = "te-IN",
        sampleText = "Namaskaram, I am Kavitha, the AI call assistant. How can I help you today?",
        pitch = 1.06f,
        rate = 0.96f
    ),
    VoiceOption(
        id = "shubh",
        name = "Shubh",
        style = "Calm & crisp · Hindi / English",
        sampleLanguage = "Hindi / EN",
        localeTag = "hi-IN",
        sampleText = "Namaste, I am Shubh, the AI assistant. Please tell me the purpose of your call.",
        pitch = 0.94f,
        rate = 0.98f
    ),
    VoiceOption(
        id = "pooja",
        name = "Pooja",
        style = "Friendly & clear · English (IN)",
        sampleLanguage = "English (IN)",
        localeTag = "en-IN",
        sampleText = "Hello! You are speaking with EchoAssist. I can take a message or pass it along.",
        pitch = 1.08f,
        rate = 1.02f
    ),
    VoiceOption(
        id = "rohan",
        name = "Rohan",
        style = "Professional & steady · Multilingual",
        sampleLanguage = "EN / TE / HI",
        localeTag = "en-IN",
        sampleText = "Hi there, the user is currently unavailable. Could you share if this is urgent?",
        pitch = 0.90f,
        rate = 0.95f
    )
)

data class ForwardingCode(
    val title: String,
    val description: String,
    val codeTemplate: String,
    val isReset: Boolean = false
)

val INDIA_FORWARDING_CODES = listOf(
    ForwardingCode(
        title = "When Unanswered",
        description = "Routes missed calls after ~20s to your AI assistant.",
        codeTemplate = "**61*<YOUR_AI_NUMBER>#"
    ),
    ForwardingCode(
        title = "When Busy / Declined",
        description = "Routes calls you swipe to decline right into AI screening.",
        codeTemplate = "**67*<YOUR_AI_NUMBER>#"
    ),
    ForwardingCode(
        title = "When Unreachable",
        description = "Covers low-signal areas, basements, or switched-off phone.",
        codeTemplate = "**62*<YOUR_AI_NUMBER>#"
    ),
    ForwardingCode(
        title = "Disable All Forwarding",
        description = "Instantly restores direct carrier ringing.",
        codeTemplate = "##002#",
        isReset = true
    )
)

enum class AppTab(val label: String) {
    CALLS("Calls"),
    ASSISTANT("Assistant"),
    RULES("Rules"),
    SETTINGS("Settings")
}

sealed class BackendMode {
    data object Demo : BackendMode()
    data class SupabaseLive(val projectUrl: String) : BackendMode()
}

data class SimulationScenario(
    val id: String,
    val title: String,
    val callerName: String,
    val callerNumber: String,
    val language: String,
    val categoryHint: CallCategory,
    val sampleLines: List<String>,
    val description: String
)

val SIMULATION_SCENARIOS = listOf(
    SimulationScenario(
        id = "delivery_te",
        title = "Delivery (Tenglish)",
        callerName = "Swiggy Instamart",
        callerNumber = "+91 80471 99210",
        language = "te-IN",
        categoryHint = CallCategory.DELIVERY,
        sampleLines = listOf(
            "Hello anna, Swiggy delivery nunchi matladutunnanu, gate daggara unnanu.",
            "OTP ledu anna, prepaid order. Gate security daggara pettala?",
            "Okay anna, photo teesi pettestunnanu. Thank you!"
        ),
        description = "Courier waiting at gate with prepaid grocery parcel"
    ),
    SimulationScenario(
        id = "work_en",
        title = "Work / College (EN)",
        callerName = "Prof. Ramesh Kumar",
        callerNumber = "+91 98480 41235",
        language = "en-IN",
        categoryHint = CallCategory.IMPORTANT,
        sampleLines = listOf(
            "Hello, this is Professor Ramesh calling about the AI lab submission.",
            "Please ask him to share the GitHub link on WhatsApp before 5 PM today.",
            "Thank you, that is all."
        ),
        description = "Faculty follow-up with deadline before 5 PM"
    ),
    SimulationScenario(
        id = "spam_en",
        title = "Spam / Sales (EN)",
        callerName = "QuickLoan Offers",
        callerNumber = "+91 14098 22104",
        language = "en-IN",
        categoryHint = CallCategory.SPAM,
        sampleLines = listOf(
            "Congratulations! You are pre-approved for an instant personal loan at 10.5% interest.",
            "Just confirm your PAN number and I can process it immediately.",
            "Are you sure you don't want this limited offer?"
        ),
        description = "Unsolicited telemarketing personal loan pitch"
    ),
    SimulationScenario(
        id = "urgent_te",
        title = "Family Urgent (Telugu)",
        callerName = "Amma (Home)",
        callerNumber = "+91 94401 77621",
        language = "te-IN",
        categoryHint = CallCategory.IMPORTANT,
        sampleLines = listOf(
            "హలో, నేను వాళ్ళ అమ్మని మాట్లాడుతున్నాను. చిన్న అర్జెంట్ పని ఉంది.",
            "సాయంత్రం ఇంటికి వచ్చేటప్పుడు హాస్పిటల్ నుండి రిపోర్ట్స్ తీసుకురావాలి.",
            "సరే, త్వరగా కాల్ బ్యాక్ చేయమని చెప్పండి."
        ),
        description = "Urgent Telugu family reminder about hospital reports"
    ),
    SimulationScenario(
        id = "hindi_courier",
        title = "Courier (Hindi)",
        callerName = "BlueDart Express",
        callerNumber = "+91 91234 55412",
        language = "hi-IN",
        categoryHint = CallCategory.DELIVERY,
        sampleLines = listOf(
            "Namaste bhai, BlueDart se bol raha hoon, aapka parcel aaya hai.",
            "Kya main reception security par rakh doon?",
            "Theek hai ji, rakh deta hoon. Dhanyavaad!"
        ),
        description = "Hindi parcel delivery confirmation at reception"
    )
)
