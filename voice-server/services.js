/**
 * External service adapters for EchoAssist Voice Server:
 *  - Sarvam AI STT: saaras:v4 Realtime WebSocket (`fast` mode, 350ms silence) with fallback to saaras:v3 REST
 *  - LLM Reply Handler: streaming Gemini 2.5 Flash (SSE clause-chunked) or Sarvam/OpenAI-compatible fallback
 *  - Sarvam AI TTS: bulbul:v4-flash WebSocket streaming (native 16kHz/8kHz linear16) with fallback to bulbul:v3 HTTP/REST
 *  - Exotel Outbound API: POST /v1/Accounts/{sid}/Calls/connect.json (StreamType=bidirectional)
 *  - Supabase Realtime call & transcript_turns logger (uses SUPABASE_SERVICE_ROLE_KEY strictly from env)
 */

const {
  createWavBuffer,
  stripWavHeader,
  padPcmToMultiple,
  detectSpeechLanguage,
  PcmFrameAligner,
  EXOTEL_CHUNK_ALIGNMENT,
} = require("./audio");

const UUID_REGEX = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

function isConfiguredSecret(value) {
  return Boolean(value && !value.includes("YOUR_"));
}

function isUuid(value) {
  return typeof value === "string" && UUID_REGEX.test(value.trim());
}

/**
 * Cleans LLM output so TTS reads natural spoken prose without markdown, dashes, or hidden reasoning tags.
 */
function extractEndCallSignal(text) {
  if (!text || typeof text !== "string") return { text: "", shouldEndCall: false };
  const shouldEndCall = /\[END_CALL\]/i.test(text);
  const stripped = text.replace(/\[END_CALL\]/gi, "").trim();
  return { text: stripped, shouldEndCall };
}

