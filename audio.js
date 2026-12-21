/**
 * Pure audio & VAD helpers for Exotel 16-bit signed linear PCM streams (mono, little-endian).
 * Zero external dependencies so every helper is fast and unit-testable with `node --test`.
 */

const DEFAULT_SAMPLE_RATE = 8000;
const BYTES_PER_SAMPLE = 2;
const EXOTEL_CHUNK_ALIGNMENT = 320; // Exotel requires media payloads to be multiples of 320 bytes

/**
 * Calculates root-mean-square amplitude on the 16-bit signed PCM scale (0..32768).
 */
function pcmRms(pcmBuffer) {
  if (!pcmBuffer || pcmBuffer.length < BYTES_PER_SAMPLE) return 0;
  const sampleCount = Math.floor(pcmBuffer.length / BYTES_PER_SAMPLE);
  let sumSquares = 0;
  for (let i = 0; i < sampleCount; i++) {
    const sample = pcmBuffer.readInt16LE(i * BYTES_PER_SAMPLE);
    sumSquares += sample * sample;
  }
  return Math.sqrt(sumSquares / sampleCount);
}

/**
 * Computes duration in milliseconds for raw 16-bit mono PCM.
 */
function pcmDurationMs(byteLength, sampleRate = DEFAULT_SAMPLE_RATE) {
  if (!byteLength || byteLength <= 0 || !sampleRate) return 0;
  return (byteLength / (sampleRate * BYTES_PER_SAMPLE)) * 1000;
}

/**
 * Wraps raw 16-bit signed LE mono PCM bytes in a standard 44-byte RIFF/WAV header.
 */
function createWavBuffer(pcmBuffer, sampleRate = DEFAULT_SAMPLE_RATE, channels = 1) {
  const dataSize = pcmBuffer.length;
  const byteRate = sampleRate * channels * BYTES_PER_SAMPLE;
  const blockAlign = channels * BYTES_PER_SAMPLE;
  const header = Buffer.alloc(44);

  header.write("RIFF", 0);
  header.writeUInt32LE(36 + dataSize, 4);
  header.write("WAVE", 8);
  header.write("fmt ", 12);
  header.writeUInt32LE(16, 16); // PCM format chunk size
  header.writeUInt16LE(1, 20); // AudioFormat = 1 (PCM)
  header.writeUInt16LE(channels, 22);
  header.writeUInt32LE(sampleRate, 24);
  header.writeUInt32LE(byteRate, 28);
  header.writeUInt16LE(blockAlign, 32);
  header.writeUInt16LE(BYTES_PER_SAMPLE * 8, 34);
  header.write("data", 36);
  header.writeUInt32LE(dataSize, 40);

  return Buffer.concat([header, pcmBuffer], 44 + dataSize);
}

/**
 * Strips the RIFF/WAV container header and returns only the raw PCM payload.
 * Walks subchunks to find `data` safely even when extra metadata chunks exist.
 */
function stripWavHeader(wavBuffer) {
  if (!wavBuffer || wavBuffer.length < 44) return wavBuffer || Buffer.alloc(0);
  if (wavBuffer.toString("ascii", 0, 4) !== "RIFF" || wavBuffer.toString("ascii", 8, 12) !== "WAVE") {
    return wavBuffer;
  }

  let offset = 12;
  while (offset + 8 <= wavBuffer.length) {
    const chunkId = wavBuffer.toString("ascii", offset, offset + 4);
    const chunkSize = wavBuffer.readUInt32LE(offset + 4);
    if (chunkId === "data") {
      const start = offset + 8;
      const end = Math.min(wavBuffer.length, start + chunkSize);
      return wavBuffer.subarray(start, end);
    }
    // RIFF chunks are word-aligned (even byte lengths)
    offset += 8 + chunkSize + (chunkSize % 2);
  }
  return wavBuffer.subarray(44);
}

/**
 * Pads a PCM buffer with silence zeros so its length is a multiple of `alignment` bytes.
 */
function padPcmToMultiple(pcmBuffer, alignment = EXOTEL_CHUNK_ALIGNMENT) {
  if (!pcmBuffer || pcmBuffer.length === 0) return Buffer.alloc(0);
  const remainder = pcmBuffer.length % alignment;
  if (remainder === 0) return pcmBuffer;
  const padding = Buffer.alloc(alignment - remainder);
  return Buffer.concat([pcmBuffer, padding]);
}

