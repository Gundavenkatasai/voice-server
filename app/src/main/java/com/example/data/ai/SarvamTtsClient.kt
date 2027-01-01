package com.example.data.ai

import android.content.Context
import android.util.Base64
import com.example.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.ConnectionPool
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.util.LinkedHashMap
import java.util.concurrent.TimeUnit

/**
 * Low-latency OkHttp client for Sarvam AI Text-to-Speech (bulbul:v3).
 * - Uses HTTP streaming (`/text-to-speech/stream`, raw `linear16` 24kHz PCM) so playback starts
 *   as soon as the first audio chunks arrive instead of waiting for full WAV synthesis.
 * - Tunes `pace` and `temperature` for warm, human Telugu, Hindi, and Indian English prosody.
 * - Caches repeated phrases (greetings/previews/nudges) for instant 0ms replay.
 * Reads BuildConfig.SARVAM_API_KEY strictly from Secrets/.env (never hardcoded).
 */
class SarvamTtsClient(
    private val apiKey: String = BuildConfig.SARVAM_API_KEY.trim()
) {
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    private val httpClient = OkHttpClient.Builder()
        .connectionPool(ConnectionPool(4, 5, TimeUnit.MINUTES))
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(10, TimeUnit.SECONDS)
        .build()

    // Small bounded LRU cache of synthesized WAV files for instant replay
    private val wavCache = object : LinkedHashMap<String, File>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, File>?): Boolean = size > 12
    }

    val isConfigured: Boolean
        get() = apiKey.isNotEmpty() && !apiKey.contains("YOUR_")

    fun mapSpeaker(voiceId: String): String = when (voiceId.lowercase()) {
        "kavitha" -> "priya"
        "shubh" -> "shubh"
        "pooja" -> "ishita"
        "rohan" -> "ratan"
        else -> "priya"
    }

    fun normalizeLanguage(languageCode: String, text: String = ""): String = when {
        text.any { it in '\u0C00'..'\u0C7F' } -> "te-IN"
        text.any { it in '\u0900'..'\u097F' } -> "hi-IN"
        languageCode.startsWith("te", true) -> "te-IN"
        languageCode.startsWith("hi", true) -> "hi-IN"
        else -> "en-IN"
    }

    fun sanitizeForSpeech(text: String): String = text
        .replace(Regex("<think>[\\s\\S]*?</think>", RegexOption.IGNORE_CASE), "")
        .replace(Regex("[—–]+"), ", ")
        .replace(Regex("[*_~`#>\\[\\]()•·]+"), " ")
        .replace(Regex("\\s+([,?!.])"), "$1")
        .replace(Regex("\\s+"), " ")
        .trim()
        .take(2400)

    /**
     * Streams raw 16-bit signed LE mono PCM bytes from Sarvam's low-latency HTTP stream endpoint.
     * Guarantees every chunk passed to [onPcmChunk] has an even byte count (sample-aligned)
     * and strips any accidental leading RIFF/WAV header.
     */
    suspend fun streamRawPcm(
        text: String,
        languageCode: String,
        voiceId: String,
        sampleRate: Int = DEFAULT_SAMPLE_RATE,
        pace: Double = DEFAULT_PACE,
        temperature: Double = DEFAULT_TEMPERATURE,
        isCancelled: () -> Boolean = { false },
        onPcmChunk: (ByteArray) -> Unit
    ): Result<Int> = withContext(Dispatchers.IO) {
        if (!isConfigured) {
            return@withContext Result.failure(IllegalStateException("SARVAM_API_KEY not configured"))
        }
        val cleanText = sanitizeForSpeech(text)
        if (cleanText.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Empty TTS text"))
        }
        val lang = normalizeLanguage(languageCode, cleanText)
        val speaker = mapSpeaker(voiceId)

        runCatching {
            val payload = JSONObject().apply {
                put("text", cleanText)
                put("target_language_code", lang)
                put("model", MODEL_ID)
                put("speaker", speaker)
                put("output_audio_codec", "linear16")
                put("speech_sample_rate", sampleRate)
                put("pace", pace)
                put("temperature", temperature)
            }.toString()

            val request = Request.Builder()
                .url(STREAM_ENDPOINT)
                .addHeader("api-subscription-key", apiKey)
                .addHeader("Content-Type", "application/json")
                .post(payload.toRequestBody(jsonMediaType))
                .build()

            httpClient.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) {
                    val err = resp.body?.string().orEmpty().take(200)
                    throw IllegalStateException("Sarvam TTS stream HTTP ${resp.code}: $err")
                }
                val input = resp.body?.byteStream()
                    ?: throw IllegalStateException("Sarvam TTS stream body is empty")

                val readBuf = ByteArray(4096)
                var headerBuf = ByteArray(0)
                var headerChecked = false
                var leftoverByte: Byte? = null
                var totalBytes = 0

                while (!isCancelled()) {
                    val read = input.read(readBuf)
                    if (read <= 0) break

                    var chunk = readBuf.copyOf(read)
                    if (!headerChecked) {
                        headerBuf += chunk
                        if (headerBuf.size < 44) {
                            // If header starts with RIFF, keep collecting up to 44 bytes
                            val maybeRiff = headerBuf.size < 4 ||
                                String(headerBuf, 0, 4, Charsets.US_ASCII) == "RIFF"
                            if (maybeRiff) continue
                        }
                        chunk = if (headerBuf.size >= 44 &&
                            String(headerBuf, 0, 4, Charsets.US_ASCII) == "RIFF" &&
                            String(headerBuf, 8, 4, Charsets.US_ASCII) == "WAVE"
                        ) {
                            headerBuf.copyOfRange(44, headerBuf.size)
                        } else {
                            headerBuf
                        }
                        headerBuf = ByteArray(0)
                        headerChecked = true
                    }

                    val leftover = leftoverByte
                    val combined = if (leftover != null) {
                        ByteArray(chunk.size + 1).apply {
                            this[0] = leftover
                            System.arraycopy(chunk, 0, this, 1, chunk.size)
                        }
                    } else {
                        chunk
                    }

                    val usable = combined.size - (combined.size % 2)
                    leftoverByte = if (combined.size % 2 == 1) combined[combined.size - 1] else null

                    if (usable > 0 && !isCancelled()) {
                        val aligned = if (usable == combined.size) combined else combined.copyOf(usable)
                        onPcmChunk(aligned)
                        totalBytes += usable
                    }
                }
                if (totalBytes == 0 && !isCancelled()) {
                    throw IllegalStateException("Sarvam TTS stream returned zero PCM bytes")
                }
                totalBytes
            }
        }
    }

    suspend fun synthesizeToWav(
        context: Context,
        text: String,
        languageCode: String,
        voiceId: String,
        sampleRate: Int = DEFAULT_SAMPLE_RATE,
        pace: Double = DEFAULT_PACE,
        temperature: Double = DEFAULT_TEMPERATURE
    ): Result<File> = withContext(Dispatchers.IO) {
        if (!isConfigured) {
            return@withContext Result.failure(IllegalStateException("SARVAM_API_KEY not configured"))
        }
        val cleanText = sanitizeForSpeech(text)
        if (cleanText.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Empty TTS text"))
        }
        val lang = normalizeLanguage(languageCode, cleanText)
        val speaker = mapSpeaker(voiceId)
        val cacheKey = "$lang|$speaker|$sampleRate|$cleanText"

        synchronized(wavCache) {
            wavCache[cacheKey]?.takeIf { it.exists() && it.length() > 44L }?.let { cached ->
                return@withContext Result.success(cached)
            }
        }

        runCatching {
            val payload = JSONObject().apply {
                put("text", cleanText)
                put("language_code", lang)
                put("model", MODEL_ID)
                put("speaker", speaker)
                put("speech_sample_rate", sampleRate)
                put("pace", pace)
                put("temperature", temperature)
            }.toString()

            val request = Request.Builder()
                .url(ENDPOINT)
                .addHeader("api-subscription-key", apiKey)
                .addHeader("Content-Type", "application/json")
                .post(payload.toRequestBody(jsonMediaType))
                .build()

            httpClient.newCall(request).execute().use { resp ->
                val bodyStr = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw IllegalStateException("Sarvam TTS HTTP ${resp.code}: ${bodyStr.take(240)}")
                }
                val json = JSONObject(bodyStr)
                val audios = json.optJSONArray("audios")
                if (audios == null || audios.length() == 0) {
                    throw IllegalStateException("Sarvam TTS returned empty audios array")
                }
                val wavBytes = Base64.decode(audios.getString(0), Base64.DEFAULT)
                val cacheDir = File(context.cacheDir, "sarvam_tts").apply { mkdirs() }
                pruneOldCacheFiles(cacheDir)
                val outFile = File(cacheDir, "tts_${System.currentTimeMillis()}.wav")
                outFile.writeBytes(wavBytes)
                synchronized(wavCache) {
                    wavCache[cacheKey] = outFile
                }
                outFile
            }
        }
    }

    private fun pruneOldCacheFiles(cacheDir: File) {
        val files = cacheDir.listFiles()?.sortedByDescending { it.lastModified() } ?: return
        if (files.size > 15) {
            files.drop(15).forEach { runCatching { it.delete() } }
        }
    }

    companion object {
        private const val ENDPOINT = "https://api.sarvam.ai/text-to-speech"
        private const val STREAM_ENDPOINT = "https://api.sarvam.ai/text-to-speech/stream"
        private const val MODEL_ID = "bulbul:v3"
        const val DEFAULT_SAMPLE_RATE = 24000
        const val DEFAULT_PACE = 1.02
        const val DEFAULT_TEMPERATURE = 0.7
    }
}
