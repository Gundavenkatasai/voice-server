/**
 * Local Exotel Voicebot Simulator Test (Sprint A verification).
 * Runs purely with Node built-in `node:test` — zero external npm packages or live SIM calls needed.
 * Verifies:
 *  - Cached greeting streamed on `start` with sequence_number, chunk, timestamp, and `mark`
 *  - 8kHz PCM `media` → VAD → STT → LLM → streamed TTS → `mark`
 *  - Barge-in & inbound `clear` emit outbound `clear` and activate `dropUntil` window
 *  - Live quick-nudge injection (`call_nudges:<call_id>`)
 *  - One-tap Takeover (`POST /api/calls/:id/takeover` dev mode + live session handoff)
 *  - Post-call `stop` uploads WAV recording, generates structured `call_summaries`, and finalizes `calls`
 *  - MIT Agent-Stream resamplers & `chunkForExotel` alignment
 */

const test = require("node:test");
const assert = require("node:assert/strict");

const {
  resample8kTo16k,
  resample16kTo8k,
  resample24kTo8k,
  resample24kTo16k,
  resamplePcm,
  chunkForExotel,
} = require("../audio");
const { generateCallSummary, triggerExotelTransfer } = require("../services");
const { createExotelSession } = require("../session");

function makePcmFrame(durationMs, amplitude, sampleRate = 8000) {
  const sampleCount = Math.round((sampleRate * durationMs) / 1000);
  const buf = Buffer.alloc(sampleCount * 2);
  for (let i = 0; i < sampleCount; i++) {
    buf.writeInt16LE(i % 2 === 0 ? amplitude : -amplitude, i * 2);
  }
  return buf;
}

const flush = () => new Promise((r) => setTimeout(r, 25));

