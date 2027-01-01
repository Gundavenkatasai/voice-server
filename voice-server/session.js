/**
 * Exotel Voicebot WebSocket session orchestrator (zero external npm dependencies).
 * Strictly isolated per-connection state — zero shared mutable globals across concurrent calls.
 * Supports:
 *  - Wideband 16kHz & narrowband 8kHz linear16 PCM streams (matching ?sample-rate= query param)
 *  - Real-time Sarvam `saaras:v4` STT WebSocket streaming with fallback to `saaras:v3` REST
 *  - Clause-chunked streaming LLM -> TTS pipeline (<0.8s target TTFA)
 *  - 600ms soft filler acknowledgement clip if LLM first token is slow
 *  - Inbound screening AND Outbound "Ask AI to Call" (`mode=outbound` + `taskInstructions`)
 *  - 3-Layer Auto-Hangup:
 *      1) Intent-based `[END_CALL]` signal (stripped before TTS, waits for final `mark` ack or 2.5s safety timer)
 *      2) Dead-air silence watchdog (10s polite check-in, 18s total silence goodbye + close)
 *      3) Hard duration cap (`MAX_CALL_DURATION_SEC`, default 180s — wrap-up at 165s, force-close at 180s)
 *  - Barge-in `clear`/`mark`/`dropUntil` adapted from exotel/Agent-Stream (MIT License)
 */

const {
  DEFAULT_SAMPLE_RATE,
  EXOTEL_CHUNK_ALIGNMENT,
  pcmDurationMs,
  pcmRms,
  createWavBuffer,
  resamplePcm,
  chunkForExotel,
  VadTurnDetector,
} = require("./audio");
const { buildOutboundOpeningLine, extractEndCallSignal } = require("./services");

const BARGE_IN_FRAMES_REQUIRED = 2;
const BARGE_IN_DROP_MS = 800; // Ignore delayed in-flight TTS packets right after interruption
const MAX_RECORDING_BYTES = 12 * 1024 * 1024; // Safety cap for cloud free-tier RAM
const DEFAULT_MAX_CALL_DURATION_SEC = 180;
const DEFAULT_DURATION_WARN_LEAD_SEC = 15;
const DEFAULT_SILENCE_CHECKIN_MS = 10000;
const DEFAULT_SILENCE_HANGUP_MS = 18000;
const DEFAULT_HANGUP_ACK_TIMEOUT_MS = 2500;
const END_CALL_MARK_NAME = "end_call_final";

function getOutgoingChunkBytes(sampleRate) {
  // 100ms frame aligned to 320 bytes (1600 bytes @ 8kHz, 3200 bytes @ 16kHz)
  const raw = Math.round(sampleRate * 0.1 * 2);
  return Math.max(320, raw - (raw % 320));
}