/**
 * Picks the best BCP-47 language code for Sarvam TTS based on script in the reply text,
 * falling back to the detected/default language.
 */
function detectSpeechLanguage(text, fallback = "te-IN") {
  if (!text || typeof text !== "string") return fallback;
  if (/[\u0C00-\u0C7F]/.test(text)) return "te-IN"; // Telugu script
  if (/[\u0900-\u097F]/.test(text)) return "hi-IN"; // Devanagari / Hindi script
  if (/[\u0B80-\u0BFF]/.test(text)) return "ta-IN"; // Tamil script
  if (/[\u0C80-\u0CFF]/.test(text)) return "kn-IN"; // Kannada script
  if (/[A-Za-z]/.test(text)) return "en-IN";
  return fallback;
}

/**
 * Energy-based Voice Activity Detector with pre-roll buffering and silence hang-time.
 * Emits complete caller utterance PCM buffers when silence follows sufficient speech.
 */
class VadTurnDetector {
  constructor(options = {}) {
    this.sampleRate = Number(options.sampleRate || DEFAULT_SAMPLE_RATE);
    this.energyThreshold = Number(options.energyThreshold || 450);
    this.silenceMs = Number(options.silenceMs || 850);
    this.minSpeechMs = Number(options.minSpeechMs || 350);
    this.maxUtteranceMs = Number(options.maxUtteranceMs || 12000);
    this.preRollMs = Number(options.preRollMs || 240);
    this.reset();
  }

  reset() {
    this.preRollChunks = [];
    this.preRollMsTotal = 0;
    this.utteranceChunks = [];
    this.utteranceMs = 0;
    this.speechMs = 0;
    this.silenceRunMs = 0;
    this.inSpeech = false;
  }

  /**
   * Feeds a raw 16-bit mono PCM chunk.
   * Returns `{ speechStarted, utterance }` where `utterance` is a Buffer when a turn completes.
   */
  push(chunk) {
    if (!chunk || chunk.length < BYTES_PER_SAMPLE) {
      return { speechStarted: false, utterance: null, rms: 0 };
    }

    const durationMs = pcmDurationMs(chunk.length, this.sampleRate);
    const rms = pcmRms(chunk);
    const isVoice = rms >= this.energyThreshold;
    let speechStarted = false;

    if (!this.inSpeech) {
      if (isVoice) {
        this.inSpeech = true;
        speechStarted = true;
        // Include short pre-roll audio so the caller's first syllable is preserved
        this.utteranceChunks = [...this.preRollChunks, chunk];
        this.utteranceMs = this.preRollMsTotal + durationMs;
        this.speechMs = durationMs;
        this.silenceRunMs = 0;
        this.preRollChunks = [];
        this.preRollMsTotal = 0;
      } else {
        this.preRollChunks.push(chunk);
        this.preRollMsTotal += durationMs;
        while (this.preRollMsTotal > this.preRollMs && this.preRollChunks.length > 1) {
          const dropped = this.preRollChunks.shift();
          this.preRollMsTotal -= pcmDurationMs(dropped.length, this.sampleRate);
        }
      }
      return { speechStarted, utterance: null, rms };
    }

    // Currently inside an active speech utterance
    this.utteranceChunks.push(chunk);
    this.utteranceMs += durationMs;

    if (isVoice) {
      this.speechMs += durationMs;
      this.silenceRunMs = 0;
    } else {
      this.silenceRunMs += durationMs;
    }

    const reachedSilence = this.silenceRunMs >= this.silenceMs;
    const reachedMax = this.utteranceMs >= this.maxUtteranceMs;

    if (reachedSilence || reachedMax) {
      const completed = this.flush();
      return { speechStarted: false, utterance: completed, rms };
    }

    return { speechStarted: false, utterance: null, rms };
  }

  /**
   * Forces emission of buffered speech if it meets the minimum duration threshold.
   */
  flush() {
    const valid = this.inSpeech && this.speechMs >= this.minSpeechMs && this.utteranceChunks.length > 0;
    const result = valid ? Buffer.concat(this.utteranceChunks) : null;
    this.reset();
    return result;
  }
}

module.exports = {
  DEFAULT_SAMPLE_RATE,
  BYTES_PER_SAMPLE,
  EXOTEL_CHUNK_ALIGNMENT,
  pcmRms,
  pcmDurationMs,
  createWavBuffer,
  stripWavHeader,
  padPcmToMultiple,
  detectSpeechLanguage,
  VadTurnDetector,
};
