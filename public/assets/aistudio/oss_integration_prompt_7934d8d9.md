# EchoAssist — Open-Source Integration Master Prompt & Blueprint (For Antigravity)

> **How to use this file:** Upload `OSS_INTEGRATION_PROMPT.md` into Antigravity alongside `PRD.md`, `agent.md`, `memory.md`, `task.md`, and `UI.md`. Run **ONE Sprint at a time** (say `"Execute Sprint A only"` → verify → `"Execute Sprint B only"` → verify → `"Execute Sprint C only"`). This prevents context bloat and cuts AI coding credits by 60–70%.

---

## 0. GLOBAL RULES & CREDIT-SAVING GUARDRAILS (AGENT MUST READ FIRST)

1. **DO NOT REBUILD WHAT ALREADY EXISTS:**
   - First read `memory.md`, `task.md`, and inspect the existing project tree (`voice-server/`, `src/`, `supabase/`).
   - Keep **Supabase-only** (`PostgreSQL + Auth + Storage + Realtime`). **STRICTLY IGNORE/DO NOT ADD FIREBASE** (except optional FCM later in Sprint C).
   - Keep existing Exotel WebSocket endpoint path (`/exotel-stream`) and Supabase schema compatibility intact; upgrade incrementally.
2. **DO NOT BLINDLY CLONE ALL REPOS INTO THE WORKSPACE:**
   - Never clone full repositories inside the project root (it bloats IDE indexing and burns tokens).
   - Use **Package Install** (`pip`/`uv`/`npm`/`npx`) wherever an official package exists.
   - For reference-only repos, clone with `--depth 1` into `/tmp/oss_ref/<repo>` outside the project, inspect ONLY the exact files listed below, extract the clean pattern, and **delete `/tmp/oss_ref/<repo>`** before finishing the sprint.
3. **LICENSE COMPLIANCE:**
   - Only adapt code from **MIT / Apache-2.0 / BSD-2-Clause** repos.
   - **NEVER copy code from GPL-3.0 repos** (e.g., `FossifyOrg/Phone`).
4. **AUTO-UPDATE `memory.md` & `task.md`:**
   - At the end of each sprint, log exact files changed, installed packages, test results, and remaining manual env vars in `memory.md`, and check off tasks in `task.md`.

---

## 1. OPEN-SOURCE SOURCING MATRIX (INSTALL vs. EXTRACT vs. SKIP)

| Repository | Action | Exact Scope to Grab | Why |
|---|---|---|---|
| `pipecat-ai/pipecat` (BSD-2-Clause) | **INSTALL PACKAGE** (`uv`/`pip`) | `ExotelFrameSerializer`, `SileroVADAnalyzer`, `SarvamSTTService`, `SarvamTTSService`, `GoogleLLMService`, `Pipeline` | Replaces custom fragile glue code with production 2-way streaming + barge-in. |
| `exotel/Agent-Stream` (MIT) | **SHALLOW CLONE TO `/tmp`** → Read & Delete | 8kHz PCM framing (320-byte multiples), `start`/`media`/`clear`/`mark`/`stop` JSON handling, barge-in reset logic | Guarantees 100% Exotel Voicebot Applet protocol compatibility. |
| `exotel/voicebot-quick-starter` | **REFERENCE ONLY** | Exotel + Pipecat runner & `VADParams(stop_secs=0.2)` config | Proven low-latency India-region (Mumbai) runner pattern. |
| `pipecat-ai/pipecat-ui` (BSD-2-Clause) | **INSTALL VIA SHADCN CLI** | `@pipecat/conversation`, audio waveform visualizer, mic/audio controls | Production live transcript & speaking-wave UI without coding from scratch. |
| `himanshuSri24/spam-shield` (MIT) | **SHALLOW CLONE TO `/tmp`** → Extract & Delete | `modules/call-screener/` Kotlin `CallScreeningService`, `SharedPreferences` JSON snapshot bridge (works when JS runtime is dead), Indian spam presets (`+91140`, `+911800`, `+91120`, `+91160`), E.164 normalization | Solves the hardest Android 10+ background screening bridge cleanly. |
| `aj3423/SpamBlocker` | **CONCEPT / LOGIC REFERENCE ONLY** | Rule logic for: **Repeated Calls bypass**, **Meeting Mode**, **Calendar-aware rules**, **Push Alert** (allow delivery calls after Swiggy/Zomato/Amazon notifications), **Auto-SMS Reply** | High-value India UX rules without bloating the codebase. |
| `snakers4/silero-vad` (MIT) | **AUTO-INSTALLED VIA PIPECAT** | 8kHz telephony VAD (`<1ms` CPU inference) | Fast, accurate interruption (barge-in) detection. |
| `livekit/agents` (Apache-2.0) | **OPTIONAL / PHASE 2** | Only if moving off Exotel WebSocket to LiveKit SIP trunks later | Do NOT mix LiveKit Agents + Pipecat in Sprint A; pick Pipecat as primary orchestrator. |
| `bolna-ai/bolna` | **SKIP FOR NOW** | Redundant with Pipecat | Avoids dual-framework bloat & saves credits. |
| `vexyl-ai/vexyl-tts` | **SKIP FOR NOW (PHASE 4)** | Self-hosted GPU TTS fallback (`indic-parler-tts`, needs ~6GB weights) | Render free tier has no GPU; stick to Sarvam AI API now. |
| `FossifyOrg/Phone` (GPL-3.0) | **DO NOT COPY** | GPL-3.0 copyleft license | Keep EchoAssist commercially safe. |

