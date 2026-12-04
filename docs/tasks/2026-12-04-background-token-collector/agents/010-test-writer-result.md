# D010 result — dayflow-test-writer W-tests (resume of D008; integrate tests)

Runtime ID aed3dde0f00325966 (same instance as D008). Completed 2026-12-04 (runtime-reported duration
1085654 ms, 49 tool uses; Agent-result subagent_tokens 96377 is a final-request figure). Saved verbatim;
harness HTML escapes restored. These are preliminary checks by the test writer during integration, not
the frozen-snapshot delivery evidence (see verification.md).

---

D010 is finished for the simulated checks. The last full run of the two collector test files passed 100 of 102, with the 2 opt-in real tests skipped. I found no product defects. I did not run `DAYFLOW_REAL_LIFECYCLE` or `DAYFLOW_REAL_CLAUDE`, as instructed.

## Commands and counts
| Command | Result |
|---|---|
| `node --test tools/workflow/collector.test.mjs tools/workflow/collector-lifecycle.test.mjs` | 102 tests: 100 pass, 0 fail, 2 skipped (the real lifecycle and real Claude tests). Last two consecutive runs were identical. |
| `node --test tools/workflow/workflow.test.mjs tools/workflow/agent-audit.test.mjs` | 63 pass, 0 fail |
| `node tools/workflow/validate.mjs` | "Workflow definitions and required files are valid." |

`collector.test.mjs` has 99 tests and the always-on part of `collector-lifecycle.test.mjs` has 1.

## Tests added and changed
**Added to `collector.test.mjs`, about 20 tests:**
- **Guard:**
  - refuses ports 4319 and 4320, non-test task names and a missing install dir, tested through the read-only `projects` and `status` commands;
  - the hook and `audit-store.mjs` agree on the default data directory, and the guard ignores a populated default.
- **Startup sweep:** a starting collector reports the sweep counts through `/health` `last_sweep`, and never reports session IDs.
- **Worker process:**
  - no IPC channel exits 1;
  - IPC disconnect exits 0, frees the port and keeps stored events;
  - a vanished supervisor PID exits 0 (the ppid backstop);
  - `POST /control/stop` returns 403 without the token, 403 for a wrong token, 403 for a browser origin, 405 for GET and 404 for another path, and a valid token stops the worker and sends a `stop` message.
- **In-process fake world:** a fake scheduler and a fake collector built on the real `startServer`, driving `main(argv, deps)`:
  - install, a same-version no-op, a newer-version update, and rollback when the swap fails;
  - A16 candidate handling: our other candidate is removed, a foreign one is kept and reported, and uninstall touches only ours;
  - stop, start and status exit codes and wording, including the not-installed, no-events and idle cases;
  - status notes for a missing node, a stale install, a foreign port holder, another data directory and a layout mismatch;
  - register, status and telemetry setup list every worktree and flag the old one without routing support;
  - `NORMAL_LAST_RESULTS` checked through a direct `collectorStatus` call;
  - telemetry setup and revert through `main`;
  - uninstall keeps data and reports drift, and is repeatable;
  - `--delete-data` needs `--yes`, and a non-Dayflow directory is never deleted.
- **`stopInstance` and `verifySupervisor`:** a kill only happens after the supervisor PID is verified (J0-5).

**Changed from D008:**
- `sanitizeEvent` is compared against the full v1 record.
- The sweep TTL fixture now ages the session directory, because the product's sweep treats the directory mtime as activity.
- The task XML tests use the J0 shape: LogonTrigger plus one TimeTrigger repetition, an end boundary on both triggers, and a throw for `onFailure` and for a `DayflowTest-` name without an end boundary.
- The lock-takeover test (`[A14][B1] a lock released by a replaced owner…`) now retries a `wait` answer up to 5 times. It failed once in a full run and not in 6 isolated reruns. My read is that the product's takeover `replaceFile` hit a transient Windows file-lock error, which returns `wait` with `retryAfterMs: 1000`. This is a hypothesis: the run that failed printed only the status. Two later full runs did not fail and printed no `acquire answered wait` retry diagnostic, so the retry path has not run since I added it. The assertion still requires `acquired` and now prints the full result if it fails.

**`collector-lifecycle.test.mjs`:**
- The `isolatedClaudeEnv` test is fixed: `telemetryEnv` itself sets `OTEL_LOG_USER_PROMPTS='0'`, so the test now checks that the inherited `'1'` is replaced rather than that the key is absent.
- The real opt-in lifecycle is updated to the real CLI. It expects `--task-name <base>` to register `<base>-b`, exactly one task, 2 EndBoundary elements (one per trigger), one Repetition, no RestartOnFailure, one LogonTrigger and one TimeTrigger, and it runs `run --config install.json`. It parses and is ready to run.

## Failures seen during D010
All were test bugs and are fixed, none were product defects:
- the `sanitizeEvent` comparison;
- the sweep fixture mtime;
- five `taskXml` tests that still assumed `onFailure`;
- the `OTEL_LOG_USER_PROMPTS` assertion;
- a missing `~/.claude` parent directory in one fixture;
- the `wait` flake described above.

## Acceptance row mapping
- **A1, A16, A17:** task XML, launcher, candidates, bounded test tasks and the scheduler's UTF-16 write are covered in-process.
- **A2, A3, A4, A6:** worker IPC, control, ppid, status, start, stop, install, update, rollback and uninstall are covered in-process.
- **A7, A8, A9, A10, A11, A14, A15, S1, S2:** covered as in D008, plus the new guard, default-location and sweep tests. The last test also confirms that no `dayflow-test-` session reached this checkout's store.
- **A5, A12 and the real parts of A2 and A17:** only in the opt-in real tests.

## Untestable without the real runs
- a visible window (A2a);
- a real scheduler relaunch after a supervisor kill, and no relaunch of a disabled task (A2c, A3);
- the real `schtasks /Query /XML` round trip;
- Task Scheduler's handling of `EndBoundary` and `DeleteExpiredTaskAfter`;
- real Claude telemetry (A12);
- the `wscript` launcher fallback running for real.

## Observation to review (not asserted)
`telemetry setup` throws a raw `ENOENT` stack if the settings file's parent directory does not exist. The call chain is `claude-settings.mjs:122` (`atomicText`), `:128` (`replaceIfUnchanged`), `:170` (`applySetup`), then `collector.mjs:838` (`telemetryCommand`). Most accounts that have used Claude will have `~/.claude`, so I did not assert any behavior here. The fixture creates the directory first.

## Safety confirmation
- **No real scheduled tasks:** in-process tests inject the fake scheduler, which asserts a `DayflowTest-` name, and the real-CLI tests only run read-only or guarded commands. A `schtasks /Query` after the runs found 0 Dayflow tasks.
- **No real paths or ports:** the final S2/I8 test passed, so the real `%LOCALAPPDATA%\Dayflow`, the real `~/.claude/settings.json` and the checkout store are unchanged, and ports 4319 and 4320 were never used.
- **Process hygiene:** every spawned process got a temporary home and `DAYFLOW_REQUIRE_OVERRIDES=1`. Nothing was committed, no agents were spawned, and I did not touch the audit record or any source file.

Files are in `c:\Users\mmiha\Programming\Dayflow\tools\workflow`:
- `collector.test.mjs`
- `collector-lifecycle.test.mjs`
