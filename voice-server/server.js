/**
 * EchoAssist Cloud Voice Server
 * Exotel /exotel-stream (?sample-rate=16000&mode=inbound|outbound&callId=...)
 *   <-> Sarvam AI saaras:v4 Realtime STT WS (fallback: saaras:v3)
 *   <-> Streaming Gemini 2.5 Flash LLM (clause-chunked, fallback: Sarvam V2)
 *   <-> Sarvam AI bulbul:v4-flash TTS WS (native 16kHz/8kHz linear16, fallback: bulbul:v3)
 *   <-> LiveKit Cloud <-> Supabase Realtime
 *
 * All secrets are read STRICTLY from process.env (never hardcoded).
 */

require("dotenv").config();
const http = require("http");
const crypto = require("crypto");
const express = require("express");
const WebSocket = require("ws");
const { AccessToken } = require("livekit-server-sdk");

const { DEFAULT_SAMPLE_RATE } = require("./audio");
const {
  isConfiguredSecret,
  createSarvamSttStream,
  transcribeSarvamStt,
  streamAiReply,
  generateAiReply,
  generateCallSummary,
  streamSarvamWsPcm,
  synthesizeSarvamPcm,
  triggerExotelOutboundCall,
  triggerExotelTransfer,
  SupabaseCallLogger,
} = require("./services");
const { createExotelSession } = require("./session");

const PORT = Number(process.env.PORT || 8080);
const SARVAM_API_KEY = (process.env.SARVAM_API_KEY || "").trim();
const GEMINI_API_KEY = (process.env.GEMINI_API_KEY || "").trim();
const useGemini = isConfiguredSecret(GEMINI_API_KEY) && !process.env.LLM_BASE_URL;
const DEFAULT_EXOTEL_SAMPLE_RATE = Number(process.env.EXOTEL_SAMPLE_RATE || 16000);

const webSocketFactory = (url, opts) => new WebSocket(url, opts);

const config = {
  sarvamApiKey: SARVAM_API_KEY,
  sarvamSttModel: (process.env.SARVAM_STT_MODEL || "saaras:v4").trim(),
  sarvamSttMode: (process.env.SARVAM_STT_MODE || "fast").trim(),
  sarvamSttLanguage: (process.env.SARVAM_STT_LANGUAGE || "").trim(),
  sarvamTtsModel: (process.env.SARVAM_TTS_MODEL || "bulbul:v4-flash").trim(),
  sarvamTtsSpeaker: (process.env.SARVAM_TTS_SPEAKER || "priya").trim(),
  sarvamTtsPace: Number(process.env.SARVAM_TTS_PACE || 1.05),
  sarvamTtsTemperature: Number(process.env.SARVAM_TTS_TEMPERATURE || 0.7),
  defaultLanguage: (process.env.DEFAULT_LANGUAGE || "te-IN").trim(),
  sampleRate: DEFAULT_EXOTEL_SAMPLE_RATE,
  fillerDelayMs: Number(process.env.FILLER_DELAY_MS || 600),
  fillerText: (process.env.FILLER_TEXT || "ఒక్క నిమిషం అండి.").trim(),
  llmBaseUrl: (
    process.env.LLM_BASE_URL ||
    (useGemini
      ? "https://generativelanguage.googleapis.com/v1beta/openai/chat/completions"
      : "https://api.sarvam.ai/v2/chat/completions")
  ).trim(),
  llmModel: (
    process.env.LLM_MODEL ||
    (useGemini ? "gemini-2.5-flash" : "sarvam-105b-conversations")
  ).trim(),
  llmApiKey: (process.env.LLM_API_KEY || (useGemini ? GEMINI_API_KEY : SARVAM_API_KEY)).trim(),
  llmMaxTokens: Number(process.env.LLM_MAX_TOKENS || 85),
  assistantOwnerName: (process.env.ASSISTANT_OWNER_NAME || "the user").trim(),
  assistantInstructions: (process.env.ASSISTANT_INSTRUCTIONS || "").trim(),
  greetingText: (
    process.env.GREETING_TEXT ||
    "హలో అండి! నేను కవిత, ఎకో అసిస్ట్ అసిస్టెంట్‌ని. వారు ఇప్పుడు బిజీగా ఉన్నారు, ఎవరు మాట్లాడుతున్నారు?"
  ).trim(),
  vadEnergyThreshold: Number(process.env.VAD_ENERGY_THRESHOLD || 450),
  vadSilenceMs: Number(process.env.VAD_SILENCE_MS || 350),
  vadMinSpeechMs: Number(process.env.VAD_MIN_SPEECH_MS || 220),
  vadMaxUtteranceMs: Number(process.env.VAD_MAX_UTTERANCE_MS || 10000),
  enableBargeIn: String(process.env.ENABLE_BARGE_IN || "true").toLowerCase() !== "false",
  maxCallDurationSec: Number(process.env.MAX_CALL_DURATION_SEC || 180),
  durationWrapUpLeadSec: Number(process.env.DURATION_WRAPUP_LEAD_SEC || 15),
  silenceCheckInMs: Number(process.env.SILENCE_CHECKIN_MS || 10000),
  silenceHangupMs: Number(process.env.SILENCE_HANGUP_MS || 18000),
  hangupAckTimeoutMs: Number(process.env.HANGUP_ACK_TIMEOUT_MS || 2500),
  exotelAccountSid: (process.env.EXOTEL_ACCOUNT_SID || "").trim(),
  exotelSubdomain: (process.env.EXOTEL_SUBDOMAIN || "api.exotel.com").trim(),
  exotelExophone: (process.env.EXOTEL_EXOPHONE || "04045900249").trim(),
  exotelApiKey: (process.env.EXOTEL_API_KEY || "").trim(),
  exotelApiToken: (process.env.EXOTEL_API_TOKEN || "").trim(),
  publicWssHost: (process.env.PUBLIC_WSS_HOST || "").trim(),
  takeoverForwardNumber: (process.env.TAKEOVER_FORWARD_NUMBER || "").trim(),
  defaultOwnerUserId: (process.env.SUPABASE_CALL_OWNER_USER_ID || "").trim(),
  webSocketFactory,
};

