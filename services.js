/**
 * External service adapters for EchoAssist Voice Server:
 *  - Sarvam AI STT (saaras:v3)
 *  - LLM Reply Handler (defaults to Sarvam V2 sarvam-105b-conversations; OpenAI-compatible override supported)
 *  - Sarvam AI TTS (bulbul:v3)
 *  - Supabase Realtime call & transcript_turns logger (uses SUPABASE_SERVICE_ROLE_KEY strictly from env)
 */

const { createWavBuffer, stripWavHeader, padPcmToMultiple, detectSpeechLanguage } = require("./audio");

const UUID_REGEX = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

function isConfiguredSecret(value) {
  return Boolean(value && !value.includes("YOUR_"));
}

function isUuid(value) {
  return typeof value === "string" && UUID_REGEX.test(value.trim());
}

/**
 * Cleans LLM output so TTS reads natural spoken prose without markdown or hidden reasoning tags.
 */
function sanitizeForSpeech(text) {
  if (!text || typeof text !== "string") return "";
  return text
    .replace(/<think>[\s\S]*?<\/think>/gi, "")
    .replace(/```[\s\S]*?```/g, "")
    .replace(/[*_~`#>\[\]]+/g, "")
    .replace(/\s+/g, " ")
    .trim();
}

function buildSystemPrompt(ownerName = "the user", customInstructions = "") {
  const extra = customInstructions.trim()
    ? `\nAdditional instructions from ${ownerName}: ${customInstructions.trim()}`
    : "";
  return (
    `You are Kavitha, a polite, warm, and concise personal AI call assistant for EchoAssist answering a phone call on behalf of ${ownerName}. ` +
    `Respond in the caller's language — Telugu (natural spoken Telugu in Telugu script), English, or simple Telugu-English mix matching how they spoke. ` +
    `Keep every reply strictly short (1 to 2 brief sentences, under 35 words) because it will be spoken aloud on a live phone call. ` +
    `Do not use bullet points, markdown, emojis, or symbols. ` +
    `Politely ask who is calling and the reason/urgency, reassure them you will pass the message right away, and answer brief delivery/scheduling questions simply. ` +
    `If the caller says goodbye or is done, give a warm short sign-off.` +
    extra
  );
}

/**
 * Sends a captured PCM utterance to Sarvam AI Speech-to-Text (saaras:v3).
 */
async function transcribeSarvamStt(pcmBuffer, options = {}) {
  const {
    apiKey,
    sampleRate = 8000,
    model = "saaras:v3",
    mode = "transcribe",
    languageCode = "",
    timeoutMs = 12000,
  } = options;

  if (!isConfiguredSecret(apiKey)) {
    return { transcript: "", languageCode: languageCode || "te-IN", skipped: true };
  }
  if (!pcmBuffer || pcmBuffer.length < sampleRate * 0.2 * 2) {
    return { transcript: "", languageCode: languageCode || "te-IN", skipped: true };
  }

  const wavBuffer = createWavBuffer(pcmBuffer, sampleRate, 1);
  const form = new FormData();
  form.append("file", new Blob([wavBuffer], { type: "audio/wav" }), "utterance.wav");
  form.append("model", model);
  form.append("mode", mode);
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
      console.error(`[Sarvam STT] HTTP ${resp.status}: ${errBody.slice(0, 200)}`);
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
 * Generates a concise Telugu/English phone reply via Sarvam Chat Completions V2
 * (or any OpenAI-compatible LLM endpoint configured via env vars).
 */
async function generateAiReply(history, options = {}) {
  const {
    apiKey,
    baseUrl = "https://api.sarvam.ai/v2/chat/completions",
    model = "sarvam-105b-conversations",
    ownerName = "the user",
    customInstructions = "",
    preferredLanguage = "te-IN",
    timeoutMs = 12000,
    maxTokens = 110,
  } = options;

  const fallback =
    preferredLanguage.startsWith("en")
      ? "I noted that down and will share your message right away. Is there anything else urgent?"
      : "సరే అండి, నేను నోట్ చేసుకున్నాను. వెంటనే వారికి మీ మెసేజ్ తెలియజేస్తాను. ఇంకేదైనా అత్యవసర విషయం ఉందా?";

  if (!isConfiguredSecret(apiKey)) {
    console.warn("[LLM] API key not configured; returning polite fallback reply.");
    return fallback;
  }

  const messages = [
    { role: "system", content: buildSystemPrompt(ownerName, customInstructions) },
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
      body: JSON.stringify({
        model,
        messages,
        temperature: 0.4,
        max_tokens: maxTokens,
      }),
      signal: controller.signal,
    });

    if (!resp.ok) {
      const errBody = await resp.text().catch(() => "");
      console.error(`[LLM] HTTP ${resp.status}: ${errBody.slice(0, 200)}`);
      return fallback;
    }

    const data = await resp.json();
    const rawContent = data?.choices?.[0]?.message?.content || "";
    const cleaned = sanitizeForSpeech(rawContent);
    return cleaned || fallback;
  } catch (err) {
    console.error("[LLM] request failed:", err.message);
    return fallback;
  } finally {
    clearTimeout(timer);
  }
}

