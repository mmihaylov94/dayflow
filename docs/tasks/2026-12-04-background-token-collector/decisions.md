# Decisions

Each entry: ID, timestamp (UTC), who decided (user / coordinator / agent), decision, reason/evidence.

## User decisions

- U1 (2026-12-04T06:09Z, user, clarifications.md batch 1 Q1): Attribute only projects whose checked-in
  `.claude/settings.json` runs the Dayflow audit hooks; no user-level hook is installed.
- U2 (06:09Z, user, Q2): Uninstall also reverts telemetry keys that setup wrote, only where they still hold
  setup's values; drifted keys are left and reported.
- U3 (06:09Z, user, Q3): `stop` stops the process and disables the task until `start`.

## Coordinator/agent choices (bounded, revisable)

- C1 (06:09Z, coordinator, from draft Q1 recommendation): Register per repository via the git common
  directory, so all its worktrees are covered; session attribution still records the exact worktree root
  from hook `cwd`/`CLAUDE_PROJECT_DIR`. Reason: request asks for one collector covering registered
  projects and worktrees; not asked as a question.
- C2 (06:09Z, coordinator, draft default): Default collector port 4320 (overridable), avoiding 4318
  (standard OTLP) and 4319 (current manual receiver and `serve` default) so installation can coexist
  with the live manual receiver during transition.
- C3 (06:09Z, coordinator, draft default): Unknown (never hook/bind-associated) sessions are retained
  24 h, with caps of 20,000 events or 50 MB, oldest deleted first; only counts are kept. Registered
  sessions are retained.
- C4 (06:09Z, coordinator, draft default): Legacy checkout store `.dayflow/agent-audit` is read, not
  migrated; dedup by event_id and request/client ID across stores.

## Facts established (D002, official docs; see agents/002-docs-research-result.md)

- F1: OTEL variables in `~/.claude/settings.json` `env` apply to CLI and VS Code extension; ignored in
  project/local settings except "off" values; read only at startup (restart needed).
- F2: A settings-file `env` value applies over the same shell variable "in most sessions"; managed
  settings override user/project.
- F3: `api_request` events carry no cwd/project attribute; hooks carry `cwd` and `CLAUDE_PROJECT_DIR`.
  Events also carry `user.email`, account IDs and `cost_usd*`, all of which the allowlist must keep
  discarding.
- F4: Exporter buffering/retry when the endpoint is down is not documented; plan for loss during outages.

## Plan critique dispositions (reviews/001-plan.md, coordinator, 2026-12-04T06:26Z)

- P-B1 ACCEPT. Lock liveness = matching `/health` instance_id + data_dir_id (with short startup grace);
  otherwise take over. Owner of the lock must be stated. Reason: sign-out leaves locks; PID reuse makes
  PID-alive checks unsafe. Simulated takeover test required.
- P-I1 ACCEPT. Worker exits on IPC disconnect from supervisor; A2 asserts no orphan and exactly one
  supervisor + one worker after relaunch.
- P-I2 ACCEPT. Test/spike tasks get EndBoundary <= now+2h and DeleteExpiredTaskAfter; sweep stale
  `DayflowTest-*` before runs; final `schtasks /Query` evidence of none remaining.
- P-I3 ACCEPT. No full-byte settings backup in the data dir; keep only the key record (names, and
  values only for keys setup itself writes). Resolves M4 together with an explicit rule for where the
  record lives.
- P-I4 ACCEPT minimum (enumerate worktrees, warn on missing routing support in register/status/setup,
  document). Optional binding-lookup rescue DEFERRED: it couples the sweep to scanning checkouts; the
  warning plus docs makes the gap visible; revisit if real use shows loss.
- P-I5 ACCEPT. Child env removes CLAUDECODE, CLAUDE_CODE_SSE_PORT, CLAUDE_CODE_ENTRYPOINT and all
  inherited OTEL_*/CLAUDE_CODE_ENABLE_TELEMETRY before adding telemetryEnv. Evidence: coordinator shell
  has CLAUDECODE and CLAUDE_CODE_ENTRYPOINT set (values not recorded). If still refused, A12 is
  recorded "not verified".
- P-I6 ACCEPT. Window detection by before/after visible top-level window snapshot including terminal
  hosts; if not reliable, record as manual observation, not a real-test pass.
- P-I7 ACCEPT. agent-audit.mjs edits developed in a scratch copy and applied in one write after
  `node --check` and routing tests pass; S1 = every working-tree state; post-change live hook check.
- P-I8 ACCEPT. Hook-routing tests spawn copies in a temporary git fixture; S2 also asserts no test
  session IDs reach the checkout store.
- P-M1..M9 ACCEPT (A8 wording; documented exit codes; restart/persistence data assertions; setup with
  absent data dir defined; win32 canonical paths via realpathSync.native and runner TEMP; layout_version
  with legacy fallback on mismatch; record elevation for real runs; install/uninstall check both task
  names; one named owner for real lifecycle and real Claude runs).
