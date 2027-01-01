package com.example.data.telephony

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.CallLog
import android.provider.ContactsContract
import androidx.core.content.ContextCompat
import com.example.data.model.CallCategory
import com.example.data.model.CallRecord
import com.example.data.model.CallStatus
import com.example.data.model.CallSummary
import com.example.data.model.Sentiment
import com.example.data.model.Speaker
import com.example.data.model.TranscriptTurn
import com.example.data.model.VipContact
import java.util.UUID

/**
 * Real Android ContentResolver sync for Caller ID & Spam (ROLE_CALL_SCREENING) mode:
 * - Reads device Contacts (READ_CONTACTS)
 * - Reads Recent Call Log (READ_CALL_LOG)
 * - Resolves caller names instantly on incoming calls via PhoneLookup
 */
object DeviceCallDataSync {

    fun hasContactsPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) ==
            PackageManager.PERMISSION_GRANTED

    fun hasCallLogPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALL_LOG) ==
            PackageManager.PERMISSION_GRANTED

    fun lookupContactName(context: Context, phoneNumber: String): String? {
        if (!hasContactsPermission(context) || phoneNumber.isBlank() || phoneNumber == "Unknown") {
            return null
        }
        return runCatching {
            val uri = Uri.withAppendedPath(
                ContactsContract.PhoneLookup.CONTENT_FILTER_URI,
                Uri.encode(phoneNumber)
            )
            context.contentResolver.query(
                uri,
                arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }.getOrNull()
    }

    fun readDeviceContacts(context: Context, limit: Int = 200): List<VipContact> {
        if (!hasContactsPermission(context)) return emptyList()
        val results = mutableListOf<VipContact>()
        val seenNumbers = mutableSetOf<String>()
        runCatching {
            val projection = arrayOf(
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                ContactsContract.CommonDataKinds.Phone.NUMBER,
                ContactsContract.CommonDataKinds.Phone.STARRED
            )
            context.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                projection,
                null,
                null,
                "${ContactsContract.CommonDataKinds.Phone.STARRED} DESC, ${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} ASC"
            )?.use { cursor ->
                val nameIdx = cursor.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                val numIdx = cursor.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.NUMBER)
                val starIdx = cursor.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.STARRED)
                while (cursor.moveToNext() && results.size < limit) {
                    val name = cursor.getString(nameIdx)?.trim().orEmpty()
                    val number = cursor.getString(numIdx)?.trim().orEmpty()
                    val digits = number.filter { it.isDigit() }.takeLast(10)
                    if (name.isBlank() || digits.length < 7 || !seenNumbers.add(digits)) continue
                    val starred = cursor.getInt(starIdx) == 1
                    results.add(
                        VipContact(
                            id = "dev_contact_$digits",
                            name = name,
                            phone = number,
                            bypassAi = starred
                        )
                    )
                }
            }
        }
        return results
    }

    fun readRecentCallLog(context: Context, limit: Int = 40): List<CallRecord> {
        if (!hasCallLogPermission(context)) return emptyList()
        val records = mutableListOf<CallRecord>()
        runCatching {
            val projection = arrayOf(
                CallLog.Calls._ID,
                CallLog.Calls.NUMBER,
                CallLog.Calls.CACHED_NAME,
                CallLog.Calls.TYPE,
                CallLog.Calls.DATE,
                CallLog.Calls.DURATION
            )
            context.contentResolver.query(
                CallLog.Calls.CONTENT_URI,
                projection,
                null,
                null,
                "${CallLog.Calls.DATE} DESC"
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndexOrThrow(CallLog.Calls._ID)
                val numIdx = cursor.getColumnIndexOrThrow(CallLog.Calls.NUMBER)
                val nameIdx = cursor.getColumnIndexOrThrow(CallLog.Calls.CACHED_NAME)
                val typeIdx = cursor.getColumnIndexOrThrow(CallLog.Calls.TYPE)
                val dateIdx = cursor.getColumnIndexOrThrow(CallLog.Calls.DATE)
                val durIdx = cursor.getColumnIndexOrThrow(CallLog.Calls.DURATION)
                while (cursor.moveToNext() && records.size < limit) {
                    val rawId = cursor.getString(idIdx) ?: UUID.randomUUID().toString()
                    val number = cursor.getString(numIdx)?.trim().orEmpty().ifBlank { "Unknown" }
                    val cachedName = cursor.getString(nameIdx)?.trim()?.takeIf { it.isNotBlank() }
                        ?: lookupContactName(context, number)
                    val type = cursor.getInt(typeIdx)
                    val timestamp = cursor.getLong(dateIdx)
                    val durationSec = cursor.getInt(durIdx).coerceAtLeast(0)

                    val (status, typeLabel, category) = when (type) {
                        CallLog.Calls.INCOMING_TYPE -> Triple(
                            CallStatus.COMPLETED,
                            "Incoming call (${durationSec}s)",
                            if (cachedName != null) CallCategory.SAVED else CallCategory.UNKNOWN
                        )
                        CallLog.Calls.OUTGOING_TYPE -> Triple(
                            CallStatus.COMPLETED,
                            "Outgoing call (${durationSec}s)",
                            if (cachedName != null) CallCategory.SAVED else CallCategory.PERSONAL
                        )
                        CallLog.Calls.MISSED_TYPE -> Triple(
                            CallStatus.MISSED,
                            "Missed incoming call",
                            CallCategory.IMPORTANT
                        )
                        CallLog.Calls.REJECTED_TYPE -> Triple(
                            CallStatus.MISSED,
                            "Declined call",
                            CallCategory.UNKNOWN
                        )
                        else -> Triple(
                            CallStatus.COMPLETED,
                            "Device call",
                            if (cachedName != null) CallCategory.SAVED else CallCategory.UNKNOWN
                        )
                    }

                    val callId = "calllog_$rawId"
                    records.add(
                        CallRecord(
                            id = callId,
                            callerName = cachedName,
                            callerNumber = number,
                            category = category,
                            status = status,
                            durationSec = durationSec,
                            recordingPath = null,
                            language = "en-IN",
                            createdAt = timestamp,
                            isSaved = cachedName != null,
                            turns = listOf(
                                TranscriptTurn(
                                    callId = callId,
                                    speaker = Speaker.SYSTEM,
                                    message = "Synced from phone call log · $typeLabel",
                                    createdAt = timestamp
                                )
                            ),
                            summary = CallSummary(
                                callId = callId,
                                category = category,
                                purpose = "$typeLabel with ${cachedName ?: number}.",
                                keyDetails = listOf("Imported directly from device Call Log"),
                                actionItems = if (status == CallStatus.MISSED) {
                                    listOf("Call back or message on WhatsApp")
                                } else {
                                    listOf("Synced record")
                                },
                                sentiment = if (status == CallStatus.MISSED) Sentiment.URGENT else Sentiment.NEUTRAL
                            )
                        )
                    )
                }
            }
        }
        return records
    }
}