function sanitizeForSpeech(text) {
  if (!text || typeof text !== "string") return "";
  return text
    .replace(/\[END_CALL\]/gi, "")
    .replace(/<think>[\s\S]*?<\/think>/gi, "")
    .replace(/```[\s\S]*?```/g, "")
    .replace(/[—–]+/g, ", ")
    .replace(/[*_~`#>\[\]()•·]+/g, " ")
    .replace(/\s+([,?!.])/g, "$1")
    .replace(/\s+/g, " ")
    .trim();
}

/**
 * Extracts the next speakable clause/sentence from a streaming LLM buffer so TTS begins
 * immediately on the first natural pause instead of waiting for the full completion.
 */
function extractSpeakableClause(buffer, isFinal = false) {
  if (!buffer) return { clause: "", rest: "" };
  const sanitizedBuf = buffer.replace(/\[END_CALL\]/gi, "");
  if (isFinal) {
    return { clause: sanitizeForSpeech(sanitizedBuf), rest: "" };
  }
  // If an incomplete control tag like "[END_" is trailing, hold it back until complete
  const openIdx = sanitizedBuf.lastIndexOf("[");
  const closeIdx = sanitizedBuf.lastIndexOf("]");
  const safeSlice = openIdx > closeIdx ? sanitizedBuf.slice(0, openIdx) : sanitizedBuf;
  const heldTail = openIdx > closeIdx ? sanitizedBuf.slice(openIdx) : "";

  // Prefer sentence terminators (. ? ! ।)
  const sentMatch = safeSlice.match(/([\s\S]*?[.?!।\n])(\s+|$)/);
  if (sentMatch && sentMatch[1].trim().length >= 8) {
    const rest = safeSlice.slice(sentMatch[0].length) + heldTail;
    return { clause: sanitizeForSpeech(sentMatch[1]), rest };
  }
  // Otherwise split at a comma/semicolon once enough words have arrived for natural prosody
  const commaMatch = safeSlice.match(/([\s\S]{18,}?[,;])(\s+)/);
  if (commaMatch) {
    const rest = safeSlice.slice(commaMatch[0].length) + heldTail;
    return { clause: sanitizeForSpeech(commaMatch[1]), rest };
  }
  return { clause: "", rest: sanitizedBuf };
}

function buildSystemPrompt(ownerName = "the user", customInstructions = "", options = {}) {
  const mode = options?.mode === "outbound" ? "outbound" : "inbound";
  const taskInstructions = String(options?.taskInstructions || "").trim();
  const extra = customInstructions.trim()
    ? `\nSpecial rules from ${ownerName}: ${customInstructions.trim()}`
    : "";
  const outboundBlock =
    mode === "outbound" && taskInstructions
      ? `\nOUTBOUND CALL GOAL: You called the recipient on behalf of ${ownerName}. ` +
        `Execute this task politely and directly right from the start: "${taskInstructions}". ` +
        `Confirm the key answer/time/detail in 1 short turn and wrap up warmly.`
      : "";
  return (
    `You are Kavitha, a warm, calm, human-sounding personal phone assistant acting on behalf of ${ownerName}. ` +
    `Speak naturally like a real friendly Indian assistant on a phone call — NEVER like a stiff translator or IVR menu.\n` +
    `LANGUAGE & STYLE:\n` +
    `- Match the caller's exact language and vibe.\n` +
    `- If they speak Telugu or Tenglish, reply in natural everyday spoken Telugu (Telugu script, easy conversational words like "హలో అండి", "సరే అండి", "చెప్పండి", "వెంటనే చెప్తాను", "గేట్ దగ్గర పెట్టేయండి"). Avoid heavy textbook words.\n` +
    `- If they speak Hindi, reply in warm everyday spoken Hindi.\n` +
    `- If they speak English, reply in warm, natural Indian English ("Got it, I'll pass that right along!", "Sure, please leave it at the gate.").\n` +
    `- Keep EVERY reply ultra-short: 1 to 2 crisp spoken sentences (8 to 20 words max) so responses stay fast and conversational.\n` +
    `- Do NOT repeat your introduction after the greeting. Do NOT ask multiple questions at once.\n` +
    `- Plain spoken words only: no markdown, no bullets, no emojis, no brackets, no parentheses.\n` +
    `- Handle deliveries simply, refuse spam/OTP/PAN requests politely, flag urgent calls warmly, and give a brief friendly bye when wrapping up.\n` +
    `- AUTO-HANGUP SIGNAL: When the caller says goodbye ("bye", "okay thanks", "sare", "cut chestunna", "thank you bye") or the conversation goal is fully complete, give a brief warm goodbye and append the exact token [END_CALL] at the very end of your reply. Never say it out loud.` +
    extra +
    outboundBlock
  );
}

/**
 * Builds the immediate Second-0 opening line for inbound or outbound calls.
 */
function buildOutboundOpeningLine(ownerName, taskInstructions, languageCode = "te-IN") {
  const cleanTask = sanitizeForSpeech(taskInstructions || "");
  if (languageCode.startsWith("en")) {
    return cleanTask
      ? `Hi, this is Kavitha calling on behalf of ${ownerName}. ${cleanTask}`
      : `Hi, this is Kavitha, ${ownerName}'s assistant. Just calling to share a quick update.`;
  }
  if (languageCode.startsWith("hi")) {
    return cleanTask
      ? `नमस्ते जी, मैं कविता बोल रही हूँ ${ownerName} की तरफ से। ${cleanTask}`
      : `नमस्ते जी, मैं कविता बोल रही हूँ ${ownerName} की असिस्टेंट।`;
  }
  return cleanTask
    ? `హలో అండి! నేను కవిత, ${ownerName} తరఫున కాల్ చేస్తున్నాను. ${cleanTask}`
    : `హలో అండి! నేను కవిత, ${ownerName} అసిస్టెంట్‌ని.`;
}

/**
 * Opens a Sarvam `saaras:v4` Realtime WebSocket STT session (`fast` mode, 350ms silence).
 * Returns `{ sendPcm, close, ready }` or `null` if WebSocket isn't configured.
 */
function createSarvamSttStream(options = {}) {
  const {
    apiKey,
    webSocketFactory,
    model = "saaras:v4",
    mode = "fast",
    sampleRate = 16000,
    languageCode = "",
    silenceDurationMs = 350,
    onTranscript,
    onError,
  } = options;

  if (!isConfiguredSecret(apiKey) || typeof webSocketFactory !== "function" || typeof onTranscript !== "function") {
    return null;
  }

  try {
    const params = new URLSearchParams({
      model,
      mode,
      sample_rate: String(sampleRate),
      silence_duration_ms: String(silenceDurationMs),
    });
    if (languageCode && languageCode !== "auto") {
      params.set("language-code", languageCode);
    }
    const url = `wss://api.sarvam.ai/speech-to-text-realtime/ws?${params.toString()}`;
    const socket = webSocketFactory(url, {
      headers: { "Api-Subscription-Key": apiKey },
    });
    let closed = false;
    let isOpen = false;
    let hasErrored = false;

    socket.on("open", () => {
      isOpen = true;
      try {
        socket.send(
          JSON.stringify({
            type: "config",
            data: {
              model,
              mode,
              sample_rate: sampleRate,
              encoding: "linear16",
              silence_duration_ms: silenceDurationMs,
              ...(languageCode && languageCode !== "auto" ? { language_code: languageCode } : {}),
            },
          })
        );
      } catch {
        // ignore send errors on immediate close
      }
    });

    socket.on("message", (raw) => {
      try {
        const msg = JSON.parse(raw.toString());
        const text = String(msg?.transcript || msg?.data?.transcript || msg?.text || "").trim();
        const isFinal =
          msg?.is_final !== false &&
          msg?.type !== "partial" &&
          msg?.type !== "interim" &&
          Boolean(text);
        if (isFinal) {
          const lang = String(msg?.language_code || msg?.data?.language_code || languageCode || "te-IN").trim();
          onTranscript({ transcript: text, languageCode: lang });
        }
      } catch {
        // ignore malformed frames
      }
    });

    socket.on("error", (err) => {
      hasErrored = true;
      if (typeof onError === "function") onError(err);
    });

    socket.on("close", () => {
      isOpen = false;
      closed = true;
    });

    return {
      isAvailable: () => !closed && !hasErrored,
      isOpen: () => isOpen && !closed && !hasErrored,
      sendPcm: (pcmBuffer) => {
        if (closed || !isOpen || !pcmBuffer || pcmBuffer.length === 0) return false;
        try {
          socket.send(
            JSON.stringify({
              audio: {
                data: pcmBuffer.toString("base64"),
                sample_rate: String(sampleRate),
                encoding: "audio/wav",
              },
            })
          );
          return true;
        } catch {
          return false;
        }
      },
      close: () => {
        closed = true;
        try {
          socket.close();
        } catch {
          // ignore
        }
      },
    };
  } catch (err) {
    if (typeof onError === "function") onError(err);
    return null;
  }
}

/**
 * REST fallback for Sarvam AI Speech-to-Text (defaults to `saaras:v3` when v4 WS is unavailable).
 */
async function transcribeSarvamStt(pcmBuffer, options = {}) {
  const {
    apiKey,
    sampleRate = 16000,
    model = "saaras:v3",
    mode = "transcribe",
    languageCode = "",
    timeoutMs = 8000,
  } = options;

  if (!isConfiguredSecret(apiKey)) {
    return { transcript: "", languageCode: languageCode || "te-IN", skipped: true };
  }
  if (!pcmBuffer || pcmBuffer.length < sampleRate * 0.18 * 2) {
    return { transcript: "", languageCode: languageCode || "te-IN", skipped: true };
  }

  // REST fallback safely uses saaras:v3 if caller passed saaras:v4
  const restModel = model === "saaras:v4" ? "saaras:v3" : model;
  const wavBuffer = createWavBuffer(pcmBuffer, sampleRate, 1);
  const form = new FormData();
  form.append("file", new Blob([wavBuffer], { type: "audio/wav" }), "utterance.wav");
  form.append("model", restModel);
  form.append("mode", mode === "fast" ? "transcribe" : mode);
  if (languageCode && languageCode !== "auto") {
    form.append("language_code", languageCode);
  }

  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), timeoutMs);
  try {
    const resp = await fetch("https://api.sarvam.ai/speech-to-text", {
      method: "POST",
      headers: {
        "api-subscription-key": apiKey,
      },
      body: form,
      signal: controller.signal,
    });

    if (!resp.ok) {
      const errBody = await resp.text().catch(() => "");
      console.error(`[Sarvam STT ${restModel}] HTTP ${resp.status}: ${errBody.slice(0, 200)}`);
      return { transcript: "", languageCode: languageCode || "te-IN", error: `HTTP ${resp.status}` };
    }

    const data = await resp.json();
    const transcript = String(data?.transcript || "").trim();
    const detectedLang = String(data?.language_code || languageCode || "te-IN").trim();
    return { transcript, languageCode: detectedLang };
  } catch (err) {
    console.error("[Sarvam STT] request failed:", err.message);
    return { transcript: "", languageCode: languageCode || "te-IN", error: err.message };
  } finally {
    clearTimeout(timer);
  }
}