const LIVEKIT_URL = (process.env.LIVEKIT_URL || "").trim();
const LIVEKIT_API_KEY = (process.env.LIVEKIT_API_KEY || "").trim();
const LIVEKIT_API_SECRET = (process.env.LIVEKIT_API_SECRET || "").trim();

const supabaseLogger = new SupabaseCallLogger({
  supabaseUrl: process.env.SUPABASE_URL,
  serviceRoleKey: process.env.SUPABASE_SERVICE_ROLE_KEY,
  defaultOwnerUserId: config.defaultOwnerUserId,
  webSocketFactory,
});

const greetingCache = new Map();
const fillerCache = new Map();
// Lookup map by callSid or supabaseCallId; activeCallSet counts unique live calls accurately.
const activeSessions = new Map();
const activeCallSet = new Set();
const pendingOutboundCalls = new Map();

async function warmAudioCaches(sampleRate = DEFAULT_EXOTEL_SAMPLE_RATE) {
  if (!isConfiguredSecret(config.sarvamApiKey)) return;
  try {
    const [greetingPcm, fillerPcm] = await Promise.all([
      synthesizeSarvamPcm(config.greetingText, {
        apiKey: config.sarvamApiKey,
        languageCode: config.defaultLanguage,
        speaker: config.sarvamTtsSpeaker,
        model: config.sarvamTtsModel,
        sampleRate,
        pace: config.sarvamTtsPace,
        temperature: config.sarvamTtsTemperature,
      }),
      synthesizeSarvamPcm(config.fillerText, {
        apiKey: config.sarvamApiKey,
        languageCode: config.defaultLanguage,
        speaker: config.sarvamTtsSpeaker,
        model: config.sarvamTtsModel,
        sampleRate,
        pace: config.sarvamTtsPace,
        temperature: config.sarvamTtsTemperature,
      }),
    ]);
    if (greetingPcm && greetingPcm.length > 0) {
      greetingCache.set(sampleRate, greetingPcm);
      console.log(`[Warmup] Greeting cached (${sampleRate}Hz, ${greetingPcm.length} bytes)`);
    }
    if (fillerPcm && fillerPcm.length > 0) {
      fillerCache.set(sampleRate, fillerPcm);
      console.log(`[Warmup] Filler clip cached (${sampleRate}Hz, ${fillerPcm.length} bytes)`);
    }
  } catch (err) {
    console.warn("[Warmup] Audio pre-cache skipped:", err.message);
  }
}

