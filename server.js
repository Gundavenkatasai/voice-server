/**
 * EchoAssist Cloud Voice Bridge (Exotel <-> Sarvam AI saaras:v3 + LLM + bulbul:v3 <-> LiveKit Cloud <-> Supabase).
 *
 * Full-duplex call loop:
 *  1. Greet caller with Sarvam TTS (bulbul:v3) streamed as 8kHz PCM chunks.
 *  2. Listen to incoming Exotel 8kHz PCM media frames with energy-based VAD + pre-roll + silence detection.
 *  3. Support barge-in via Exotel `clear` event if caller speaks over AI audio.
 *  4. Transcribe each caller utterance with Sarvam STT (saaras:v3).
 *  5. Generate a polite, concise Telugu/English reply via LLM (defaults to Sarvam V2 sarvam-105b-conversations).
 *  6. Synthesize reply with Sarvam TTS (bulbul:v3) and stream back to Exotel.
 *  7. Persist both caller & AI turns live to Supabase (`public.transcript_turns` under a valid `public.calls` UUID).
 *
 * All secrets are read STRICTLY from process.env (never hardcoded).
 */

require("dotenv").config();
const http = require("http");
const express = require("express");
const WebSocket = require("ws");
const { AccessToken } = require("livekit-server-sdk");

const { DEFAULT_SAMPLE_RATE, pcmDurationMs, pcmRms, VadTurnDetector } = require("./audio");
const {
  isConfiguredSecret,
  transcribeSarvamStt,
  generateAiReply,
  synthesizeSarvamPcm,
  SupabaseCallLogger,
} = require("./services");

const PORT = Number(process.env.PORT || 8080);
const SARVAM_API_KEY = (process.env.SARVAM_API_KEY || "").trim();
const SARVAM_STT_MODEL = (process.env.SARVAM_STT_MODEL || "saaras:v3").trim();
const SARVAM_STT_LANGUAGE = (process.env.SARVAM_STT_LANGUAGE || "").trim(); // Empty = auto-detect
const SARVAM_TTS_MODEL = (process.env.SARVAM_TTS_MODEL || "bulbul:v3").trim();
const SARVAM_TTS_SPEAKER = (process.env.SARVAM_TTS_SPEAKER || "priya").trim();
const DEFAULT_LANGUAGE = (process.env.DEFAULT_LANGUAGE || "te-IN").trim();

const LLM_BASE_URL = (process.env.LLM_BASE_URL || "https://api.sarvam.ai/v2/chat/completions").trim();
const LLM_MODEL = (process.env.LLM_MODEL || "sarvam-105b-conversations").trim();
const LLM_API_KEY = (process.env.LLM_API_KEY || SARVAM_API_KEY).trim();
const ASSISTANT_OWNER_NAME = (process.env.ASSISTANT_OWNER_NAME || "the user").trim();
const ASSISTANT_INSTRUCTIONS = (process.env.ASSISTANT_INSTRUCTIONS || "").trim();
const GREETING_TEXT = (
  process.env.GREETING_TEXT ||
  "నమస్కారం! నేను కవిత, మీ ఎకో అసిస్ట్ AI కాల్ అసిస్టెంట్‌ని. వారు ప్రస్తుతం బిజీగా ఉన్నారు. ఎవరు కాల్ చేస్తున్నారు?"
).trim();

const VAD_ENERGY_THRESHOLD = Number(process.env.VAD_ENERGY_THRESHOLD || 450);
const VAD_SILENCE_MS = Number(process.env.VAD_SILENCE_MS || 850);
const VAD_MIN_SPEECH_MS = Number(process.env.VAD_MIN_SPEECH_MS || 350);
const VAD_MAX_UTTERANCE_MS = Number(process.env.VAD_MAX_UTTERANCE_MS || 12000);
const ENABLE_BARGE_IN = String(process.env.ENABLE_BARGE_IN || "true").toLowerCase() !== "false";