/**
 * Generates a concise reply via streaming SSE (`gemini-2.5-flash` or configured OpenAI-compatible LLM),
 * emitting each speakable clause via `onClause(text)` so TTS begins on the very first clause.
 */
async function streamAiReply(history, options = {}) {
  const {
    apiKey,
    baseUrl = "https://generativelanguage.googleapis.com/v1beta/openai/chat/completions",
    model = "gemini-2.5-flash",
    ownerName = "the user",
    customInstructions = "",
    preferredLanguage = "te-IN",
    callMode = "inbound",
    taskInstructions = "",
    timeoutMs = 8000,
    maxTokens = 85,
    signal,
    onFirstToken,
    onClause,
    onEndCallSignal,
  } = options;

  const fallback =
    preferredLanguage.startsWith("en")
      ? "Got it, I'll pass that along right away. Anything else?"
      : preferredLanguage.startsWith("hi")
      ? "जी ठीक है, मैं तुरंत बता दूँगी।"
      : "సరే అండి, నోట్ చేసుకున్నాను. వెంటనే వారికి చెప్తాను.";

  if (!isConfiguredSecret(apiKey)) {
    if (typeof onFirstToken === "function") onFirstToken();
    if (typeof onClause === "function") onClause(fallback);
    return fallback;
  }

  const messages = [
    { role: "system", content: buildSystemPrompt(ownerName, customInstructions, { mode: callMode, taskInstructions }) },
    ...history.slice(-10),
  ];
  const headers = {
    "Content-Type": "application/json",
    Authorization: `Bearer ${apiKey}`,
  };
  if (baseUrl.includes("api.sarvam.ai")) {
    headers["api-subscription-key"] = apiKey;
  }

  const timeoutController = new AbortController();
  const timer = setTimeout(() => timeoutController.abort(), timeoutMs);
  const onExternalAbort = () => timeoutController.abort();
  if (signal) {
    if (signal.aborted) {
      clearTimeout(timer);
      return "";
    }
    signal.addEventListener("abort", onExternalAbort, { once: true });
  }

  let fullText = "";
  let clauseBuffer = "";
  let sawFirstToken = false;

  try {
    const resp = await fetch(baseUrl, {
      method: "POST",
      headers,
      body: JSON.stringify({
        model,
        messages,
        temperature: 0.55,
        max_tokens: maxTokens,
        stream: true,
      }),
      signal: timeoutController.signal,
    });

    const contentType = String(resp.headers?.get?.("content-type") || "");
    if (!resp.ok || !resp.body || !contentType.includes("text/event-stream")) {
      if (resp.ok && contentType.includes("application/json")) {
        const data = await resp.json();
        const rawContent = String(data?.choices?.[0]?.message?.content || "");
        const { text: stripped, shouldEndCall } = extractEndCallSignal(rawContent);
        const cleaned = sanitizeForSpeech(stripped) || fallback;
        if (shouldEndCall && typeof onEndCallSignal === "function") onEndCallSignal();
        if (typeof onFirstToken === "function") onFirstToken();
        if (typeof onClause === "function") onClause(cleaned);
        return cleaned;
      }
      const errBody = await resp.text().catch(() => "");
      console.warn(`[LLM Stream] HTTP ${resp.status}, using fallback: ${errBody.slice(0, 140)}`);
      const result = await generateAiReply(history, { ...options, timeoutMs: 6000 });
      if (typeof onFirstToken === "function") onFirstToken();
      if (typeof onClause === "function") onClause(result);
      return result;
    }

    const reader = resp.body.getReader();
    const decoder = new TextDecoder();
    let sseRemainder = "";

    while (true) {
      if (signal?.aborted) break;
      const { value, done } = await reader.read();
      if (done) break;
      sseRemainder += decoder.decode(value, { stream: true });
      const lines = sseRemainder.split("\n");
      sseRemainder = lines.pop() || "";

      for (const rawLine of lines) {
        const line = rawLine.trim();
        if (!line.startsWith("data:")) continue;
        const dataStr = line.slice(5).trim();
        if (!dataStr || dataStr === "[DONE]") continue;
        let delta = "";
        try {
          const parsed = JSON.parse(dataStr);
          delta = String(parsed?.choices?.[0]?.delta?.content || "");
        } catch {
          continue;
        }
        if (!delta) continue;
        if (!sawFirstToken) {
          sawFirstToken = true;
          if (typeof onFirstToken === "function") onFirstToken();
        }
        fullText += delta;
        clauseBuffer += delta;

        const { clause, rest } = extractSpeakableClause(clauseBuffer, false);
        if (clause) {
          clauseBuffer = rest;
          if (typeof onClause === "function") onClause(clause);
        }
      }
    }

    if (!signal?.aborted && clauseBuffer.trim()) {
      const { clause } = extractSpeakableClause(clauseBuffer, true);
      if (clause && typeof onClause === "function") onClause(clause);
    }

    const { text: strippedFull, shouldEndCall } = extractEndCallSignal(fullText);
    if (shouldEndCall && typeof onEndCallSignal === "function") {
      onEndCallSignal();
    }
    const finalClean = sanitizeForSpeech(strippedFull);
    if (!finalClean && !signal?.aborted) {
      if (typeof onFirstToken === "function" && !sawFirstToken) onFirstToken();
      if (typeof onClause === "function") onClause(fallback);
      return fallback;
    }
    return finalClean;
  } catch (err) {
    if (signal?.aborted) return sanitizeForSpeech(fullText);
    console.warn("[LLM Stream] failed, falling back:", err.message);
    if (!fullText) {
      if (typeof onFirstToken === "function" && !sawFirstToken) onFirstToken();
      if (typeof onClause === "function") onClause(fallback);
      return fallback;
    }
    return sanitizeForSpeech(fullText);
  } finally {
    clearTimeout(timer);
    if (signal) signal.removeEventListener("abort", onExternalAbort);
  }
}

/**
 * Non-streaming fallback LLM reply handler.
 */
