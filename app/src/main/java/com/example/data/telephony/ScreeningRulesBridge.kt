package com.example.data.telephony

import android.content.Context
import com.example.data.model.DEFAULT_BLOCKED_PREFIXES
import com.example.data.model.UserRules
import com.example.data.model.VipContact
import org.json.JSONArray
import org.json.JSONObject

data class ScreeningSnapshot(
    val aiScreeningEnabled: Boolean = true,
    val bypassVip: Boolean = true,
    val screenUnknown: Boolean = true,
    val trai140Block: Boolean = true,
    val meetingMode: Boolean = false,
    val repeatedCallsBypass: Boolean = true,
    val deliveryAutoHandle: Boolean = true,
    val vipContacts: List<VipContact> = emptyList(),
    val blockedPrefixes: List<String> = DEFAULT_BLOCKED_PREFIXES,
    val lastDeliveryApp: String? = null,
    val lastDeliveryAlertAt: Long = 0L
)

sealed class LocalScreeningOutcome(
    val reason: String,
    val shouldRejectSilently: Boolean,
    val categoryTag: String,
    val deliveryContext: String? = null
) {
    data class Allow(
        val detail: String,
        val tag: String = "allowed",
        val deliveryApp: String? = null
    ) : LocalScreeningOutcome(
        reason = detail,
        shouldRejectSilently = false,
        categoryTag = tag,
        deliveryContext = deliveryApp
    )

    data class RejectSilently(
        val detail: String,
        val matchedRule: String,
        val tag: String = "spam"
    ) : LocalScreeningOutcome(
        reason = detail,
        shouldRejectSilently = true,
        categoryTag = tag
    )
}

/**
 * Offline-safe SharedPreferences JSON snapshot bridge adapted from spam-shield (MIT).
 * Allows EchoCallScreeningService to evaluate rules in <1ms even when the app UI process is killed.
 */
object ScreeningRulesBridge {
    private const val PREFS_NAME = "echoassist_screening_snapshot"
    private const val KEY_SNAPSHOT_JSON = "snapshot_json"
    private const val KEY_RECENT_CALLS_JSON = "recent_calls_json"
    private const val KEY_LAST_DELIVERY_APP = "last_delivery_app"
    private const val KEY_LAST_DELIVERY_AT = "last_delivery_at"

    const val REPEATED_CALL_WINDOW_MS = 3L * 60L * 1000L // 3 minutes
    const val DELIVERY_CONTEXT_WINDOW_MS = 30L * 60L * 1000L // 30 minutes
    private val EMERGENCY_NUMBERS = setOf("100", "101", "102", "108", "112", "181", "1098")

    /**
     * Masks all digits except the last 4 so full phone numbers never appear in logcat.
     */
    fun redactNumber(raw: String?): String {
        if (raw.isNullOrEmpty()) return "<empty>"
        if (raw.length <= 4) return "*".repeat(raw.length)
        return "*".repeat(raw.length - 4) + raw.takeLast(4)
    }

    /**
     * Normalizes Indian and international phone numbers to compact E.164-like form.
     * Strips formatting characters while preserving leading '+'.
     */
    fun normalizeE164(raw: String): String {
        val cleaned = raw
            .replace(" ", "")
            .replace("-", "")
            .replace("(", "")
            .replace(")", "")
            .trim()
        if (cleaned.isEmpty()) return ""
        if (cleaned.startsWith("+")) {
            return "+" + cleaned.drop(1).filter(Char::isDigit)
        }
        val digits = cleaned.filter(Char::isDigit)
        return when {
            digits.length <= 5 -> digits // short emergency / service codes
            digits.length == 10 && (digits.startsWith("6") || digits.startsWith("7") || digits.startsWith("8") || digits.startsWith("9")) -> "+91$digits"
            digits.length == 11 && digits.startsWith("0") -> "+91${digits.drop(1)}"
            digits.startsWith("91") && digits.length >= 12 -> "+$digits"
            digits.startsWith("140") || digits.startsWith("160") || digits.startsWith("1800") || digits.startsWith("120") -> "+91$digits"
            else -> "+$digits"
        }
    }

