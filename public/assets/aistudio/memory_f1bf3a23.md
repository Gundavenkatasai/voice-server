# memory.md — Persistent Project Context & Decision Log

> **Auto-Maintenance Rule for Agent:** Read this file at the start of every session. Update it automatically after finishing any task, choosing a library, resolving a bug, or encountering a blocker. Keep entries concise, factual, and dated.

---

## 1. Project Snapshot
- **Project Name:** EchoAssist (Clean-Room AI Call Assistant)
- **Status:** Phase 1 Complete; Phase 2 Core Backend/SQLite/WebSocket Hub Verified (`[/]` on live carrier SIP creds)
- **Last Updated:** 2026-12-20
- **Source Inspiration:** Public features of *Equal AI - Call Assistant* (Confirmed **Proprietary / Closed-Source**; clean-room build only; do NOT touch or reverse-engineer `Equal AI.apk`).

---

## 2. Locked Tech Decisions
| Component | Selected Technology | Status | Notes |
|---|---|---|---|
| IDE / Agent | Antigravity | Confirmed | Driven by `docs/PRD.md`, `docs/agent.md`, `docs/task.md`, `docs/UI.md` |
| Mobile App | **Kotlin (Jetpack Compose)** | Locked (Task 1.1) | Native Android `CallScreeningService` & `InCallService` support; avoids Flutter bridge overhead |
| Backend API | **Python (FastAPI)** | Locked (Task 1.1) | REST + WebSocket live transcript hub (`backend/`) |
| Voice Orchestrator | **LiveKit Agents (`livekit-agents`)** | Locked (Task 1.1) | WebRTC/SIP-first pipeline; supports local text/audio simulation |
| STT / TTS | **Sarvam AI** (`livekit-plugins-sarvam`) | Locked (Task 1.1) | Telugu (`te-IN`), Hindi (`hi-IN`), English (`en-IN`), + local deterministic mock fallback |
| LLM | **Google Gemini 2.5 Flash** (`livekit-plugins-google`) | Locked (Task 1.1) | Streaming dialogue + structured JSON post-call summaries (+ deterministic mock fallback) |
| Telephony Provider | **Mock Telephony first -> Exotel / Plivo** | Locked (Task 1.1) | Local WebSocket/call simulator in Phase 1; Indian virtual number & SIP/WS carrier in Phase 2 |
| Languages (MVP) | English (`en-IN`), Telugu (`te-IN`), Hindi (`hi-IN`) | Locked | Extensible to Tamil, Kannada, Marathi, Gujarati, Bengali, Malayalam |
| Database / Auth | **Local SQLite (`aiosqlite`) -> Supabase** | Locked (Task 1.1) | SQLite for Phase 1/2 local verification, migrating to Supabase Postgres + Auth + Storage in Phase 2 |

---

## 3. Architecture & Key File Map
- `README.md` — Monorepo overview and local setup guide
- `.gitignore` — Excludes `.env`, `.venv/`, `*.db`, `*.apk` (proprietary APKs never committed)
- `.env.example` — Environment template (no hardcoded secrets)
- `pyproject.toml` — `uv` workspace root (`voice-agent`, `backend`) + `ruff` / `mypy` / `pytest` config
- `docs/PRD.md` — Product requirements & MVP scope
- `docs/agent.md` — Agent rules, guardrails & workflow
- `docs/memory.md` — This file (live project memory)
- `docs/task.md` — Sequential build checklist
- `docs/UI.md` — Screens, design tokens & interaction specs
- `voice-agent/` — LiveKit Agents streaming pipeline (`Sarvam STT -> Gemini 2.5 Flash -> Sarvam TTS`), `MockEchoLLM` fallback, and `test_sim.py`
  - `echoassist_voice/config.py`, `models.py`, `prompts.py`, `summary.py`, `mock_providers.py`, `agent.py`
- `backend/` — FastAPI server, SQLite ORM (`aiosqlite`), live transcript WebSocket hub, screening rules, post-call pipeline, and takeover API
  - `app/config.py`, `database.py`, `db_models.py`, `schemas.py`, `telephony.py`, `ws_hub.py`, `post_call.py`, `main.py`
- `mobile/` — Kotlin Jetpack Compose Android app placeholder (Phase 3)

---