const app = express();
app.use(express.json());
app.use(express.urlencoded({ extended: true }));

app.get("/health", (_req, res) => {
  res.json({
    ok: true,
    exophone: config.exotelExophone,
    sampleRate: config.sampleRate,
    sttModel: config.sarvamSttModel,
    sttMode: config.sarvamSttMode,
    ttsModel: config.sarvamTtsModel,
    ttsSpeaker: config.sarvamTtsSpeaker,
    ttsPace: config.sarvamTtsPace,
    llmModel: config.llmModel,
    llmProvider: useGemini ? "gemini-streaming" : "sarvam-or-custom",
    vadSilenceMs: config.vadSilenceMs,
    fillerDelayMs: config.fillerDelayMs,
    greetingCached: greetingCache.size > 0,
    fillerCached: fillerCache.size > 0,
    activeCalls: activeCallSet.size,
    maxCallDurationSec: config.maxCallDurationSec,
    pendingOutbound: pendingOutboundCalls.size,
    sarvamReady: isConfiguredSecret(config.sarvamApiKey),
    llmReady: isConfiguredSecret(config.llmApiKey),
    livekitReady: Boolean(LIVEKIT_URL && isConfiguredSecret(LIVEKIT_API_KEY) && isConfiguredSecret(LIVEKIT_API_SECRET)),
    supabaseReady: supabaseLogger.enabled,
    bargeInEnabled: config.enableBargeIn,
    liveAudioBridgeReady: true,
    outboundReady: true,
    takeoverReady: true,
    exotelOutboundReady: Boolean(
      config.exotelAccountSid &&
      isConfiguredSecret(config.exotelApiKey) &&
      isConfiguredSecret(config.exotelApiToken)
    ),
    publicWssHostSet: Boolean(config.publicWssHost),
  });
});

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
 * "Ask AI to Call" — Outbound AI call trigger.
 * Accepts `{ targetNumber, taskInstructions, language, ownerUserId, callId }`.
 * Triggers Exotel `/v1/Accounts/{sid}/Calls/connect.json` with `StreamType=bidirectional`
 * pointing to `wss://<host>/exotel-stream?sample-rate=16000&mode=outbound&callId=<id>`.
 */
