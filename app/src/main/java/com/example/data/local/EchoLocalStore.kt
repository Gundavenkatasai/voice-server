package com.example.data.local

import android.content.Context
import android.content.SharedPreferences
import com.example.data.model.AuthSession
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
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * Local JSON persistence store used seamlessly for Demo Mode and offline caching
 * when Supabase env credentials are not yet configured.
 */
class EchoLocalStore(context: Context) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences("echoassist_local_store", Context.MODE_PRIVATE)

    fun saveSession(session: AuthSession?) {
        if (session == null) {
            prefs.edit().remove(KEY_SESSION).apply()
            return
        }
        val obj = JSONObject().apply {
            put("userId", session.userId)
            put("phone", session.phone)
            put("accessToken", session.accessToken)
            put("refreshToken", session.refreshToken)
            put("isDemoMode", session.isDemoMode)
        }
        prefs.edit().putString(KEY_SESSION, obj.toString()).apply()
    }

    fun loadSession(): AuthSession? {
        val raw = prefs.getString(KEY_SESSION, null) ?: return null
        return runCatching {
            val obj = JSONObject(raw)
            AuthSession(
                userId = obj.getString("userId"),
                phone = obj.getString("phone"),
                accessToken = obj.optString("accessToken", ""),
                refreshToken = obj.optString("refreshToken", ""),
                isDemoMode = obj.optBoolean("isDemoMode", true)
            )
        }.getOrNull()
    }

    fun saveProfile(profile: UserProfile) {
        val obj = JSONObject().apply {
            put("id", profile.id)
            put("phone", profile.phone)
            put("displayName", profile.displayName)
            put("preferredLanguages", JSONArray(profile.preferredLanguages))
            put("voiceId", profile.voiceId)
            put("aiDisclosureEnabled", profile.aiDisclosureEnabled)
            put("onboardingComplete", profile.onboardingComplete)
            put("createdAt", profile.createdAt)
        }
        prefs.edit().putString(KEY_PROFILE, obj.toString()).apply()
    }

    fun loadProfile(): UserProfile? {
        val raw = prefs.getString(KEY_PROFILE, null) ?: return null
        return runCatching {
            val obj = JSONObject(raw)
            UserProfile(
                id = obj.getString("id"),
                phone = obj.optString("phone", ""),
                displayName = obj.optString("displayName", "EchoAssist User"),
                preferredLanguages = obj.optJSONArray("preferredLanguages").toStringList()
                    .ifEmpty { listOf("en-IN", "te-IN", "hi-IN") },
                voiceId = obj.optString("voiceId", "kavitha"),
                aiDisclosureEnabled = obj.optBoolean("aiDisclosureEnabled", true),
                onboardingComplete = obj.optBoolean("onboardingComplete", false),
                createdAt = obj.optLong("createdAt", System.currentTimeMillis())
            )
        }.getOrNull()
    }

    fun saveRules(rules: UserRules) {
        val obj = JSONObject().apply {
            put("id", rules.id)
            put("userId", rules.userId)
            put("screenUnknown", rules.screenUnknown)
            put("screenSavedOnDecline", rules.screenSavedOnDecline)
            put("bypassVip", rules.bypassVip)
            put("aiScreeningEnabled", rules.aiScreeningEnabled)
            put("traiSmartSplit", rules.traiSmartSplit)
            put("deliveryAutoHandle", rules.deliveryAutoHandle)
            put("deliveryInstruction", rules.deliveryInstruction)
            put("meetingMode", rules.meetingMode)
            put("repeatedCallsBypass", rules.repeatedCallsBypass)
            put("blockedPrefixes", JSONArray(rules.blockedPrefixes))
            put("customInstructions", rules.customInstructions)
            put("updatedAt", rules.updatedAt)
        }
        prefs.edit().putString(KEY_RULES, obj.toString()).apply()
    }

    fun loadRules(): UserRules? {
        val raw = prefs.getString(KEY_RULES, null) ?: return null
        return runCatching {
            val obj = JSONObject(raw)
            val defaults = UserRules()
            val blockedArr = obj.optJSONArray("blockedPrefixes")
            val blocked = if (blockedArr != null) {
                blockedArr.toStringList()
            } else {
                defaults.blockedPrefixes
            }
            UserRules(
                id = obj.optString("id", UUID.randomUUID().toString()),
                userId = obj.optString("userId", ""),
                screenUnknown = obj.optBoolean("screenUnknown", true),
                screenSavedOnDecline = obj.optBoolean("screenSavedOnDecline", true),
                bypassVip = obj.optBoolean("bypassVip", true),
                aiScreeningEnabled = obj.optBoolean("aiScreeningEnabled", true),
                traiSmartSplit = obj.optBoolean("traiSmartSplit", defaults.traiSmartSplit),
                deliveryAutoHandle = obj.optBoolean("deliveryAutoHandle", defaults.deliveryAutoHandle),
                deliveryInstruction = obj.optString("deliveryInstruction", defaults.deliveryInstruction),
                meetingMode = obj.optBoolean("meetingMode", defaults.meetingMode),
                repeatedCallsBypass = obj.optBoolean("repeatedCallsBypass", defaults.repeatedCallsBypass),
                blockedPrefixes = blocked,
                customInstructions = obj.optString("customInstructions", defaults.customInstructions),
                updatedAt = obj.optLong("updatedAt", System.currentTimeMillis())
            )
        }.getOrNull()
    }

    fun saveVipContacts(contacts: List<VipContact>) {
        val arr = JSONArray()
        contacts.forEach { c ->
            arr.put(JSONObject().apply {
                put("id", c.id)
                put("userId", c.userId)
                put("name", c.name)
                put("phone", c.phone)
                put("bypassAi", c.bypassAi)
            })
        }
        prefs.edit().putString(KEY_VIPS, arr.toString()).apply()
    }

    fun loadVipContacts(): List<VipContact>? {
        val raw = prefs.getString(KEY_VIPS, null) ?: return null
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    add(
                        VipContact(
                            id = obj.optString("id", UUID.randomUUID().toString()),
                            userId = obj.optString("userId", ""),
                            name = obj.getString("name"),
                            phone = obj.getString("phone"),
                            bypassAi = obj.optBoolean("bypassAi", true)
                        )
                    )
                }
            }
        }.getOrNull()
    }

    fun saveCalls(calls: List<CallRecord>) {
        val arr = JSONArray()
        calls.forEach { call ->
            val turnsArr = JSONArray()
            call.turns.forEach { t ->
                turnsArr.put(JSONObject().apply {
                    put("id", t.id)
                    put("callId", t.callId)
                    put("speaker", t.speaker.dbValue)
                    put("message", t.message)
                    put("createdAt", t.createdAt)
                })
            }
            val summaryObj = call.summary?.let { s ->
                JSONObject().apply {
                    put("id", s.id)
                    put("callId", s.callId)
                    put("category", s.category.name)
                    put("purpose", s.purpose)
                    put("keyDetails", JSONArray(s.keyDetails))
                    put("actionItems", JSONArray(s.actionItems))
                    put("sentiment", s.sentiment.dbValue)
                }
            }
            arr.put(JSONObject().apply {
                put("id", call.id)
                put("userId", call.userId)
                put("callerName", call.callerName ?: JSONObject.NULL)
                put("callerNumber", call.callerNumber)
                put("category", call.category.name)
                put("status", call.status.dbValue)
                put("durationSec", call.durationSec)
                put("recordingPath", call.recordingPath ?: JSONObject.NULL)
                put("language", call.language)
                put("createdAt", call.createdAt)
                put("isSaved", call.isSaved)
                put("turns", turnsArr)
                put("summary", summaryObj ?: JSONObject.NULL)
            })
        }
        prefs.edit().putString(KEY_CALLS, arr.toString()).apply()
    }

    fun loadCalls(): List<CallRecord>? {
        val raw = prefs.getString(KEY_CALLS, null) ?: return null
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val callId = obj.getString("id")
                    val turnsArr = obj.optJSONArray("turns")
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
                                        createdAt = t.optLong("createdAt", System.currentTimeMillis())
                                    )
                                )
                            }
                        }
                    } else emptyList()
                    val summaryObj = obj.optJSONObject("summary")
                    val summary = summaryObj?.let { s ->
                        CallSummary(
                            id = s.optString("id", UUID.randomUUID().toString()),
                            callId = callId,
                            category = CallCategory.fromString(s.optString("category", "UNKNOWN")),
                            purpose = s.optString("purpose", ""),
                            keyDetails = s.optJSONArray("keyDetails").toStringList(),
                            actionItems = s.optJSONArray("actionItems").toStringList(),
                            sentiment = Sentiment.fromString(s.optString("sentiment", "neutral"))
                        )
                    }
                    val callerNameRaw = if (obj.isNull("callerName")) null else obj.optString("callerName")
                    val recPathRaw = if (obj.isNull("recordingPath")) null else obj.optString("recordingPath")
                    add(
                        CallRecord(
                            id = callId,
                            userId = obj.optString("userId", ""),
                            callerName = callerNameRaw,
                            callerNumber = obj.optString("callerNumber", ""),
                            category = CallCategory.fromString(obj.optString("category", "UNKNOWN")),
                            status = CallStatus.fromString(obj.optString("status", "completed")),
                            durationSec = obj.optInt("durationSec", 0),
                            recordingPath = recPathRaw,
                            language = obj.optString("language", "en-IN"),
                            createdAt = obj.optLong("createdAt", System.currentTimeMillis()),
                            turns = turns,
                            summary = summary,
                            isSaved = obj.optBoolean("isSaved", false)
                        )
                    )
                }
            }
        }.getOrNull()
    }

    fun saveForwardingNumber(number: String) {
        prefs.edit().putString(KEY_FORWARDING_NUMBER, number.trim()).apply()
    }

    fun loadForwardingNumber(): String =
        prefs.getString(KEY_FORWARDING_NUMBER, "").orEmpty()
            .ifBlank { com.example.data.telephony.ForwardingHelper.DEFAULT_EXOPHONE }

    fun saveForwardingConfirmed(confirmed: Boolean) {
        val editor = prefs.edit().putBoolean(KEY_FORWARDING_CONFIRMED, confirmed)
        if (confirmed) {
            editor.putLong(KEY_FORWARDING_CONFIRMED_AT, System.currentTimeMillis())
        } else {
            editor.remove(KEY_FORWARDING_CONFIRMED_AT)
        }
        editor.apply()
    }

    fun isForwardingConfirmed(): Boolean =
        prefs.getBoolean(KEY_FORWARDING_CONFIRMED, false)

    fun loadForwardingConfirmedAt(): Long =
        prefs.getLong(KEY_FORWARDING_CONFIRMED_AT, 0L)

    fun clearAll() {
        prefs.edit().clear().apply()
    }

    fun clearCallsOnly() {
        prefs.edit().remove(KEY_CALLS).apply()
    }

    private fun JSONArray?.toStringList(): List<String> {
        if (this == null) return emptyList()
        return buildList {
            for (i in 0 until length()) {
                add(optString(i))
            }
        }
    }

    companion object {
        private const val KEY_SESSION = "session"
        private const val KEY_PROFILE = "profile"
        private const val KEY_RULES = "rules"
        private const val KEY_VIPS = "vips"
        private const val KEY_CALLS = "calls"
        private const val KEY_FORWARDING_NUMBER = "forwarding_number"
        private const val KEY_FORWARDING_CONFIRMED = "forwarding_confirmed"
        private const val KEY_FORWARDING_CONFIRMED_AT = "forwarding_confirmed_at"
    }
}