async function generateAiReply(history, options = {}) {
  const {
    apiKey,
    baseUrl = "https://api.sarvam.ai/v2/chat/completions",
    model = "sarvam-105b-conversations",
    ownerName = "the user",
    customInstructions = "",
    preferredLanguage = "te-IN",
    callMode = "inbound",
    taskInstructions = "",
    timeoutMs = 8000,
    maxTokens = 75,
  } = options;

  const fallback =
    preferredLanguage.startsWith("en")
      ? "Got it, I'll pass that along right away. Anything else?"
      : "సరే అండి, నోట్ చేసుకున్నాను. వెంటనే వారికి చెప్తాను.";

  if (!isConfiguredSecret(apiKey)) {
    return fallback;
  }

  const messages = [
    { role: "system", content: buildSystemPrompt(ownerName, customInstructions, { mode: callMode, taskInstructions }) },
    ...history.slice(-10),
  ];
  const headers = {
    "Content-Type": "application/json",
    Authorization: `Bearer ${apiKey}`,
  };
  if (baseUrl.includes("api.sarvam.ai")) {
    headers["api-subscription-key"] = apiKey;
  }

  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), timeoutMs);
  try {
    const resp = await fetch(baseUrl, {
      method: "POST",
      headers,
      body: JSON.stringify({ model, messages, temperature: 0.55, max_tokens: maxTokens }),
      signal: controller.signal,
    });
    if (!resp.ok) return fallback;
    const data = await resp.json();
    return sanitizeForSpeech(data?.choices?.[0]?.message?.content || "") || fallback;
  } catch {
    return fallback;
  } finally {
    clearTimeout(timer);
  }
}

/**
 * Streams native 16kHz (or 8kHz) linear16 PCM via Sarvam `bulbul:v4-flash` WebSocket
 * (`wss://api.sarvam.ai/text-to-speech/ws`) for <250ms TTFA and zero robotic downsampling.
 * Automatically falls back to HTTP streaming (`bulbul:v3`) if the WebSocket fails.
 */
async function streamSarvamWsPcm(text, options = {}) {
  const {
    apiKey,
    webSocketFactory,
    languageCode = "te-IN",
    speaker = "priya",
    model = "bulbul:v4-flash",
    sampleRate = 16000,
    pace = 1.05,
    temperature = 0.7,
    signal,
    onChunk,
    chunkAlignment = EXOTEL_CHUNK_ALIGNMENT,
    timeoutMs = 10000,
  } = options;

  const cleanText = sanitizeForSpeech(text);
  if (!cleanText || !isConfiguredSecret(apiKey) || typeof onChunk !== "function") {
    return { streamedBytes: 0, ttfaMs: 0, usedFallback: false };
  }
  if (typeof webSocketFactory !== "function" || signal?.aborted) {
    return streamSarvamPcm(cleanText, { ...options, model: model === "bulbul:v4-flash" ? "bulbul:v3" : model });
  }

  const startedAt = Date.now();
  const resolvedLang = detectSpeechLanguage(cleanText, languageCode);
  const aligner = new PcmFrameAligner(chunkAlignment);
  const wsUrl = `wss://api.sarvam.ai/text-to-speech/ws?model=${encodeURIComponent(model)}&send_completion_event=true`;

  const wsResult = await new Promise((resolve) => {
    let streamedBytes = 0;
    let ttfaMs = 0;
    let finished = false;
    let socket = null;

    const finish = (outcome) => {
      if (finished) return;
      finished = true;
      clearTimeout(timer);
      if (signal) signal.removeEventListener("abort", onAbort);
      try {
        socket?.close();
      } catch {
        // ignore
      }
      resolve(outcome);
    };

    const onAbort = () => finish({ streamedBytes, ttfaMs, aborted: true });
    const timer = setTimeout(() => finish({ streamedBytes, ttfaMs, error: "timeout" }), timeoutMs);
    if (signal) signal.addEventListener("abort", onAbort, { once: true });

    try {
      socket = webSocketFactory(wsUrl, {
        headers: { "Api-Subscription-Key": apiKey },
      });
    } catch (err) {
      finish({ streamedBytes: 0, ttfaMs: 0, error: err.message });
      return;
    }

    socket.on("open", () => {
      if (finished || signal?.aborted) return;
      // Sarvam WS requires `speech_sample_rate` as a STRING matching the exact target rate (e.g. "16000" or "8000")
      socket.send(
        JSON.stringify({
          type: "config",
          data: {
            model,
            language_code: resolvedLang,
            speaker,
            speech_sample_rate: String(sampleRate),
            output_audio_codec: "linear16",
            pace,
            temperature,
          },
        })
      );
      socket.send(JSON.stringify({ type: "text", data: { text: cleanText } }));
      socket.send(JSON.stringify({ type: "flush" }));
    });

    socket.on("message", (raw) => {
      if (finished || signal?.aborted) return;
      try {
        const msg = JSON.parse(raw.toString());
        if (msg?.type === "error") {
          finish({ streamedBytes, ttfaMs, error: msg?.data?.message || "ws_error" });
          return;
        }
        const b64Audio = msg?.data?.audio || msg?.audio;
        if (b64Audio) {
          const frames = aligner.push(Buffer.from(b64Audio, "base64"));
          for (const frame of frames) {
            if (ttfaMs === 0) ttfaMs = Date.now() - startedAt;
            streamedBytes += frame.length;
            onChunk(frame);
          }
        }
        if (msg?.type === "event" && msg?.data?.event_type === "final") {
          const tail = aligner.flush();
          if (tail) {
            if (ttfaMs === 0) ttfaMs = Date.now() - startedAt;
            streamedBytes += tail.length;
            onChunk(tail);
          }
          finish({ streamedBytes, ttfaMs, usedFallback: false });
        }
      } catch {
        // ignore malformed frame
      }
    });

    socket.on("error", (err) => {
      finish({ streamedBytes, ttfaMs, error: err?.message || "ws_error" });
    });

    socket.on("close", () => {
      if (!finished) {
        const tail = aligner.flush();
        if (tail && !signal?.aborted) {
          if (ttfaMs === 0) ttfaMs = Date.now() - startedAt;
          streamedBytes += tail.length;
          onChunk(tail);
        }
        finish({ streamedBytes, ttfaMs, usedFallback: false });
      }
    });
  });

  if (wsResult.aborted || wsResult.streamedBytes > 0) {
    return wsResult;
  }

  console.warn(`[Sarvam TTS WS ${model}] fallback to bulbul:v3 HTTP stream: ${wsResult.error || "empty"}`);
  const fallbackModel = model === "bulbul:v4-flash" ? "bulbul:v3" : model;
  return streamSarvamPcm(cleanText, { ...options, model: fallbackModel });
}

/**
 * Streams raw 16-bit mono PCM (linear16) from Sarvam HTTP Streaming TTS (`bulbul:v3` fallback).
 */