## 4. Verified Learnings & Gotchas
- **2026-12-20:** *Equal AI - Call Assistant* (`in.equal.ai.assistant`) by Equal Identity Private Limited is proprietary/closed-source with no official public GitHub repo.
- **2026-12-20:** On Android, call screening relies on `CallScreeningService` (default Caller ID & Spam role), while full AI conversation pickup typically requires conditional call forwarding (busy / unanswered / unreachable) to a cloud VoIP/SIP voice agent.
- **2026-12-20:** Keep an explicit emergency/VIP contact bypass list so important calls are never trapped behind the AI.
- **2026-12-20 (Sarvam + LiveKit 1.9.6):** `livekit-plugins-sarvam==1.9.6` retired `saaras:v2.5`/`bulbul:v2`. Use `saaras:v3` (or `saaras:v4`) with `mode="codemix"` for Tenglish/Hinglish code-switching, `language="unknown"` for auto-detect, and `bulbul:v3` speakers (e.g., `shubh`, `kavitha`, `pooja`) which work across `te-IN`, `hi-IN`, `en-IN`.
- **2026-12-20 (LiveKit AgentSession):** In text-only simulation (`text_only=True`), pass `turn_handling={"turn_detection": "manual"}` to avoid `TurnDetector requires a VAD model` warnings, and pass `NOT_GIVEN` rather than `None` for omitted `stt`/`tts` in `AgentSession`.
- **2026-12-20 (Tenglish Detection):** Avoid treating standalone `"sir"` as a Tenglish marker, as Indian English calls (`"Hello sir..."`) will misclassify as `te-IN`.
- **2026-12-20 (SQLAlchemy Async):** `sqlalchemy[asyncio]` requires `greenlet`; when reloading newly inserted one-to-one relationships on an existing session (`call.summary`), pass `.execution_options(populate_existing=True)` so the identity map refreshes properly.
- **2026-12-20 (Simulator Latency — Mock Mode):** Greeting ~64–73 ms, turn turnaround ~8.7–13.1 ms across Delivery (`te-IN`), Meeting (`hi-IN`), Spam (`en-IN`), and Urgent (`te-IN`) scenarios (live Sarvam + Gemini latency still needs real API keys to benchmark).
- **2026-12-20 (Backend APIs Verified):** `POST /api/auth/otp/{request,verify}`, `GET/PUT /api/users/{id}/rules`, `GET/POST /api/users/{id}/contacts`, `POST /api/telephony/{inbound,exotel/inbound,plivo/inbound}`, `POST /api/calls/{id}/{transcript,nudge,takeover,complete}`, `GET /api/users/{id}/calls`, `GET/DELETE /api/calls/{id}`, `DELETE /api/calls/{id}/recording`, `DELETE /api/users/{id}`, and `WS /ws/calls/{id}`.

---

## 5. Active Blockers / Open Questions
- [x] Mobile framework locked: **Kotlin (Jetpack Compose)** (note: Android SDK / Java / Gradle not yet installed on local PATH; needed when Phase 3 begins).
- [x] Voice orchestrator & backend locked: **Python FastAPI + LiveKit Agents**.
- [x] STT / TTS / LLM locked: **Sarvam AI + Gemini 2.5 Flash** (with local mock fallback when `SARVAM_API_KEY` / `GOOGLE_API_KEY` are absent).
- [x] DB & Telephony path locked: **Local SQLite + Mock Telephony first**, then **Supabase + Exotel / Plivo** in Phase 2.
- [ ] Supply `SARVAM_API_KEY`, `GOOGLE_API_KEY`, and LiveKit credentials in `.env` when ready to benchmark live cloud latency (local mock simulator works without keys).

---

## 6. Session Changelog (Append-Only)
- **2026-12-20:** Initialized `PRD.md`, `agent.md`, `memory.md`, `task.md`, and `UI.md`. Verified Equal AI is closed-source; set clean-room build policy.
- **2026-12-20:** Confirmed stack decisions with user (Kotlin Jetpack Compose, FastAPI + LiveKit Agents, Sarvam AI STT/TTS + Gemini 2.5 Flash, SQLite + Mock Telephony -> Supabase + Exotel/Plivo). Initialized git repository, `.gitignore` (excluding `*.apk`), `.env.example`, and monorepo directory layout (`docs/`, `voice-agent/`, `backend/`, `mobile/`).
- **2026-12-20:** Built and verified Phase 1 `voice-agent/` (LiveKit `EchoAssistAgent`, Sarvam `saaras:v3`/`bulbul:v3` + Gemini 2.5 Flash + `MockEchoLLM`, multilingual Telugu/Hindi/English prompts, `test_sim.py`) and Phase 2 `backend/` (SQLite schema for all 6 tables, screening rules with emergency/VIP bypass, Exotel/Plivo webhook normalizers, live WebSocket `/ws/calls/{call_id}`, takeover endpoint, post-call recording/summary/push pipeline, and DPDP deletion endpoints). All 18 pytest tests, `ruff`, and `mypy` pass.
