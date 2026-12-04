# Verification

Environment: Windows 11 Home 10.0.26300, Node v26.13.1 (local), Claude Code 2.1.334; shell non-elevated
(Medium integrity, admin-group account; see agents/007-implementer-b-result.md). CI targets Node 22.

## Preliminary (moving files; NOT delivery evidence)

- W-impl-A focused checks (agents/006-implementer-a-result.md): node --check; 63/63 existing tests; scratch smoke 6/6.
- W-impl-B spikes S1/S2 (real isolated DayflowTest-* tasks; agents/007-implementer-b-result.md) and guarded smoke
  + fake-scheduler flow (agents/009-implementer-b-result.md).
- W-tests integration run (agents/010-test-writer-result.md): collector 100 pass / 2 skipped; existing 63/63; validator OK.
- Live hook check after the single agent-audit.mjs write: PASS (decisions.md J1).

## Frozen snapshot G7

Frozen 2026-12-04T07:26:59Z; base 1a5ed50; fingerprint 29abbfd3c4a3f8756f70811ab192d769e47b6ec3a9cb2644ab32f14168e952d6.
Coordinator safety baseline at freeze: `git diff --exit-code origin/main -- .github/workflows/android-ci.yml apps/` clean;
0 Dayflow scheduled tasks; %LOCALAPPDATA%\Dayflow absent; ~/.claude/settings.json sha256 prefix 38690bb2114bd92e
(unchanged since 06:32Z); 4319 /health OK. actionlint: not installed (not run).

Check runner W-tests (D011, agents/011-test-writer-result.md). Node v26.13.1, non-elevated. Fingerprint
29abbfd3…52d6 before and after every check (no repo edits during the wave).

| # | Check | Kind | UTC | Outcome |
| --- | --- | --- | --- | --- |
| 1 | node --test workflow + agent-audit + collector + collector-lifecycle | Simulated | 07:28:18–07:29:42 | PASS: 165 tests, 163 pass, 0 fail, 2 skipped (opt-in real) |
| 2 | node tools/workflow/validate.mjs | Simulated | 07:29:47 | PASS |
| 3 | DAYFLOW_REAL_LIFECYCLE=1 DAYFLOW_REAL_LIFECYCLE_SLOW=1 lifecycle (snapshot) | REAL | 07:29:52–07:30:32 | FAIL — test bug: listTestTasks counts one schtasks row per trigger (collector-lifecycle.test.mjs:361-367, :489). Not a product defect. |
| 3b | Same, from a patched copy outside the repo (product sources byte-identical; one-line test dedupe) | REAL, diagnostic only | 07:31:24–07:43:25 | PASS 14/0/1 — A2(a) automated no-window, A2(b)-(e), A3 incl. 6.5-min no-relaunch, A5, A6, A17. NOT delivery evidence for the snapshot. |
| 4 | DAYFLOW_REAL_CLAUDE=1 real Claude check | REAL | 07:43:34–07:43:47 | PASS — attempt 1 (--settings file written by applySetup) stored 2 api_request events with model/tokens, attributed to this checkout in a temp store; child session absent from legacy store and 4319; real settings unchanged; session not bound. |

Post-check cleanup 07:43:51Z: 0 Dayflow tasks; %LOCALAPPDATA%\Dayflow absent; settings hash prefix 38690bb2114bd92e;
no leftover test processes or temp dirs.

Status: snapshot 29abbfd3 is superseded by repair round 1 (reviews/002-code.md must-fix findings). All checks
must be rerun on the repaired snapshot; check 3 must pass on the repository content itself.

## Frozen snapshot 2 (G9, after repair round 1)

