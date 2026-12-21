# EchoAssist Cloud Voice Server (Exotel + LiveKit + Sarvam AI + Supabase)

Because Android blocks third-party apps from injecting local TTS into the cellular microphone uplink (hardware AEC cancels out speaker audio so callers can't hear it), **real two-way AI calls run through this server**.

## Two-Way Call Flow
1. User activates 1-tap AI Forwarding inside EchoAssist (`*61*`, `*67*`, `*62*` → `04045900249`).
2. When a call rings and the user taps **Answer with AI (Cloud)**, EchoAssist rejects with BUSY (`*67*`), so the carrier instantly forwards the caller to **Exotel `04045900249`**.
3. Exotel streams 8kHz 16-bit PCM audio over WebSocket to `wss://<your-host>/exotel-stream`.
4. **Greet:** Server synthesizes a Telugu greeting with **Sarvam TTS (`bulbul:v3`)** and streams 320-byte-aligned PCM chunks back to Exotel.
5. **Listen (VAD + Barge-In):** Server monitors incoming 8kHz PCM energy with pre-roll buffering and silence detection (`VAD_SILENCE_MS`, default `850ms`). If the caller interrupts while the AI is speaking (`ENABLE_BARGE_IN=true`), it sends an Exotel `clear` event immediately.
6. **Transcribe (`saaras:v3`):** Completed caller utterances are wrapped as WAV and sent to `POST https://api.sarvam.ai/speech-to-text` (`model=saaras:v3`, auto-detecting Telugu/English/Hindi).
7. **Think & Reply:** Transcript + rolling conversation history go to **Sarvam Chat Completions V2** (`sarvam-105b-conversations`, reusing `SARVAM_API_KEY`; override via `LLM_BASE_URL` / `LLM_MODEL` / `LLM_API_KEY` for any OpenAI-compatible provider) with a polite, concise Telugu/English assistant persona.
8. **Speak & Persist:** Replies are sanitized for speech, synthesized via **Sarvam TTS (`bulbul:v3`)**, streamed back to Exotel, and both `caller` and `ai` turns are logged live to Supabase `public.transcript_turns` under a valid `public.calls` UUID.

## Deploy in 3 Steps (Render / Railway / Cloud Run)
1. Deploy `/voice-server` (Node.js 18+) and copy `/voice-server/.env.example` keys into your host's **Environment Variables** (`EXOTEL_*`, `LIVEKIT_*`, `SARVAM_API_KEY`, `SUPABASE_URL`, `SUPABASE_SERVICE_ROLE_KEY`, and `SUPABASE_CALL_OWNER_USER_ID` from your `public.profiles.id` UUID).
2. Verify health: `GET https://<your-host>/health` → returns `{ "ok": true, "sarvamReady": true, "llmReady": true, "supabaseReady": true, ... }`.
3. In **Exotel Dashboard → App Bazaar → `voiceagent13 Landing Flow` (App ID `1426711`)**, add a **Voicebot / Stream** applet pointing to:
   ```
   wss://<your-host>/exotel-stream
   ```
   Then tap **Test Call AI Line (`04045900249`)** in EchoAssist!

## Local Self-Test
```bash
cd voice-server
npm test
```