async function streamSarvamPcm(text, options = {}) {
  const {
    apiKey,
    languageCode = "te-IN",
    speaker = "priya",
    model = "bulbul:v3",
    sampleRate = 16000,
    pace = 1.05,
    temperature = 0.7,
    signal,
    onChunk,
    chunkAlignment = EXOTEL_CHUNK_ALIGNMENT,
    timeoutMs = 10000,
  } = options;

  const cleanText = sanitizeForSpeech(text);
  if (!cleanText || !isConfiguredSecret(apiKey) || typeof onChunk !== "function") {
    return { streamedBytes: 0, ttfaMs: 0, usedFallback: false };
  }

  const startedAt = Date.now();
  const resolvedLang = detectSpeechLanguage(cleanText, languageCode);
  const timeoutController = new AbortController();
  const timer = setTimeout(() => timeoutController.abort(), timeoutMs);
  const onExternalAbort = () => timeoutController.abort();
  if (signal) {
    if (signal.aborted) {
      clearTimeout(timer);
      return { streamedBytes: 0, ttfaMs: 0, aborted: true };
    }
    signal.addEventListener("abort", onExternalAbort, { once: true });
  }

  let streamedBytes = 0;
  let ttfaMs = 0;
  const aligner = new PcmFrameAligner(chunkAlignment);

  try {
    const resp = await fetch("https://api.sarvam.ai/text-to-speech/stream", {
      method: "POST",
      headers: {
        "api-subscription-key": apiKey,
        "Content-Type": "application/json",
      },
      body: JSON.stringify({
        text: cleanText,
        target_language_code: resolvedLang,
        model,
        speaker,
        output_audio_codec: "linear16",
        speech_sample_rate: sampleRate,
        pace,
        temperature,
      }),
      signal: timeoutController.signal,
    });

    if (!resp.ok || !resp.body) {
      const pcm = await synthesizeSarvamPcm(cleanText, {
        apiKey,
        languageCode: resolvedLang,
        speaker,
        model,
        sampleRate,
        pace,
        temperature,
        timeoutMs,
      });
      if (pcm && !signal?.aborted) {
        ttfaMs = Date.now() - startedAt;
        onChunk(pcm);
        streamedBytes = pcm.length;
      }
      return { streamedBytes, ttfaMs, usedFallback: true };
    }

    const reader = resp.body.getReader();
    while (true) {
      if (signal?.aborted) break;
      const { value, done } = await reader.read();
      if (done) break;
      if (!value || value.length === 0) continue;

      const frames = aligner.push(Buffer.from(value));
      for (const frame of frames) {
        if (ttfaMs === 0) ttfaMs = Date.now() - startedAt;
        streamedBytes += frame.length;
        onChunk(frame);
      }
    }

    if (!signal?.aborted) {
      const tail = aligner.flush();
      if (tail) {
        if (ttfaMs === 0) ttfaMs = Date.now() - startedAt;
        streamedBytes += tail.length;
        onChunk(tail);
      }
    }
    return { streamedBytes, ttfaMs, usedFallback: true };
  } catch (err) {
    if (signal?.aborted) return { streamedBytes, ttfaMs, aborted: true };
    if (streamedBytes === 0) {
      const pcm = await synthesizeSarvamPcm(cleanText, {
        apiKey,
        languageCode: resolvedLang,
        speaker,
        model,
        sampleRate,
        pace,
        temperature,
        timeoutMs,
      });
      if (pcm && !signal?.aborted) {
        ttfaMs = Date.now() - startedAt;
        onChunk(pcm);
        streamedBytes = pcm.length;
      }
      return { streamedBytes, ttfaMs, usedFallback: true };
    }
    return { streamedBytes, ttfaMs, error: err.message };
  } finally {
    clearTimeout(timer);
    if (signal) signal.removeEventListener("abort", onExternalAbort);
  }
}

/**
 * Converts text to raw 16-bit mono PCM (native 16kHz or 8kHz) via Sarvam REST TTS,
 * aligned to Exotel's 320-byte chunk requirement. Used for greeting/filler pre-cache and fallback.
 */
async function synthesizeSarvamPcm(text, options = {}) {
  const {
    apiKey,
    languageCode = "te-IN",
    speaker = "priya",
    model = "bulbul:v3",
    sampleRate = 16000,
    pace = 1.05,
    temperature = 0.7,
    timeoutMs = 10000,
  } = options;

  const cleanText = sanitizeForSpeech(text);
  if (!cleanText || !isConfiguredSecret(apiKey)) return null;

  const restModel = model === "bulbul:v4-flash" ? "bulbul:v3" : model;
  const resolvedLang = detectSpeechLanguage(cleanText, languageCode);
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), timeoutMs);
  try {
    const resp = await fetch("https://api.sarvam.ai/text-to-speech", {
      method: "POST",
      headers: {
        "api-subscription-key": apiKey,
        "Content-Type": "application/json",
      },
      body: JSON.stringify({
        text: cleanText,
        language_code: resolvedLang,
        model: restModel,
        speaker,
        speech_sample_rate: sampleRate,
        pace,
        temperature,
      }),
      signal: controller.signal,
    });
    if (!resp.ok) {
      const errBody = await resp.text().catch(() => "");
      console.error(`[Sarvam TTS ${restModel}] HTTP ${resp.status}: ${errBody.slice(0, 200)}`);
      return null;
    }
    const data = await resp.json();
    const b64 = data?.audios?.[0];
    if (!b64) return null;
    const rawPcm = stripWavHeader(Buffer.from(b64, "base64"));
    return padPcmToMultiple(rawPcm);
  } catch (err) {
    console.error("[Sarvam TTS] request failed:", err.message);
    return null;
  } finally {
    clearTimeout(timer);
  }
}

/**
 * Generates a structured JSON post-call summary (`category`, `purpose`, `key_details`,
 * `action_items`, `sentiment`).
 */