const LIVEKIT_URL = (process.env.LIVEKIT_URL || "").trim();
const LIVEKIT_API_KEY = (process.env.LIVEKIT_API_KEY || "").trim();
const LIVEKIT_API_SECRET = (process.env.LIVEKIT_API_SECRET || "").trim();
const EXOTEL_EXOPHONE = (process.env.EXOTEL_EXOPHONE || "04045900249").trim();

const supabaseLogger = new SupabaseCallLogger({
  supabaseUrl: process.env.SUPABASE_URL,
  serviceRoleKey: process.env.SUPABASE_SERVICE_ROLE_KEY,
  defaultOwnerUserId: process.env.SUPABASE_CALL_OWNER_USER_ID,
});

const OUTGOING_CHUNK_BYTES = 1600; // 100ms of 8kHz 16-bit mono PCM (multiple of 320 bytes)
const BARGE_IN_FRAMES_REQUIRED = 2;

const app = express();
app.use(express.json());
app.use(express.urlencoded({ extended: true }));

app.get("/health", (_req, res) => {
  res.json({
    ok: true,
    exophone: EXOTEL_EXOPHONE,
    sttModel: SARVAM_STT_MODEL,
    ttsModel: SARVAM_TTS_MODEL,
    llmModel: LLM_MODEL,
    sarvamReady: isConfiguredSecret(SARVAM_API_KEY),
    llmReady: isConfiguredSecret(LLM_API_KEY),
    livekitReady: Boolean(LIVEKIT_URL && isConfiguredSecret(LIVEKIT_API_KEY) && isConfiguredSecret(LIVEKIT_API_SECRET)),
    supabaseReady: supabaseLogger.enabled,
    supabaseDefaultOwnerSet: Boolean(supabaseLogger.defaultOwnerUserId),
    bargeInEnabled: ENABLE_BARGE_IN,
  });
});

/**
 * Generates a short-lived LiveKit token so the Android app can listen/barge-in ("Take Over")
 * on a live Exotel-bridged AI room.
 */
app.post("/livekit-token", async (req, res) => {
  try {
    if (!isConfiguredSecret(LIVEKIT_API_KEY) || !isConfiguredSecret(LIVEKIT_API_SECRET)) {
      return res.status(503).json({ error: "LiveKit credentials not configured" });
    }
    const roomName = String(req.body?.roomName || `echo-${Date.now()}`).slice(0, 80);
    const identity = String(req.body?.identity || "echoassist-user").slice(0, 80);
    const at = new AccessToken(LIVEKIT_API_KEY, LIVEKIT_API_SECRET, { identity });
    at.addGrant({ roomJoin: true, room: roomName, canPublish: true, canSubscribe: true });
    const token = await at.toJwt();
    res.json({ url: LIVEKIT_URL, roomName, token });
  } catch (err) {
    res.status(500).json({ error: String(err.message || err) });
  }
});

/**
 * Exotel Flow Passthru / Stream endpoint.
 * Point your Exotel App (ID 1426711) Voicebot / Stream applet to:
 *   wss://<your-deployed-host>/exotel-stream
 */
app.all("/exotel-flow", (req, res) => {
  const from = req.query.From || req.body?.From || "unknown";
  console.log(`[Exotel] Incoming call webhook from=${from}`);
  res.json({ status: "ok", exophone: EXOTEL_EXOPHONE, streamPath: "/exotel-stream" });
});

const server = http.createServer(app);
const wss = new WebSocket.Server({ server, path: "/exotel-stream" });

