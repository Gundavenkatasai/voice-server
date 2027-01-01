const test = require("node:test");
const assert = require("node:assert/strict");

const {
  pcmRms,
  createWavBuffer,
  stripWavHeader,
  padPcmToMultiple,
  detectSpeechLanguage,
  VadTurnDetector,
  PcmFrameAligner,
} = require("./audio");
const { sanitizeForSpeech, buildSystemPrompt, isUuid, isConfiguredSecret } = require("./services");

function makePcmFrame(durationMs, amplitude, sampleRate = 8000) {
  const sampleCount = Math.round((sampleRate * durationMs) / 1000);
  const buf = Buffer.alloc(sampleCount * 2);
  for (let i = 0; i < sampleCount; i++) {
    // Simple alternating square wave gives exact predictable RMS = amplitude
    const val = i % 2 === 0 ? amplitude : -amplitude;
    buf.writeInt16LE(val, i * 2);
  }
  return buf;
}

test("createWavBuffer & stripWavHeader round-trip raw 8kHz mono PCM cleanly", () => {
  const pcm = makePcmFrame(100, 1200);
  const wav = createWavBuffer(pcm, 8000, 1);

  assert.equal(wav.toString("ascii", 0, 4), "RIFF");
  assert.equal(wav.toString("ascii", 8, 12), "WAVE");
  assert.equal(wav.readUInt32LE(24), 8000);
  assert.equal(wav.readUInt16LE(22), 1);
  assert.equal(wav.readUInt16LE(34), 16);

  const stripped = stripWavHeader(wav);
  assert.deepEqual(stripped, pcm);
});

test("stripWavHeader skips extra RIFF subchunks before data", () => {
  const pcm = makePcmFrame(50, 500);
  const listData = Buffer.from("INFO"); // 4 bytes
  const listHeader = Buffer.alloc(8);
  listHeader.write("LIST", 0);
  listHeader.writeUInt32LE(listData.length, 4);

  const baseWav = createWavBuffer(pcm, 8000, 1);
  const withList = Buffer.concat([
    baseWav.subarray(0, 36),
    listHeader,
    listData,
    baseWav.subarray(36),
  ]);
  withList.writeUInt32LE(withList.length - 8, 4);

  assert.deepEqual(stripWavHeader(withList), pcm);
});

test("padPcmToMultiple aligns buffers to 320-byte Exotel frame boundary", () => {
  const unaligned = Buffer.alloc(500, 1);
  const padded = padPcmToMultiple(unaligned, 320);
  assert.equal(padded.length, 640);
  assert.equal(padded.length % 320, 0);
  assert.deepEqual(padded.subarray(0, 500), unaligned);
});

test("VadTurnDetector captures speech with pre-roll and emits after silence", () => {
  const vad = new VadTurnDetector({
    sampleRate: 8000,
    energyThreshold: 400,
    silenceMs: 300,
    minSpeechMs: 200,
    preRollMs: 200,
  });

  // Pre-roll quiet frames
  assert.equal(vad.push(makePcmFrame(100, 50)).utterance, null);
  assert.equal(vad.push(makePcmFrame(100, 50)).utterance, null);

  // Active speech (300ms)
  const start = vad.push(makePcmFrame(100, 1500));
  assert.equal(start.speechStarted, true);
  assert.equal(vad.push(makePcmFrame(100, 1500)).utterance, null);
  assert.equal(vad.push(makePcmFrame(100, 1500)).utterance, null);

  // Trailing silence (< 300ms keeps listening, at 300ms emits)
  assert.equal(vad.push(makePcmFrame(100, 30)).utterance, null);
  assert.equal(vad.push(makePcmFrame(100, 30)).utterance, null);
  const done = vad.push(makePcmFrame(100, 30));
  assert.ok(done.utterance instanceof Buffer);
  // 200ms pre-roll + 300ms speech + 300ms silence = 800ms (12800 bytes at 8kHz 16-bit)
  assert.equal(done.utterance.length, 12800);
});

test("VadTurnDetector discards short pops/noise below minSpeechMs", () => {
  const vad = new VadTurnDetector({
    sampleRate: 8000,
    energyThreshold: 400,
    silenceMs: 200,
    minSpeechMs: 300,
  });
  vad.push(makePcmFrame(100, 1500)); // only 100ms noise spike
  vad.push(makePcmFrame(100, 20));
  const done = vad.push(makePcmFrame(100, 20));
  assert.equal(done.utterance, null);
});

