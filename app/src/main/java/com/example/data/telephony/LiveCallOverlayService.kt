package com.example.data.telephony

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.telephony.PhoneStateListener
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import androidx.annotation.RequiresApi
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.data.audio.LiveAudioBridge
import com.example.data.local.EchoLocalStore
import com.example.data.model.Speaker
import com.example.data.model.TranscriptTurn
import com.example.data.supabase.SupabaseClient
import com.example.data.supabase.VoiceServerClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Short-lived Foreground Service (`specialUse`) powering:
 * 1) 60-second background auto-wakeup watcher (Supabase Realtime only — zero Firebase)
 *    triggered when a non-VIP call rings on the stock dialer.
 * 2) Floating Live Transcript Card (expandable/minimizable to a draggable 56dp pill).
 * 3) Ongoing high-priority notification with latest transcript line + Open & Take Over actions.
 * 4) Automatic cleanup + "Call Summary Ready" notification when calls.status becomes 'completed'.
 */
class LiveCallOverlayService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val stateController = OverlayStateController()
    private val supabaseClient = SupabaseClient()
    private val voiceServerClient = VoiceServerClient()
    private lateinit var liveAudioBridge: LiveAudioBridge

    private var windowManager: WindowManager? = null
    private var overlayView: View? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var renderedMode: OverlayMode = OverlayMode.HIDDEN

    private var realtimeJob: Job? = null
    private var watchTimeoutJob: Job? = null
    private var timerJob: Job? = null

    private var telephonyManager: TelephonyManager? = null
    private var telephonyCallback: Any? = null
    @Suppress("DEPRECATION")
    private var legacyPhoneStateListener: PhoneStateListener? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        liveAudioBridge = LiveAudioBridge(applicationContext)
        ensureNotificationChannels()
        serviceScope.launch {
            liveAudioBridge.state.collect { audio ->
                if (stateController.state.mode == OverlayMode.LIVE_EXPANDED ||
                    stateController.state.mode == OverlayMode.LIVE_MINIMIZED
                ) {
                    val updated = stateController.onAudioStateChanged(
                        audioRouteLabel = audio.outputRoute.label,
                        isMicMuted = audio.isMicMuted,
                        isAudioLiveHuman = audio.isHumanLive
                    )
                    updateOverlayContent(updated)
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_WATCH_INCOMING -> {
                val number = intent.getStringExtra(EXTRA_CALLER_NUMBER).orEmpty()
                val name = intent.getStringExtra(EXTRA_CALLER_NAME)
                val callId = intent.getStringExtra(EXTRA_CALL_ID)
                val contextTag = intent.getStringExtra(EXTRA_CONTEXT_TAG) ?: "Unknown Caller"
                stateController.onIncomingCall(number, name, contextTag, callId)
                val displayLabel = name?.takeIf { it.isNotBlank() } ?: number.ifBlank { "Incoming call" }
                promoteToForeground(title = "Watching for EchoAssist pickup", text = "Standing by · $displayLabel")
                registerCallStateGuard()
                startRealtimeWatcher(watchWindowOnly = true)
            }
            ACTION_START_AI_LIVE -> {
                val number = intent.getStringExtra(EXTRA_CALLER_NUMBER).orEmpty()
                val name = intent.getStringExtra(EXTRA_CALLER_NAME)
                val callId = intent.getStringExtra(EXTRA_CALL_ID)
                if (stateController.state.mode == OverlayMode.HIDDEN) {
                    stateController.onIncomingCall(number, name, "AI Screening", callId)
                }
                val live = stateController.onLetAiAnswerTapped()
                watchTimeoutJob?.cancel()
                promoteToForeground(
                    title = "EchoAssist · ${live.displayTitle}",
                    text = live.latestLine
                )
                renderCurrentOverlay()
                startTimerLoop()
                startRealtimeWatcher(watchWindowOnly = false)
                if (!callId.isNullOrBlank()) {
                    liveAudioBridge.connectMonitor(callId)
                }
            }
            ACTION_TAKE_OVER -> handleTakeOver()
            ACTION_END_CALL -> handleCallEnded(reason = "user_ended")
            ACTION_MINIMIZE -> {
                stateController.onMinimize()
                renderCurrentOverlay()
            }
            ACTION_EXPAND -> {
                stateController.onExpand()
                renderCurrentOverlay()
            }
            ACTION_STOP -> shutdownCleanly()
        }
        return START_NOT_STICKY
    }

    private fun startRealtimeWatcher(watchWindowOnly: Boolean) {
        realtimeJob?.cancel()
        watchTimeoutJob?.cancel()

        val store = EchoLocalStore(applicationContext)
        val session = store.loadSession()
        if (session == null || session.isDemoMode) {
            if (watchWindowOnly) {
                // Keep watcher briefly only in live mode; in demo mode stop cleanly after timeout
                watchTimeoutJob = serviceScope.launch {
                    delay(WATCH_WINDOW_MS)
                    if (!stateController.state.aiPickupRequested) {
                        shutdownCleanly()
                    }
                }
            }
            return
        }

        if (watchWindowOnly) {
            watchTimeoutJob = serviceScope.launch {
                delay(WATCH_WINDOW_MS)
                if (!stateController.state.aiPickupRequested) {
                    Log.d(TAG, "60s watch window expired without AI pickup; stopping service.")
                    shutdownCleanly()
                }
            }
        }

        realtimeJob = serviceScope.launch {
            supabaseClient.observeLiveCalls(session = session).collect { event ->
                when (event) {
                    is SupabaseClient.LiveCallEvent.CallBecameLive -> {
                        watchTimeoutJob?.cancel()
                        val updated = stateController.onRemoteAiLive(
                            callId = event.callId,
                            callerNumber = event.callerNumber,
                            callerName = event.callerName
                        )
                        updateOngoingNotification(
                            title = "EchoAssist · ${updated.displayTitle}",
                            text = updated.latestLine
                        )
                        renderCurrentOverlay()
                        startTimerLoop()
                        liveAudioBridge.connectMonitor(event.callId)
                    }
                    is SupabaseClient.LiveCallEvent.TranscriptInserted -> {
                        val currentCallId = stateController.state.callId
                        if (currentCallId == null || currentCallId == event.turn.callId) {
                            val updated = stateController.onTranscriptTurn(event.turn)
                            updateOngoingNotification(
                                title = "EchoAssist · ${updated.displayTitle}",
                                text = updated.latestLine
                            )
                            updateOverlayContent(updated)
                        }
                    }
                    is SupabaseClient.LiveCallEvent.CallCompleted -> {
                        val currentCallId = stateController.state.callId
                        val matchesActive = currentCallId == event.callId ||
                            (currentCallId == null && stateController.state.aiPickupRequested)
                        if (matchesActive) {
                            handleCallEnded(completedCallId = event.callId, reason = "remote_completed")
                        }
                    }
                }
            }
        }
    }

    private fun startTimerLoop() {
        if (timerJob?.isActive == true) return
        timerJob = serviceScope.launch {
            while (true) {
                delay(1000L)
                val updated = stateController.onTickSecond()
                if (updated.mode == OverlayMode.LIVE_EXPANDED || updated.mode == OverlayMode.LIVE_MINIMIZED) {
                    updateOverlayContent(updated)
                } else {
                    break
                }
            }
        }
    }

    private fun handleNudge(message: String) {
        val current = stateController.state
        val callId = current.callId
        val localTurn = TranscriptTurn(
            callId = callId ?: "pending",
            speaker = Speaker.USER,
            message = message
        )
        val updated = stateController.onTranscriptTurn(localTurn)
        updateOverlayContent(updated)
        updateOngoingNotification(
            title = "EchoAssist · ${updated.displayTitle}",
            text = updated.latestLine
        )

        val session = EchoLocalStore(applicationContext).loadSession()
        if (session != null && !session.isDemoMode && !callId.isNullOrBlank()) {
            serviceScope.launch(Dispatchers.IO) {
                supabaseClient.publishCallNudge(session, callId, message)
            }
        }
    }

    private fun handleTakeOver() {
        val updated = stateController.onTakeOver()
        updateOverlayContent(updated)
        updateOngoingNotification(
            title = "EchoAssist · You are Live",
            text = updated.latestLine
        )

        val store = EchoLocalStore(applicationContext)
        val targetPhone = store.loadProfile()?.phone.orEmpty()
        val callId = updated.callId
        val canUseMic = LiveAudioBridge.hasRecordAudioPermission(this) || !liveAudioBridge.isServerConfigured
        if (!callId.isNullOrBlank() && canUseMic) {
            val started = liveAudioBridge.takeOver(callId)
            val audioLive = liveAudioBridge.state.value.isConnected || liveAudioBridge.state.value.isDemo
            if (!started && targetPhone.isNotBlank()) {
                serviceScope.launch(Dispatchers.IO) {
                    voiceServerClient.requestTakeover(callId, targetPhone)
                }
            } else if (started && !audioLive && liveAudioBridge.isServerConfigured && targetPhone.isNotBlank()) {
                serviceScope.launch(Dispatchers.IO) {
                    voiceServerClient.requestTakeover(callId, targetPhone)
                }
            }
        }

        // Open MainActivity if mic permission still needs user approval so the prompt appears cleanly.
        if (!canUseMic) {
            val openIntent = Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                if (!callId.isNullOrBlank()) {
                    putExtra(EXTRA_OPEN_LIVE_CALL_ID, callId)
                }
            }
            runCatching { startActivity(openIntent) }
        }
    }

    private fun handleCallEnded(completedCallId: String? = null, reason: String) {
        if (reason == "user_ended") {
            liveAudioBridge.endCall()
        } else {
            liveAudioBridge.release(restoreEndedState = true)
        }
        val ended = stateController.onCallEnded(completedCallId, reason)
        val summaryCallId = ended.summaryReadyCallId
        postSummaryReadyNotification(
            callId = summaryCallId,
            callerLabel = ended.displayTitle
        )
        shutdownCleanly()
    }

    private fun renderCurrentOverlay() {
        val state = stateController.state
        if (!CallRoleHelper.canDrawOverlays(this)) return
        val wm = windowManager ?: getSystemService(WindowManager::class.java)?.also { windowManager = it } ?: return

        if (state.mode == OverlayMode.HIDDEN || state.mode == OverlayMode.ENDED) {
            removeOverlay()
            return
        }

        if (renderedMode == state.mode && overlayView != null) {
            updateOverlayContent(state)
            return
        }

        removeOverlay()

        @Suppress("DEPRECATION")
        val flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN

        when (state.mode) {
            OverlayMode.LIVE_EXPANDED -> {
                val marginH = OverlayViewFactory.dp(this, 14)
                val screenW = resources.displayMetrics.widthPixels
                val width = (screenW - marginH * 2).coerceAtMost(OverlayViewFactory.dp(this, 420))
                val card = OverlayViewFactory.buildLiveExpandedCard(
                    context = this,
                    state = state,
                    onNudge = ::handleNudge,
                    onTakeOver = ::handleTakeOver,
                    onEnd = { handleCallEnded(reason = "user_ended") },
                    onMinimize = {
                        stateController.onMinimize()
                        renderCurrentOverlay()
                    },
                    onToggleAudioRoute = { liveAudioBridge.cycleAudioRoute() },
                    onToggleMicMute = { liveAudioBridge.toggleMicMute() }
                )
                val params = WindowManager.LayoutParams(
                    width,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    flags,
                    PixelFormat.TRANSLUCENT
                ).apply {
                    gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                    y = OverlayViewFactory.dp(this@LiveCallOverlayService, 92)
                }
                OverlayViewFactory.attachVerticalDrag(card, wm, params, allowHorizontal = false, invertVertical = true)
                attachView(wm, card, params, OverlayMode.LIVE_EXPANDED)
            }
            OverlayMode.LIVE_MINIMIZED -> {
                val bubble = OverlayViewFactory.buildLiveMinimizedBubble(
                    context = this,
                    state = state,
                    onExpand = {
                        stateController.onExpand()
                        renderCurrentOverlay()
                    }
                )
                val params = WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    flags,
                    PixelFormat.TRANSLUCENT
                ).apply {
                    gravity = Gravity.END or Gravity.TOP
                    x = OverlayViewFactory.dp(this@LiveCallOverlayService, 14)
                    y = OverlayViewFactory.dp(this@LiveCallOverlayService, 180)
                }
                OverlayViewFactory.attachVerticalDrag(
                    view = bubble,
                    windowManager = wm,
                    params = params,
                    allowHorizontal = true,
                    onTap = {
                        stateController.onExpand()
                        renderCurrentOverlay()
                    }
                )
                attachView(wm, bubble, params, OverlayMode.LIVE_MINIMIZED)
            }
            else -> Unit
        }
    }

    private fun attachView(
        wm: WindowManager,
        view: View,
        params: WindowManager.LayoutParams,
        mode: OverlayMode
    ) {
        layoutParams = params
        overlayView = view
        renderedMode = mode
        runCatching { wm.addView(view, params) }
            .onFailure { Log.w(TAG, "Failed to attach live call overlay: ${it.message}") }
    }

    private fun updateOverlayContent(state: OverlayState) {
        val view = overlayView ?: return
        when (renderedMode) {
            OverlayMode.LIVE_EXPANDED -> OverlayViewFactory.updateLiveExpandedCard(this, view, state)
            OverlayMode.LIVE_MINIMIZED -> OverlayViewFactory.updateMinimizedBubble(view, state)
            else -> Unit
        }
    }

    private fun removeOverlay() {
        val view = overlayView ?: return
        runCatching { windowManager?.removeViewImmediate(view) }
        overlayView = null
        layoutParams = null
        renderedMode = OverlayMode.HIDDEN
    }

    private fun registerCallStateGuard() {
        unregisterCallStateGuard()
        val tm = getSystemService(TelephonyManager::class.java) ?: return
        telephonyManager = tm

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val cb = @RequiresApi(Build.VERSION_CODES.S)
            object : TelephonyCallback(), TelephonyCallback.CallStateListener {
                override fun onCallStateChanged(state: Int) {
                    handleTelephonyState(state)
                }
            }
            telephonyCallback = cb
            runCatching { tm.registerTelephonyCallback(mainExecutor, cb) }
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
        if (next.mode == OverlayMode.HIDDEN && !next.aiPickupRequested) {
            Log.d(TAG, "Stopping watcher because user answered normally (${next.lastEndReason})")
            shutdownCleanly()
        }
    }

    private fun unregisterCallStateGuard() {
        val tm = telephonyManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val cb = telephonyCallback as? TelephonyCallback
            if (cb != null) runCatching { tm.unregisterTelephonyCallback(cb) }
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

    private fun promoteToForeground(title: String, text: String) {
        val notification = buildOngoingNotification(title, text)
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    LIVE_NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                )
            } else {
                startForeground(LIVE_NOTIFICATION_ID, notification)
            }
        }.onFailure { err ->
            Log.w(TAG, "startForeground failed: ${err.message}")
        }
    }

    private fun updateOngoingNotification(title: String, text: String) {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        runCatching { nm.notify(LIVE_NOTIFICATION_ID, buildOngoingNotification(title, text)) }
    }

    private fun buildOngoingNotification(title: String, text: String): Notification {
        val callId = stateController.state.callId
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            if (!callId.isNullOrBlank()) putExtra(EXTRA_OPEN_LIVE_CALL_ID, callId)
        }
        val openPending = PendingIntent.getActivity(
            this,
            101,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val takeOverIntent = Intent(this, LiveCallOverlayService::class.java).apply {
            action = ACTION_TAKE_OVER
        }
        val takeOverPending = PendingIntent.getService(
            this,
            102,
            takeOverIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_LIVE_CALL)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(text.ifBlank { "EchoAssist is handling this call" })
            .setStyle(NotificationCompat.BigTextStyle().bigText(text.ifBlank { "EchoAssist is handling this call" }))
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setContentIntent(openPending)
            .addAction(0, "Open", openPending)
            .addAction(0, "Take Over", takeOverPending)
            .build()
    }

    private fun postSummaryReadyNotification(callId: String?, callerLabel: String) {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        val detailIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            if (!callId.isNullOrBlank()) putExtra(EXTRA_OPEN_CALL_DETAIL_ID, callId)
        }
        val detailPending = PendingIntent.getActivity(
            this,
            201,
            detailIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(this, CHANNEL_SUMMARY)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Call Summary Ready")
            .setContentText("EchoAssist wrapped up with $callerLabel. Tap to read the summary.")
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(detailPending)
            .build()
        runCatching { nm.notify(SUMMARY_NOTIFICATION_ID, notification) }
    }

    private fun ensureNotificationChannels() {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        val liveChannel = NotificationChannel(
            CHANNEL_LIVE_CALL,
            "Live AI Call Transcript",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Shows the live transcript and Take Over controls while EchoAssist answers a call."
        }
        val summaryChannel = NotificationChannel(
            CHANNEL_SUMMARY,
            "Call Summaries",
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = "Alerts you when an AI call summary and recording are ready."
        }
        nm.createNotificationChannel(liveChannel)
        nm.createNotificationChannel(summaryChannel)
    }

    private fun shutdownCleanly() {
        watchTimeoutJob?.cancel()
        realtimeJob?.cancel()
        timerJob?.cancel()
        if (::liveAudioBridge.isInitialized) liveAudioBridge.release()
        unregisterCallStateGuard()
        removeOverlay()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        watchTimeoutJob?.cancel()
        realtimeJob?.cancel()
        timerJob?.cancel()
        if (::liveAudioBridge.isInitialized) liveAudioBridge.release()
        unregisterCallStateGuard()
        removeOverlay()
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "LiveCallOverlay"
        private const val WATCH_WINDOW_MS = 60_000L
        private const val LIVE_NOTIFICATION_ID = 4101
        private const val SUMMARY_NOTIFICATION_ID = 4102
        const val CHANNEL_LIVE_CALL = "echoassist_live_call"
        const val CHANNEL_SUMMARY = "echoassist_summary"

        const val ACTION_WATCH_INCOMING = "com.example.echoassist.ACTION_WATCH_INCOMING"
        const val ACTION_START_AI_LIVE = "com.example.echoassist.ACTION_START_AI_LIVE"
        const val ACTION_TAKE_OVER = "com.example.echoassist.ACTION_TAKE_OVER"
        const val ACTION_END_CALL = "com.example.echoassist.ACTION_END_CALL"
        const val ACTION_MINIMIZE = "com.example.echoassist.ACTION_MINIMIZE"
        const val ACTION_EXPAND = "com.example.echoassist.ACTION_EXPAND"
        const val ACTION_STOP = "com.example.echoassist.ACTION_STOP"

        const val EXTRA_CALLER_NUMBER = "extra_caller_number"
        const val EXTRA_CALLER_NAME = "extra_caller_name"
        const val EXTRA_CONTEXT_TAG = "extra_context_tag"
        const val EXTRA_CALL_ID = "extra_call_id"
        const val EXTRA_OPEN_CALL_DETAIL_ID = "extra_open_call_detail_id"
        const val EXTRA_OPEN_LIVE_CALL_ID = "extra_open_live_call_id"

        fun startIncomingWatcher(
            context: Context,
            callerNumber: String,
            callerName: String? = null,
            contextTag: String = "Unknown Caller",
            callId: String? = null
        ) {
            val intent = Intent(context, LiveCallOverlayService::class.java).apply {
                action = ACTION_WATCH_INCOMING
                putExtra(EXTRA_CALLER_NUMBER, callerNumber)
                putExtra(EXTRA_CALLER_NAME, callerName)
                putExtra(EXTRA_CONTEXT_TAG, contextTag)
                putExtra(EXTRA_CALL_ID, callId)
            }
            runCatching { ContextCompat.startForegroundService(context, intent) }
                .onFailure { Log.w(TAG, "Unable to start watcher FGS: ${it.message}") }
        }

        fun startAiLiveMode(
            context: Context,
            callerNumber: String,
            callerName: String? = null,
            callId: String? = null
        ) {
            val intent = Intent(context, LiveCallOverlayService::class.java).apply {
                action = ACTION_START_AI_LIVE
                putExtra(EXTRA_CALLER_NUMBER, callerNumber)
                putExtra(EXTRA_CALLER_NAME, callerName)
                putExtra(EXTRA_CALL_ID, callId)
            }
            runCatching { ContextCompat.startForegroundService(context, intent) }
                .onFailure { Log.w(TAG, "Unable to start live overlay FGS: ${it.message}") }
        }
    }
}
