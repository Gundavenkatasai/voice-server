package com.example.data.telephony

import com.example.data.model.UserRules
import com.example.data.model.VipContact

/**
 * Screening decision modeled after Android CallScreeningService.CallResponse.
 */
sealed class ScreeningDecision(val reason: String) {
    data class AllowDirect(val detail: String) : ScreeningDecision(detail)
    data class RouteToAi(val detail: String) : ScreeningDecision(detail)
}

/**
 * Clean telephony abstraction separating Android native CallScreeningService
 * from the UI & Supabase data layer. Bind a real native implementation in Phase 3 on device.
 */
interface CallService {
    val adapterName: String
    fun evaluateIncomingCall(
        callerNumber: String,
        isSavedContact: Boolean,
        rules: UserRules,
        vipContacts: List<VipContact>
    ): ScreeningDecision

    suspend fun bridgeTakeover(callId: String, userPhone: String): Result<Unit>
    suspend fun terminateCall(callId: String): Result<Unit>
}

/**
 * Prototype / simulator adapter used safely without carrier SIM forwarding.
 */
class MockCallServiceAdapter : CallService {
    override val adapterName: String = "Simulator Adapter (Phase 3 Native Ready)"

    private val emergencyNumbers = setOf("100", "101", "102", "108", "112", "181", "1098")

    override fun evaluateIncomingCall(
        callerNumber: String,
        isSavedContact: Boolean,
        rules: UserRules,
        vipContacts: List<VipContact>
    ): ScreeningDecision {
        val digits = callerNumber.filter { it.isDigit() }
        if (digits in emergencyNumbers) {
            return ScreeningDecision.AllowDirect("Emergency number — always bypassed")
        }
        if (!rules.aiScreeningEnabled) {
            return ScreeningDecision.AllowDirect("AI screening paused by user")
        }
        val matchedVip = vipContacts.firstOrNull { vip ->
            val vipDigits = vip.phone.filter { it.isDigit() }
            vipDigits.isNotEmpty() && digits.endsWith(vipDigits.takeLast(10))
        }
        if (rules.bypassVip && matchedVip != null && matchedVip.bypassAi) {
            return ScreeningDecision.AllowDirect("VIP bypass active for ${matchedVip.name}")
        }
        if (!isSavedContact && rules.screenUnknown) {
            return ScreeningDecision.RouteToAi("Unknown caller routed to EchoAssist AI")
        }
        if (isSavedContact && rules.screenSavedOnDecline) {
            return ScreeningDecision.RouteToAi("Saved contact screened on decline")
        }
        return ScreeningDecision.AllowDirect("Allowed directly through")
    }

    override suspend fun bridgeTakeover(callId: String, userPhone: String): Result<Unit> =
        Result.success(Unit)

    override suspend fun terminateCall(callId: String): Result<Unit> =
        Result.success(Unit)
}