app.post("/api/calls/outbound", async (req, res) => {
  const targetNumber = String(req.body?.targetNumber || "").trim();
  const taskInstructions = String(req.body?.taskInstructions || "").trim();
  const language = String(req.body?.language || config.defaultLanguage).trim();
  const ownerUserId = String(req.body?.ownerUserId || config.defaultOwnerUserId || "").trim();
  const requestedCallId = String(req.body?.callId || "").trim();

  if (!targetNumber) {
    return res.status(400).json({ ok: false, error: "targetNumber is required" });
  }
  if (!taskInstructions) {
    return res.status(400).json({ ok: false, error: "taskInstructions is required" });
  }

  const callId =
    (await supabaseLogger.ensureCall({
      customCallId: requestedCallId || undefined,
      ownerUserId,
      callerNumber: targetNumber,
      language,
    })) ||
    requestedCallId ||
    crypto.randomUUID();

  const rawHost =
    config.publicWssHost ||
    String(req.headers["x-forwarded-host"] || req.headers.host || `localhost:${PORT}`).split(",")[0].trim();
  const cleanHost = rawHost
    .replace(/^https?:\/\//i, "")
    .replace(/^wss?:\/\//i, "")
    .replace(/\/+$/, "");
  const isLocalHost = /^(localhost|127\.0\.0\.1|0\.0\.0\.0|10\.0\.2\.2)(:|$)/i.test(cleanHost);
  const wsProto = isLocalHost ? "ws" : "wss";
  const streamUrl =
    `${wsProto}://${cleanHost}` +
    `/exotel-stream?sample-rate=${config.sampleRate}&mode=outbound&callId=${encodeURIComponent(callId)}`;

  pendingOutboundCalls.set(callId, {
    targetNumber,
    taskInstructions,
    language,
    ownerUserId,
    createdAt: Date.now(),
  });
  // Expire unclaimed outbound metadata after 5 minutes
  setTimeout(() => pendingOutboundCalls.delete(callId), 5 * 60 * 1000).unref?.();

  const exotel = await triggerExotelOutboundCall({
    targetNumber,
    streamUrl,
    callerId: config.exotelExophone,
    customField: callId,
    config: {
      accountSid: config.exotelAccountSid,
      subdomain: config.exotelSubdomain,
      apiKey: config.exotelApiKey,
      apiToken: config.exotelApiToken,
    },
  });

  if (!exotel.ok) {
    pendingOutboundCalls.delete(callId);
    console.warn(`[Outbound] Failed callId=${callId} target=${targetNumber}: ${exotel.error || exotel.message || "unknown"}`);
  }

  return res.status(exotel.ok ? 200 : 502).json({
    ok: exotel.ok,
    callId,
    mode: exotel.mode,
    targetNumber,
    taskInstructions,
    language,
    streamUrl,
    error: exotel.ok ? undefined : exotel.error || exotel.message || "Failed to place outbound call.",
    message: exotel.message || (exotel.ok ? "Outbound AI call placed via Exotel." : exotel.error || "Failed to place outbound call."),
    exotel,
  });
});

app.post("/api/calls/:id/takeover", async (req, res) => {
  const callId = String(req.params.id || "").trim();
  const targetPhone = String(req.body?.targetPhone || config.takeoverForwardNumber || "").trim();
  const session = activeSessions.get(callId);
  if (session) {
    const result = await session.takeover(targetPhone);
    return res.json(result);
  }
  const fallbackResult = await triggerExotelTransfer(callId, targetPhone, {
    accountSid: config.exotelAccountSid,
    subdomain: config.exotelSubdomain,
    apiKey: config.exotelApiKey,
    apiToken: config.exotelApiToken,
    callerId: config.exotelExophone,
  });
  return res.json({ ...fallbackResult, sessionActive: false });
});

app.all("/exotel-flow", (req, res) => {
  const from = req.query.From || req.body?.From || "unknown";
  console.log(`[Exotel] Incoming call webhook from=${from}`);
  res.json({
    status: "ok",
    exophone: config.exotelExophone,
    streamPath: `/exotel-stream?sample-rate=${config.sampleRate}`,
  });
});

const server = http.createServer(app);
const wss = new WebSocket.Server({ noServer: true });
const liveAudioWss = new WebSocket.Server({ noServer: true });

server.on("upgrade", (request, socket, head) => {
  const pathname = new URL(request.url || "/", "http://localhost").pathname;
  if (pathname === "/exotel-stream") {
    wss.handleUpgrade(request, socket, head, (ws) => {
      wss.emit("connection", ws, request);
    });
    return;
  }
  const liveMatch = pathname.match(/^\/live-audio\/([^/]+)$/);
  if (liveMatch) {
    liveAudioWss.handleUpgrade(request, socket, head, (ws) => {
      liveAudioWss.emit("connection", ws, request, decodeURIComponent(liveMatch[1]));
    });
    return;
  }
  socket.destroy();
});

liveAudioWss.on("connection", (ws, _request, callIdParam) => {
  const targetId = String(callIdParam || "").trim();
  const session = activeSessions.get(targetId);
  if (!session) {
    ws.send(JSON.stringify({ type: "status", mode: "not_found", callId: targetId }));
    ws.close(4404, "call_session_not_found");
    return;
  }

  const clientHandle = {
    sendJson: (payload) => {
      if (ws.readyState === WebSocket.OPEN) {
        ws.send(JSON.stringify(payload));
      }
    },
    sendBinary: (pcmBuffer) => {
      if (ws.readyState === WebSocket.OPEN && pcmBuffer?.length > 0) {
        ws.send(pcmBuffer, { binary: true });
      }
    },
    close: (code = 1000, reason = "call_ended") => {
      if (ws.readyState === WebSocket.OPEN || ws.readyState === WebSocket.CONNECTING) {
        try {
          ws.close(code, String(reason).slice(0, 80));
        } catch {
          // ignore
        }
      }
    },
  };

  const detach = session.attachLiveAudioClient(clientHandle);

  ws.on("message", (data, isBinary) => {
    void session.handleLiveAudioMessage(data, Boolean(isBinary));
  });
  ws.on("close", () => detach());
  ws.on("error", () => detach());
});

wss.on("connection", (ws, request) => {
  const urlParams = new URL(request.url || "/exotel-stream", "http://localhost").searchParams;
  const queryRate = Number(urlParams.get("sample-rate") || config.sampleRate || DEFAULT_SAMPLE_RATE);
  const queryMode = urlParams.get("mode") === "outbound" ? "outbound" : "inbound";
  const queryCallId = String(urlParams.get("callId") || "").trim();
  const outboundMeta = queryCallId ? pendingOutboundCalls.get(queryCallId) : null;
  if (queryCallId && outboundMeta) pendingOutboundCalls.delete(queryCallId);

  const session = createExotelSession({
    sendJson: (payload) => {
      if (ws.readyState === WebSocket.OPEN) {
        ws.send(JSON.stringify(payload));
      }
    },
    config: {
      ...config,
      sampleRate: queryRate,
      callMode: queryMode,
      customCallId: queryCallId || undefined,
      taskInstructions: outboundMeta?.taskInstructions || "",
      defaultLanguage: outboundMeta?.language || config.defaultLanguage,
      defaultOwnerUserId: outboundMeta?.ownerUserId || config.defaultOwnerUserId,
    },
    greetingCache,
    fillerCache,
    supabaseLogger,
    sttFn: transcribeSarvamStt,
    sttStreamFactory: createSarvamSttStream,
    llmFn: generateAiReply,
    llmStreamFn: streamAiReply,
    ttsStreamFn: streamSarvamWsPcm,
    summaryFn: generateCallSummary,
    transferFn: triggerExotelTransfer,
    onRegister: (id, api) => {
      if (id) activeSessions.set(id, api);
      if (api) activeCallSet.add(api);
    },
    onUnregister: (callSid, supabaseCallId, api) => {
      if (callSid) activeSessions.delete(callSid);
      if (supabaseCallId) activeSessions.delete(supabaseCallId);
      if (api) activeCallSet.delete(api);
    },
    onCloseSocket: (reason) => {
      if (ws.readyState === WebSocket.OPEN || ws.readyState === WebSocket.CONNECTING) {
        try {
          ws.close(1000, String(reason || "call_ended").slice(0, 80));
        } catch {
          // ignore
        }
      }
    },
  });

  ws.on("message", (raw) => {
    try {
      const msg = JSON.parse(raw.toString());
      void session.handleMessage(msg);
    } catch (err) {
      console.error("[Exotel WS] invalid JSON:", err.message);
    }
  });

  ws.on("close", () => {
    void session.cleanup();
  });

  ws.on("error", (err) => {
    console.error("[Exotel WS] socket error:", err.message);
    void session.cleanup();
  });
});

server.listen(PORT, () => {
  console.log(
    `EchoAssist Voice Server listening on :${PORT} (ExoPhone ${config.exotelExophone}, ${config.sampleRate}Hz, STT=${config.sarvamSttModel}/${config.sarvamSttMode}, LLM=${config.llmModel}, TTS=${config.sarvamTtsModel}/${config.sarvamTtsSpeaker}, VAD=${config.vadSilenceMs}ms, Filler=${config.fillerDelayMs}ms)`
  );
  void warmAudioCaches(config.sampleRate);
  if (config.sampleRate !== DEFAULT_SAMPLE_RATE) {
    void warmAudioCaches(DEFAULT_SAMPLE_RATE);
  }
});
