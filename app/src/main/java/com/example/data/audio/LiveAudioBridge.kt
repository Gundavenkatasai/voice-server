package com.example.data.audio

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import com.example.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

enum class LiveAudioMode {
    IDLE,
    CONNECTING,
    MONITOR,
    HUMAN,
    DEMO_MONITOR,
    DEMO_HUMAN,
    ENDED
}

enum class AudioOutputRoute(val label: String) {
    EARPIECE("Earpiece"),
    SPEAKER("Speaker"),
    MUTED("Muted");

    fun next(): AudioOutputRoute = when (this) {
        EARPIECE -> SPEAKER
        SPEAKER -> MUTED
        MUTED -> EARPIECE
    }
}

data class LiveAudioState(
    val mode: LiveAudioMode = LiveAudioMode.IDLE,
    val callId: String? = null,
    val outputRoute: AudioOutputRoute = AudioOutputRoute.SPEAKER,
    val isMicMuted: Boolean = true,
    val isConnected: Boolean = false,
    val statusNote: String? = null
) {
    val isHumanLive: Boolean
        get() = mode == LiveAudioMode.HUMAN || mode == LiveAudioMode.DEMO_HUMAN

    val isDemo: Boolean
        get() = mode == LiveAudioMode.DEMO_MONITOR || mode == LiveAudioMode.DEMO_HUMAN
}

/**
 * Bi-directional real-time audio bridge to `/voice-server` `wss://<host>/live-audio/<callId>`.
 *
 * - Monitor (Listen-In) mode: streams Caller + AI 16kHz mono PCM to AudioTrack; mic stays OFF.
 * - 0-Second Instant Take Over: sends `{"type":"takeover"}` and streams 20ms (640-byte) mic PCM
 *   frames with hardware AcousticEchoCanceler + NoiseSuppressor straight into the active call.
 * - Demo Mode: when VOICE_SERVER_URL is absent, toggles mock monitor/human audio states cleanly.
 * - Guaranteed cleanup: releases AudioRecord, AudioTrack, AEC, NS, WS, and restores MODE_NORMAL.
 */