test("Exotel simulator: start -> cached greeting -> media -> VAD/STT/LLM/TTS -> mark -> barge-in clear -> nudge -> stop", async () => {
  const sentEvents = [];
  const loggedTurns = [];
  const uploadedRecordings = [];
  const savedSummaries = [];
  const finalized = [];
  const registered = new Map();

  const cachedGreeting = makePcmFrame(400, 700, 8000); // 6400 bytes
  const greetingCache = new Map([[8000, cachedGreeting]]);

  const mockSupabase = {
    enabled: true,
    ensureCall: async () => "550e8400-e29b-41d4-a716-446655440001",
    fetchUserContext: async () => ({
      userId: "550e8400-e29b-41d4-a716-446655440000",
      customInstructions: "Leave Swiggy parcels at gate security desk.",
      vipContacts: [],
    }),
    logTurn: async (callId, speaker, message) => {
      loggedTurns.push({ callId, speaker, message });
      return true;
    },
    uploadRecording: async (userId, callId, wavBuf) => {
      uploadedRecordings.push({ userId, callId, bytes: wavBuf.length });
      return `${userId}/${callId}.wav`;
    },
    saveCallSummary: async (callId, summary) => {
      savedSummaries.push({ callId, summary });
      return true;
    },
    updateCallStatus: async () => {},
    finalizeCall: async (callId, durationSec, language) => {
      finalized.push({ callId, durationSec, language });
    },
    subscribeCallNudges: () => () => {},
  };

  let sttCalls = 0;
  let lastCustomInstructions = "";
  const session = createExotelSession({
    sendJson: (payload) => sentEvents.push(payload),
    config: {
      sarvamApiKey: "test-key",
      sarvamSttModel: "saaras:v3",
      sarvamSttLanguage: "",
      sarvamTtsModel: "bulbul:v3",
      sarvamTtsSpeaker: "priya",
      sarvamTtsPace: 1.02,
      sarvamTtsTemperature: 0.7,
      defaultLanguage: "te-IN",
      llmApiKey: "test-key",
      llmBaseUrl: "https://example.invalid",
      llmModel: "sarvam-105b-conversations",
      llmMaxTokens: 75,
      assistantOwnerName: "Sai",
      assistantInstructions: "",
      greetingText: "హలో అండి! నేను కవిత.",
      vadEnergyThreshold: 400,
      vadSilenceMs: 300,
      vadMinSpeechMs: 200,
      vadMaxUtteranceMs: 8000,
      enableBargeIn: true,
      defaultOwnerUserId: "550e8400-e29b-41d4-a716-446655440000",
    },
    greetingCache,
    supabaseLogger: mockSupabase,
    sttFn: async () => {
      sttCalls++;
      return { transcript: "Swiggy delivery anna, gate daggara unnanu.", languageCode: "te-IN" };
    },
    llmFn: async (_history, opts) => {
      lastCustomInstructions = opts.customInstructions;
      return "సరే అండి, గేట్ సెక్యూరిటీ దగ్గర పెట్టేయండి.";
    },
    ttsStreamFn: async (_text, opts) => {
      const pcm = makePcmFrame(200, 600, 8000); // 3200 bytes
      opts.onChunk(pcm);
      return { streamedBytes: pcm.length, ttfaMs: 12 };
    },
    summaryFn: async (turns, opts) => generateCallSummary(turns, { ...opts, apiKey: "" }),
    transferFn: triggerExotelTransfer,
    onRegister: (id, api) => registered.set(id, api),
    onUnregister: (callSid, supaId) => {
      registered.delete(callSid);
      registered.delete(supaId);
    },
  });

  // 1. connected + start → cached greeting streamed with framing & mark
  await session.handleMessage({ event: "connected" });
  await session.handleMessage({
    event: "start",
    stream_sid: "MZ_SIM_1",
    start: {
      stream_sid: "MZ_SIM_1",
      call_sid: "CA_SIM_1",
      from: "+919876543210",
      media_format: { encoding: "audio/x-raw", sample_rate: "8000", bit_rate: "16" },
    },
  });
  await flush();

  const greetingMedia = sentEvents.filter((e) => e.event === "media");
  assert.equal(greetingMedia.length, 4); // 6400 bytes / 1600 byte frames
  assert.ok(greetingMedia.every((e) => e.sequence_number && e.media.chunk && e.media.timestamp));
  assert.ok(sentEvents.some((e) => e.event === "mark" && e.mark.name === "playback_chunk"));

  // 2. Inbound clear (barge-in) cancels active speech & emits clear
  await session.handleMessage({ event: "clear" });
  assert.ok(sentEvents.some((e) => e.event === "clear"));
  assert.ok(session.getState().dropUntil > Date.now());

  // Wait for dropUntil window? Force-clear by simulating another utterance after testing drop window
  assert.equal(registered.has("CA_SIM_1"), true);
  assert.equal(registered.has("550e8400-e29b-41d4-a716-446655440001"), true);

  // 3. Test quick-nudge injection via active session API
  const injected = await session.injectNudge("Leave it at the gate");
  assert.equal(injected, true);
  assert.ok(lastCustomInstructions.includes("gate security"));

  // 4. Test stop → uploads WAV recording, persists call summary, finalizes call
  await session.handleMessage({ event: "media", media: { payload: makePcmFrame(200, 1200).toString("base64") } });
  await session.handleMessage({ event: "media", media: { payload: makePcmFrame(200, 1200).toString("base64") } });
  await session.handleMessage({ event: "media", media: { payload: makePcmFrame(300, 20).toString("base64") } });
  await flush();
  await session.handleMessage({ event: "stop" });
  await flush();

  assert.ok(sttCalls >= 1, "Expected VAD to trigger STT on caller speech");
  assert.equal(uploadedRecordings.length, 1);
  assert.ok(uploadedRecordings[0].bytes > 44);
  assert.equal(savedSummaries.length, 1);
  assert.equal(savedSummaries[0].summary.category, "Delivery");
  assert.equal(finalized.length, 1);
  assert.equal(registered.size, 0);
});

test("One-tap takeover returns polite handoff & dev confirmation without Exotel keys", async () => {
  const events = [];
  const statuses = [];
  const session = createExotelSession({
    sendJson: (p) => events.push(p),
    config: {
      sarvamApiKey: "",
      defaultLanguage: "en-IN",
      greetingText: "Hi!",
      vadEnergyThreshold: 400,
      vadSilenceMs: 500,
      vadMinSpeechMs: 250,
      vadMaxUtteranceMs: 8000,
      enableBargeIn: true,
    },
    greetingCache: new Map(),
    supabaseLogger: {
      enabled: true,
      ensureCall: async () => "550e8400-e29b-41d4-a716-446655440099",
      fetchUserContext: async () => ({ customInstructions: "", vipContacts: [] }),
      logTurn: async () => true,
      uploadRecording: async () => null,
      saveCallSummary: async () => true,
      updateCallStatus: async (_id, s) => statuses.push(s),
      finalizeCall: async () => {},
      subscribeCallNudges: () => () => {},
    },
    sttFn: async () => ({ transcript: "", languageCode: "en-IN" }),
    llmFn: async () => "",
    ttsStreamFn: async () => ({ streamedBytes: 0, ttfaMs: 0 }),
    summaryFn: async () => null,
    transferFn: triggerExotelTransfer,
  });

  await session.handleMessage({ event: "start", stream_sid: "MZ_TO", start: { call_sid: "CA_TO" } });
  await flush();
  const res = await session.takeover("+919000000000");
  assert.equal(res.ok, true);
  assert.equal(res.mode, "dev");
  assert.ok(events.some((e) => e.event === "clear"));
  assert.equal(session.getState().takenOver, true);
  assert.ok(statuses.includes("taken_over"));
  await session.cleanup();
});

