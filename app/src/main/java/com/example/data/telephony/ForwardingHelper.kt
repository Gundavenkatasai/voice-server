package com.example.data.telephony

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.ContactsContract
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat

/**
 * Helper for 1-tap carrier call forwarding (USSD/MMI), direct dialing, and saving contacts.
 * Uses TelephonyManager.sendUssdRequest() on API 26+ with CALL_PHONE permission,
 * and falls back cleanly to ACTION_CALL (URI-encoded %23 for #) or ACTION_DIAL.
 */
object ForwardingHelper {

    /** Public Exotel Landing Flow virtual number (non-secret; safe client default). */
    const val DEFAULT_EXOPHONE = "04045900249"
    const val EXOTEL_TRIAL_NUMBER = "09513886363"
    const val EXOTEL_REGION = "Singapore (api.exotel.com)"
    const val DEFAULT_LIVEKIT_URL = "wss://jdgxjhc-2x4w3747.livekit.cloud"

    data class ForwardingStep(
        val label: String,
        val code: String
    )

    fun buildActivationSteps(virtualNumber: String = DEFAULT_EXOPHONE): List<ForwardingStep> {
        val clean = sanitizeNumber(virtualNumber).ifBlank { DEFAULT_EXOPHONE }
        return listOf(
            ForwardingStep("Busy / Declined (*67*)", "*67*$clean#"),
            ForwardingStep("Unanswered (*61*)", "*61*$clean#"),
            ForwardingStep("Unreachable (*62*)", "*62*$clean#")
        )
    }

    fun deactivateStep(): ForwardingStep = ForwardingStep("Turn Off All (##002#)", "##002#")

    fun checkBusyForwardingStep(): ForwardingStep = ForwardingStep("Check Busy Forwarding (*#67#)", "*#67#")

    /**
     * Checks whether a real carrier USSD response positively confirms call forwarding is active/registered.
     * Returns false for dialer fallbacks, blanks, errors, or explicit disabled/not-forwarded messages.
     */
    fun isUssdSuccessConfirmed(response: CharSequence?): Boolean {
        val text = response?.toString()?.trim()?.lowercase().orEmpty()
        if (text.isEmpty()) return false
        val negativeMarkers = listOf(
            "not forward",
            "not active",
            "not registered",
            "deactivat",
            "disabled",
            "erased",
            "failed",
            "error",
            "invalid",
            "unable",
            "problem",
            "restricted"
        )
        if (negativeMarkers.any { text.contains(it) }) return false
        val positiveMarkers = listOf(
            "registered",
            "activated",
            "active",
            "enabled",
            "forwarded",
            "successful",
            "success",
            "service was enabled"
        )
        return positiveMarkers.any { text.contains(it) }
    }

    /**
     * Checks whether a USSD response explicitly reports forwarding is inactive/disabled/erased.
     */
    fun isUssdInactiveConfirmed(response: CharSequence?): Boolean {
        val text = response?.toString()?.trim()?.lowercase().orEmpty()
        if (text.isEmpty()) return false
        val inactiveMarkers = listOf(
            "not forward",
            "not active",
            "not registered",
            "deactivat",
            "disabled",
            "erased",
            "was erased"
        )
        return inactiveMarkers.any { text.contains(it) }
    }

    fun sanitizeNumber(raw: String): String =
        raw.trim().filter { it.isDigit() || it == '+' }

    fun encodeTelUri(codeOrNumber: String): Uri {
        // Strictly URI-encode '#' as %23 so Android telephony intents preserve trailing '#'.
        val encoded = codeOrNumber.trim().replace(" ", "").replace("#", "%23")
        return Uri.parse("tel:$encoded")
    }