Product frozen 2026-12-04T07:56:46Z; base 1a5ed50; fingerprint at freeze 87dc5108…00e2. W-tests then fixed test bugs in
collector.test.mjs only (last write 08:05:49Z) → fingerprint 92f29b45…3f3006 for the final run. Code sha256 (every
tools/workflow/*.mjs and workflow-tools.yml) identical before, during and after the final run; recorded in
.dayflow/review/g9-code-hashes-final.txt. Prose docs applied in parallel (W-docs; fingerprint afterwards 9dbd75b9…fb12).
Baseline at freeze: android-ci.yml and apps/ clean vs origin/main; 0 Dayflow tasks; %LOCALAPPDATA%\Dayflow absent;
settings 38690bb2114bd92e; 4319 OK.

Check runner W-tests (D020, agents/020-test-writer-result.md). Node v26.13.1, non-elevated.

| # | Check | Kind | UTC | Outcome |
| --- | --- | --- | --- | --- |
| 1 | node --test workflow + agent-audit + collector + collector-lifecycle | Simulated | 08:05:55–08:08:23 | PASS: 189 tests, 187 pass, 0 fail, 2 skipped (opt-in real; run as 3 and 4) |
| 2 | node tools/workflow/validate.mjs | Simulated | 08:08 | PASS |
| 3 | DAYFLOW_REAL_LIFECYCLE=1 DAYFLOW_REAL_LIFECYCLE_SLOW=1, repository content (no patched copy) | REAL | 08:08:26–08:20:31 | PASS 14/0/1 — A2(a) automated no-window, A2(b) worker replaced <10 s, A2(c) supervisor kill → one scheduler relaunch, A2(d) single pair + idempotent install, A2(e) replay counted once, A3 stop/start incl. 6.5-min no-relaunch, A5 runs after source deleted, A6 setup/revert/uninstall keys, A17 no leftovers |
| 4 | DAYFLOW_REAL_CLAUDE=1 real Claude check | REAL | 08:20:42–08:21:02 | PASS — 2 api_request events (model/tokens) via --settings into a temp collector, attributed to this checkout, allowlisted keys only, no legacy-store leak, 4319 unchanged, real settings unchanged |
| 5 | Windows lock read I/O-error test (file held without sharing by a PowerShell child) | Simulated, OS-level | within 1 | PASS, not skipped |

Coordinator checks after the docs edits (08:09:43–08:10:34Z): workflow.test + agent-audit.test 63/63 PASS; validate PASS.
Post-run cleanup (verified independently 08:22Z): 0 Dayflow tasks; %LOCALAPPDATA%\Dayflow absent; settings hash
38690bb2114bd92e; 4319 healthy; no legacy-store event with a dayflow-test- session_id (W-tests).

Not exercised (recorded limitations):
- Real-account install/telemetry setup, sign-in trigger, reboot, sleep/battery, a normal VS Code conversation reaching
  the collector, and the per-repository opt-out (manual check M1, for the user).
- R5 restart-previous-task path after a failed update: fake scheduler only.
- RR2/RR3 deferred (decisions.md): startup lock-publish error exit and rare multi-starter race self-heal at the 5-minute trigger.
- CLAUDE_CONFIG_DIR handling by Claude: unverified (warning only).
- Hosted CI: pending until the PR is published (recorded in delivery.md).

Review gate: W-reviewer APPROVED snapshot 2 with no remaining must-fix (reviews/004-code-gate.md, D025 ~08:25Z).
Final reviewed code = the sha256 set in .dayflow/review/g9-code-hashes-final.txt (W-tests before/after comparison and a
coordinator recheck at 08:26Z). Later fingerprint changes (9dbd75b9…, 88170888…, and the 08:26Z value) are prose-only:
W-docs edits plus coordinator placeholder fills and one Open-checks line; covered by the coordinator's workflow.test +
agent-audit.test + validate reruns, not by the real checks (which do not read docs).
Additional limitation (reviewer item 10): real runs were non-elevated on an administrator-group account; behavior for a
standard account is unverified (added to docs Open checks).
setup-node pin re-verified 08:26Z: tag v7.2.0 → commit 8fccf151e3ba8038c300f83b40c8fd1e94f9c5ce (gh api). actionlint: not
installed, not run.

## CI test fix (after first push)

Hosted Linux failure on cddb1af ([A16][R10] casing assertion) fixed test-only by W-tests (D026); approved by W-reviewer
(D027, reviews/005-ci-test-fix.md). Local Windows: collector.test.mjs 123/123 (W-tests and coordinator rerun 08:34Z);
validate PASS. collector.test.mjs sha256 fe272243…3715; product code unchanged. Linux evidence = the hosted Linux job on
the next head (recorded in the PR body / final report).

## Repair round 2 — external finding X1 (prompts/002.md)

All runs local Windows (Node from PATH), isolated temporary sandboxes only (DAYFLOW_REQUIRE_OVERRIDES=1 guard in the test
file). Simulated tests; the settings rename failure is injected (fs.renameSync patched + syncBuiltinESMExports()).

| Step | Content | Command | Result | Runner |
| --- | --- | --- | --- | --- |
| Regression before fix (D028) | claude-settings.mjs unchanged from 6111ccd; collector.test.mjs 3bbc64a0…c3ac | `node --test tools/workflow/collector.test.mjs` | 126 tests: 124 pass, **2 fail** (the X1 tests: retry conflict on OTEL_EXPORTER_OTLP_LOGS_ENDPOINT; revert reports it drifted); successful-update control passes | W-tests |
| Fix, focused (D030) | claude-settings.mjs 597d4523…63af | `node --test --test-name-pattern "X1\|A10\|telemetry\|settings" …collector.test.mjs` | 24/24 pass | W-impl-A |
| Full set (D032) | claude-settings 597d4523…63af; collector.test 9d3410b5…7e95 | `node --test tools/workflow/workflow.test.mjs tools/workflow/agent-audit.test.mjs tools/workflow/collector.test.mjs`; `node tools/workflow/validate.mjs` | 192/192 pass; validator OK | W-tests |
| **Final frozen content (D038)** | claude-settings 72e8f26b…2024; collector.test ba91d2ad…7b7f; docs/AGENT_AUDIT.md 2bbe6a2b…abdc | same CI test set + validator, 11:03:02–11:04:47Z | **195/195 pass, 0 skipped; validator OK**; hashes identical before/after (coordinator-verified) | W-tests |

Covered by tests: failed settings replacement (EPERM) then retry and revert; revert straight after the failure; status
pending → cleared; interruption after the settings rename (RECORD_NOT_FINALIZED, rerun finalizes, further rerun writes
nothing, revert restores original); revert while not finalized; drifted revert drops `previous` (no stale pending
warning); no temp file left after a failed record write; two consecutive failed updates to different ports, then retry or
revert; successful updates 51234 → 51235 → 51236 → revert.

Not rerun for X1: the opt-in real lifecycle and real Claude checks (no scheduler/process code changed). The two-phase
record write is verified **in simulation only**; the real A6 setup/revert check (snapshot 2) ran on the pre-X1 settings
code. Linux execution of the new tests: pending hosted CI on the new head.

Safety baseline re-checked 11:06Z: real settings sha256 prefix 38690bb2114bd92e (unchanged); 0 Dayflow scheduled tasks;
%LOCALAPPDATA%\Dayflow absent; 127.0.0.1:4319/health 200.

## Manual acceptance 2026-12-04

Owner's Windows installation: source `81c660921a74ffc97b606b023d9f33ded7f6f2f3`, collector
`1.0.0+e951374e3331`, Node 26.13.1, port 4320. The user performed the VS Code, reboot and sleep
steps; Codex inspected status and saved request metadata. This section supplements the earlier
historical pending statements; it does not claim another isolated lifecycle-suite run.

| Check | Result | Evidence |
| --- | --- | --- |
| Real-account install, registration and telemetry setup | PASS | Installed and checkout versions match; task enabled, health exit 0, Dayflow routing enabled, telemetry configured, no pending settings record. |
| Normal VS Code capture | PASS | Two saved API requests inspected directly: Opus 5.5/high (`sdk`) and Haiku 5.5/medium (session title), with token fields and the correct registered Dayflow root. |
| Reboot and sign-in startup | PASS | User checked health before opening VS Code: new start time `2026-12-04T13:53:53.985Z`, counters 0; a normal post-reboot Claude request then produced 2 stored events, with no rejected batches. |
| Saved measurements survive reboot | PASS | Both pre-reboot request records remained on disk with the same model and token measurements as the earlier inspection. |
| Sleep/wake capture | PASS | User's follow-up status showed stored events increasing from 2 to 3, with the same collector start time and no rejected batches. |
| Per-project token opt-out | PASS, user-run test | During the requested `OTEL_LOGS_EXPORTER=none` test, the supplied before/after status stayed at 9 batches and 3 stored events; collector remained healthy with the same start time. The temporary override was already absent when Codex inspected it afterward. |
| Capture resumes after removing opt-out | PASS | User confirmed removing the override and testing resumption. Codex then observed 16 batches, 5 stored events, 0 rejections, 0 unknown sessions, and `record_pending=false`; last event `2026-12-04T14:03:39.543Z`. |
| Battery operation | NOT APPLICABLE on this laptop | User reports the laptop has no battery and explicitly waived this check. Battery behavior is not claimed as tested. |

User confirmations, verbatim:

- "I can't do that. This laptop has no battery. Just assume it is fine"
- "I've removed the string and restored and tested that capture resumes."

Remaining coverage limits: a standard non-administrator account was not tested; real-account console
visibility was not separately reported (the earlier isolated no-window test passed). Managed settings
remain unchecked (`effective=unknown`); actual requests establish capture on this setup. Existing
rollback, startup-race and CLAUDE_CONFIG_DIR limitations remain unchanged. The coordinator-attribution
bug is still a separate task: capturing an `sdk` request does not fix its report classification.

Acceptance notes are documentation only. The independently rerun CI test set on `81c6609` passed
195/195 with no skips, and the workflow validator passed. Product code is unchanged by these notes.

Publication authorization (2026-12-04), verbatim:

> Okay, commit and push the acceptance notes, update PR #7 and merge it once all CI checks pass.

Final CI and merge outcomes are tracked in [PR #7](https://github.com/mmihaylov94/dayflow/pull/7).