test("MIT Agent-Stream resamplers & chunkForExotel preserve alignment", () => {
  const pcm8 = makePcmFrame(100, 1000, 8000); // 1600 bytes
  const pcm16 = resample8kTo16k(pcm8);
  assert.equal(pcm16.length, 3200);
  const back8 = resample16kTo8k(pcm16);
  assert.equal(back8.length, 1600);

  const pcm24 = makePcmFrame(100, 500, 24000); // 4800 bytes
  assert.equal(resample24kTo8k(pcm24).length, 1600);
  assert.equal(resample24kTo16k(pcm24).length, 3200);
  assert.equal(resamplePcm(pcm8, 8000, 16000).length, 3200);

  const { chunks, remainder } = chunkForExotel(Buffer.alloc(3500, 1), 1600);
  assert.equal(chunks.length, 2);
  assert.equal(chunks[0].length, 1600);
  assert.equal(remainder.length, 300);
});

test("extractSpeakableClause splits streaming LLM output on sentence and clause boundaries", () => {
  const { extractSpeakableClause } = require("../services");
  const s1 = extractSpeakableClause("Sure thing! Please leave it at the gate.", false);
  assert.equal(s1.clause, "Sure thing!");
  assert.equal(s1.rest, "Please leave it at the gate.");

  const c1 = extractSpeakableClause("Okay I have noted your request, please hold on", false);
  assert.equal(c1.clause, "Okay I have noted your request,");
  assert.equal(c1.rest, "please hold on");

  const final = extractSpeakableClause("No punctuation here", true);
  assert.equal(final.clause, "No punctuation here");
  assert.equal(final.rest, "");
});

test("Outbound mode (16kHz wideband) introduces task from Second 0 and plays filler on slow LLM", async () => {
  const { getOutgoingChunkBytes } = require("../session");
  const { triggerExotelOutboundCall } = require("../services");
  assert.equal(getOutgoingChunkBytes(16000), 3200);
  assert.equal(getOutgoingChunkBytes(8000), 1600);

  const sentEvents = [];
  const loggedTurns = [];
  const ttsClauses = [];
  const fillerPcm = makePcmFrame(150, 500, 16000); // 4800 bytes

  const session = createExotelSession({
    sendJson: (payload) => sentEvents.push(payload),
    config: {
      sampleRate: 16000,
      callMode: "outbound",
      taskInstructions: "Ask the delivery rider to leave the parcel at gate security.",
      defaultLanguage: "en-IN",
      assistantOwnerName: "Sai",
      sarvamApiKey: "test-key",
      sarvamSttModel: "saaras:v4",
      sarvamSttMode: "fast",
      sarvamTtsModel: "bulbul:v4-flash",
      sarvamTtsSpeaker: "priya",
      sarvamTtsPace: 1.05,
      sarvamTtsTemperature: 0.7,
      fillerDelayMs: 30,
      vadEnergyThreshold: 400,
      vadSilenceMs: 350,
      vadMinSpeechMs: 200,
      enableBargeIn: true,
    },
    greetingCache: new Map(),
    fillerCache: new Map([[16000, fillerPcm]]),
    supabaseLogger: {
      enabled: true,
      ensureCall: async () => "550e8400-e29b-41d4-a716-446655440777",
      fetchUserContext: async () => ({ customInstructions: "", vipContacts: [] }),
      logTurn: async (callId, speaker, message) => {
        loggedTurns.push({ callId, speaker, message });
        return true;
      },
      uploadRecording: async () => null,
      saveCallSummary: async () => true,
      updateCallStatus: async () => {},
      finalizeCall: async () => {},
      subscribeCallNudges: () => () => {},
    },
    sttFn: async () => ({ transcript: "Okay I will leave it at the gate.", languageCode: "en-IN" }),
    llmFn: async () => "Thank you so much!",
    llmStreamFn: async (_history, opts) => {
      await new Promise((r) => setTimeout(r, 60)); // Exceeds 30ms fillerDelayMs
      opts.onFirstToken();
      opts.onClause("Thank you so much!");
      opts.onClause("Have a great day.");
      return "Thank you so much! Have a great day.";
    },
    ttsStreamFn: async (text, opts) => {
      ttsClauses.push(text);
      const pcm = makePcmFrame(100, 600, 16000);
      opts.onChunk(pcm);
      return { streamedBytes: pcm.length, ttfaMs: 10 };
    },
    summaryFn: async () => null,
    transferFn: triggerExotelTransfer,
  });

  await session.handleMessage({
    event: "start",
    stream_sid: "MZ_OUT_16K",
    start: {
      call_sid: "CA_OUT_16K",
      media_format: { sample_rate: "16000" },
    },
  });
  await flush();

  assert.equal(session.getState().callMode, "outbound");
  assert.equal(session.getState().sampleRate, 16000);
  assert.ok(ttsClauses[0].includes("leave the parcel at gate security"));
  assert.ok(loggedTurns.some((t) => t.speaker === "ai" && t.message.includes("Kavitha")));

  // Trigger a slow LLM turn to confirm clause-chunking + filler clip firing
  await session.injectNudge("Thank them and wrap up");
  await flush();
  assert.ok(session.getState().fillerUsedCount >= 1);
  assert.ok(ttsClauses.includes("Thank you so much!"));
  assert.ok(ttsClauses.includes("Have a great day."));

  const outRes = await triggerExotelOutboundCall({
    targetNumber: "+919876543210",
    streamUrl: "wss://example.com/exotel-stream?sample-rate=16000&mode=outbound&callId=123",
    callerId: "04045900249",
    config: {},
  });
  assert.equal(outRes.ok, true);
  assert.equal(outRes.mode, "dev");
  await session.cleanup();
});

