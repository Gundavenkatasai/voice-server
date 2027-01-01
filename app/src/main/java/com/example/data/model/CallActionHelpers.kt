package com.example.data.model

import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/**
 * Pure Kotlin helpers for post-call actions (WhatsApp 91 normalization & Calendar detection).
 * Kept free of Android framework classes for fast JVM unit testing.
 */
object CallActionHelpers {
    private val CALENDAR_KEYWORD_REGEX = Regex(
        pattern = """\b(am|pm|today|tomorrow|evening|morning|afternoon|night|meeting|deadline|submit|appointment|schedule|call\s+back|monday|tuesday|wednesday|thursday|friday|saturday|sunday)\b|\b\d{1,2}:\d{2}\b""",
        options = setOf(RegexOption.IGNORE_CASE)
    )

    fun normalizeIndiaWhatsAppDigits(rawPhone: String): String {
        val digits = rawPhone.filter(Char::isDigit)
        return when {
            digits.length == 10 -> "91$digits"
            digits.length == 11 && digits.startsWith("0") -> "91${digits.drop(1)}"
            else -> digits
        }
    }

    fun buildFollowUpMessage(summary: CallSummary?): String {
        val snippet = summary?.purpose?.trim()?.take(110).orEmpty()
        return if (snippet.isNotBlank()) {
            "Hi, following up on your call regarding: $snippet"
        } else {
            "Hi, following up on your call handled by EchoAssist."
        }
    }

    fun buildWhatsAppUrl(rawPhone: String, summary: CallSummary?): String {
        val digits = normalizeIndiaWhatsAppDigits(rawPhone)
        val encoded = URLEncoder.encode(buildFollowUpMessage(summary), StandardCharsets.UTF_8.name())
        return "https://wa.me/$digits?text=$encoded"
    }

    fun shouldShowCalendarAction(summary: CallSummary?): Boolean {
        if (summary == null) return false
        val combined = buildString {
            append(summary.purpose)
            append(' ')
            summary.actionItems.forEach { append(it).append(' ') }
        }
        return CALENDAR_KEYWORD_REGEX.containsMatchIn(combined)
    }

    fun buildCalendarTitle(callerName: String?, callerNumber: String, summary: CallSummary?): String {
        val who = callerName?.takeIf { it.isNotBlank() } ?: callerNumber
        val firstAction = summary?.actionItems?.firstOrNull()?.takeIf { it.isNotBlank() }
        return if (firstAction != null) "$firstAction — $who" else "Follow up with $who"
    }

    fun buildCalendarDescription(summary: CallSummary?): String {
        if (summary == null) return "Follow-up scheduled from EchoAssist call summary."
        return buildString {
            append(summary.purpose)
            if (summary.keyDetails.isNotEmpty()) {
                append("\n\nDetails:\n")
                summary.keyDetails.forEach { append("• ").append(it).append('\n') }
            }
        }.trim()
    }
}