---

## 2. SPRINT A — UPGRADE `/voice-server` TO 2-WAY AI VOICE BRAIN (BACKEND)

**Command to trigger:** `"Execute Sprint A only from OSS_INTEGRATION_PROMPT.md"`

### Objective
Upgrade the existing Render `/voice-server` (currently 1-way TTS bridge) into a production **2-way real-time Telugu/Hindi/English AI Call Assistant** with sub-1.2s turn-taking, barge-in, Supabase Realtime live transcripts, and post-call summaries.

### Step-by-Step Instructions
1. **Audit Existing `/voice-server`:**
   - Check whether `/voice-server` is Node.js or Python.
   - **Recommended Path (Best Production Quality):** Create a clean Python FastAPI + Pipecat worker (`voice-server-py/`) while keeping `/exotel-stream` as the exact WebSocket route so the existing Exotel App Bazaar flow (`voiceagent13 Landing Flow`) works with zero URL changes.
   - *(Alternative if staying in Node.js: shallow-clone `https://github.com/exotel/Agent-Stream` into `/tmp/oss_ref/agent-stream`, extract the Node.js `clear`/barge-in + 8k↔16k resampler, wire Sarvam `saaras:v3` STT + Gemini 2.5 Flash + Sarvam `bulbul:v3` TTS, and delete `/tmp/oss_ref/agent-stream`.)*
2. **Install Core Packages (Python Pipecat Path):**
   - Install `pipecat-ai[exotel,sarvam,google,silero,fastapi]` + `supabase` + `uvicorn`.
   - Use **Pipecat's built-in `ExotelFrameSerializer`** + **`SileroVADAnalyzer(params=VADParams(stop_secs=0.25))`**.
3. **Implement Zero-Latency Cached Greeting:**
   - On server startup, pre-synthesize and cache in RAM (8kHz PCM) the default greeting in Telugu/English (e.g., *"Hello, I am [User]'s AI assistant. May I know who is calling and the reason?"*).
   - Stream the cached audio immediately on Exotel `start` event so caller hears AI in `< 300ms` (zero cold TTS wait).