class LiveAudioBridge(
    private val context: Context,
    private val voiceServerBaseUrl: String = BuildConfig.VOICE_SERVER_URL.trim().removeSuffix("/")
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val audioManager: AudioManager? = context.getSystemService(AudioManager::class.java)
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS) // Keep WS open indefinitely during a live call
        .pingInterval(20, TimeUnit.SECONDS)
        .build()

    private val _state = MutableStateFlow(LiveAudioState())
    val state: StateFlow<LiveAudioState> = _state.asStateFlow()

    @Volatile
    private var webSocket: WebSocket? = null
    @Volatile
    private var audioTrack: AudioTrack? = null
    @Volatile
    private var audioRecord: AudioRecord? = null
    @Volatile
    private var echoCanceler: AcousticEchoCanceler? = null
    @Volatile
    private var noiseSuppressor: NoiseSuppressor? = null
    @Volatile
    private var captureJob: Job? = null
    @Volatile
    private var previousAudioMode: Int? = null
    @Volatile
    private var activeCallId: String? = null
    @Volatile
    private var pendingTakeoverOnOpen = false

    val isServerConfigured: Boolean
        get() = buildLiveAudioWsUrl(voiceServerBaseUrl, "test") != null

    fun connectMonitor(callId: String) {
        val cleanId = callId.trim()
        if (cleanId.isEmpty()) return
        if (activeCallId == cleanId && (_state.value.isConnected || _state.value.isDemo)) {
            return
        }
        release(restoreEndedState = false)
        activeCallId = cleanId
        pendingTakeoverOnOpen = false

        val wsUrl = buildLiveAudioWsUrl(voiceServerBaseUrl, cleanId)
        if (wsUrl == null) {
            _state.value = LiveAudioState(
                mode = LiveAudioMode.DEMO_MONITOR,
                callId = cleanId,
                outputRoute = AudioOutputRoute.SPEAKER,
                isMicMuted = true,
                isConnected = false,
                statusNote = "Listening preview (Demo Mode)"
            )
            return
        }

        _state.value = LiveAudioState(
            mode = LiveAudioMode.CONNECTING,
            callId = cleanId,
            outputRoute = AudioOutputRoute.SPEAKER,
            isMicMuted = true,
            isConnected = false,
            statusNote = "Connecting live audio…"
        )
        setupAudioTrackAndRouting(AudioOutputRoute.SPEAKER)

        val request = Request.Builder().url(wsUrl).build()
        webSocket = httpClient.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(ws: WebSocket, response: Response) {
                Log.d(TAG, "LiveAudioBridge connected for callId=$cleanId")
                _state.update {
                    it.copy(
                        isConnected = true,
                        mode = if (pendingTakeoverOnOpen) LiveAudioMode.HUMAN else LiveAudioMode.MONITOR,
                        statusNote = if (pendingTakeoverOnOpen) "You are Live" else "Listening live (mic muted)"
                    )
                }
                if (pendingTakeoverOnOpen) {
                    pendingTakeoverOnOpen = false
                    sendJsonControl(ws, "takeover")
                    startMicCaptureLoop(ws)
                }
            }

            override fun onMessage(ws: WebSocket, text: String) {
                handleStatusFrame(text, ws)
            }

            override fun onMessage(ws: WebSocket, bytes: ByteString) {
                if (_state.value.outputRoute == AudioOutputRoute.MUTED) return
                val track = audioTrack ?: return
                val pcm = bytes.toByteArray()
                if (pcm.isNotEmpty()) {
                    runCatching {
                        track.write(pcm, 0, pcm.size, AudioTrack.WRITE_BLOCKING)
                    }
                }
            }

            override fun onClosing(ws: WebSocket, code: Int, reason: String) {
                ws.close(1000, reason)
            }

            override fun onClosed(ws: WebSocket, code: Int, reason: String) {
                if (webSocket === ws) {
                    release(restoreEndedState = true, note = "Audio session closed")
                }
            }

            override fun onFailure(ws: WebSocket, t: Throwable, response: Response?) {
                if (webSocket === ws) {
                    Log.w(TAG, "LiveAudioBridge WS failure: ${t.message}")
                    release(restoreEndedState = true, note = "Audio link unavailable — transcript continues")
                }
            }
        })
    }

    private fun handleStatusFrame(text: String, ws: WebSocket) {
        val obj = runCatching { JSONObject(text) }.getOrNull() ?: return
        if (obj.optString("type") != "status") return
        when (obj.optString("mode")) {
            "monitor" -> _state.update {
                it.copy(
                    mode = LiveAudioMode.MONITOR,
                    isMicMuted = true,
                    statusNote = "Listening live (mic muted)"
                )
            }
            "human" -> {
                _state.update {
                    it.copy(
                        mode = LiveAudioMode.HUMAN,
                        isMicMuted = false,
                        statusNote = "You are Live"
                    )
                }
                if (captureJob?.isActive != true) {
                    startMicCaptureLoop(ws)
                }
            }
            "ended", "not_found" -> {
                release(
                    restoreEndedState = true,
                    note = if (obj.optString("mode") == "not_found") "Waiting for live audio…" else "Call ended"
                )
            }
        }
    }

    /**
     * Switches immediately from Monitor (muted) to 0-second Human Take Over.
     * Requires RECORD_AUDIO permission to be granted for real mic streaming.
     */
    fun takeOver(callId: String? = activeCallId): Boolean {
        val targetId = callId?.takeIf { it.isNotBlank() } ?: activeCallId
        if (!targetId.isNullOrBlank() && activeCallId == null) {
            connectMonitor(targetId)
        }
        val current = _state.value
        if (current.isDemo || !isServerConfigured) {
            _state.update {
                it.copy(
                    mode = LiveAudioMode.DEMO_HUMAN,
                    callId = targetId,
                    isMicMuted = false,
                    statusNote = "You are Live (Demo Mode)"
                )
            }
            return true
        }

        if (!hasRecordAudioPermission(context)) {
            _state.update {
                it.copy(statusNote = "Allow Microphone to speak directly to the caller.")
            }
            return false
        }

        val ws = webSocket
        if (ws == null) {
            if (!targetId.isNullOrBlank()) {
                pendingTakeoverOnOpen = true
                connectMonitor(targetId)
                return true
            }
            return false
        }

        if (!current.isConnected) {
            pendingTakeoverOnOpen = true
            return true
        }

        sendJsonControl(ws, "takeover")
        _state.update {
            it.copy(
                mode = LiveAudioMode.HUMAN,
                isMicMuted = false,
                statusNote = "You are Live"
            )
        }
        startMicCaptureLoop(ws)
        return true
    }

    fun setAudioRoute(route: AudioOutputRoute) {
        _state.update { it.copy(outputRoute = route) }
        applyAudioRouting(route)
    }

    fun cycleAudioRoute(): AudioOutputRoute {
        val next = _state.value.outputRoute.next()
        setAudioRoute(next)
        return next
    }

    fun toggleMicMute(): Boolean {
        val current = _state.value
        if (!current.isHumanLive) return current.isMicMuted
        val nextMuted = !current.isMicMuted
        _state.update {
            it.copy(
                isMicMuted = nextMuted,
                statusNote = if (nextMuted) "Mic muted" else "You are Live"
            )
        }
        return nextMuted
    }

    fun endCall() {
        val ws = webSocket
        if (ws != null) {
            sendJsonControl(ws, "end_call")
        }
        release(restoreEndedState = true, note = "Call ended")
    }

    fun release(restoreEndedState: Boolean = false, note: String? = null) {
        pendingTakeoverOnOpen = false
        captureJob?.cancel()
        captureJob = null

        stopAndReleaseAudioRecord()
        stopAndReleaseAudioTrack()
        restoreAudioManagerMode()

        val ws = webSocket
        webSocket = null
        if (ws != null) {
            runCatching { ws.close(1000, "bridge_closed") }
        }
        activeCallId = null

        if (restoreEndedState) {
            _state.value = LiveAudioState(
                mode = LiveAudioMode.ENDED,
                callId = null,
                outputRoute = _state.value.outputRoute,
                isMicMuted = true,
                isConnected = false,
                statusNote = note
            )
        } else {
            _state.value = LiveAudioState()
        }
    }

    private fun sendJsonControl(ws: WebSocket, type: String) {
        val payload = JSONObject().put("type", type).toString()
        runCatching { ws.send(payload) }
    }

    private fun setupAudioTrackAndRouting(route: AudioOutputRoute) {
        val am = audioManager
        if (am != null) {
            if (previousAudioMode == null) {
                previousAudioMode = am.mode
            }
            runCatching { am.mode = AudioManager.MODE_IN_COMMUNICATION }
            applyAudioRouting(route)
        }
        if (audioTrack != null) return

        val minBuf = AudioTrack.getMinBufferSize(
            SAMPLE_RATE_HZ,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(FRAME_BYTES_20MS * 4)

        runCatching {
            val track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(SAMPLE_RATE_HZ)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(minBuf)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
            track.play()
            audioTrack = track
        }.onFailure { err ->
            Log.w(TAG, "AudioTrack init failed: ${err.message}")
        }
    }

    @SuppressLint("MissingPermission")
    private fun startMicCaptureLoop(ws: WebSocket) {
        if (captureJob?.isActive == true) return
        if (!hasRecordAudioPermission(context)) return

        captureJob = scope.launch {
            val minBuf = AudioRecord.getMinBufferSize(
                SAMPLE_RATE_HZ,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(FRAME_BYTES_20MS * 4)

            val recorder = runCatching {
                AudioRecord(
                    MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                    SAMPLE_RATE_HZ,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minBuf
                )
            }.getOrNull()

            if (recorder == null || recorder.state != AudioRecord.STATE_INITIALIZED) {
                runCatching { recorder?.release() }
                _state.update { it.copy(statusNote = "Microphone unavailable on this device") }
                return@launch
            }

            audioRecord = recorder
            val sessionId = recorder.audioSessionId
            if (AcousticEchoCanceler.isAvailable()) {
                runCatching {
                    echoCanceler = AcousticEchoCanceler.create(sessionId)?.apply { enabled = true }
                }
            }
            if (NoiseSuppressor.isAvailable()) {
                runCatching {
                    noiseSuppressor = NoiseSuppressor.create(sessionId)?.apply { enabled = true }
                }
            }

            val frame = ByteArray(FRAME_BYTES_20MS)
            try {
                recorder.startRecording()
                while (isActive && webSocket === ws && _state.value.mode == LiveAudioMode.HUMAN) {
                    val read = recorder.read(frame, 0, frame.size)
                    if (read > 0 && !_state.value.isMicMuted) {
                        val bytes = frame.toByteString(0, read)
                        if (!ws.send(bytes)) break
                    }
                }
            } catch (err: Exception) {
                Log.w(TAG, "Mic capture stopped: ${err.message}")
            } finally {
                stopAndReleaseAudioRecord()
            }
        }
    }

    private fun applyAudioRouting(route: AudioOutputRoute) {
        val am = audioManager ?: return
        runCatching {
            val useSpeaker = route == AudioOutputRoute.SPEAKER
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val targetType = if (useSpeaker) {
                    AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
                } else {
                    AudioDeviceInfo.TYPE_BUILTIN_EARPIECE
                }
                val device = am.availableCommunicationDevices.firstOrNull { it.type == targetType }
                if (device != null) {
                    am.setCommunicationDevice(device)
                }
            } else {
                @Suppress("DEPRECATION")
                am.isSpeakerphoneOn = useSpeaker
            }
        }
    }

    private fun stopAndReleaseAudioTrack() {
        val track = audioTrack
        audioTrack = null
        if (track != null) {
            runCatching { track.pause() }
            runCatching { track.flush() }
            runCatching { track.stop() }
            runCatching { track.release() }
        }
    }

    private fun stopAndReleaseAudioRecord() {
        val aec = echoCanceler
        echoCanceler = null
        if (aec != null) {
            runCatching { aec.enabled = false }
            runCatching { aec.release() }
        }
        val ns = noiseSuppressor
        noiseSuppressor = null
        if (ns != null) {
            runCatching { ns.enabled = false }
            runCatching { ns.release() }
        }
        val recorder = audioRecord
        audioRecord = null
        if (recorder != null) {
            runCatching { recorder.stop() }
            runCatching { recorder.release() }
        }
    }

    private fun restoreAudioManagerMode() {
        val am = audioManager ?: return
        val prev = previousAudioMode ?: return
        previousAudioMode = null
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                am.clearCommunicationDevice()
            } else {
                @Suppress("DEPRECATION")
                am.isSpeakerphoneOn = false
            }
            am.mode = prev.takeIf { it == AudioManager.MODE_NORMAL } ?: AudioManager.MODE_NORMAL
        }
    }

    companion object {
        private const val TAG = "LiveAudioBridge"
        const val SAMPLE_RATE_HZ = 16_000
        const val FRAME_BYTES_20MS = 640 // 16kHz * 0.02s * 2 bytes/sample

        fun hasRecordAudioPermission(context: Context): Boolean =
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED

        fun buildLiveAudioWsUrl(voiceServerBaseUrl: String, callId: String): String? {
            val cleanBase = voiceServerBaseUrl.trim().removeSuffix("/")
            val cleanCallId = callId.trim()
            if (cleanBase.isEmpty() || cleanCallId.isEmpty() || cleanBase.contains("YOUR_")) return null
            val wsBase = when {
                cleanBase.startsWith("https://", ignoreCase = true) ->
                    "wss://" + cleanBase.substring(8)
                cleanBase.startsWith("http://", ignoreCase = true) ->
                    "ws://" + cleanBase.substring(7)
                cleanBase.startsWith("wss://", ignoreCase = true) ||
                    cleanBase.startsWith("ws://", ignoreCase = true) -> cleanBase
                else -> return null
            }
            val encodedId = URLEncoder.encode(cleanCallId, "UTF-8").replace("+", "%20")
            return "$wsBase/live-audio/$encodedId"
        }
    }
}