test("3-layer auto-hangup (a): [END_CALL] is stripped before TTS and waits for final mark ack", async () => {
  const { END_CALL_MARK_NAME } = require("../session");
  const { extractEndCallSignal, extractSpeakableClause } = require("../services");

  // Verify tag extraction & partial-bracket holding
  assert.deepEqual(extractEndCallSignal("Thanks, bye! [END_CALL]"), {
    text: "Thanks, bye!",
    shouldEndCall: true,
  });
  const held = extractSpeakableClause("Okay bye! [END_", false);
  assert.equal(held.clause, "Okay bye!");
  assert.equal(held.rest, "[END_");

  const sentEvents = [];
  const ttsSpoken = [];
  const loggedTurns = [];
  let closedReason = null;

  const session = createExotelSession({
    sendJson: (p) => sentEvents.push(p),
    config: {
      sarvamApiKey: "test",
      defaultLanguage: "en-IN",
      greetingText: "Hi there!",
      vadEnergyThreshold: 400,
      vadSilenceMs: 300,
      vadMinSpeechMs: 200,
      hangupAckTimeoutMs: 500,
      enableSilenceWatchdog: false,
      enableDurationCap: false,
    },
    greetingCache: new Map(),
    supabaseLogger: {
      enabled: true,
      ensureCall: async () => "550e8400-e29b-41d4-a716-446655440801",
      fetchUserContext: async () => ({ customInstructions: "", vipContacts: [] }),
      logTurn: async (_id, speaker, message) => loggedTurns.push({ speaker, message }),
      uploadRecording: async () => null,
      saveCallSummary: async () => true,
      updateCallStatus: async () => {},
      finalizeCall: async () => {},
      subscribeCallNudges: () => () => {},
    },
    sttFn: async () => ({ transcript: "Okay thanks bye!", languageCode: "en-IN" }),
    llmFn: async () => "Thanks for calling, bye! [END_CALL]",
    ttsStreamFn: async (text, opts) => {
      ttsSpoken.push(text);
      const pcm = makePcmFrame(100, 500, 16000);
      opts.onChunk(pcm);
      return { streamedBytes: pcm.length, ttfaMs: 5 };
    },
    summaryFn: async () => null,
    transferFn: triggerExotelTransfer,
    onCloseSocket: (reason) => {
      closedReason = reason;
    },
  });

  await session.handleMessage({ event: "start", stream_sid: "MZ_END", start: { call_sid: "CA_END", media_format: { sample_rate: "16000" } } });
  await session.injectNudge("Caller said bye, wrap up");
  await flush();

  assert.equal(session.getState().pendingHangup, true);
  assert.equal(session.getState().hangupReason, "intent_end_call");
  assert.ok(ttsSpoken.every((s) => !s.includes("[END_CALL]")));
  assert.ok(loggedTurns.every((t) => !t.message.includes("[END_CALL]")));
  assert.ok(sentEvents.some((e) => e.event === "mark" && e.mark.name === END_CALL_MARK_NAME));
  assert.equal(session.getState().closed, false, "Should wait for final mark ack before closing");

  // Simulate Exotel echoing final mark ack
  await session.handleMessage({ event: "mark", mark: { name: END_CALL_MARK_NAME } });
  await flush();
  assert.equal(session.getState().closed, true);
  assert.equal(closedReason, "intent_end_call");
});