function createExotelSession({
  sendJson,
  config,
  greetingCache,
  fillerCache = new Map(),
  supabaseLogger,
  sttFn,
  sttStreamFactory = null,
  llmFn,
  llmStreamFn = null,
  ttsStreamFn,
  summaryFn,
  transferFn,
  onRegister,
  onUnregister,
  onCloseSocket,
}) {
  const sessionStartedAt = Date.now();
  let streamSid = null;
  let callSid = null;
  let supabaseCallId = null;
  let ownerUserId = null;
  let callerNumber = "Unknown";
  let callMode = config.callMode === "outbound" ? "outbound" : "inbound";
  let taskInstructions = String(config.taskInstructions || "").trim();
  let userCustomInstructions = config.assistantInstructions || "";
  let sampleRate = Number(config.sampleRate || DEFAULT_SAMPLE_RATE);
  let currentLanguage = config.defaultLanguage || "te-IN";
  let greeted = false;
  let closed = false;
  let cleaningUp = false;
  let cleanupPromise = null;
  let takenOver = false;
  let sessionMode = "monitor"; // "monitor" (user listens, muted) | "human" (0-second in-app takeover)
  let fillerUsedCount = 0;

  // Connected Android /live-audio/:callId bridge clients
  const liveAudioClients = new Set();
  let appMicRemainder = Buffer.alloc(0);
  const LIVE_AUDIO_SAMPLE_RATE = 16000;

  // 3-layer auto-hangup state (strictly per-session)
  const maxCallDurationMs = Math.max(100, Number(config.maxCallDurationSec ?? DEFAULT_MAX_CALL_DURATION_SEC) * 1000);
  const warnLeadMs = Math.min(
    Math.floor(maxCallDurationMs * 0.5),
    Math.max(50, Number(config.durationWrapUpLeadSec ?? DEFAULT_DURATION_WARN_LEAD_SEC) * 1000)
  );
  const silenceCheckInMs = Math.max(20, Number(config.silenceCheckInMs ?? DEFAULT_SILENCE_CHECKIN_MS));
  const silenceHangupMs = Math.max(
    silenceCheckInMs + 20,
    Number(config.silenceHangupMs ?? DEFAULT_SILENCE_HANGUP_MS)
  );
  const hangupAckTimeoutMs = Math.max(50, Number(config.hangupAckTimeoutMs ?? DEFAULT_HANGUP_ACK_TIMEOUT_MS));

  let pendingHangup = false;
  let hangupReason = null;
  let hangupSafetyTimer = null;
  let silenceCheckInTimer = null;
  let silenceHangupTimer = null;
  let silenceCheckInSent = false;
  let durationWarnTimer = null;
  let maxDurationTimer = null;
  let durationWarned = false;

  // Exotel framing counters (adapted from exotel/Agent-Stream MIT)
  let seqNum = 1;
  let chunkNum = 1;
  let dropUntil = 0;

  let activeGeneration = 0;
  let activeTtsAbort = null;
  let activeLlmAbort = null;
  let playbackEndsAt = 0;
  let bargeInFrameCount = 0;
  let processingTurn = false;
  let pendingUtterance = null;
  let pendingTranscript = null;
  let unsubscribeNudges = () => {};
  let supabaseReadyPromise = null;
  let sttWsStream = null;

  const history = [];
  const transcriptTurns = [];
  const recordedChunks = [];
  let recordedBytes = 0;

  let vad = new VadTurnDetector({
    sampleRate,
    energyThreshold: config.vadEnergyThreshold,
    silenceMs: config.vadSilenceMs,
    minSpeechMs: config.vadMinSpeechMs,
    maxUtteranceMs: config.vadMaxUtteranceMs,
  });

  function clearSilenceTimers() {
    if (silenceCheckInTimer) {
      clearTimeout(silenceCheckInTimer);
      silenceCheckInTimer = null;
    }
    if (silenceHangupTimer) {
      clearTimeout(silenceHangupTimer);
      silenceHangupTimer = null;
    }
  }

  function clearDurationTimers() {
    if (durationWarnTimer) {
      clearTimeout(durationWarnTimer);
      durationWarnTimer = null;
    }
    if (maxDurationTimer) {
      clearTimeout(maxDurationTimer);
      maxDurationTimer = null;
    }
  }

  function clearHangupTimers() {
    if (hangupSafetyTimer) {
      clearTimeout(hangupSafetyTimer);
      hangupSafetyTimer = null;
    }
  }

  function clearAllTimers() {
    clearSilenceTimers();
    clearDurationTimers();
    clearHangupTimers();
  }

  function checkInLine() {
    if (currentLanguage.startsWith("hi")) return "Hello, are you still there? हेलो, क्या आप सुन रहे हैं?";
    if (currentLanguage.startsWith("en")) return "Hello, are you still there? హలో, ఉన్నారా అండి?";
    return "Hello, are you still there? హలో, ఉన్నారా అండి?";
  }

  function silenceGoodbyeLine() {
    if (currentLanguage.startsWith("en")) return "I didn't hear anything, so I'll end the call now. Please call back anytime.";
    if (currentLanguage.startsWith("hi")) return "आवाज़ नहीं आ रही है, अभी कॉल काट रही हूँ। आप बाद में कॉल कर सकते हैं।";
    return "సరే అండి, మీ మాటలు వినిపించట్లేదు. ఇప్పుడు కాల్ కట్ చేస్తున్నాను, మళ్ళీ కాల్ చేయండి.";
  }

  function durationWrapUpLine() {
    if (currentLanguage.startsWith("en")) return "I need to wrap up this call shortly. I'll pass your message right along.";
    if (currentLanguage.startsWith("hi")) return "कॉल का समय पूरा होने वाला है, मैं आपका संदेश तुरंत पहुँचा दूँगी।";
    return "కాల్ సమయం పూర్తవుతోంది అండి, మీ మెసేజ్ వెంటనే వారికి చెప్తాను.";
  }

  function resetSilenceWatchdog() {
    clearSilenceTimers();
    silenceCheckInSent = false;
  }

  function armSilenceWatchdog() {
    clearSilenceTimers();
    if (closed || takenOver || pendingHangup || !greeted) return;
    if (config.enableSilenceWatchdog === false) return;

    const waitAfterPlaybackMs = Math.max(0, playbackEndsAt - Date.now());
    silenceCheckInSent = false;

    silenceCheckInTimer = setTimeout(() => {
      if (closed || takenOver || pendingHangup || processingTurn || silenceCheckInSent) return;
      silenceCheckInSent = true;
      const gen = activeGeneration;
      void speakAndLog(checkInLine(), currentLanguage, gen, null, { rearmSilence: false });
    }, waitAfterPlaybackMs + silenceCheckInMs);

    silenceHangupTimer = setTimeout(() => {
      if (closed || takenOver || pendingHangup || processingTurn) return;
      void playGoodbyeAndHangup("silence_timeout");
    }, waitAfterPlaybackMs + silenceHangupMs);

    silenceCheckInTimer.unref?.();
    silenceHangupTimer.unref?.();
  }

  function armDurationTimers() {
    clearDurationTimers();
    if (config.enableDurationCap === false) return;

    const warnAtMs = Math.max(20, maxCallDurationMs - warnLeadMs);
    durationWarnTimer = setTimeout(() => {
      if (closed || takenOver || pendingHangup || durationWarned) return;
      durationWarned = true;
      void speakAndLog(durationWrapUpLine(), currentLanguage, activeGeneration, null, { rearmSilence: false });
    }, warnAtMs);

    maxDurationTimer = setTimeout(() => {
      if (closed) return;
      hangupReason = hangupReason || "max_duration";
      void cleanupAndCloseSocket("max_duration");
    }, maxCallDurationMs);

    durationWarnTimer.unref?.();
    maxDurationTimer.unref?.();
  }

  async function cleanupAndCloseSocket(reason) {
    await cleanup();
    if (typeof onCloseSocket === "function") {
      try {
        onCloseSocket(reason || hangupReason || "ended");
      } catch {
        // ignore close error
      }
    }
  }

  function scheduleGracefulHangup(reason = "intent_end_call") {
    if (closed || pendingHangup) return;
    pendingHangup = true;
    hangupReason = reason;
    clearSilenceTimers();

    if (streamSid) {
      emit("mark", {
        mark: {
          name: END_CALL_MARK_NAME,
          timestamp: String(Math.max(0, Date.now() - sessionStartedAt)),
        },
      });
    }

    clearHangupTimers();
    hangupSafetyTimer = setTimeout(() => {
      void cleanupAndCloseSocket(reason);
    }, hangupAckTimeoutMs);
    hangupSafetyTimer.unref?.();
  }

  async function playGoodbyeAndHangup(reason = "silence_timeout") {
    if (closed || pendingHangup) return;
    clearSilenceTimers();
    const gen = activeGeneration;
    await speakAndLog(silenceGoodbyeLine(), currentLanguage, gen, null, { rearmSilence: false });
    scheduleGracefulHangup(reason);
  }

  function emit(event, extra = {}) {
    if (closed) return;
    sendJson({
      event,
      ...(streamSid ? { stream_sid: streamSid } : {}),
      sequence_number: String(seqNum++),
      ...extra,
    });
  }

  function appendRecording(pcm) {
    if (!pcm || pcm.length === 0 || recordedBytes >= MAX_RECORDING_BYTES) return;
    const take = Math.min(pcm.length, MAX_RECORDING_BYTES - recordedBytes);
    recordedChunks.push(pcm.subarray(0, take));
    recordedBytes += take;
  }

  function broadcastLiveAudioJson(payload) {
    if (liveAudioClients.size === 0) return;
    for (const client of liveAudioClients) {
      try {
        client.sendJson?.(payload);
      } catch {
        // ignore dropped client
      }
    }
  }

  function broadcastLiveAudioPcm(pcmBuffer, sourceSampleRate = sampleRate) {
    if (!pcmBuffer || pcmBuffer.length === 0 || liveAudioClients.size === 0 || closed) return;
    const pcm16k =
      sourceSampleRate === LIVE_AUDIO_SAMPLE_RATE
        ? pcmBuffer
        : resamplePcm(pcmBuffer, sourceSampleRate, LIVE_AUDIO_SAMPLE_RATE);
    if (!pcm16k || pcm16k.length === 0) return;
    for (const client of liveAudioClients) {
      try {
        client.sendBinary?.(pcm16k);
      } catch {
        // ignore dropped client
      }
    }
  }

  function sendHumanMicPcmToExotel(pcm16kBuffer) {
    if (!pcm16kBuffer || pcm16kBuffer.length === 0 || closed || sessionMode !== "human") return;
    const resampled =
      sampleRate === LIVE_AUDIO_SAMPLE_RATE
        ? pcm16kBuffer
        : resamplePcm(pcm16kBuffer, LIVE_AUDIO_SAMPLE_RATE, sampleRate);
    if (!resampled || resampled.length === 0) return;

    // Record the user's live voice into the post-call WAV too
    appendRecording(resampled);

    if (!streamSid) return;
    const combined =
      appMicRemainder.length > 0 ? Buffer.concat([appMicRemainder, resampled]) : resampled;
    const { chunks, remainder } = chunkForExotel(combined, EXOTEL_CHUNK_ALIGNMENT);
    appMicRemainder = remainder;

    for (const chunk of chunks) {
      if (closed || sessionMode !== "human") break;
      const ts = Math.max(0, Date.now() - sessionStartedAt);
      emit("media", {
        media: {
          payload: chunk.toString("base64"),
          timestamp: String(ts),
          chunk: String(chunkNum++),
        },
      });
    }
  }

  function attachLiveAudioClient(client) {
    if (!client) return () => {};
    liveAudioClients.add(client);
    try {
      client.sendJson?.({
        type: "status",
        mode: sessionMode,
        callSid,
        callId: supabaseCallId || config.customCallId || null,
        sampleRate: LIVE_AUDIO_SAMPLE_RATE,
      });
    } catch {
      // ignore send error on dead socket
    }
    return () => {
      liveAudioClients.delete(client);
    };
  }

  async function endCallFromApp(reason = "app_end_call") {
    if (closed) return { ok: false, error: "Call session already closed" };
    hangupReason = reason;
    logTurnAsync("system", "Call ended from EchoAssist app.");
    broadcastLiveAudioJson({ type: "status", mode: "ended", reason });
    await cleanupAndCloseSocket(reason);
    return { ok: true, reason };
  }

  async function handleLiveAudioMessage(data, isBinary = false) {
    if (closed) return;
    if (isBinary) {
      // Strictly ignore user mic frames while in monitor (listen-in) mode
      if (sessionMode !== "human") return;
      const buf = Buffer.isBuffer(data) ? data : Buffer.from(data);
      sendHumanMicPcmToExotel(buf);
      return;
    }

    let msg = null;
    try {
      msg = typeof data === "string" || Buffer.isBuffer(data) ? JSON.parse(data.toString()) : data;
    } catch {
      return;
    }
    if (!msg || typeof msg !== "object") return;
    if (msg.type === "takeover") {
      await takeoverInstant();
      return;
    }
    if (msg.type === "end_call") {
      await endCallFromApp("app_end_call");
      return;
    }
    if (msg.type === "ping") {
      broadcastLiveAudioJson({ type: "pong", mode: sessionMode });
    }
  }

  function isAiSpeaking() {
    return Date.now() < playbackEndsAt;
  }

  function logTurnAsync(speaker, message) {
    if (!message) return;
    transcriptTurns.push({ speaker, message, createdAt: Date.now() });
    if (supabaseCallId) {
      void supabaseLogger.logTurn(supabaseCallId, speaker, message);
    } else if (supabaseReadyPromise) {
      void supabaseReadyPromise.then((id) => {
        if (id) void supabaseLogger.logTurn(id, speaker, message);
      });
    }
  }

  function cancelActiveSpeech(applyDropWindow = false) {
    activeGeneration++;
    if (applyDropWindow) {
      dropUntil = Date.now() + BARGE_IN_DROP_MS;
    }
    if (activeLlmAbort) {
      activeLlmAbort.abort();
      activeLlmAbort = null;
    }
    if (activeTtsAbort) {
      activeTtsAbort.abort();
      activeTtsAbort = null;
    }
  }

  function sendClearToExotel() {
    emit("clear", {});
    playbackEndsAt = 0;
  }

  function sendPcmFrames(pcmBuffer, generation) {
    if (!pcmBuffer || pcmBuffer.length === 0 || !streamSid || closed) return;
    if (generation !== activeGeneration || Date.now() < dropUntil) return;

    const frameSize = getOutgoingChunkBytes(sampleRate);
    const totalMs = pcmDurationMs(pcmBuffer.length, sampleRate);
    playbackEndsAt = Math.max(playbackEndsAt, Date.now()) + totalMs;
    appendRecording(pcmBuffer);
    // Stream AI voice live to any connected Listen-In /live-audio app client (16kHz mono PCM)
    broadcastLiveAudioPcm(pcmBuffer, sampleRate);

    for (let i = 0; i < pcmBuffer.length; i += frameSize) {
      if (closed || generation !== activeGeneration || Date.now() < dropUntil) return;
      const chunk = pcmBuffer.subarray(i, Math.min(pcmBuffer.length, i + frameSize));
      const ts = Math.max(0, Date.now() - sessionStartedAt);
      emit("media", {
        media: {
          payload: chunk.toString("base64"),
          timestamp: String(ts),
          chunk: String(chunkNum++),
        },
      });
    }

    emit("mark", {
      mark: {
        name: "playback_chunk",
        timestamp: String(Math.max(0, Date.now() - sessionStartedAt)),
      },
    });
  }

  async function synthesizeClause(text, languageCode, generation, precomputedPcm = null) {
    if (closed || generation !== activeGeneration || !text) return { ttfaMs: 0 };
    if (precomputedPcm && precomputedPcm.length > 0) {
      sendPcmFrames(precomputedPcm, generation);
      return { ttfaMs: 0 };
    }

    const abortController = new AbortController();
    activeTtsAbort = abortController;
    try {
      return await ttsStreamFn(text, {
        apiKey: config.sarvamApiKey,
        webSocketFactory: config.webSocketFactory,
        languageCode: languageCode || currentLanguage,
        speaker: config.sarvamTtsSpeaker,
        model: config.sarvamTtsModel,
        sampleRate,
        pace: config.sarvamTtsPace,
        temperature: config.sarvamTtsTemperature,
        signal: abortController.signal,
        onChunk: (alignedChunk) => {
          sendPcmFrames(alignedChunk, generation);
        },
      });
    } finally {
      if (activeTtsAbort === abortController) activeTtsAbort = null;
    }
  }

  async function speakAndLog(text, languageCode, generation, precomputedPcm = null, { rearmSilence = true } = {}) {
    if (closed || generation !== activeGeneration) return { ttfaMs: 0 };
    const { text: cleanText } = extractEndCallSignal(text);
    if (!cleanText) return { ttfaMs: 0 };
    history.push({ role: "assistant", content: cleanText });
    if (history.length > 14) history.splice(0, history.length - 14);
    logTurnAsync("ai", cleanText);
    const stats = await synthesizeClause(cleanText, languageCode, generation, precomputedPcm);
    if (rearmSilence && !pendingHangup && !closed && !takenOver) {
      armSilenceWatchdog();
    }
    return stats;
  }

  /**
   * Core turn runner: streams LLM response clause-by-clause into TTS, detects `[END_CALL]`
   * intent hangup signal, and fires a pre-cached soft filler clip if LLM first-token exceeds `fillerDelayMs`.
   */
  async function generateAndStreamReply(generation, sttMs = 0, turnStart = Date.now()) {
    const fillerDelayMs = Number(config.fillerDelayMs || 600);
    let sawFirstToken = false;
    let firstTtsTtfa = 0;
    let shouldEndCall = false;

    const fillerTimer = setTimeout(() => {
      if (sawFirstToken || closed || takenOver || generation !== activeGeneration) return;
      const fillerPcm = fillerCache.get(sampleRate) || null;
      if (fillerPcm && fillerPcm.length > 0) {
        fillerUsedCount++;
        sendPcmFrames(fillerPcm, generation);
      }
    }, fillerDelayMs);

    const llmAbort = new AbortController();
    activeLlmAbort = llmAbort;
    const llmStart = Date.now();
    let llmFirstTokenMs = 0;
    let clauseQueue = Promise.resolve();
    let fullReply = "";

    try {
      if (typeof llmStreamFn === "function") {
        fullReply = await llmStreamFn(history, {
          apiKey: config.llmApiKey,
          baseUrl: config.llmBaseUrl,
          model: config.llmModel,
          ownerName: config.assistantOwnerName,
          customInstructions: userCustomInstructions,
          preferredLanguage: currentLanguage,
          callMode,
          taskInstructions,
          maxTokens: config.llmMaxTokens,
          signal: llmAbort.signal,
          onFirstToken: () => {
            if (!sawFirstToken) {
              sawFirstToken = true;
              llmFirstTokenMs = Date.now() - llmStart;
              clearTimeout(fillerTimer);
            }
          },
          onClause: (clause) => {
            const parsed = extractEndCallSignal(clause);
            if (parsed.shouldEndCall) shouldEndCall = true;
            if (!parsed.text || closed || takenOver || generation !== activeGeneration) return;
            clauseQueue = clauseQueue.then(async () => {
              if (closed || takenOver || generation !== activeGeneration) return;
              const stats = await synthesizeClause(parsed.text, currentLanguage, generation);
              if (firstTtsTtfa === 0 && stats?.ttfaMs) {
                firstTtsTtfa = stats.ttfaMs;
              }
            });
          },
          onEndCallSignal: () => {
            shouldEndCall = true;
          },
        });
        await clauseQueue;
      } else {
        fullReply = await llmFn(history, {
          apiKey: config.llmApiKey,
          baseUrl: config.llmBaseUrl,
          model: config.llmModel,
          ownerName: config.assistantOwnerName,
          customInstructions: userCustomInstructions,
          preferredLanguage: currentLanguage,
          callMode,
          taskInstructions,
          maxTokens: config.llmMaxTokens,
        });
        sawFirstToken = true;
        llmFirstTokenMs = Date.now() - llmStart;
        clearTimeout(fillerTimer);
        const parsed = extractEndCallSignal(fullReply);
        if (parsed.shouldEndCall) shouldEndCall = true;
        fullReply = parsed.text;
        if (!closed && !takenOver && generation === activeGeneration && fullReply) {
          const stats = await synthesizeClause(fullReply, currentLanguage, generation);
          firstTtsTtfa = stats?.ttfaMs || 0;
        }
      }

      const finalParsed = extractEndCallSignal(fullReply);
      if (finalParsed.shouldEndCall) shouldEndCall = true;
      const cleanFinal = finalParsed.text;

      if (cleanFinal && !closed && !takenOver && generation === activeGeneration) {
        history.push({ role: "assistant", content: cleanFinal });
        if (history.length > 14) history.splice(0, history.length - 14);
        logTurnAsync("ai", cleanFinal);
      }

      if (shouldEndCall && !closed && !takenOver && generation === activeGeneration) {
        scheduleGracefulHangup("intent_end_call");
      } else if (!closed && !takenOver && !pendingHangup && generation === activeGeneration) {
        armSilenceWatchdog();
      }

      console.log(
        `[Latency ${callSid}] sr=${sampleRate}Hz stt=${sttMs}ms llm_ttft=${llmFirstTokenMs}ms tts_ttfa=${firstTtsTtfa}ms total=${Date.now() - turnStart}ms endCall=${shouldEndCall}`
      );
    } finally {
      clearTimeout(fillerTimer);
      if (activeLlmAbort === llmAbort) activeLlmAbort = null;
    }
  }

  async function handleCallerTranscript(transcript, languageCode, sttMs = 0) {
    if (closed || takenOver || pendingHangup || !transcript) return;
    resetSilenceWatchdog();
    if (processingTurn) {
      pendingTranscript = { transcript, languageCode };
      return;
    }
    processingTurn = true;
    const generation = ++activeGeneration;
    const turnStart = Date.now();
    try {
      if (languageCode) currentLanguage = languageCode;
      history.push({ role: "user", content: transcript });
      if (history.length > 14) history.splice(0, history.length - 14);
      logTurnAsync("caller", transcript);
      await generateAndStreamReply(generation, sttMs, turnStart);
    } catch (err) {
      console.error(`[Turn ${callSid}] failed:`, err.message);
    } finally {
      processingTurn = false;
      if (pendingTranscript && !closed && !takenOver && !pendingHangup) {
        const next = pendingTranscript;
        pendingTranscript = null;
        void handleCallerTranscript(next.transcript, next.languageCode, 0);
      } else if (pendingUtterance && !closed && !takenOver && !pendingHangup) {
        const nextBuf = pendingUtterance;
        pendingUtterance = null;
        void handleCallerUtterance(nextBuf);
      }
    }
  }

  async function handleCallerUtterance(pcmBuffer) {
    if (closed || takenOver || pendingHangup || !pcmBuffer || pcmBuffer.length === 0) return;
    resetSilenceWatchdog();

    if (processingTurn) {
      pendingUtterance = pcmBuffer;
      return;
    }

    processingTurn = true;
    const generation = ++activeGeneration;
    const turnStart = Date.now();
    try {
      const sttStart = Date.now();
      const { transcript, languageCode } = await sttFn(pcmBuffer, {
        apiKey: config.sarvamApiKey,
        sampleRate,
        model: config.sarvamSttModel,
        mode: config.sarvamSttMode || "fast",
        languageCode: config.sarvamSttLanguage,
      });
      const sttMs = Date.now() - sttStart;

      if (closed || takenOver || pendingHangup || generation !== activeGeneration || !transcript) return;

      if (languageCode) currentLanguage = languageCode;
      history.push({ role: "user", content: transcript });
      if (history.length > 14) history.splice(0, history.length - 14);
      logTurnAsync("caller", transcript);
      await generateAndStreamReply(generation, sttMs, turnStart);
    } catch (err) {
      console.error(`[Turn ${callSid}] failed:`, err.message);
    } finally {
      processingTurn = false;
      if (pendingTranscript && !closed && !takenOver && !pendingHangup) {
        const next = pendingTranscript;
        pendingTranscript = null;
        void handleCallerTranscript(next.transcript, next.languageCode, 0);
      } else if (pendingUtterance && !closed && !takenOver && !pendingHangup) {
        const nextBuf = pendingUtterance;
        pendingUtterance = null;
        void handleCallerUtterance(nextBuf);
      }
    }
  }

  async function injectNudge(nudgeText) {
    if (closed || takenOver || pendingHangup || !nudgeText) return false;
    const clean = String(nudgeText).trim();
    if (!clean) return false;

    resetSilenceWatchdog();
    logTurnAsync("system", `Nudge: ${clean}`);
    history.push({
      role: "user",
      content: `[Live instruction from the phone owner — follow immediately in 1 short polite sentence]: ${clean}`,
    });
    if (history.length > 14) history.splice(0, history.length - 14);

    cancelActiveSpeech(true);
    const generation = activeGeneration;
    await generateAndStreamReply(generation, 0, Date.now());
    return true;
  }

  /**
   * 0-second instant in-app takeover: flips session mode to "human", immediately stops AI speech
   * via Exotel `clear`, cancels in-flight LLM/TTS generation, pauses AI replies permanently for
   * this call, and switches /live-audio/:callId to forward user mic PCM directly to Exotel.
   */
  async function takeoverInstant({ emitHandoff = false } = {}) {
    if (closed) return { ok: false, error: "Call session already closed" };
    const alreadyHuman = sessionMode === "human";
    takenOver = true;
    sessionMode = "human";
    appMicRemainder = Buffer.alloc(0);
    clearSilenceTimers();
    clearDurationTimers();
    cancelActiveSpeech(true);
    sendClearToExotel();

    if (!alreadyHuman) {
      logTurnAsync("system", "You joined the call live — EchoAssist AI muted.");
      if (supabaseCallId) {
        void supabaseLogger.updateCallStatus(supabaseCallId, "taken_over");
      }
    }

    if (emitHandoff && !alreadyHuman) {
      const handoffLine = currentLanguage.startsWith("en")
        ? "Connecting you now, please hold on."
        : "ఇప్పుడే వారికి కనెక్ట్ చేస్తున్నాను అండి, ఒక్క నిమిషం.";
      await speakAndLog(handoffLine, currentLanguage, activeGeneration, null, { rearmSilence: false });
    }

    broadcastLiveAudioJson({
      type: "status",
      mode: "human",
      callSid,
      callId: supabaseCallId || config.customCallId || null,
      sampleRate: LIVE_AUDIO_SAMPLE_RATE,
    });

    return {
      ok: true,
      mode: "human",
      sessionActive: true,
      status: "live_human_takeover",
      message: "You are live on the call — EchoAssist AI muted.",
    };
  }

  async function takeover(targetPhone = config.takeoverForwardNumber) {
    if (closed) return { ok: false, error: "Call session already closed" };
    // When an in-app /live-audio client is connected, switch directly to 0-second human bridge
    // instead of initiating a second PSTN transfer call.
    if (liveAudioClients.size > 0) {
      return takeoverInstant({ emitHandoff: false });
    }
    const instant = await takeoverInstant({ emitHandoff: true });
    if (typeof transferFn !== "function") return instant;
    const transferRes = await transferFn(callSid || "unknown", targetPhone, {
      accountSid: config.exotelAccountSid,
      subdomain: config.exotelSubdomain,
      apiKey: config.exotelApiKey,
      apiToken: config.exotelApiToken,
      callerId: config.exotelExophone,
    });
    return {
      ...transferRes,
      sessionMode: "human",
      sessionActive: true,
    };
  }

  function cleanup() {
    if (cleanupPromise) return cleanupPromise;
    cleaningUp = true;
    closed = true;
    clearAllTimers();
    cleanupPromise = (async () => {
      try {
        unsubscribeNudges();
        sttWsStream?.close();
        sttWsStream = null;
        cancelActiveSpeech(true);
        appMicRemainder = Buffer.alloc(0);

        for (const client of liveAudioClients) {
          try {
            client.sendJson?.({ type: "status", mode: "ended", reason: hangupReason || "call_ended" });
            client.close?.(1000, hangupReason || "call_ended");
          } catch {
            // ignore
          }
        }
        liveAudioClients.clear();

        const durationSec = (Date.now() - sessionStartedAt) / 1000;
        let recordingPath = null;
        if (recordedBytes > 0 && supabaseCallId) {
          const wav = createWavBuffer(Buffer.concat(recordedChunks), sampleRate, 1);
          recordingPath = await supabaseLogger.uploadRecording(ownerUserId, supabaseCallId, wav);
        }

        let summary = null;
        if (summaryFn && transcriptTurns.length > 0) {
          summary = await summaryFn(transcriptTurns, {
            apiKey: config.llmApiKey,
            baseUrl: config.llmBaseUrl,
            model: config.llmModel,
            callerNumber,
          });
          if (supabaseCallId && summary) {
            await supabaseLogger.saveCallSummary(supabaseCallId, summary);
          }
        }

        await supabaseLogger.finalizeCall(supabaseCallId, durationSec, currentLanguage);
        return { callSid, supabaseCallId, durationSec, recordingPath, summary, hangupReason };
      } finally {
        if (onUnregister) onUnregister(callSid, supabaseCallId, api);
        cleaningUp = false;
      }
    })();
    return cleanupPromise;
  }

  async function handleMessage(msg) {
    if (!msg || typeof msg !== "object" || closed) return;
    if (msg.event === "connected") return;

    if (msg.event === "start") {
      const start = msg.start || {};
      streamSid = msg.stream_sid || start.stream_sid || `stream_${Date.now()}`;
      callSid = start.call_sid || `exo_${Date.now()}`;
      const reportedRate = Number(start.media_format?.sample_rate || config.sampleRate || DEFAULT_SAMPLE_RATE);
      if (reportedRate > 0 && reportedRate !== sampleRate) {
        sampleRate = reportedRate;
        vad = new VadTurnDetector({
          sampleRate,
          energyThreshold: config.vadEnergyThreshold,
          silenceMs: config.vadSilenceMs,
          minSpeechMs: config.vadMinSpeechMs,
          maxUtteranceMs: config.vadMaxUtteranceMs,
        });
      }

      const customParams = start.custom_parameters || {};
      if (customParams.mode === "outbound") callMode = "outbound";
      if (customParams.taskInstructions) taskInstructions = String(customParams.taskInstructions).trim();
      if (customParams.language) currentLanguage = String(customParams.language).trim();
      callerNumber = callMode === "outbound"
        ? (start.to || customParams.to || start.from || callerNumber)
        : (start.from || customParams.from || start.to || callerNumber);
      ownerUserId = customParams.user_id || config.defaultOwnerUserId || null;

      if (onRegister) onRegister(callSid, api);
      armDurationTimers();

      // Start Sarvam saaras:v4 realtime STT WebSocket stream when enabled
      if (typeof sttStreamFactory === "function") {
        sttWsStream = sttStreamFactory({
          apiKey: config.sarvamApiKey,
          webSocketFactory: config.webSocketFactory,
          model: config.sarvamSttModel,
          mode: config.sarvamSttMode || "fast",
          sampleRate,
          languageCode: config.sarvamSttLanguage,
          silenceDurationMs: config.vadSilenceMs,
          onTranscript: ({ transcript, languageCode }) => {
            if (!isAiSpeaking()) {
              void handleCallerTranscript(transcript, languageCode, 0);
            }
          },
          onError: () => {
            // Silently falls back to REST VAD path below
          },
        });
      }

      if (!greeted) {
        greeted = true;
        supabaseReadyPromise = Promise.all([
          supabaseLogger.ensureCall({
            customCallId: customParams.call_id || config.customCallId,
            ownerUserId,
            callerNumber,
            language: currentLanguage,
          }),
          typeof supabaseLogger.fetchUserContext === "function"
            ? supabaseLogger.fetchUserContext(ownerUserId)
            : Promise.resolve({ customInstructions: "", vipContacts: [] }),
        ]).then(([id, ctx]) => {
          supabaseCallId = id;
          if (ctx?.customInstructions) {
            userCustomInstructions = ctx.customInstructions;
          }
          if (id && onRegister) onRegister(id, api);
          if (id && typeof supabaseLogger.subscribeCallNudges === "function") {
            unsubscribeNudges = supabaseLogger.subscribeCallNudges(id, (nudge) => {
              void injectNudge(nudge);
            });
          }
          return id;
        });

        if (callMode === "outbound" && taskInstructions) {
          const outboundOpener = buildOutboundOpeningLine(
            config.assistantOwnerName || "the user",
            taskInstructions,
            currentLanguage
          );
          await speakAndLog(outboundOpener, currentLanguage, activeGeneration, null);
        } else {
          const cachedGreeting = greetingCache.get(sampleRate) || null;
          await speakAndLog(config.greetingText, currentLanguage, activeGeneration, cachedGreeting);
        }
      }
      return;
    }

    if (msg.event === "mark") {
      if (pendingHangup && msg.mark?.name === END_CALL_MARK_NAME) {
        clearHangupTimers();
        await cleanupAndCloseSocket(hangupReason || "intent_end_call");
        return;
      }
      if (msg.mark?.name === "clear" || msg.mark?.name === "interrupt") {
        cancelActiveSpeech(true);
        sendClearToExotel();
        vad.reset();
      }
      return;
    }

    if (msg.event === "clear") {
      cancelActiveSpeech(true);
      sendClearToExotel();
      vad.reset();
      return;
    }

    if (msg.event === "media") {
      const payload = msg.media?.payload;
      if (!payload || pendingHangup) return;
      const chunk = Buffer.from(payload, "base64");
      appendRecording(chunk);
      // Always stream incoming caller audio to the app (both in monitor and human takeover modes)
      broadcastLiveAudioPcm(chunk, sampleRate);

      if (!greeted || takenOver || sessionMode === "human") return;

      const rms = pcmRms(chunk);
      if (isAiSpeaking()) {
        if (!config.enableBargeIn) return;
        if (rms >= config.vadEnergyThreshold * 1.6) {
          bargeInFrameCount++;
          if (bargeInFrameCount >= BARGE_IN_FRAMES_REQUIRED) {
            resetSilenceWatchdog();
            cancelActiveSpeech(true);
            sendClearToExotel();
            vad.reset();
            bargeInFrameCount = 0;
            if (sttWsStream?.isOpen()) sttWsStream.sendPcm(chunk);
            else vad.push(chunk);
          }
        } else {
          bargeInFrameCount = 0;
        }
        return;
      }

      bargeInFrameCount = 0;
      if (rms >= config.vadEnergyThreshold) {
        if (!processingTurn && !pendingHangup && !takenOver) {
          armSilenceWatchdog();
        }
      }
      if (sttWsStream?.isOpen()) {
        sttWsStream.sendPcm(chunk);
        return;
      }

      // Graceful fallback to local VAD + saaras:v3 REST STT
      const { utterance } = vad.push(chunk);
      if (utterance) {
        void handleCallerUtterance(utterance);
      }
      return;
    }

    if (msg.event === "stop") {
      if (!sttWsStream?.isOpen() && !pendingHangup) {
        const leftover = vad.flush();
        if (leftover && !closed && !takenOver) {
          await handleCallerUtterance(leftover);
        }
      }
      await cleanup();
    }
  }

  const api = {
    handleMessage,
    handleLiveAudioMessage,
    attachLiveAudioClient,
    injectNudge,
    takeover,
    takeoverInstant,
    endCallFromApp,
    cleanup,
    getState: () => ({
      streamSid,
      callSid,
      supabaseCallId,
      sampleRate,
      callMode,
      mode: sessionMode,
      liveAudioClientCount: liveAudioClients.size,
      taskInstructions,
      currentLanguage,
      greeted,
      closed,
      cleaningUp,
      takenOver,
      pendingHangup,
      hangupReason,
      silenceCheckInSent,
      durationWarned,
      fillerUsedCount,
      turnCount: transcriptTurns.length,
      transcriptTurns: [...transcriptTurns],
      recordedBytes,
      dropUntil,
    }),
  };

  return api;
}

module.exports = {
  createExotelSession,
  getOutgoingChunkBytes,
  BARGE_IN_DROP_MS,
  END_CALL_MARK_NAME,
  DEFAULT_MAX_CALL_DURATION_SEC,
};