- P-O1 CONDITIONAL: decide after spike S2 evidence; keep supervisor unless S2 shows RestartOnFailure
  covers exit and kill within an acceptable gap — record the result either way.
- P-O2 ACCEPT as an attempt: try `claude -p --settings <temp settings written by setup>`; record outcome.
- P-O3 ACCEPT: spawned CLI tests point USERPROFILE/HOME/LOCALAPPDATA at temp dirs.

No finding rejected. One targeted planner correction pass follows (D005).

## J0 spike decisions (coordinator, 2026-12-04T06:51Z; evidence agents/007-implementer-b-result.md)

- J0-1 (O1): KEEP the supervisor. Evidence: RestartOnFailure relaunched in 0 of 6 real cases (exit 1
  and kill, both launchers). RestartOnFailure is DROPPED from the task XML.
- J0-2 (F-b, whole-process kill): LogonTrigger (no repetition) + TimeTrigger with StartBoundary = install
  time, Repetition PT5M, StopAtDurationEnd false, no EndBoundary for the real task; IgnoreNew prevents
  duplicates. Evidence: relaunch observed 294.3 s after a kill; a running task got no duplicate.
  Accepted gap: up to 5 minutes of possible telemetry loss after a whole-process kill (documented).
  The disabled task (U3) fires neither trigger. Interface change accepted: taskXml gains `taskName`,
  `startBoundary` and the two-trigger shape; `restart.kind 'onFailure'` is removed.
- J0-3: Launcher `conhost.exe --headless` (no generated file). wscript stays implemented as a tested
  fallback only if cheap; not used by default.
- J0-4: Task name root-level `DayflowTokenCollector` (folder works non-elevated but leaves an empty
  folder removable only via COM; standard-user folder rights unverified). M8 candidate check keeps
  `Dayflow\TokenCollector` as the second candidate for cleanup only.