async function generateCallSummary(turns, options = {}) {
  const {
    apiKey = "",
    baseUrl = "https://api.sarvam.ai/v2/chat/completions",
    model = "sarvam-105b-conversations",
    callerNumber = "Unknown",
    timeoutMs = 10000,
  } = options;

  const transcriptText = (turns || [])
    .map((t) => `${String(t.speaker || "system").toUpperCase()}: ${t.message}`)
    .join("\n");
  const callerText = (turns || [])
    .filter((t) => t.speaker === "caller")
    .map((t) => t.message)
    .join(" ");
  const lower = callerText.toLowerCase();

  const fallbackCategory = /loan|pan|otp|credit card|pre-approved|insurance/.test(lower)
    ? "Spam"
    : /urgent|emergency|hospital|doctor|అర్జెంట్|హాస్పిటల్/.test(lower)
    ? "Important"
    : /swiggy|zomato|amazon|flipkart|delivery|parcel|courier|gate/.test(lower)
    ? "Delivery"
    : "Personal";
  const fallbackSentiment =
    fallbackCategory === "Spam"
      ? "suspicious"
      : fallbackCategory === "Important"
      ? "urgent"
      : fallbackCategory === "Delivery"
      ? "positive"
      : "neutral";
  const fallbackSummary = {
    category: fallbackCategory,
    purpose: callerText
      ? `${callerNumber}: ${callerText.slice(0, 140)}`
      : `Short call handled from ${callerNumber} with no caller message left.`,
    key_details: callerText
      ? [`Caller: ${callerNumber}`, `Excerpt: ${callerText.slice(0, 140)}`]
      : [`Caller: ${callerNumber}`],
    action_items:
      fallbackCategory === "Spam"
        ? ["No callback needed", "Block or report number"]
        : fallbackCategory === "Delivery"
        ? ["Check gate security desk for parcel"]
        : fallbackCategory === "Important"
        ? ["Call back immediately"]
        : ["Review transcript and follow up if needed"],
    sentiment: fallbackSentiment,
  };

  if (!isConfiguredSecret(apiKey) || !transcriptText.trim()) {
    return fallbackSummary;
  }

  const headers = {
    "Content-Type": "application/json",
    Authorization: `Bearer ${apiKey}`,
  };
  if (baseUrl.includes("api.sarvam.ai")) {
    headers["api-subscription-key"] = apiKey;
  }

  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), timeoutMs);
  try {
    const resp = await fetch(baseUrl, {
      method: "POST",
      headers,
      body: JSON.stringify({
        model,
        temperature: 0.1,
        max_tokens: 240,
        messages: [
          {
            role: "system",
            content:
              "Return ONLY valid JSON (no markdown fences) with keys: " +
              'category ("Important"|"Delivery"|"Spam"|"Work"|"Personal"|"Sales"|"Unknown"), ' +
              "purpose (short sentence), key_details (array of short strings), " +
              'action_items (array of short strings), sentiment ("positive"|"neutral"|"urgent"|"negative"|"suspicious").',
          },
          { role: "user", content: `Caller: ${callerNumber}\nTranscript:\n${transcriptText}` },
        ],
      }),
      signal: controller.signal,
    });
    if (!resp.ok) return fallbackSummary;
    const data = await resp.json();
    const raw = String(data?.choices?.[0]?.message?.content || "")
      .replace(/```json|```/gi, "")
      .trim();
    const parsed = JSON.parse(raw);
    const validSentiments = new Set(["positive", "neutral", "urgent", "negative", "suspicious"]);
    const validCategories = new Set(["Important", "Delivery", "Spam", "Work", "Personal", "Sales", "Unknown"]);
    return {
      category: validCategories.has(parsed.category) ? parsed.category : fallbackSummary.category,
      purpose: String(parsed.purpose || fallbackSummary.purpose).slice(0, 300),
      key_details: Array.isArray(parsed.key_details) ? parsed.key_details.slice(0, 6).map(String) : fallbackSummary.key_details,
      action_items: Array.isArray(parsed.action_items) ? parsed.action_items.slice(0, 5).map(String) : fallbackSummary.action_items,
      sentiment: validSentiments.has(parsed.sentiment) ? parsed.sentiment : fallbackSummary.sentiment,
    };
  } catch (err) {
    console.warn("[Summary] falling back to rule summary:", err.message);
    return fallbackSummary;
  } finally {
    clearTimeout(timer);
  }
}

function normalizeExotelNumber(raw) {
  const cleaned = String(raw || "").trim().replace(/[^\d+]/g, "");
  if (!cleaned) return "";
  if (cleaned.startsWith("+")) return cleaned;
  const digits = cleaned.replace(/\D/g, "");
  if (digits.length === 10 && /^[6-9]/.test(digits)) return `+91${digits}`;
  if (digits.length === 11 && digits.startsWith("0") && /^[6-9]/.test(digits.slice(1))) {
    return `+91${digits.slice(1)}`;
  }
  if (digits.length === 12 && digits.startsWith("91")) return `+${digits}`;
  return cleaned;
}

function isLocalStreamUrl(url) {
  return /^wss?:\/\/(localhost|127\.0\.0\.1|0\.0\.0\.0|10\.0\.2\.2)(:|\/|$)/i.test(String(url || "").trim());
}

/**
 * Triggers an outbound Exotel AI voice call connected directly to our bidirectional WebSocket stream.
 */
async function triggerExotelOutboundCall({ targetNumber, streamUrl, callerId, customField = "", config = {} }) {
  const { accountSid, subdomain = "api.exotel.com", apiKey, apiToken } = config;
  const cleanTarget = normalizeExotelNumber(targetNumber);
  const cleanCallerId = String(callerId || "04045900249").trim().replace(/[^\d+]/g, "");
  if (!cleanTarget) {
    return { ok: false, mode: "invalid", error: "targetNumber is required", message: "Please enter a valid phone number." };
  }
  if (!isConfiguredSecret(apiKey) || !isConfiguredSecret(apiToken) || !accountSid) {
    return {
      ok: true,
      mode: "dev",
      targetNumber: cleanTarget,
      callerId: cleanCallerId,
      streamUrl,
      message: "Outbound AI call queued (dev mode — set EXOTEL_ACCOUNT_SID, EXOTEL_API_KEY & EXOTEL_API_TOKEN for live dialing).",
    };
  }
  if (isLocalStreamUrl(streamUrl)) {
    return {
      ok: false,
      mode: "exotel",
      error: "StreamUrl is not publicly reachable",
      message: "Set PUBLIC_WSS_HOST on the voice server to your public HTTPS domain so Exotel can connect.",
    };
  }
  const controller = new AbortController();
  const timeout = setTimeout(() => controller.abort(), 15000);
  try {
    const auth = Buffer.from(`${apiKey}:${apiToken}`).toString("base64");
    const url = `https://${subdomain}/v1/Accounts/${encodeURIComponent(accountSid)}/Calls/connect.json`;
    const body = new URLSearchParams({
      From: cleanTarget,
      CallerId: cleanCallerId,
      StreamUrl: streamUrl,
      StreamType: "bidirectional",
      Record: "true",
      ...(customField ? { CustomField: String(customField).slice(0, 128) } : {}),
    });
    const resp = await fetch(url, {
      method: "POST",
      headers: {
        Authorization: `Basic ${auth}`,
        "Content-Type": "application/x-www-form-urlencoded",
      },
      body: body.toString(),
      signal: controller.signal,
    });
    const text = await resp.text().catch(() => "");
    let parsed = null;
    try {
      parsed = JSON.parse(text);
    } catch {
      parsed = null;
    }
    if (!resp.ok) {
      const restMsg =
        parsed?.RestException?.Message ||
        parsed?.message ||
        parsed?.error ||
        text.replace(/\s+/g, " ").trim().slice(0, 180) ||
        `Exotel rejected the call (${resp.status}).`;
      return {
        ok: false,
        mode: "exotel",
        status: resp.status,
        callSid: null,
        error: restMsg,
        message: restMsg,
        raw: parsed || text.slice(0, 200),
      };
    }
    return {
      ok: true,
      mode: "exotel",
      status: resp.status,
      callSid: parsed?.Call?.Sid || null,
      targetNumber: cleanTarget,
      message: `Calling ${cleanTarget}…`,
      raw: parsed || text.slice(0, 200),
    };
  } catch (err) {
    const isAbort = err?.name === "AbortError";
    const msg = isAbort
      ? "Exotel took too long to respond. Please try again."
      : `Could not reach Exotel: ${err.message || err}`;
    return { ok: false, mode: "exotel", error: msg, message: msg };
  } finally {
    clearTimeout(timeout);
  }
}