test("3-layer auto-hangup (b): dead-air silence watchdog sends check-in then hangs up", async () => {
  const loggedAi = [];
  let closedReason = null;

  const session = createExotelSession({
    sendJson: () => {},
    config: {
      sarvamApiKey: "test",
      defaultLanguage: "te-IN",
      greetingText: "హలో అండి!",
      silenceCheckInMs: 45,
      silenceHangupMs: 110,
      hangupAckTimeoutMs: 60,
      enableDurationCap: false,
    },
    greetingCache: new Map(),
    supabaseLogger: {
      enabled: true,
      ensureCall: async () => "550e8400-e29b-41d4-a716-446655440802",
      fetchUserContext: async () => ({ customInstructions: "", vipContacts: [] }),
      logTurn: async (_id, speaker, message) => {
        if (speaker === "ai") loggedAi.push(message);
      },
      uploadRecording: async () => null,
      saveCallSummary: async () => true,
      updateCallStatus: async () => {},
      finalizeCall: async () => {},
      subscribeCallNudges: () => () => {},
    },
    sttFn: async () => ({ transcript: "", languageCode: "te-IN" }),
    llmFn: async () => "",
    ttsStreamFn: async () => ({ streamedBytes: 0, ttfaMs: 0 }),
    summaryFn: async () => null,
    transferFn: triggerExotelTransfer,
    onCloseSocket: (reason) => {
      closedReason = reason;
    },
  });

  await session.handleMessage({ event: "start", stream_sid: "MZ_SIL", start: { call_sid: "CA_SIL" } });
  await new Promise((r) => setTimeout(r, 75));
  assert.equal(session.getState().silenceCheckInSent, true);
  assert.ok(loggedAi.some((m) => m.includes("still there") || m.includes("ఉన్నారా")));

  await new Promise((r) => setTimeout(r, 150));
  assert.equal(session.getState().closed, true);
  assert.equal(closedReason, "silence_timeout");
});

test("3-layer auto-hangup (c): hard duration cap wraps up and force-closes while saving recording & summary", async () => {
  const uploaded = [];
  const summaries = [];
  const finalized = [];
  let closedReason = null;

  const session = createExotelSession({
    sendJson: () => {},
    config: {
      sarvamApiKey: "test",
      defaultLanguage: "en-IN",
      greetingText: "Hi!",
      maxCallDurationSec: 0.16,
      durationWrapUpLeadSec: 0.08,
      enableSilenceWatchdog: false,
    },
    greetingCache: new Map(),
    supabaseLogger: {
      enabled: true,
      ensureCall: async () => "550e8400-e29b-41d4-a716-446655440803",
      fetchUserContext: async () => ({ customInstructions: "", vipContacts: [] }),
      logTurn: async () => true,
      uploadRecording: async (userId, callId, wav) => {
        uploaded.push({ userId, callId, bytes: wav.length });
        return `${userId}/${callId}.wav`;
      },
      saveCallSummary: async (callId, summary) => {
        summaries.push({ callId, summary });
        return true;
      },
      updateCallStatus: async () => {},
      finalizeCall: async (callId) => finalized.push(callId),
      subscribeCallNudges: () => () => {},
    },
    sttFn: async () => ({ transcript: "", languageCode: "en-IN" }),
    llmFn: async () => "",
    ttsStreamFn: async () => ({ streamedBytes: 0, ttfaMs: 0 }),
    summaryFn: async (turns, opts) => generateCallSummary(turns, { ...opts, apiKey: "" }),
    transferFn: triggerExotelTransfer,
    onCloseSocket: (reason) => {
      closedReason = reason;
    },
  });

  await session.handleMessage({ event: "start", stream_sid: "MZ_CAP", start: { call_sid: "CA_CAP" } });
  await session.handleMessage({
    event: "media",
    media: { payload: makePcmFrame(100, 600, 16000).toString("base64") },
  });
  await new Promise((r) => setTimeout(r, 230));

  assert.equal(session.getState().durationWarned, true);
  assert.equal(session.getState().closed, true);
  assert.equal(closedReason, "max_duration");
  assert.equal(uploaded.length, 1);
  assert.equal(summaries.length, 1);
  assert.equal(finalized.length, 1);
});