/**
 * Converts text to raw 16-bit mono PCM (default 8kHz) via Sarvam AI TTS (bulbul:v3),
 * aligned to Exotel's 320-byte chunk requirement.
 */
async function synthesizeSarvamPcm(text, options = {}) {
  const {
    apiKey,
    languageCode = "te-IN",
    speaker = "priya",
    model = "bulbul:v3",
    sampleRate = 8000,
    timeoutMs = 12000,
  } = options;

  const cleanText = sanitizeForSpeech(text);
  if (!cleanText || !isConfiguredSecret(apiKey)) return null;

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
        model,
        speaker,
        speech_sample_rate: sampleRate,
      }),
      signal: controller.signal,
    });

    if (!resp.ok) {
      const errBody = await resp.text().catch(() => "");
      console.error(`[Sarvam TTS] HTTP ${resp.status}: ${errBody.slice(0, 200)}`);
      return null;
    }

    const data = await resp.json();
    const b64 = data?.audios?.[0];
    if (!b64) return null;

    const wav = Buffer.from(b64, "base64");
    const rawPcm = stripWavHeader(wav);
    return padPcmToMultiple(rawPcm);
  } catch (err) {
    console.error("[Sarvam TTS] request failed:", err.message);
    return null;
  } finally {
    clearTimeout(timer);
  }
}

/**
 * Manages a call's Supabase `public.calls` row and real-time `public.transcript_turns` inserts.
 * Uses SUPABASE_SERVICE_ROLE_KEY strictly from server env.
 */
class SupabaseCallLogger {
  constructor({ supabaseUrl, serviceRoleKey, defaultOwnerUserId }) {
    this.supabaseUrl = (supabaseUrl || "").trim().replace(/\/$/, "");
    this.serviceRoleKey = (serviceRoleKey || "").trim();
    this.defaultOwnerUserId = (defaultOwnerUserId || "").trim();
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

  /**
   * Resolves a valid UUID `calls.id` by reusing `customCallId` if provided or creating
   * a new `public.calls` row owned by `ownerUserId` / `SUPABASE_CALL_OWNER_USER_ID`.
   */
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
      console.warn(
        "[Supabase] Set SUPABASE_CALL_OWNER_USER_ID (or pass Exotel custom_parameters.user_id / call_id UUID) to persist calls & transcript_turns."
      );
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
      if (!resp.ok) {
        const errBody = await resp.text().catch(() => "");
        console.error(`[Supabase] transcript_turns HTTP ${resp.status}: ${errBody.slice(0, 200)}`);
        return false;
      }
      return true;
    } catch (err) {
      console.error("[Supabase] transcript insert failed:", err.message);
      return false;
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
}

module.exports = {
  isConfiguredSecret,
  isUuid,
  sanitizeForSpeech,
  buildSystemPrompt,
  transcribeSarvamStt,
  generateAiReply,
  synthesizeSarvamPcm,
  SupabaseCallLogger,
};