4. **Wire Full 2-Way Streaming Loop + Barge-In:**
   - Inbound: Exotel 8kHz PCM → `SileroVADAnalyzer` → `SarvamSTTService` (`saaras:v3`, multilingual Telugu/Hindi/English) → `GoogleLLMService` (`gemini-2.5-flash` with user's `user_rules.custom_instructions` loaded from Supabase by phone number) → `SarvamTTSService` (`bulbul:v3`) → Exotel outbound PCM.
   - On VAD speech-start while AI is speaking, immediately emit Exotel `clear` event to stop playback and cancel in-flight TTS (true barge-in).
5. **Wire Supabase Realtime & Post-Call Pipeline:**
   - On call `start`: insert row in `calls` (`status='live'`), fetch `user_rules` & `vip_contacts`.
   - On every final STT/LLM turn: insert into `transcript_turns` (`call_id`, `speaker`, `message`) so the mobile UI updates live via Supabase Realtime.
   - Listen on Supabase Realtime channel `call_nudges:<call_id>` so user quick-nudge chips (*"Leave at gate"*, *"Tell them I'll call back"*, *"End politely"*) inject directly into the live LLM context!
   - On call `stop`:
     - Upload recorded audio (WAV/OGG) to Supabase Storage (`recordings/<user_id>/<call_id>.wav`).
     - Run Gemini 2.5 Flash structured JSON extraction → insert into `call_summaries` (`category`, `purpose`, `key_details`, `action_items`, `sentiment`).
     - Update `calls.status = 'completed'`.
6. **Add One-Tap Takeover Endpoint (`POST /api/calls/:id/takeover`):**
   - Implement clean interface that sends a polite handoff line (*"Connecting you now..."*) and triggers Exotel Connect/Transfer API (or returns mock confirmation when Exotel API credentials are in trial/dev mode).
7. **Build Local Simulator & Verify:**
   - Add `tests/test_exotel_sim.py` that simulates Exotel `start` → `media` → `clear` (barge-in) → `stop` locally against the WebSocket without needing a live SIM call.
   - Add `GET /health` endpoint (also usable with a free uptime pinger so Render free tier doesn't sleep during demos).
   - Update `memory.md` and `task.md`. **STOP and ask user to verify Sprint A.**

---

## 3. SPRINT B — LIVE VOICE UI & INDIA-FIRST ACTION CARDS (FRONTEND)

**Command to trigger:** `"Execute Sprint B only from OSS_INTEGRATION_PROMPT.md"`

### Objective
Upgrade the prototype UI into a crisp, production-grade mobile-first interface using **`pipecat-ai/pipecat-ui`** components wired to **Supabase Realtime** (zero Firebase).

### Step-by-Step Instructions
1. **Install `pipecat-ui` Components (Source-Only via shadcn CLI):**
   - Run `npx shadcn@latest registry add @pipecat` (or adapt the exact `@pipecat/conversation` and audio visualizer components into `src/components/voice/`).
   - Style using the design tokens in `UI.md` (Deep Indigo `#3B4CCA`, Emerald `#10B981`, Amber `#F59E0B`, Coral `#EF4444`, Noto Sans Telugu fallback).
2. **Upgrade Live AI Call Screen:**
   - Subscribe to Supabase Realtime `transcript_turns` for the active `call_id`.
   - Display animated speaking waveform (`Caller speaking` vs `AI speaking`) + live call timer.
   - Wire Quick Nudge Chips (*"Tell them I'll call back"*, *"Leave at gate"*, *"Ask to WhatsApp"*, *"End politely"*) to publish to Supabase Realtime `call_nudges:<call_id>`.
   - Wire green **Take Over Call** button to `POST /api/calls/:id/takeover`.
3. **Add India-First Rules & Smart Split UI (Rules Screen):**
   - Add **TRAI Smart Split** toggle:
     - Auto-block `140` telemarketing numbers silently on-device (saves Exotel/Sarvam cost).
     - Route `160` banking/service & unknown numbers to AI Assistant.
   - Add **Delivery Auto-Handle** toggle (for Swiggy/Zomato/Amazon/Blinkit context) with editable gate/security instruction.
   - Add **Meeting Mode** & **Repeated Calls Bypass** (if same number calls twice in 3 mins, ring phone directly).
4. **Upgrade Post-Call Detail Screen (Action Cards):**
   - Render structured AI Summary (`Who`, `Why`, `Action Items`) + HTML5 audio player connected to Supabase signed URL.
   - Add **One-Tap Action Buttons**:
     - `Call Back` (`tel:`)
     - `WhatsApp Follow-up` (`https://wa.me/91<number>?text=<prefilled AI summary reply>`)
     - `Add to Calendar` (when `action_items` contains a date/time/meeting)
     - `Block / Report Spam` & `Delete Recording` (deletes from Supabase Storage + DB).
5. **Verify:**
   - Ensure Demo Mode still works smoothly if `.env` keys are empty, and Live Mode works automatically when `VITE_SUPABASE_URL` & `VITE_SUPABASE_ANON_KEY` are set.
   - Update `memory.md` and `task.md`. **STOP and ask user to verify Sprint B.**

---

## 4. SPRINT C — NATIVE ANDROID `CallScreeningService` & INDIAN SPAM ENGINE

**Command to trigger:** `"Execute Sprint C only from OSS_INTEGRATION_PROMPT.md"`

### Objective
Bridge the mobile app to native Android 10+ call screening without replacing the phone's default dialer, using the proven offline-safe Kotlin bridge pattern.

### Step-by-Step Instructions
1. **Extract Clean Native Pattern (Temporary Clone):**
   - Shallow-clone `https://github.com/himanshuSri24/spam-shield` into `/tmp/oss_ref/spam-shield`.
   - Inspect ONLY `modules/call-screener/` and `docs/05`–`07` to adopt:
     - Kotlin `CallScreeningService` implementation (`ROLE_CALL_SCREENING` request flow).
     - **`SharedPreferences` JSON snapshot bridge** so the Kotlin screening service reads rules (`vip_contacts`, `blocked_prefixes`, `trai_140_block`, `meeting_mode`) instantly even when the JS/UI app is killed in the background.
     - One-tap **Indian spam presets**: `+91140`, `+911800`, `+91120`, `+91160` + E.164 phone normalization.
   - Delete `/tmp/oss_ref/spam-shield` immediately after extraction.
2. **Implement Smart Local Rules (Inspired by `aj3423/SpamBlocker`):**
   - **VIP / Starred Contacts:** Always allow & ring normally.
   - **TRAI `140` Telemarketing:** Silently reject on-device (zero AI cost).
   - **Repeated Calls Bypass:** Track recent timestamps in local storage; if same number calls 2x within 3 minutes, allow through immediately (emergency safety).
   - **Meeting Mode:** Auto-decline unknown/non-VIP calls so Carrier Conditional Call Forwarding (`Busy`) routes them straight to the Exotel AI Voicebot!
   - **Delivery Push-Alert Hook (Optional Permission `NOTIFICATION_ACCESS`):** If a notification from Swiggy/Zomato/Amazon/Flipkart/Blinkit arrived in the last 30 minutes, tag the next unknown call as `delivery_context` in Supabase so the AI greets with the user's delivery instructions.
3. **Guided Carrier Forwarding Setup Screen:**
   - Build an in-app 3-step guide with one-tap dialer links for Indian carriers (Jio / Airtel / Vi) to set Conditional Call Forwarding (`Busy` `*67*`, `Unanswered` `*61*`, `Unreachable` `*62*`) to the user's ExoPhone number, plus a one-tap Reset (`##002#`) button.
4. **Verify & Finalize:**
   - Run Android build check / Kotlin lint check.
   - Update `memory.md` and `task.md` with APK build instructions and device test checklist.

---

## 5. FINAL HANDOFF CHECKLIST (AGENT MUST OUTPUT AFTER EACH SPRINT)
- **Completed Sprint & Tasks:** Exact IDs from `task.md`
- **Packages Installed / Temp Repos Cleaned:** Confirm `/tmp/oss_ref` is empty
- **Verification Proof:** Exact test command & output
- **Manual User Actions Needed:** Only the `.env` keys, SQL run, or device permissions required