    fun hasCallPhonePermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.CALL_PHONE) ==
            PackageManager.PERMISSION_GRANTED

    /**
     * Queries the carrier for current Busy Call Forwarding (*#67#) status via USSD on API 26+,
     * falling back cleanly to opening the dialer pre-filled with *#67#.
     */
    @SuppressLint("MissingPermission")
    fun checkBusyForwarding(
        context: Context,
        expectedNumber: String = DEFAULT_EXOPHONE,
        onProgress: (String) -> Unit = {},
        onComplete: (message: String, carrierConfirmed: Boolean?) -> Unit
    ) {
        val step = checkBusyForwardingStep()
        val cleanExpected = sanitizeNumber(expectedNumber).takeLast(10)
        val canCall = hasCallPhonePermission(context)
        val tm = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && canCall && tm != null) {
            val handler = Handler(Looper.getMainLooper())
            onProgress("Checking Busy Forwarding (*#67#) with your SIM carrier…")
            val launched = runCatching {
                tm.sendUssdRequest(
                    step.code,
                    object : TelephonyManager.UssdResponseCallback() {
                        override fun onReceiveUssdResponse(
                            telephonyManager: TelephonyManager?,
                            request: String?,
                            response: CharSequence?
                        ) {
                            val raw = response?.toString()?.trim().orEmpty()
                            val digits = raw.filter(Char::isDigit)
                            val confirmedActive = isUssdSuccessConfirmed(raw) &&
                                (cleanExpected.isEmpty() || digits.contains(cleanExpected))
                            val confirmedOff = isUssdInactiveConfirmed(raw)
                            val state: Boolean? = when {
                                confirmedActive -> true
                                confirmedOff -> false
                                else -> null
                            }
                            onComplete(
                                if (raw.isNotEmpty()) "Carrier (*#67#): $raw"
                                else "Carrier returned an empty response. Check *#67# in your dialer.",
                                state
                            )
                        }

                        override fun onReceiveUssdResponseFailed(
                            telephonyManager: TelephonyManager?,
                            request: String?,
                            failureCode: Int
                        ) {
                            openCarrierDialer(context, step.code)
                            onComplete(
                                "Opened *#67# in your dialer — tap Call to see if forwarding points to $expectedNumber.",
                                null
                            )
                        }
                    },
                    handler
                )
                true
            }.getOrDefault(false)

            if (!launched) {
                openCarrierDialer(context, step.code)
                onComplete(
                    "Opened *#67# in your dialer — tap Call to check your SIM status.",
                    null
                )
            }
        } else {
            openCarrierDialer(context, step.code)
            onComplete(
                "Opened *#67# in your dialer — tap Call on your receiving SIM to verify forwarding to $expectedNumber.",
                null
            )
        }
    }

    /**
     * Runs USSD/MMI forwarding codes sequentially via TelephonyManager.sendUssdRequest() on API 26+
     * with CALL_PHONE permission. Automatically falls back to Intent.ACTION_DIAL (with %23 encoding)
     * whenever the carrier or device restricts programmatic USSD requests.
     */
    @SuppressLint("MissingPermission")
    fun runForwardingSequence(
        context: Context,
        steps: List<ForwardingStep>,
        onProgress: (String) -> Unit,
        onComplete: (String) -> Unit,
        onStepProgress: (currentStep: Int, totalSteps: Int) -> Unit = { _, _ -> },
        onCarrierConfirmed: ((Boolean) -> Unit)? = null
    ) {
        if (steps.isEmpty()) {
            onStepProgress(0, 0)
            onComplete("No forwarding codes to execute.")
            return
        }
        val canCall = hasCallPhonePermission(context)
        val tm = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
        val total = steps.size

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && canCall && tm != null) {
            val handler = Handler(Looper.getMainLooper())
            val results = mutableListOf<String>()
            var busyConfirmed = false
            var deactivatedConfirmed = false

            fun runAt(index: Int) {
                if (index >= total) {
                    if (busyConfirmed) onCarrierConfirmed?.invoke(true)
                    else if (deactivatedConfirmed) onCarrierConfirmed?.invoke(false)
                    onStepProgress(total, total)
                    onComplete(results.joinToString(" · "))
                    return
                }
                val step = steps[index]
                onStepProgress(index + 1, total)
                onProgress("Setting up ${index + 1} of $total: ${step.label}…")
                val launched = runCatching {
                    tm.sendUssdRequest(
                        step.code,
                        object : TelephonyManager.UssdResponseCallback() {
                            override fun onReceiveUssdResponse(
                                telephonyManager: TelephonyManager?,
                                request: String?,
                                response: CharSequence?
                            ) {
                                val msg = response?.toString()?.trim()?.take(60).orEmpty()
                                if (step.code.startsWith("*67*") && isUssdSuccessConfirmed(response)) {
                                    busyConfirmed = true
                                }
                                if (step.code == "##002#" && (isUssdSuccessConfirmed(response) || isUssdInactiveConfirmed(response))) {
                                    deactivatedConfirmed = true
                                }
                                results.add("${step.label}: ${msg.ifEmpty { "Done" }}")
                                handler.postDelayed({ runAt(index + 1) }, 500L)
                            }

                            override fun onReceiveUssdResponseFailed(
                                telephonyManager: TelephonyManager?,
                                request: String?,
                                failureCode: Int
                            ) {
                                // Carrier/device restricted programmatic USSD — fall back cleanly to ACTION_DIAL
                                if (busyConfirmed) onCarrierConfirmed?.invoke(true)
                                openCarrierDialer(context, step.code)
                                results.add("${step.label}: opened dialer")
                                if (index == steps.lastIndex) {
                                    onStepProgress(total, total)
                                    onComplete("Opened ${step.code} in your dialer — tap Call to finish this one-time SIM setup.")
                                } else {
                                    onStepProgress(total, total)
                                    val remaining = steps.drop(index + 1).joinToString(", ") { it.code }
                                    onComplete("Carrier restricted auto-USSD. Opened ${step.code} in your dialer — tap Call, then dial $remaining.")
                                }
                            }
                        },
                        handler
                    )
                    true
                }.getOrDefault(false)

                if (!launched) {
                    openCarrierDialer(context, step.code)
                    onStepProgress(total, total)
                    onComplete("Opened ${step.code} in your dialer — tap Call to finish this one-time SIM setup.")
                }
            }

            runAt(0)
        } else {
            val first = steps.first()
            openCarrierDialer(context, first.code)
            onStepProgress(1, total)
            val suffix = if (total > 1) {
                " Next codes: ${steps.drop(1).joinToString(", ") { it.code }}."
            } else ""
            onComplete(
                if (canCall) "Opened ${first.code} in your dialer — tap Call to finish.$suffix"
                else "Opened ${first.code} in your dialer. Allow Phone permission for 1-tap auto setup.$suffix"
            )
        }
    }

    fun launchMmiFallbackIntent(context: Context, code: String, canCall: Boolean = hasCallPhonePermission(context)): Boolean {
        val action = if (canCall) Intent.ACTION_CALL else Intent.ACTION_DIAL
        val intent = Intent(action, encodeTelUri(code)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrElse {
            openCarrierDialer(context, code)
        }
    }

    /**
     * Opens the user's normal default dialer pre-filled with the given USSD/MMI forwarding code.
     * Always URI-encodes '#' as %23 so carriers preserve the trailing hash.
     */
    fun openCarrierDialer(context: Context, code: String): Boolean {
        val intent = Intent(Intent.ACTION_DIAL, encodeTelUri(code)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    /**
     * Launches the phone's standard default dialer via Intent.ACTION_DIAL so EchoAssist
     * works cleanly alongside the user's built-in dialer (Infinix / Google / Samsung).
     */
    fun placeCall(context: Context, rawNumber: String): Boolean {
        val clean = sanitizeNumber(rawNumber)
        if (clean.isEmpty()) return false
        val uri = encodeTelUri(clean)
        return runCatching {
            context.startActivity(Intent(Intent.ACTION_DIAL, uri).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) })
            true
        }.getOrDefault(false)
    }

    /**
     * Opens the native Android Contacts insert screen pre-filled with caller name & number.
     */
    fun openInsertContact(context: Context, name: String, phone: String): Boolean {
        val intent = Intent(ContactsContract.Intents.Insert.ACTION).apply {
            type = ContactsContract.RawContacts.CONTENT_TYPE
            putExtra(ContactsContract.Intents.Insert.NAME, name)
            putExtra(ContactsContract.Intents.Insert.PHONE, phone)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }
}