/**
 * Triggers Exotel call transfer/connect API for one-tap takeover when live credentials are configured;
 * returns a clean dev-mode confirmation otherwise.
 */
async function triggerExotelTransfer(callSid, transferTo, config = {}) {
  const { accountSid, subdomain = "api.exotel.com", apiKey, apiToken, callerId } = config;
  if (!isConfiguredSecret(apiKey) || !isConfiguredSecret(apiToken) || !accountSid || !transferTo) {
    return {
      ok: true,
      mode: "dev",
      callSid,
      message: "Takeover confirmed (dev/trial mode — configure EXOTEL_API_KEY, EXOTEL_API_TOKEN & TAKEOVER_FORWARD_NUMBER for live PSTN transfer).",
    };
  }
  try {
    const auth = Buffer.from(`${apiKey}:${apiToken}`).toString("base64");
    const url = `https://${subdomain}/v1/Accounts/${encodeURIComponent(accountSid)}/Calls/${encodeURIComponent(callSid)}.json`;
    const body = new URLSearchParams({
      From: transferTo,
      CallerId: callerId || "",
    });
    const resp = await fetch(url, {
      method: "POST",
      headers: {
        Authorization: `Basic ${auth}`,
        "Content-Type": "application/x-www-form-urlencoded",
      },
      body: body.toString(),
    });
    return {
      ok: resp.ok,
      mode: "exotel",
      status: resp.status,
      callSid,
    };
  } catch (err) {
    return { ok: false, mode: "exotel", callSid, error: err.message };
  }
}

/**
 * Manages a call's Supabase `public.calls` row, `user_rules` / `vip_contacts` lookup,
 * real-time `public.transcript_turns` inserts, `call_nudges:<call_id>` Realtime channel,
 * WAV recording Storage upload, and `public.call_summaries` persistence.
 * Uses SUPABASE_SERVICE_ROLE_KEY strictly from server env.
 */
class SupabaseCallLogger {
  constructor({ supabaseUrl, serviceRoleKey, defaultOwnerUserId, webSocketFactory } = {}) {
    this.supabaseUrl = (supabaseUrl || "").trim().replace(/\/$/, "");
    this.serviceRoleKey = (serviceRoleKey || "").trim();
    this.defaultOwnerUserId = (defaultOwnerUserId || "").trim();
    this.webSocketFactory = webSocketFactory || null;
    this.enabled = Boolean(this.supabaseUrl && isConfiguredSecret(this.serviceRoleKey));
  }

  headers(extra = {}) {
    return {
      apikey: this.serviceRoleKey,
      Authorization: `Bearer ${this.serviceRoleKey}`,
      "Content-Type": "application/json",
      ...extra,
    };
  }

  async fetchUserContext(ownerUserId) {
    const userId = isUuid(ownerUserId)
      ? ownerUserId.trim()
      : isUuid(this.defaultOwnerUserId)
      ? this.defaultOwnerUserId.trim()
      : null;
    if (!this.enabled || !userId) {
      return { userId: null, customInstructions: "", vipContacts: [] };
    }
    try {
      const [rulesRes, vipRes] = await Promise.all([
        fetch(`${this.supabaseUrl}/rest/v1/user_rules?user_id=eq.${userId}&select=custom_instructions&limit=1`, {
          headers: this.headers(),
        }),
        fetch(`${this.supabaseUrl}/rest/v1/vip_contacts?user_id=eq.${userId}&select=name,phone,bypass_ai`, {
          headers: this.headers(),
        }),
      ]);
      const rulesRows = rulesRes.ok ? await rulesRes.json() : [];
      const vipRows = vipRes.ok ? await vipRes.json() : [];
      return {
        userId,
        customInstructions: String(rulesRows?.[0]?.custom_instructions || "").trim(),
        vipContacts: Array.isArray(vipRows) ? vipRows : [],
      };
    } catch (err) {
      console.warn("[Supabase] fetchUserContext failed:", err.message);
      return { userId, customInstructions: "", vipContacts: [] };
    }
  }

  async ensureCall({ customCallId, ownerUserId, callerNumber, language = "te-IN" }) {
    if (!this.enabled) return null;
    if (isUuid(customCallId)) {
      return customCallId.trim();
    }

    const userId = isUuid(ownerUserId)
      ? ownerUserId.trim()
      : isUuid(this.defaultOwnerUserId)
      ? this.defaultOwnerUserId.trim()
      : null;

    if (!userId) {
      return null;
    }

    try {
      const resp = await fetch(`${this.supabaseUrl}/rest/v1/calls`, {
        method: "POST",
        headers: this.headers({ Prefer: "return=representation" }),
        body: JSON.stringify({
          user_id: userId,
          caller_name: null,
          caller_number: String(callerNumber || "Unknown").slice(0, 40),
          category: "Unknown",
          status: "screening",
          duration_sec: 0,
          language: language || "te-IN",
        }),
      });
      if (!resp.ok) {
        const errBody = await resp.text().catch(() => "");
        console.error(`[Supabase] calls insert HTTP ${resp.status}: ${errBody.slice(0, 200)}`);
        return null;
      }
      const rows = await resp.json();
      return Array.isArray(rows) && rows[0]?.id ? rows[0].id : null;
    } catch (err) {
      console.error("[Supabase] calls insert failed:", err.message);
      return null;
    }
  }