    fun writeSnapshot(context: Context, rules: UserRules, vips: List<VipContact>) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val vipArr = JSONArray()
        vips.filter { it.bypassAi }.forEach { vip ->
            vipArr.put(
                JSONObject().apply {
                    put("id", vip.id)
                    put("name", vip.name)
                    put("phone", normalizeE164(vip.phone))
                }
            )
        }
        val prefixesArr = JSONArray()
        rules.blockedPrefixes.map { normalizeE164(it) }.filter { it.isNotBlank() }.distinct().forEach {
            prefixesArr.put(it)
        }
        val snapshotObj = JSONObject().apply {
            put("ai_screening_enabled", rules.aiScreeningEnabled)
            put("bypass_vip", rules.bypassVip)
            put("screen_unknown", rules.screenUnknown)
            put("trai_140_block", rules.traiSmartSplit)
            put("meeting_mode", rules.meetingMode)
            put("repeated_calls_bypass", rules.repeatedCallsBypass)
            put("delivery_auto_handle", rules.deliveryAutoHandle)
            put("vip_contacts", vipArr)
            put("blocked_prefixes", prefixesArr)
        }
        prefs.edit().putString(KEY_SNAPSHOT_JSON, snapshotObj.toString()).apply()
    }

    fun readSnapshot(context: Context): ScreeningSnapshot {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_SNAPSHOT_JSON, null)
        val lastDeliveryApp = prefs.getString(KEY_LAST_DELIVERY_APP, null)
        val lastDeliveryAt = prefs.getLong(KEY_LAST_DELIVERY_AT, 0L)
        if (raw.isNullOrBlank()) {
            return ScreeningSnapshot(
                lastDeliveryApp = lastDeliveryApp,
                lastDeliveryAlertAt = lastDeliveryAt
            )
        }
        return runCatching {
            val obj = JSONObject(raw)
            val vipsArr = obj.optJSONArray("vip_contacts") ?: JSONArray()
            val vips = buildList {
                for (i in 0 until vipsArr.length()) {
                    val v = vipsArr.getJSONObject(i)
                    add(
                        VipContact(
                            id = v.optString("id", "vip-$i"),
                            name = v.optString("name", "VIP"),
                            phone = v.optString("phone", ""),
                            bypassAi = true
                        )
                    )
                }
            }
            val prefixesArr = obj.optJSONArray("blocked_prefixes")
            val prefixes = if (prefixesArr != null) {
                buildList {
                    for (i in 0 until prefixesArr.length()) {
                        add(prefixesArr.optString(i))
                    }
                }
            } else {
                DEFAULT_BLOCKED_PREFIXES
            }
            ScreeningSnapshot(
                aiScreeningEnabled = obj.optBoolean("ai_screening_enabled", true),
                bypassVip = obj.optBoolean("bypass_vip", true),
                screenUnknown = obj.optBoolean("screen_unknown", true),
                trai140Block = obj.optBoolean("trai_140_block", true),
                meetingMode = obj.optBoolean("meeting_mode", false),
                repeatedCallsBypass = obj.optBoolean("repeated_calls_bypass", true),
                deliveryAutoHandle = obj.optBoolean("delivery_auto_handle", true),
                vipContacts = vips,
                blockedPrefixes = prefixes,
                lastDeliveryApp = lastDeliveryApp,
                lastDeliveryAlertAt = lastDeliveryAt
            )
        }.getOrElse {
            ScreeningSnapshot(
                lastDeliveryApp = lastDeliveryApp,
                lastDeliveryAlertAt = lastDeliveryAt
            )
        }
    }

    fun recordDeliveryAlert(context: Context, appLabel: String, nowMs: Long = System.currentTimeMillis()) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putString(KEY_LAST_DELIVERY_APP, appLabel)
            .putLong(KEY_LAST_DELIVERY_AT, nowMs)
            .apply()
    }

    /**
     * Records an incoming call timestamp for Repeated Calls Bypass and returns true
     * if the same normalized number called at least once earlier within 3 minutes.
     */
    fun recordAndCheckRepeatedCall(
        context: Context,
        rawNumber: String,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        val key = normalizeE164(rawNumber)
        if (key.length < 7) return false
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val rawMap = prefs.getString(KEY_RECENT_CALLS_JSON, "{}") ?: "{}"
        val obj = runCatching { JSONObject(rawMap) }.getOrDefault(JSONObject())
        val prevMs = obj.optLong(key, 0L)
        val isRepeated = prevMs > 0L && (nowMs - prevMs) in 0L..REPEATED_CALL_WINDOW_MS

        // Prune stale entries older than 3 minutes so prefs stay tiny.
        val cleaned = JSONObject()
        val iter = obj.keys()
        while (iter.hasNext()) {
            val k = iter.next()
            val ts = obj.optLong(k, 0L)
            if ((nowMs - ts) in 0L..REPEATED_CALL_WINDOW_MS) {
                cleaned.put(k, ts)
            }
        }
        cleaned.put(key, nowMs)
        prefs.edit().putString(KEY_RECENT_CALLS_JSON, cleaned.toString()).apply()
        return isRepeated
    }

    /**
     * Pure deterministic evaluator used by both EchoCallScreeningService and JVM unit tests.
     */
    fun evaluateCall(
        rawNumber: String,
        snapshot: ScreeningSnapshot,
        isRepeatedWithinWindow: Boolean,
        nowMs: Long = System.currentTimeMillis()
    ): LocalScreeningOutcome {
        val digitsOnly = rawNumber.filter(Char::isDigit)
        if (digitsOnly in EMERGENCY_NUMBERS) {
            return LocalScreeningOutcome.Allow("Emergency number — always allowed", tag = "emergency")
        }
        if (!snapshot.aiScreeningEnabled) {
            return LocalScreeningOutcome.Allow("AI screening paused by user", tag = "paused")
        }

        val normalized = normalizeE164(rawNumber)
        val last10 = digitsOnly.takeLast(10)

        // 1. VIP / Starred contacts always ring directly
        val matchedVip = snapshot.vipContacts.firstOrNull { vip ->
            val vipDigits = vip.phone.filter(Char::isDigit)
            vipDigits.length >= 7 && last10.isNotEmpty() && vipDigits.endsWith(last10)
        }
        if (snapshot.bypassVip && matchedVip != null) {
            return LocalScreeningOutcome.Allow(
                detail = "VIP bypass active for ${matchedVip.name}",
                tag = "vip"
            )
        }

        // 2. Repeated Calls Bypass (2x in 3 minutes) — emergency safety
        if (snapshot.repeatedCallsBypass && isRepeatedWithinWindow) {
            return LocalScreeningOutcome.Allow(
                detail = "Repeated caller (2× in 3 min) — bypassed directly to ring",
                tag = "repeated_bypass"
            )
        }

        // 3. TRAI 140 Telemarketing silent on-device reject (saves Exotel/Sarvam minutes)
        if (snapshot.trai140Block && matchesPrefix(normalized, digitsOnly, "+91140")) {
            return LocalScreeningOutcome.RejectSilently(
                detail = "TRAI 140 telemarketing blocked silently on-device",
                matchedRule = "+91140",
                tag = "spam"
            )
        }

        // 4. Custom & preset Indian spam prefixes (+91140, +911800, +91120, +91160)
        val matchedPrefix = snapshot.blockedPrefixes.firstOrNull { prefix ->
            matchesPrefix(normalized, digitsOnly, prefix)
        }
        if (matchedPrefix != null) {
            return LocalScreeningOutcome.RejectSilently(
                detail = "Blocked Indian spam prefix ($matchedPrefix)",
                matchedRule = matchedPrefix,
                tag = "spam"
            )
        }

        // 5. Optional Delivery push-alert context (within 30 min)
        val activeDeliveryApp = if (
            snapshot.deliveryAutoHandle &&
            !snapshot.lastDeliveryApp.isNullOrBlank() &&
            snapshot.lastDeliveryAlertAt > 0L &&
            (nowMs - snapshot.lastDeliveryAlertAt) in 0L..DELIVERY_CONTEXT_WINDOW_MS
        ) {
            snapshot.lastDeliveryApp
        } else {
            null
        }

        // 6. Meeting Mode — auto-reject unknown calls so carrier Busy (*67*) forwards straight to Exotel AI
        if (snapshot.meetingMode) {
            return LocalScreeningOutcome.RejectSilently(
                detail = if (activeDeliveryApp != null) {
                    "Meeting Mode: forwarded unknown ($activeDeliveryApp delivery) to EchoAssist"
                } else {
                    "Meeting Mode: routed unknown caller to EchoAssist via Busy forward"
                },
                matchedRule = "meeting_mode",
                tag = if (activeDeliveryApp != null) "delivery_context" else "meeting_forward"
            )
        }

        // 7. Standard allow with optional delivery_context tag
        return if (activeDeliveryApp != null) {
            LocalScreeningOutcome.Allow(
                detail = "Tagged delivery_context ($activeDeliveryApp alert within 30 min)",
                tag = "delivery_context",
                deliveryApp = activeDeliveryApp
            )
        } else {
            LocalScreeningOutcome.Allow(
                detail = "Allowed to ring normally (Caller ID active)",
                tag = "allowed"
            )
        }
    }

    private fun matchesPrefix(normalizedE164: String, rawDigits: String, rawPrefix: String): Boolean {
        val normPrefix = normalizeE164(rawPrefix)
        if (normPrefix.isBlank()) return false
        if (normalizedE164.startsWith(normPrefix)) return true
        val prefixDigits = rawPrefix.filter(Char::isDigit).removePrefix("91").removePrefix("0")
        if (prefixDigits.length >= 3 && rawDigits.startsWith(prefixDigits)) return true
        if (prefixDigits.length >= 3 && rawDigits.startsWith("0$prefixDigits")) return true
        return false
    }
}
