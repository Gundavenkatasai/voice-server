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

/**
 * Byte-alignment buffer for raw streamed 16-bit mono PCM chunks (e.g. from Sarvam HTTP stream).
 * TCP packets can split mid-sample (odd byte counts), which shifts 16-bit samples and turns
 * speech into robotic static. This aligner guarantees every emitted chunk is an exact multiple
 * of `alignment` bytes (320 bytes for Exotel) and safely strips an optional leading WAV header.
 */
class PcmFrameAligner {
  constructor(alignment = EXOTEL_CHUNK_ALIGNMENT) {
    this.alignment = Math.max(BYTES_PER_SAMPLE, alignment);
    this.pending = Buffer.alloc(0);
    this.checkedHeader = false;
  }

  push(chunk) {
    if (!chunk || chunk.length === 0) return [];
    let combined = this.pending.length > 0 ? Buffer.concat([this.pending, chunk]) : chunk;

    if (!this.checkedHeader) {
      if (combined.length < 12) {
        this.pending = combined;
        return [];
      }
      if (combined.toString("ascii", 0, 4) === "RIFF" && combined.toString("ascii", 8, 12) === "WAVE") {
        // Wait until at least standard 44 bytes arrive before stripping WAV header
        if (combined.length < 44) {
          this.pending = combined;
          return [];
        }
        combined = stripWavHeader(combined);
      }
      this.checkedHeader = true;
    }

    const usableBytes = Math.floor(combined.length / this.alignment) * this.alignment;
    if (usableBytes === 0) {
      this.pending = combined;
      return [];
    }

    const aligned = combined.subarray(0, usableBytes);
    this.pending = combined.subarray(usableBytes);
    return [aligned];
  }

  flush() {
    if (this.pending.length === 0) return null;
    const remainder = this.pending;
    this.pending = Buffer.alloc(0);
    // Discard stray odd byte if a truncated stream ends mid-sample before padding
    const evenBytes = remainder.length - (remainder.length % BYTES_PER_SAMPLE);
    if (evenBytes === 0) return null;
    return padPcmToMultiple(remainder.subarray(0, evenBytes), this.alignment);
  }
}

/**
 * Linear PCM resamplers (16-bit signed LE mono) adapted from exotel/Agent-Stream (MIT License).
 */
function resample8kTo16k(buffer) {
  const inSamples = Math.floor(buffer.length / BYTES_PER_SAMPLE);
  const out = Buffer.alloc(inSamples * 2 * BYTES_PER_SAMPLE);
  for (let i = 0; i < inSamples; i++) {
    const sample = buffer.readInt16LE(i * BYTES_PER_SAMPLE);
    out.writeInt16LE(sample, i * 4);
    out.writeInt16LE(sample, i * 4 + 2);
  }
  return out;
}

function resample24kTo16k(buffer) {
  const inSamples = Math.floor(buffer.length / BYTES_PER_SAMPLE);
  const outSamples = Math.floor((inSamples * 16) / 24);
  const out = Buffer.alloc(outSamples * BYTES_PER_SAMPLE);
  for (let i = 0; i < outSamples; i++) {
    const srcIdx = (i * 24) / 16;
    const idx = Math.floor(srcIdx);
    const frac = srcIdx - idx;
    const s0 = idx < inSamples ? buffer.readInt16LE(idx * BYTES_PER_SAMPLE) : 0;
    const s1 = idx + 1 < inSamples ? buffer.readInt16LE((idx + 1) * BYTES_PER_SAMPLE) : s0;
    const sample = Math.max(-32768, Math.min(32767, Math.round(s0 + frac * (s1 - s0))));
    out.writeInt16LE(sample, i * BYTES_PER_SAMPLE);
  }
  return out;
}

function resample24kTo8k(buffer) {
  const inSamples = Math.floor(buffer.length / BYTES_PER_SAMPLE);
  const outSamples = Math.floor((inSamples * 8) / 24);
  const out = Buffer.alloc(outSamples * BYTES_PER_SAMPLE);
  for (let i = 0; i < outSamples; i++) {
    const srcIdx = (i * 24) / 8;
    const idx = Math.min(Math.floor(srcIdx), Math.max(0, inSamples - 1));
    const sample = inSamples > 0 ? buffer.readInt16LE(idx * BYTES_PER_SAMPLE) : 0;
    out.writeInt16LE(sample, i * BYTES_PER_SAMPLE);
  }
  return out;
}

function resample16kTo8k(buffer) {
  const inSamples = Math.floor(buffer.length / BYTES_PER_SAMPLE);
  const outSamples = Math.floor(inSamples / 2);
  const out = Buffer.alloc(outSamples * BYTES_PER_SAMPLE);
  for (let i = 0; i < outSamples; i++) {
    const s0 = buffer.readInt16LE(i * 4);
    const s1 = buffer.readInt16LE(i * 4 + 2);
    out.writeInt16LE(Math.round((s0 + s1) / 2), i * BYTES_PER_SAMPLE);
  }
  return out;
}

function resamplePcm(buffer, fromRate, toRate) {
  if (!buffer || buffer.length === 0 || fromRate === toRate) return buffer || Buffer.alloc(0);
  if (fromRate === 8000 && toRate === 16000) return resample8kTo16k(buffer);
  if (fromRate === 16000 && toRate === 8000) return resample16kTo8k(buffer);
  if (fromRate === 24000 && toRate === 16000) return resample24kTo16k(buffer);
  if (fromRate === 24000 && toRate === 8000) return resample24kTo8k(buffer);
  return buffer;
}

/**
 * Splits PCM into fixed Exotel-aligned frames, returning `{ chunks, remainder }`.
 * Adapted from exotel/Agent-Stream (MIT License).
 */
function chunkForExotel(buffer, chunkBytes = 1600) {
  const alignedSize = Math.max(EXOTEL_CHUNK_ALIGNMENT, chunkBytes - (chunkBytes % EXOTEL_CHUNK_ALIGNMENT));
  const chunks = [];
  let offset = 0;
  while (offset + alignedSize <= buffer.length) {
    chunks.push(buffer.subarray(offset, offset + alignedSize));
    offset += alignedSize;
  }
  return { chunks, remainder: buffer.subarray(offset) };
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
  PcmFrameAligner,
  resample8kTo16k,
  resample16kTo8k,
  resample24kTo16k,
  resample24kTo8k,
  resamplePcm,
  chunkForExotel,
};