test("Multi-call concurrency isolation: 5 simultaneous Exotel sessions have zero cross-talk", async () => {
  const activeSet = new Set();
  const activeMap = new Map();
  const transcriptsByCall = new Map();
  const finalized = [];

  const sessions = Array.from({ length: 5 }, (_, idx) => {
    const callSid = `CA_CONC_${idx}`;
    const supaId = `550e8400-e29b-41d4-a716-44665544090${idx}`;
    transcriptsByCall.set(supaId, []);
    const sent = [];
    const session = createExotelSession({
      sendJson: (p) => sent.push(p),
      config: {
        sarvamApiKey: "test",
        defaultLanguage: "en-IN",
        greetingText: `Greeting ${idx}`,
        vadEnergyThreshold: 400,
        enableSilenceWatchdog: false,
        enableDurationCap: false,
      },
      greetingCache: new Map(),
      supabaseLogger: {
        enabled: true,
        ensureCall: async () => supaId,
        fetchUserContext: async () => ({ customInstructions: `Rule for caller ${idx}`, vipContacts: [] }),
        logTurn: async (cid, speaker, message) => {
          transcriptsByCall.get(cid).push({ speaker, message });
          return true;
        },
        uploadRecording: async () => null,
        saveCallSummary: async () => true,
        updateCallStatus: async () => {},
        finalizeCall: async (cid) => finalized.push(cid),
        subscribeCallNudges: () => () => {},
      },
      sttFn: async () => ({ transcript: `Caller ${idx} message`, languageCode: "en-IN" }),
      llmFn: async (history) => `Reply for ${history[history.length - 1]?.content}`,
      ttsStreamFn: async (_text, opts) => {
        const pcm = makePcmFrame(50, 400 + idx * 10, 16000);
        opts.onChunk(pcm);
        return { streamedBytes: pcm.length, ttfaMs: 3 };
      },
      summaryFn: async () => null,
      transferFn: triggerExotelTransfer,
      onRegister: (id, api) => {
        if (id) activeMap.set(id, api);
        activeSet.add(api);
      },
      onUnregister: (sid, cid, api) => {
        if (sid) activeMap.delete(sid);
        if (cid) activeMap.delete(cid);
        activeSet.delete(api);
      },
    });
    return { idx, callSid, supaId, sent, session };
  });

  // Start all 5 concurrently
  await Promise.all(
    sessions.map((s) =>
      s.session.handleMessage({
        event: "start",
        stream_sid: `MZ_CONC_${s.idx}`,
        start: { call_sid: s.callSid, media_format: { sample_rate: "16000" } },
      })
    )
  );
  await flush();
  assert.equal(activeSet.size, 5, "All 5 unique concurrent calls must be tracked");

  // Send distinct nudges simultaneously across all 5 calls
  await Promise.all(
    sessions.map((s) => s.session.injectNudge(`UNIQUE_TOKEN_${s.idx}`))
  );
  await flush();

  // Verify zero cross-talk: each call only contains its own greeting & unique token
  for (const s of sessions) {
    const turns = transcriptsByCall.get(s.supaId);
    assert.ok(turns.some((t) => t.message.includes(`Greeting ${s.idx}`)));
    assert.ok(turns.some((t) => t.message.includes(`UNIQUE_TOKEN_${s.idx}`)));
    for (let other = 0; other < 5; other++) {
      if (other === s.idx) continue;
      assert.ok(
        turns.every((t) => !t.message.includes(`UNIQUE_TOKEN_${other}`)),
        `Cross-talk detected: call ${s.idx} received token from call ${other}`
      );
    }
  }

  // Stop all 5 concurrently and confirm complete cleanup
  await Promise.all(sessions.map((s) => s.session.handleMessage({ event: "stop" })));
  await flush();
  assert.equal(activeSet.size, 0);
  assert.equal(activeMap.size, 0);
  assert.equal(finalized.length, 5);
});

test("regression: inbound captures start.from as callerNumber and outbound captures start.to", async () => {
  const seenCallerNumbers = [];
  const makeLogger = () => ({
    enabled: true,
    ensureCall: async ({ callerNumber }) => {
      seenCallerNumbers.push(callerNumber);
      return `call-${seenCallerNumbers.length}`;
    },
    fetchUserContext: async () => ({ customInstructions: "", vipContacts: [] }),
    logTurn: async () => true,
    uploadRecording: async () => null,
    saveCallSummary: async () => true,
    updateCallStatus: async () => {},
    finalizeCall: async () => {},
    subscribeCallNudges: () => () => {},
  });

  const inbound = createExotelSession({
    sendJson: () => {},
    config: {
      callMode: "inbound",
      greetingText: "Hello!",
      vadEnergyThreshold: 400,
      enableSilenceWatchdog: false,
      enableDurationCap: false,
    },
    greetingCache: new Map(),
    supabaseLogger: makeLogger(),
    sttFn: async () => ({ transcript: "", languageCode: "en-IN" }),
    llmFn: async () => "Ok",
    ttsStreamFn: async () => ({ streamedBytes: 0, ttfaMs: 0 }),
    summaryFn: async () => null,
    transferFn: triggerExotelTransfer,
  });
  await inbound.handleMessage({
    event: "start",
    stream_sid: "MZ_IN_NUM",
    start: { call_sid: "CA_IN_NUM", from: "+919876543210", to: "04045900249" },
  });
  await flush();
  await inbound.cleanup();

  const outbound = createExotelSession({
    sendJson: () => {},
    config: {
      callMode: "outbound",
      taskInstructions: "Confirm delivery time",
      greetingText: "Hello!",
      vadEnergyThreshold: 400,
      enableSilenceWatchdog: false,
      enableDurationCap: false,
    },
    greetingCache: new Map(),
    supabaseLogger: makeLogger(),
    sttFn: async () => ({ transcript: "", languageCode: "en-IN" }),
    llmFn: async () => "Ok",
    ttsStreamFn: async () => ({ streamedBytes: 0, ttfaMs: 0 }),
    summaryFn: async () => null,
    transferFn: triggerExotelTransfer,
  });
  await outbound.handleMessage({
    event: "start",
    stream_sid: "MZ_OUT_NUM",
    start: { call_sid: "CA_OUT_NUM", from: "04045900249", to: "+919999988888" },
  });
  await flush();
  await outbound.cleanup();

  assert.equal(seenCallerNumbers[0], "+919876543210");
  assert.equal(seenCallerNumbers[1], "+919999988888");
});