  async logTurn(callId, speaker, message) {
    if (!this.enabled || !isUuid(callId) || !message) return false;
    const validSpeaker = ["caller", "ai", "user", "system"].includes(speaker) ? speaker : "system";
    try {
      const resp = await fetch(`${this.supabaseUrl}/rest/v1/transcript_turns`, {
        method: "POST",
        headers: this.headers(),
        body: JSON.stringify({
          call_id: callId,
          speaker: validSpeaker,
          message: String(message).trim(),
        }),
      });
      return resp.ok;
    } catch (err) {
      console.error("[Supabase] transcript insert failed:", err.message);
      return false;
    }
  }

  async uploadRecording(ownerUserId, callId, wavBuffer) {
    const userId = isUuid(ownerUserId)
      ? ownerUserId.trim()
      : isUuid(this.defaultOwnerUserId)
      ? this.defaultOwnerUserId.trim()
      : null;
    if (!this.enabled || !userId || !isUuid(callId) || !wavBuffer || wavBuffer.length === 0) {
      return null;
    }
    const objectPath = `${userId}/${callId}.wav`;
    try {
      const resp = await fetch(`${this.supabaseUrl}/storage/v1/object/recordings/${objectPath}`, {
        method: "POST",
        headers: {
          apikey: this.serviceRoleKey,
          Authorization: `Bearer ${this.serviceRoleKey}`,
          "Content-Type": "audio/wav",
          "x-upsert": "true",
        },
        body: wavBuffer,
      });
      if (!resp.ok) return null;
      await fetch(`${this.supabaseUrl}/rest/v1/calls?id=eq.${callId}`, {
        method: "PATCH",
        headers: this.headers(),
        body: JSON.stringify({ recording_path: objectPath }),
      });
      return objectPath;
    } catch (err) {
      console.warn("[Supabase] recording upload failed:", err.message);
      return null;
    }
  }

  async saveCallSummary(callId, summary) {
    if (!this.enabled || !isUuid(callId) || !summary) return false;
    try {
      const resp = await fetch(`${this.supabaseUrl}/rest/v1/call_summaries`, {
        method: "POST",
        headers: this.headers({ Prefer: "resolution=merge-duplicates" }),
        body: JSON.stringify({
          call_id: callId,
          purpose: summary.purpose,
          key_details: summary.key_details || [],
          action_items: summary.action_items || [],
          sentiment: summary.sentiment || "neutral",
        }),
      });
      if (summary.category) {
        await fetch(`${this.supabaseUrl}/rest/v1/calls?id=eq.${callId}`, {
          method: "PATCH",
          headers: this.headers(),
          body: JSON.stringify({ category: summary.category }),
        });
      }
      return resp.ok;
    } catch (err) {
      console.warn("[Supabase] call_summaries insert failed:", err.message);
      return false;
    }
  }

  async updateCallStatus(callId, status) {
    if (!this.enabled || !isUuid(callId)) return;
    try {
      await fetch(`${this.supabaseUrl}/rest/v1/calls?id=eq.${callId}`, {
        method: "PATCH",
        headers: this.headers(),
        body: JSON.stringify({ status }),
      });
    } catch (err) {
      console.warn("[Supabase] status update failed:", err.message);
    }
  }

  async finalizeCall(callId, durationSec, language) {
    if (!this.enabled || !isUuid(callId)) return;
    try {
      const payload = {
        status: "completed",
        duration_sec: Math.max(0, Math.round(durationSec || 0)),
      };
      if (language) payload.language = language;
      await fetch(`${this.supabaseUrl}/rest/v1/calls?id=eq.${callId}`, {
        method: "PATCH",
        headers: this.headers(),
        body: JSON.stringify(payload),
      });
    } catch (err) {
      console.error("[Supabase] call finalize failed:", err.message);
    }
  }

  subscribeCallNudges(callId, onNudge) {
    if (!this.enabled || !isUuid(callId) || typeof onNudge !== "function" || !this.webSocketFactory) {
      return () => {};
    }
    try {
      const wsBase = this.supabaseUrl.replace(/^http/i, "ws");
      const url = `${wsBase}/realtime/v1/websocket?apikey=${encodeURIComponent(this.serviceRoleKey)}&vsn=1.0.0`;
      const socket = this.webSocketFactory(url);
      const topic = `realtime:call_nudges:${callId}`;
      let closed = false;
      let ref = 1;

      const send = (event, payload = {}) => {
        if (closed || socket.readyState !== 1) return;
        socket.send(JSON.stringify({ topic, event, payload, ref: String(ref++) }));
      };

      const heartbeat = setInterval(() => {
        if (closed || socket.readyState !== 1) return;
        socket.send(JSON.stringify({ topic: "phoenix", event: "heartbeat", payload: {}, ref: String(ref++) }));
      }, 25000);

      socket.on("open", () => {
        send("phx_join", { config: { broadcast: { self: false, ack: false } } });
      });
      socket.on("message", (raw) => {
        try {
          const msg = JSON.parse(raw.toString());
          if (msg.event === "broadcast" && msg.payload?.payload?.message) {
            onNudge(String(msg.payload.payload.message));
          } else if (msg.event === "nudge" && msg.payload?.message) {
            onNudge(String(msg.payload.message));
          }
        } catch {
          // ignore malformed Realtime control frame
        }
      });
      socket.on("error", () => {});

      return () => {
        closed = true;
        clearInterval(heartbeat);
        try {
          socket.close();
        } catch {
          // ignore
        }
      };
    } catch {
      return () => {};
    }
  }
}

module.exports = {
  isConfiguredSecret,
  isUuid,
  extractEndCallSignal,
  sanitizeForSpeech,
  extractSpeakableClause,
  buildSystemPrompt,
  buildOutboundOpeningLine,
  createSarvamSttStream,
  transcribeSarvamStt,
  streamAiReply,
  generateAiReply,
  generateCallSummary,
  streamSarvamWsPcm,
  streamSarvamPcm,
  synthesizeSarvamPcm,
  triggerExotelOutboundCall,
  triggerExotelTransfer,
  SupabaseCallLogger,
};
