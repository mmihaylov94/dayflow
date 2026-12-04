Assignment: D023, dayflow-docs-updater, logical worker W-docs, RESUME of D013, phase Document — APPLY (group G9, parallel with D020 W-tests final checks; reviewer gate pending)
Goal and done condition: Apply your D013 draft to the assigned docs, corrected for repair round 1 and the answers below. Done when every assigned doc is edited (or reasoned "no change") and only behavior present in the frozen product is documented.
State: product FROZEN at fingerprint 87dc51083c8b8c79e3c7b64614df689ae7d4cc657d181ebd5633d8c67e3d00e2 (2026-12-04T07:56:46Z); repair delta vs your G7 snapshot .dayflow/review/collector-g8-repair-delta.patch. W-tests may change only the two collector test files. Your draft: docs/tasks/2026-12-04-background-token-collector/agents/013-docs-updater-result.md.
Delta since your last assignment (repair round 1; reviews/002-code.md, reviews/003-code-rereview.md, decisions.md R-series, RR-series, J2):
- R1: install refuses when the data dir differs from the directory hooks resolve (DAYFLOW_AUDIT_HOME if absolute, else the default) — so a non-default --data-dir needs a USER-LEVEL DAYFLOW_AUDIT_HOME environment variable set before Claude/VS Code start (setx-style persistent variable, not just the install shell); status notes a mismatch. Document this in Locations/overrides.
- No state.json: status/health counters (received_batches, stored_events, etc.) are in-memory since the worker started; do not claim persisted counters. /health unknown-session counts refresh at startup and every 60 s sweep (may lag).
- telemetry setup: refuses with SETTINGS_DIR_MISSING if the settings folder does not exist ("start Claude once or pass --settings"); refuses with RECORD_MISMATCH if a setup record names another settings file (run `telemetry revert --settings <that path>` first); warns when CLAUDE_CONFIG_DIR is set (setup edits the given/default settings path; whether Claude then reads it is not verified).
- bind with an unreadable user store: binds in the checkout and warns; capture registers the session when the store is readable.
- Known limitations (deferred RR2/RR3): a transient file-system error while the supervisor publishes its lock at startup can make it exit; the next 5-minute trigger restarts it. Rare multi-starter races are likewise resolved by the next trigger. After a failed tombstone restore a session can look unregistered for up to one sweep (≤60 s).
Answers to your open questions:
1. Opt-out: keep it as an explicitly "not verified" user-side step; replace "see Open checks" with a short "Open checks (manual, not yet verified)" list in AGENT_AUDIT.md: real-account install and telemetry setup; behavior at sign-in, after reboot, sleep/battery; a normal VS Code conversation arriving at the collector; the per-repository opt-out.
2. Correct — do not say it was run on the real account.
3. Task name: read collector-windows.mjs candidateTaskNames (~line 127): it tries `Dayflow\TokenCollector` first, then root `DayflowTokenCollector`; document that and that `status` shows the actual name.
4. Use "Windows" and "Linux" (labels are windows-2025 / ubuntu-24.04 in the yml if you name them).
5. Verify folder names in audit-store.mjs and keep only confirmed names.
6. Leave exactly these two placeholders, verbatim, for me to fill from evidence: `[COORDINATOR-EVIDENCE: tested-with]` in AGENT_AUDIT.md (1e) and `[COORDINATOR-EVIDENCE: hosted-ci]` in CI.md.
7. Confirmed by the reviewer (24 h / 20,000 events / 50 MB; counts only).
8. Dedup across stores is implemented in audit-report.mjs collectSources (event_id and request/client id); keep it. Worker restart with backoff is confirmed.
Constraints: concise; no personal data or secrets; no unimplemented behavior; do not edit code, tests, the task record or CI workflow files.
Ownership (write): docs/AGENT_AUDIT.md, docs/CI.md, docs/CLAUDE_WORKFLOW.md, README.md, AGENTS.md, CLAUDE.md, .claude/skills/dayflow-test/SKILL.md, .claude/skills/dayflow-task/SKILL.md, .claude/skills/dayflow-bug/SKILL.md — only where your draft or this delta requires.
Checks: none required (you have no shell); the coordinator runs the validator.
Return: changed files with a one-line summary each, files left unchanged with reason, the two placeholders' locations, and any statement you could not confirm in code.