test("regression: triggerExotelOutboundCall normalizes Indian numbers, blocks localhost StreamUrl, and extracts RestException", async () => {
  const { triggerExotelOutboundCall } = require("../services");

  const devRes = await triggerExotelOutboundCall({
    targetNumber: "98765 43210",
    streamUrl: "wss://voice.example.com/exotel-stream?sample-rate=16000&mode=outbound&callId=1",
    callerId: "04045900249",
    config: {},
  });
  assert.equal(devRes.ok, true);
  assert.equal(devRes.mode, "dev");
  assert.equal(devRes.targetNumber, "+919876543210");

  const localRes = await triggerExotelOutboundCall({
    targetNumber: "+919876543210",
    streamUrl: "ws://localhost:8080/exotel-stream?sample-rate=16000&mode=outbound&callId=2",
    callerId: "04045900249",
    config: { accountSid: "acct_123", apiKey: "real_key_1234567890", apiToken: "real_tok_1234567890" },
  });
  assert.equal(localRes.ok, false);
  assert.match(localRes.message, /PUBLIC_WSS_HOST/i);

  const originalFetch = global.fetch;
  global.fetch = async () => ({
    ok: false,
    status: 401,
    text: async () => JSON.stringify({ RestException: { Status: 401, Message: "Invalid API credentials" } }),
  });
  try {
    const errRes = await triggerExotelOutboundCall({
      targetNumber: "09876543210",
      streamUrl: "wss://voice.example.com/exotel-stream?sample-rate=16000&mode=outbound&callId=3",
      callerId: "04045900249",
      config: { accountSid: "acct_123", apiKey: "real_key_1234567890", apiToken: "real_tok_1234567890" },
    });
    assert.equal(errRes.ok, false);
    assert.equal(errRes.status, 401);
    assert.equal(errRes.error, "Invalid API credentials");
    assert.equal(errRes.message, "Invalid API credentials");
  } finally {
    global.fetch = originalFetch;
  }
});

