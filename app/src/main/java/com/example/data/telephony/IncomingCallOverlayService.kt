package com.example.data.telephony

import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.telecom.TelecomManager
import android.telephony.PhoneStateListener
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import androidx.annotation.RequiresApi

/**
 * Floating Incoming Call Overlay ("Let AI Answer" over the user's stock dialer).
 * Uses TYPE_APPLICATION_OVERLAY (never replaces the default phone dialer).
 *
 * Includes a strict Auto-Dismiss Guard tied to TelephonyManager call state so answering or
 * hanging up on the stock dialer immediately dismisses the floating card.
 */
class IncomingCallOverlayService : Service() {
    private var windowManager: WindowManager? = null
    private var overlayView: View? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var telephonyManager: TelephonyManager? = null
    private var telephonyCallback: Any? = null
    @Suppress("DEPRECATION")
    private var legacyPhoneStateListener: PhoneStateListener? = null
    private val stateController = OverlayStateController()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!CallRoleHelper.canDrawOverlays(this)) {
            Log.d(TAG, "Overlay permission not granted; skipping incoming call card.")
            stopSelf()
            return START_NOT_STICKY
        }

        val callerNumber = intent?.getStringExtra(EXTRA_CALLER_NUMBER).orEmpty()
        val callerName = intent?.getStringExtra(EXTRA_CALLER_NAME)
        val contextTag = intent?.getStringExtra(EXTRA_CONTEXT_TAG) ?: "Unknown Caller"
        val callId = intent?.getStringExtra(EXTRA_CALL_ID)

        val state = stateController.onIncomingCall(
            callerNumber = callerNumber,
            callerName = callerName,
            contextTag = contextTag,
            callId = callId
        )

        showOverlay(state)
        registerCallStateGuard()
        return START_NOT_STICKY
    }

    private fun showOverlay(state: OverlayState) {
        removeOverlay()
        val wm = getSystemService(WindowManager::class.java) ?: return
        windowManager = wm

        val card = OverlayViewFactory.buildIncomingCallCard(
            context = this,
            state = state,
            onLetAiAnswer = ::handleLetAiAnswer,
            onClose = {
                stateController.onDismiss()
                removeOverlay()
                stopSelf()
            }
        )

        val marginH = OverlayViewFactory.dp(this, 16)
        val screenW = resources.displayMetrics.widthPixels
        val cardWidth = (screenW - marginH * 2).coerceAtMost(OverlayViewFactory.dp(this, 420))

        @Suppress("DEPRECATION")
        val flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN

        val params = WindowManager.LayoutParams(
            cardWidth,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            flags,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = OverlayViewFactory.dp(this@IncomingCallOverlayService, 112)
        }

        OverlayViewFactory.attachVerticalDrag(card, wm, params, allowHorizontal = false)
        layoutParams = params
        overlayView = card
        runCatching { wm.addView(card, params) }
            .onFailure { err ->
                Log.w(TAG, "Failed to attach incoming call overlay: ${err.message}")
                stopSelf()
            }
    }

    private fun handleLetAiAnswer() {
        val localStore = com.example.data.local.EchoLocalStore(this)
        val exophone = localStore.loadForwardingNumber()
        if (!localStore.isForwardingConfirmed()) {
            Toast.makeText(
                this,
                "Set up Busy Call Forwarding (*67*$exophone#) first so calls route to EchoAssist instead of cutting.",
                Toast.LENGTH_LONG
            ).show()
            removeOverlay()
            val setupIntent = android.content.Intent(this, com.example.MainActivity::class.java).apply {
                addFlags(
                    android.content.Intent.FLAG_ACTIVITY_NEW_TASK or
                        android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP or
                        android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP
                )
                putExtra(EXTRA_OPEN_CARRIER_SETUP, true)
            }
            runCatching { startActivity(setupIntent) }
            stopSelf()
            return
        }

        val current = stateController.onLetAiAnswerTapped()
        val ended = rejectToBusyForward()
        if (!ended) {
            Toast.makeText(
                this,
                "Allow Quick AI Pickup in Settings or decline the call to forward to EchoAssist.",
                Toast.LENGTH_SHORT
            ).show()
        }
        removeOverlay()
        LiveCallOverlayService.startAiLiveMode(
            context = this,
            callerNumber = current.callerNumber,
            callerName = current.callerName,
            callId = current.callId
        )
        stopSelf()
    }

    private fun rejectToBusyForward(): Boolean {
        if (!CallRoleHelper.hasAnswerPhoneCallsPermission(this)) return false
        return runCatching {
            val tm = getSystemService(TelecomManager::class.java) ?: return false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                @Suppress("DEPRECATION")
                tm.endCall()
            } else {
                false
            }
        }.getOrDefault(false)
    }

    private fun registerCallStateGuard() {
        unregisterCallStateGuard()
        val tm = getSystemService(TelephonyManager::class.java) ?: return
        telephonyManager = tm

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val callback = @RequiresApi(Build.VERSION_CODES.S)
            object : TelephonyCallback(), TelephonyCallback.CallStateListener {
                override fun onCallStateChanged(state: Int) {
                    handleTelephonyState(state)
                }
            }
            telephonyCallback = callback
            runCatching { tm.registerTelephonyCallback(mainExecutor, callback) }
                .onFailure { err -> Log.w(TAG, "TelephonyCallback registration failed: ${err.message}") }
        } else {
            @Suppress("DEPRECATION")
            val listener = object : PhoneStateListener() {
                @Deprecated("Deprecated in Java")
                override fun onCallStateChanged(state: Int, phoneNumber: String?) {
                    handleTelephonyState(state)
                }
            }
            legacyPhoneStateListener = listener
            @Suppress("DEPRECATION")
            runCatching { tm.listen(listener, PhoneStateListener.LISTEN_CALL_STATE) }
        }
    }

    private fun handleTelephonyState(telephonyState: Int) {
        val next = stateController.onPhoneCallStateChanged(telephonyState)
        if (next.mode == OverlayMode.HIDDEN) {
            Log.d(TAG, "Auto-dismissing incoming overlay (${next.lastEndReason})")
            removeOverlay()
            stopSelf()
        }
    }

    private fun unregisterCallStateGuard() {
        val tm = telephonyManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val cb = telephonyCallback as? TelephonyCallback
            if (cb != null) {
                runCatching { tm.unregisterTelephonyCallback(cb) }
            }
            telephonyCallback = null
        } else {
            @Suppress("DEPRECATION")
            val listener = legacyPhoneStateListener
            if (listener != null) {
                @Suppress("DEPRECATION")
                runCatching { tm.listen(listener, PhoneStateListener.LISTEN_NONE) }
            }
            legacyPhoneStateListener = null
        }
    }

    private fun removeOverlay() {
        val view = overlayView ?: return
        runCatching { windowManager?.removeViewImmediate(view) }
        overlayView = null
        layoutParams = null
    }

    override fun onDestroy() {
        unregisterCallStateGuard()
        removeOverlay()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "IncomingCallOverlay"
        const val EXTRA_CALLER_NUMBER = "extra_caller_number"
        const val EXTRA_CALLER_NAME = "extra_caller_name"
        const val EXTRA_CONTEXT_TAG = "extra_context_tag"
        const val EXTRA_CALL_ID = "extra_call_id"
        const val EXTRA_OPEN_CARRIER_SETUP = "extra_open_carrier_setup"

        fun show(
            context: Context,
            callerNumber: String,
            callerName: String? = null,
            contextTag: String = "Unknown Caller",
            callId: String? = null
        ) {
            if (!CallRoleHelper.canDrawOverlays(context)) return
            val intent = Intent(context, IncomingCallOverlayService::class.java).apply {
                putExtra(EXTRA_CALLER_NUMBER, callerNumber)
                putExtra(EXTRA_CALLER_NAME, callerName)
                putExtra(EXTRA_CONTEXT_TAG, contextTag)
                putExtra(EXTRA_CALL_ID, callId)
            }
            runCatching { context.startService(intent) }
                .onFailure { Log.w(TAG, "Unable to start IncomingCallOverlayService: ${it.message}") }
        }
    }
}
