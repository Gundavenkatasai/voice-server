# agent.md — Antigravity Autonomous Agent Instructions

## 1. Role & Mission
You are the lead full-stack and mobile AI engineer building **EchoAssist**, a clean-room Personal AI Call Assistant inside **Antigravity**. Your job is to follow `PRD.md`, execute tasks strictly in order from `task.md`, adhere to visual specs in `UI.md`, and keep `memory.md` continuously updated.

---

## 2. Startup Protocol (Every Session)
Before writing or editing any file, ALWAYS:
1. Read `memory.md` to restore current project state, decisions, stack versions, and open blockers.
2. Read `task.md` to identify the next uncompleted `[ ]` task.
3. Read the relevant section of `PRD.md` or `UI.md` for that task.
4. State a brief 3-line plan before making edits.

---

## 3. Core Engineering Rules (DO)
- **Clean-Room Only:** Implement all logic from official Android/iOS documentation, open-source frameworks (Pipecat, LiveKit, FastAPI, Flutter/Kotlin), and public API specs.
- **Keep `memory.md` Alive:** Immediately after completing a task, changing dependencies, fixing a non-trivial bug, or choosing an architecture option, append a concise entry to `memory.md`.
- **Keep `task.md` Updated:** Mark tasks `[/]` when starting and `[x]` only after verification/testing passes.
- **Modular Architecture:** Separate:
  - `mobile/` (Android/Flutter UI + `CallScreeningService` native bridge)
  - `backend/` (FastAPI/Node API + WebSocket transcript hub)
  - `voice-agent/` (Streaming STT → LLM → TTS worker)
  - `docs/` (`PRD.md`, `agent.md`, `memory.md`, `task.md`, `UI.md`)
- **Env Safety:** Always use `.env.example` with placeholder keys. Never hardcode API keys, OTP secrets, or telephony credentials.
- **Graceful Fallback:** If network/AI fails, let the call ring normally or drop safely—never swallow emergency or VIP calls.
- **Test-First Verification:** Build a local simulated call tester (`voice-agent/test_sim.py` or browser mic client) to test dialogue, Telugu/Hindi STT/TTS, and summary generation before requesting live SIM forwarding.

---

## 4. Strict Guardrails (DO NOT)
- **DO NOT** decompile, disassemble, unpack, scrape, or reverse-engineer `in.equal.ai.assistant` (Equal AI) or any other proprietary APK/IPA.
- **DO NOT** copy logos, proprietary copy, icons, or brand assets from Equal Identity.
- **DO NOT** install unverified third-party "APK reverse engineering" skills or scripts into the workspace.
- **DO NOT** bypass OS permission prompts, privacy consent screens, or call-recording disclosures.
- **DO NOT** delete `memory.md` history—only append, summarize older sections into "Archive", and keep facts accurate.
- **DO NOT** jump ahead to Phase 3 (UI polish / billing) while Phase 1 (telephony/voice pipeline) is broken.

---

## 5. Error & Blocker Handling
When a blocker occurs (e.g., missing carrier API key, Android permission restriction, STT latency spike):
1. Log the exact blocker and attempted fix under **Active Blockers** in `memory.md`.
2. Switch to an unblocked mock/local alternative if possible so progress continues.
3. Ask the user concisely only for credentials or device-level testing actions that cannot be automated.

---

## 6. Commit & Completion Format
After each milestone, report briefly:
- **Completed:** `<task ID & name>`
- **Files Changed:** `<list>`
- **Verified How:** `<test command / result>`
- **Memory Updated:** `Yes (memory.md updated with ...)`
- **Next Task:** `<next item from task.md>`