test("live-audio bridge: monitor receives caller+AI PCM & drops mic; takeover clears Exotel, mutes AI & forwards mic; end_call closes WS", async () => {
  const sentEvents = [];
  const appJson = [];
  const appPcm = [];
  const statuses = [];
  let closedReason = null;
  let llmCalls = 0;

  const session = createExotelSession({
    sendJson: (payload) => sentEvents.push(payload),
    config: {
      sarvamApiKey: "test-key",
      sampleRate: 8000, // Verify 16kHz app mic resamples cleanly to 8kHz Exotel stream
      defaultLanguage: "en-IN",
      greetingText: "Hello from Kavitha!",
      vadEnergyThreshold: 400,
      vadSilenceMs: 250,
      vadMinSpeechMs: 150,
      enableSilenceWatchdog: false,
      enableDurationCap: false,
    },
    greetingCache: new Map([[8000, makePcmFrame(100, 500, 8000)]]),
    supabaseLogger: {
      enabled: true,
      ensureCall: async () => "550e8400-e29b-41d4-a716-446655440991",
      fetchUserContext: async () => ({ customInstructions: "", vipContacts: [] }),
      logTurn: async () => true,
      uploadRecording: async () => null,
      saveCallSummary: async () => true,
      updateCallStatus: async (_id, s) => statuses.push(s),
      finalizeCall: async () => {},
      subscribeCallNudges: () => () => {},
    },
    sttFn: async () => ({ transcript: "Hello", languageCode: "en-IN" }),
    llmFn: async () => {
      llmCalls++;
      return "AI should be muted after takeover.";
    },
    ttsStreamFn: async (_text, opts) => {
      const pcm = makePcmFrame(50, 700, 8000);
      opts.onChunk(pcm);
      return { streamedBytes: pcm.length, ttfaMs: 5 };
    },
    summaryFn: async () => null,
    transferFn: triggerExotelTransfer,
    onCloseSocket: (reason) => {
      closedReason = reason;
    },
  });

  let clientClosed = false;
  const detach = session.attachLiveAudioClient({
    sendJson: (msg) => appJson.push(msg),
    sendBinary: (buf) => appPcm.push(buf),
    close: () => {
      clientClosed = true;
    },
  });

  assert.equal(appJson[0].type, "status");
  assert.equal(appJson[0].mode, "monitor");

  // 1. Start call -> AI greeting streams to both Exotel AND attached live-audio monitor (resampled 8k -> 16k)
  await session.handleMessage({
    event: "start",
    stream_sid: "MZ_LIVE_1",
    start: { call_sid: "CA_LIVE_1", media_format: { sample_rate: "8000" } },
  });
  await flush();
  assert.ok(appPcm.length >= 1, "Monitor should receive AI greeting PCM");
  assert.equal(appPcm[0].length, makePcmFrame(100, 500, 8000).length * 2, "8kHz greeting must resample to 16kHz");

  const mediaCountBeforeMicDrop = sentEvents.filter((e) => e.event === "media").length;
  const pcmCountBeforeCaller = appPcm.length;

  // 2. Incoming binary mic frame during monitor mode MUST be strictly dropped
  await session.handleLiveAudioMessage(makePcmFrame(40, 900, 16000), true);
  assert.equal(
    sentEvents.filter((e) => e.event === "media").length,
    mediaCountBeforeMicDrop,
    "Monitor mode must drop app mic frames"
  );

  // 3. Incoming caller PCM from Exotel MUST stream to monitor client
  await session.handleMessage({
    event: "media",
    media: { payload: makePcmFrame(40, 800, 8000).toString("base64") },
  });
  assert.ok(appPcm.length > pcmCountBeforeCaller, "Monitor should receive caller PCM");

  // 4. Instant takeover via JSON {"type":"takeover"}
  await session.handleLiveAudioMessage(JSON.stringify({ type: "takeover" }), false);
  assert.equal(session.getState().mode, "human");
  assert.equal(session.getState().takenOver, true);
  assert.ok(sentEvents.some((e) => e.event === "clear"), "Takeover must emit Exotel clear");
  assert.ok(appJson.some((m) => m.type === "status" && m.mode === "human"));
  assert.ok(statuses.includes("taken_over"));

  // AI auto-replies/nudges must stay muted after takeover
  const nudgeOk = await session.injectNudge("Should not speak");
  assert.equal(nudgeOk, false);
  assert.equal(llmCalls, 0);

  // 5. App mic 16kHz PCM frames MUST forward to Exotel (resampled to 8kHz, 320-byte aligned) and record
  const recordedBeforeMic = session.getState().recordedBytes;
  const mediaBeforeHumanMic = sentEvents.filter((e) => e.event === "media").length;
  await session.handleLiveAudioMessage(makePcmFrame(60, 1100, 16000), true); // 1920B @16k -> 960B @8k -> 3x320B
  const forwardedMedia = sentEvents.filter((e) => e.event === "media").slice(mediaBeforeHumanMic);
  assert.ok(forwardedMedia.length >= 1, "Human mode must forward mic PCM to Exotel");
  const totalForwardedBytes = forwardedMedia.reduce(
    (sum, ev) => sum + Buffer.from(ev.media.payload, "base64").length,
    0
  );
  assert.equal(totalForwardedBytes % 320, 0, "Forwarded Exotel frames must be 320-byte aligned");
  assert.ok(session.getState().recordedBytes > recordedBeforeMic, "Human mic must be recorded");

  // Caller PCM still reaches app in human mode
  const pcmBeforeHumanCaller = appPcm.length;
  await session.handleMessage({
    event: "media",
    media: { payload: makePcmFrame(40, 800, 8000).toString("base64") },
  });
  assert.ok(appPcm.length > pcmBeforeHumanCaller, "Human mode must continue streaming caller PCM to app");

  // 6. {"type":"end_call"} cleanly terminates Exotel WS and live-audio client
  await session.handleLiveAudioMessage(JSON.stringify({ type: "end_call" }), false);
  await flush();
  assert.equal(session.getState().closed, true);
  assert.equal(closedReason, "app_end_call");
  assert.equal(clientClosed, true);
  detach();
});



