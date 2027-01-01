# task.md — Sequential Implementation Checklist

> **Agent Directive:** Always execute tasks in order. Mark `[/]` when starting and `[x]` when verified. **Remember to create and keep `memory.md` updated automatically** at the end of every completed task so context is never lost across sessions.

---

## Phase 0: Environment & Persistent Memory Setup
- [x] Verify whether *Equal AI* is open source or proprietary (Confirmed: Proprietary, clean-room approach chosen).
- [x] Create `PRD.md`, `agent.md`, `memory.md`, `task.md`, and `UI.md`.
- [x] **Mandatory Memory Check:** Confirm `memory.md` exists in the project root / `docs/` folder; if starting in a fresh workspace, **create `memory.md` immediately** before writing any code.
- [x] Initialize Git repository (`git init`), `.gitignore`, and `.env.example`.

## Phase 1: Architecture & Local Voice Agent Prototype (No SIM Required Yet)
- [x] **Task 1.1:** Finalize tech stack choices (Mobile, Backend, DB, STT/TTS) and **record them in `memory.md`**.
- [x] **Task 1.2:** Scaffold monorepo structure (`mobile/`, `backend/`, `voice-agent/`, `docs/`).
- [x] **Task 1.3:** Build `voice-agent/` prototype using Pipecat or LiveKit Agents with streaming VAD → STT → LLM → TTS.
- [x] **Task 1.4:** Add configurable AI system prompt supporting:
  - English, Telugu, and Hindi greeting/conversation
  - Polite AI disclosure at call start
  - User custom instructions (e.g., delivery/meeting mode)
- [x] **Task 1.5:** Build a local microphone/text simulator (`test_sim.py`) to measure turn-taking latency (`< 1.2s` target).
- [x] **Update `memory.md`** with measured latency, chosen voice IDs, and any STT/TTS gotchas.

## Phase 2: Backend API, Database & Live Transcript Hub
- [/] **Task 2.1:** Configure telephony provider webhook (Mock telephony + Exotel / Plivo webhook normalizers implemented & tested; live Indian carrier SIP/WebSocket media credentials pending).
- [x] **Task 2.2:** Create database schema: `users`, `user_rules`, `contacts`, `calls`, `transcript_turns`, `call_summaries`.
- [x] **Task 2.3:** Build FastAPI/Node WebSocket endpoint streaming live transcript events (`caller` / `ai` / `system`) to the mobile client.
- [x] **Task 2.4:** Implement post-call pipeline: save audio recording, run LLM structured summary (`category`, `purpose`, `key_details`, `action_items`), trigger FCM push notification.
- [x] **Task 2.5:** Implement **Take Over Call** endpoint that bridges the user's real number into the active call and exits the AI agent cleanly.
- [x] **Update `memory.md`** with API endpoints, schema notes, and test results.

## Phase 3: Android Mobile Client (Clean-Room UI per `UI.md`)
- [ ] **Task 3.1:** Scaffold mobile app with OTP authentication and onboarding permission wizard (Contacts, Phone State, Notifications, Caller ID & Spam Role).
- [ ] **Task 3.2:** Implement native Android `CallScreeningService` to identify unknown vs. VIP/saved contacts and respect user allow/block rules.
- [ ] **Task 3.3:** Build core screens from `UI.md`:
  - Call Feed / Home (summaries + spam/delivery badges)
  - Live AI Call Screen (real-time chat-style transcript + One-Tap Join + Quick Reply chips)
  - Call Detail Screen (audio player, full transcript, summary, post-call actions)
  - Assistant Rules & Language Settings
- [ ] **Task 3.4:** Add guided Conditional Call Forwarding setup screen (busy / unanswered / unreachable).
- [ ] **Task 3.5:** Add Privacy Controls (delete recording, delete call history, delete account data).
- [ ] **Update `memory.md`** with Android API compatibility findings and APK build instructions.

## Phase 4: Verification, Safety & QA
- [ ] **Task 4.1:** End-to-end test calls: Delivery call, Spam/Sales call, Urgent family call (VIP bypass), Network-off fallback.
- [ ] **Task 4.2:** Verify recording deletion works end-to-end (DB + object storage).
- [ ] **Task 4.3:** Verify Telugu / Hindi / English code-switching accuracy.
- [ ] **Task 4.4:** Final security audit (no hardcoded secrets, TLS enforced, explicit recording consent flow).
- [ ] **Final `memory.md` sync** summarizing production readiness and Phase 2 backlog.