- J0-5: Stop fallback = `taskkill /F /T /PID <supervisor pid from instance.lock>` ONLY after verifying
  that PID is still our supervisor (health instance_id match, or process command line containing the
  installed collector path and the lock's instance_id). Never kill an unverified PID. Evidence:
  `schtasks /End` killed only the launcher in every test, leaving node running.
- J0-6: `status` treats task Last Result 0x800710E0 (IgnoreNew refusal) as normal, not a failure.
- J0-7: Record node path as the stable invocation path (process.execPath, e.g. the nvm link), and have
  status verify that it exists and reports Node >= 22. Reason: an nvm link survives version switches;
  a resolved versioned path would break on upgrade.
- Elevation evidence: spikes ran non-elevated (Medium integrity) on an admin-group account; standard-user
  behaviour unverified (recorded limitation).

## J1 (coordinator, 2026-12-04T06:50Z)

- W-impl-A applied the single agent-audit.mjs write at 06:47:39Z. Live hook check PASSED: this session's
  SubagentStop for W-impl-A (06:49:38.549Z) landed in the checkout legacy store. %LOCALAPPDATA%\Dayflow
  still absent. A substring search for `dayflow-test-` matched two real events whose agent_type is
  `dayflow-test-writer`; no event has a `dayflow-test-` session_id. Test assertions must check the
  session_id prefix, not a substring.

## Code review dispositions (reviews/002-code.md; coordinator, 2026-12-04T07:43Z) — repair round 1

Owners: W-impl-A = audit-store/claude-settings/agent-audit/audit-report; W-impl-B = collector/collector-windows;
W-tests = collector.test/collector-lifecycle.test.

- R1 ACCEPT (must-fix). Policy: outside the guard, `install` refuses a data directory whose pathKey differs
  from the directory hooks resolve (`DAYFLOW_AUDIT_HOME` if absolute, else default), with an actionable
  message; `status` notes any mismatch between install.json data_dir and the hook-resolved directory.
  Supporting arbitrary data dirs would need a persistent user-level variable — out of scope. Owner B; docs.
- R2 ACCEPT (must-fix). scan() skips per-file stats for registered sessions; diagnostics bounded;
  /health unknown_sessions served from the last sweep's cached count. Owners A (audit-store) + B (collector).
- R3 ACCEPT (must-fix). Lock: I/O errors are "unknown" (heartbeat keeps lock, acquire returns wait), parse
  errors are stale; own instance_id = acquired; missing lock at heartbeat is republished. Combined with R9
  exclusive takeover. Owner B; tests W-tests.
- R4 ACCEPT. Tombstone-rename sweep with re-check/restore. Owner A.
- R5 ACCEPT. Rollback restarts previous task best-effort; first-install rollback removes install.json. Owner B.
- R6 ACCEPT. applySetup fails with a named code/message when the settings parent dir is missing; test. Owner A (+ test W-tests).
- R7 ACCEPT. applySetup refuses RECORD_MISMATCH while a record for another settings file exists. Owner A.
- R8 ACCEPT. Guarded-port check for `run --config`/worker; collector.test.mjs sets DAYFLOW_REQUIRE_OVERRIDES='1'
  at top (in-process too). Explicit overrides equal to real defaults under the guard are refused. Owners B + W-tests.
- R9 ACCEPT. Exclusive takeover (rename stale lock to a unique name, then link); two-acquirer stale-takeover
  test; supervise logs after repeated waits. Owner B; test W-tests.
- R10 nits: bind order ACCEPT (A: do not exit 1 after a persisted binding when registerSession fails with a
  non-conflict error — warn instead); mentions() path-boundary ACCEPT (B); 1 ms restartDelay assertion ACCEPT
  (W-tests); state.json NOT IMPLEMENTED — plan item dropped for this task (counters are per instance) and docs
  must not claim persistence; CLAUDE_CONFIG_DIR: ACCEPT as a warning only (A: planSetup/telemetryStatus warn when
  the environment sets CLAUDE_CONFIG_DIR, because setup edits ~/.claude/settings.json) — behaviour unverified.
- D011 test bug (listTestTasks counts one row per trigger): ACCEPT fix (W-tests), dedupe like the product's list.

Repair round 1 of max 2. Starts after D011 joins.

## J2 (coordinator, 2026-12-04T07:55Z)

- W-impl-A applied the single repair-round agent-audit.mjs write at 07:52:25Z (D014). Live hook check PASSED:
  this session's SubagentStop/SubagentStart for W-impl-B (07:54:20.051Z / 07:54:20.446Z) landed in the checkout
  legacy store; 4319 /health answers; %LOCALAPPDATA%\Dayflow still absent.
- D014 deviation accepted: tombstone name `.sweep-<digest>.<uuid>` (digest needed to restore a leftover). Behavior
  change accepted: unreadable user store at `bind` → legacy bind + warning (exit 0), consistent with "never block
  the hook path"; pre-bind SESSION_CONFLICT still exits 1. Both go to the reviewer in the repair delta.

## Re-review dispositions (coordinator, 2026-12-04T08:05Z; reviews/003-code-rereview.md)

- RR1 (test bug, hook_data_dir assertion in agreeing case): ACCEPT — relayed to W-tests (agents/022) within D020 test-bug authority.
- RR2 (minor: non-EEXIST publish errors in acquireLock propagate → supervisor exit 1 at startup; recovers at the next
  5-minute trigger): DEFER — affects startup only, self-heals within the repetition interval, no misattribution or
  stored-data loss; a fix would require another product change plus a full real-lifecycle rerun. Recorded as a known
  limitation for docs/delivery and a follow-up.
- RR3 (optional: zero owners after 3+ concurrent starters or >15 s stall): DEFER — improbable; the 5-minute trigger
  restores one owner. Known limitation/follow-up.
- RR4 (optional: guard cannot see a non-standard real LOCALAPPDATA/XDG_DATA_HOME after redirection; test fragile if CI
  sets XDG_DATA_HOME): product part DEFER (guard is a development safety net, not a security boundary); test part
  ACCEPT — relayed to W-tests.
- RR5 nits: test-file spacing ACCEPT (relayed); R1 relative-path wording and leftover `.stale-*.lock` on failed delete
  DEFER (cosmetic).
- Accepted deviations confirmed by the reviewer. R4 window (session.json briefly in a tombstone after a failed
  restore, ≤60 s) and the user-level DAYFLOW_AUDIT_HOME requirement go to docs.
- Repair round 2 not opened for product code; product snapshot 87dc5108 stays frozen.

## X1 repair (prompts/002.md)

- 2026-12-04T10:54Z — Coordinator choice (agent design D029 accepted for implementation, subject to independent review):
  key entries may carry an optional `previous` list of setup's own earlier values while an update is pending; the
  record is written pending before the settings rename and clean after it; setup and revert treat `written` and
  `previous` values as setup-owned. Schema stays 1; existing records unchanged. Reason: covers both a failed rename
  and an interruption between the two renames; a catch-only restore would not cover interruption. Not a user decision.
- 2026-12-04T11:01Z — Coordinator dispositions for review 007 optional findings (gate already APPROVED):
  O1 drifted revert keeps `previous` → ACCEPT (small; avoids a stale pending warning this fix introduced) → W-impl-A.
  O3 writeRecord temp file left on a failed rename → ACCEPT (two-line cleanup; the fix adds a call site) → W-impl-A.
  O4 no test for repeated failures at different ports → ACCEPT → W-tests (plus tests for O1/O3).
  O2 human-readable `status` line lacks the pending state → DEFER: cosmetic, collector.mjs outside the X1 file scope;
     `status --json` and `telemetry status` report record_pending and the warning; docs say so.
  O5 docs wording → ACCEPT → W-docs applies the D031 draft with that correction.
  Evidence note accepted: the two-phase record write is verified in simulation only; the real A6 setup/revert check ran on
  pre-X1 code.