wss.on("connection", (ws) => {
  const sessionStartedAt = Date.now();
  let streamSid = null;
  let callSid = null;
  let supabaseCallId = null;
  let sampleRate = DEFAULT_SAMPLE_RATE;
  let currentLanguage = DEFAULT_LANGUAGE;
  let greeted = false;
  let closed = false;

  let activeGeneration = 0; // Incremented on barge-in or hangup to cancel stale playback/replies
  let playbackEndsAt = 0;
  let bargeInFrameCount = 0;
  let processingTurn = false;
  let pendingUtterance = null;

  const history = [];
  let vad = new VadTurnDetector({
    sampleRate,
    energyThreshold: VAD_ENERGY_THRESHOLD,
    silenceMs: VAD_SILENCE_MS,
    minSpeechMs: VAD_MIN_SPEECH_MS,
    maxUtteranceMs: VAD_MAX_UTTERANCE_MS,
  });

  function isAiSpeaking() {
    return Date.now() < playbackEndsAt;
  }

  function clearExotelAudio() {
    if (!streamSid || ws.readyState !== WebSocket.OPEN) return;
    ws.send(JSON.stringify({ event: "clear", stream_sid: streamSid }));
    playbackEndsAt = 0;
  }

  function streamPcmToExotel(pcmBuffer, generation) {
    if (!pcmBuffer || pcmBuffer.length === 0 || !streamSid || ws.readyState !== WebSocket.OPEN) {
      return;
    }
    if (generation !== activeGeneration || closed) return;

    const totalMs = pcmDurationMs(pcmBuffer.length, sampleRate);
    playbackEndsAt = Math.max(playbackEndsAt, Date.now()) + totalMs;

    for (let i = 0; i < pcmBuffer.length; i += OUTGOING_CHUNK_BYTES) {
      if (closed || generation !== activeGeneration || ws.readyState !== WebSocket.OPEN) {
        return;
      }
      const chunk = pcmBuffer.subarray(i, Math.min(pcmBuffer.length, i + OUTGOING_CHUNK_BYTES));
      ws.send(
        JSON.stringify({
          event: "media",
          stream_sid: streamSid,
          media: { payload: chunk.toString("base64") },
        })
      );
    }
  }

  async function speakAndLog(text, languageCode, generation) {
    if (closed || generation !== activeGeneration) return;
    history.push({ role: "assistant", content: text });
    if (history.length > 14) history.splice(0, history.length - 14);

    // Log AI message immediately to Supabase Realtime while TTS generates
    const logPromise = supabaseLogger.logTurn(supabaseCallId, "ai", text);
    const pcm = await synthesizeSarvamPcm(text, {
      apiKey: SARVAM_API_KEY,
      languageCode: languageCode || currentLanguage,
      speaker: SARVAM_TTS_SPEAKER,
      model: SARVAM_TTS_MODEL,
      sampleRate,
    });
    if (pcm && !closed && generation === activeGeneration) {
      streamPcmToExotel(pcm, generation);
    }
    await logPromise;
  }

  async function handleCallerUtterance(pcmBuffer) {
    if (closed || !pcmBuffer || pcmBuffer.length === 0) return;

    // If a turn is already in flight, retain the latest utterance to process next
    if (processingTurn) {
      pendingUtterance = pcmBuffer;
      return;
    }

    processingTurn = true;
    const generation = ++activeGeneration;
    try {
      const { transcript, languageCode } = await transcribeSarvamStt(pcmBuffer, {
        apiKey: SARVAM_API_KEY,
        sampleRate,
        model: SARVAM_STT_MODEL,
        languageCode: SARVAM_STT_LANGUAGE,
      });

      if (closed || generation !== activeGeneration) return;
      if (!transcript) return;

      if (languageCode) currentLanguage = languageCode;
      console.log(`[Caller ${callSid}] (${currentLanguage}): ${transcript}`);

      history.push({ role: "user", content: transcript });
      if (history.length > 14) history.splice(0, history.length - 14);

      const logCallerPromise = supabaseLogger.logTurn(supabaseCallId, "caller", transcript);

      const replyText = await generateAiReply(history, {
        apiKey: LLM_API_KEY,
        baseUrl: LLM_BASE_URL,
        model: LLM_MODEL,
        ownerName: ASSISTANT_OWNER_NAME,
        customInstructions: ASSISTANT_INSTRUCTIONS,
        preferredLanguage: currentLanguage,
      });

      await logCallerPromise;
      if (closed || generation !== activeGeneration) return;

      console.log(`[AI ${callSid}] (${currentLanguage}): ${replyText}`);
      await speakAndLog(replyText, currentLanguage, generation);
    } catch (err) {
      console.error(`[Turn ${callSid}] failed:`, err.message);
    } finally {
      processingTurn = false;
      if (pendingUtterance && !closed) {
        const next = pendingUtterance;
        pendingUtterance = null;
        void handleCallerUtterance(next);
      }
    }
  }

  async function cleanup() {
    if (closed) return;
    closed = true;
    activeGeneration++;
    const durationSec = (Date.now() - sessionStartedAt) / 1000;
    console.log(`[Exotel WS] closed callSid=${callSid} duration=${Math.round(durationSec)}s`);
    await supabaseLogger.finalizeCall(supabaseCallId, durationSec, currentLanguage);
  }

  ws.on("message", async (raw) => {
    try {
      const msg = JSON.parse(raw.toString());

      if (msg.event === "connected") {
        console.log("[Exotel WS] connected");
        return;
      }

      if (msg.event === "start") {
        const start = msg.start || {};
        streamSid = msg.stream_sid || start.stream_sid || null;
        callSid = start.call_sid || `exo_${Date.now()}`;
        const reportedRate = Number(start.media_format?.sample_rate || DEFAULT_SAMPLE_RATE);
        if (reportedRate > 0 && reportedRate !== sampleRate) {
          sampleRate = reportedRate;
          vad = new VadTurnDetector({
            sampleRate,
            energyThreshold: VAD_ENERGY_THRESHOLD,
            silenceMs: VAD_SILENCE_MS,
            minSpeechMs: VAD_MIN_SPEECH_MS,
            maxUtteranceMs: VAD_MAX_UTTERANCE_MS,
          });
        }

        const customParams = start.custom_parameters || {};
        const callerNumber = start.from || customParams.from || "Unknown";
        console.log(`[Exotel WS] start callSid=${callSid} from=${callerNumber} sampleRate=${sampleRate}`);

        if (!greeted) {
          greeted = true;
          supabaseCallId = await supabaseLogger.ensureCall({
            customCallId: customParams.call_id,
            ownerUserId: customParams.user_id,
            callerNumber,
            language: currentLanguage,
          });
          const greetingGeneration = activeGeneration;
          await speakAndLog(GREETING_TEXT, currentLanguage, greetingGeneration);
        }
        return;
      }

      if (msg.event === "media") {
        const payload = msg.media?.payload;
        if (!payload || !greeted) return;
        const chunk = Buffer.from(payload, "base64");

        // Handle barge-in when the caller speaks over active AI audio
        if (isAiSpeaking()) {
          if (!ENABLE_BARGE_IN) return;
          const rms = pcmRms(chunk);
          if (rms >= VAD_ENERGY_THRESHOLD * 1.6) {
            bargeInFrameCount++;
            if (bargeInFrameCount >= BARGE_IN_FRAMES_REQUIRED) {
              console.log(`[Barge-in ${callSid}] clearing queued AI audio`);
              activeGeneration++;
              clearExotelAudio();
              vad.reset();
              bargeInFrameCount = 0;
              vad.push(chunk);
            }
          } else {
            bargeInFrameCount = 0;
          }
          return;
        }

        bargeInFrameCount = 0;
        const { utterance } = vad.push(chunk);
        if (utterance) {
          void handleCallerUtterance(utterance);
        }
        return;
      }

      if (msg.event === "stop") {
        const leftover = vad.flush();
        if (leftover && !closed) {
          await handleCallerUtterance(leftover);
        }
        await cleanup();
      }
    } catch (err) {
      console.error("[Exotel WS] error:", err.message);
    }
  });

  ws.on("close", () => {
    void cleanup();
  });

  ws.on("error", (err) => {
    console.error(`[Exotel WS] socket error callSid=${callSid}:`, err.message);
    void cleanup();
  });
});

server.listen(PORT, () => {
  console.log(
    `EchoAssist Voice Server listening on :${PORT} (ExoPhone ${EXOTEL_EXOPHONE}, STT=${SARVAM_STT_MODEL}, LLM=${LLM_MODEL}, TTS=${SARVAM_TTS_MODEL})`
  );
});