test("VadTurnDetector flushes when maxUtteranceMs is exceeded", () => {
  const vad = new VadTurnDetector({
    sampleRate: 8000,
    energyThreshold: 400,
    silenceMs: 1000,
    minSpeechMs: 200,
    maxUtteranceMs: 400,
  });
  assert.equal(vad.push(makePcmFrame(200, 1200)).utterance, null);
  const flushed = vad.push(makePcmFrame(200, 1200));
  assert.ok(flushed.utterance instanceof Buffer);
  assert.equal(flushed.utterance.length, 6400);
});

test("pcmRms returns exact amplitude for alternating square wave", () => {
  assert.equal(Math.round(pcmRms(makePcmFrame(50, 900))), 900);
  assert.equal(pcmRms(Buffer.alloc(0)), 0);
});

test("sanitizeForSpeech strips markdown, think tags, and extra whitespace", () => {
  assert.equal(
    sanitizeForSpeech("<think>hidden plan</think> **నమస్కారం!**  I will tell them.\n`ok`"),
    "నమస్కారం! I will tell them. ok"
  );
});

test("detectSpeechLanguage identifies Telugu, Hindi, and English scripts", () => {
  assert.equal(detectSpeechLanguage("నమస్కారం అండి"), "te-IN");
  assert.equal(detectSpeechLanguage("नमस्ते जी"), "hi-IN");
  assert.equal(detectSpeechLanguage("Hello, who is calling?", "te-IN"), "en-IN");
});

test("isUuid and isConfiguredSecret validate safely", () => {
  assert.equal(isUuid("550e8400-e29b-41d4-a716-446655440000"), true);
  assert.equal(isUuid("CA1234567890"), false);
  assert.equal(isConfiguredSecret("YOUR_SARVAM_API_KEY"), false);
  assert.equal(isConfiguredSecret(""), false);
  assert.equal(isConfiguredSecret("sample-nonempty-token"), true);
});

test("PcmFrameAligner reassembles odd-byte TCP splits into exact 320-byte frames", () => {
  const aligner = new PcmFrameAligner(320);
  const original = Buffer.alloc(650);
  for (let i = 0; i < original.length; i++) original[i] = i & 0xff;

  const emitted = [];
  emitted.push(...aligner.push(original.subarray(0, 101))); // odd split
  emitted.push(...aligner.push(original.subarray(101, 333))); // emits first 320 bytes
  emitted.push(...aligner.push(original.subarray(333))); // emits next 320 bytes
  const tail = aligner.flush(); // 10 remaining bytes padded to 320
  if (tail) emitted.push(tail);

  for (const frame of emitted) {
    assert.equal(frame.length % 320, 0);
  }
  const merged = Buffer.concat(emitted);
  assert.equal(merged.length, 960);
  assert.deepEqual(merged.subarray(0, 650), original);
});

test("PcmFrameAligner strips optional leading WAV header from stream", () => {
  const aligner = new PcmFrameAligner(320);
  const pcm = makePcmFrame(40, 800); // 640 bytes
  const wav = createWavBuffer(pcm, 8000, 1);

  const first = aligner.push(wav.subarray(0, 20)); // partial header
  assert.equal(first.length, 0);
  const second = aligner.push(wav.subarray(20)); // finishes header + 640 bytes PCM
  assert.equal(second.length, 1);
  assert.deepEqual(second[0], pcm);
  assert.equal(aligner.flush(), null);
});

test("sanitizeForSpeech replaces em-dashes and symbols cleanly", () => {
  assert.equal(sanitizeForSpeech("Hello—there! (urgent) • ok"), "Hello, there! urgent ok");
});

test("buildSystemPrompt enforces concise natural Telugu/English style", () => {
  const prompt = buildSystemPrompt("Sai", "Leave deliveries at gate.");
  assert.ok(prompt.includes("Kavitha"));
  assert.ok(prompt.includes("హలో అండి"));
  assert.ok(prompt.includes("Leave deliveries at gate."));
  assert.ok(prompt.includes("8 to 20 words"));
});
