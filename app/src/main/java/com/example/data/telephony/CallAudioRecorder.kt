package com.example.data.telephony

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaRecorder
import android.os.Build
import androidx.core.content.ContextCompat
import java.io.File

/**
 * Real local audio recorder for live/simulated calls.
 * Stores AAC (.m4a) recordings in app-private storage (zero broad storage permissions needed).
 */
class CallAudioRecorder(private val context: Context) {
    private var recorder: MediaRecorder? = null
    private var currentFile: File? = null

    val isRecording: Boolean
        get() = recorder != null

    fun hasPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    fun startRecording(callId: String): File? {
        if (!hasPermission()) return null
        stopRecording()
        return runCatching {
            val dir = File(context.filesDir, "recordings").apply { mkdirs() }
            val safeId = callId.replace(Regex("[^a-zA-Z0-9_-]"), "_")
            val file = File(dir, "$safeId.m4a")
            val mediaRecorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                MediaRecorder(context)
            } else {
                @Suppress("DEPRECATION")
                MediaRecorder()
            }
            mediaRecorder.apply {
                setAudioSource(MediaRecorder.AudioSource.MIC)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                setAudioSamplingRate(16_000)
                setAudioEncodingBitRate(64_000)
                setOutputFile(file.absolutePath)
                prepare()
                start()
            }
            recorder = mediaRecorder
            currentFile = file
            file
        }.onFailure {
            runCatching { recorder?.release() }
            recorder = null
            currentFile = null
        }.getOrNull()
    }

    fun stopRecording(): File? {
        val rec = recorder ?: return null
        val file = currentFile
        recorder = null
        currentFile = null
        val stoppedOk = runCatching {
            rec.stop()
            true
        }.getOrDefault(false)
        runCatching { rec.reset() }
        runCatching { rec.release() }
        if (!stoppedOk && file != null && file.length() == 0L) {
            runCatching { file.delete() }
            return null
        }
        return file?.takeIf { it.exists() && it.length() > 0L }
    }
}
