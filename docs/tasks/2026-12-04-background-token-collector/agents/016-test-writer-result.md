# D016 result — dayflow-test-writer W-tests (fourth assignment; repair round 1 tests, PREPARE)

Runtime ID aed3dde0f00325966. Completed 2026-12-04 (notification; D018 and D019 relays were delivered during the
run). Runtime-reported duration 433109 ms, 60 tool uses; Agent-result subagent_tokens 209248 is a final-request
figure. Saved verbatim; harness HTML escapes restored.

---

All the D016 items are written to the contracts and syntax-checked, and nothing has been run. `node --check` passes on `collector.test.mjs` and `collector-lifecycle.test.mjs`. `collector.test.mjs` now has 123 tests, up from 99. I read the 014/015 prompts and the D014 and D015 coordinator relays, but not the live source, so some expectations may need adjusting once the new snapshot runs. I edited only those two files.

## Items and the tests that cover them
All new test names carry the review tag, for example `[A14][R9]`. These R tags are the review dispositions. They are separate from the older plan-003 `[R3]`/`[R6]` tags already in some test names.

- **D011 `listTestTasks` bug (lifecycle file):** it now dedupes names, with a comment about schtasks printing one row per trigger.
- **R8 guard:**
  - `process.env.DAYFLOW_REQUIRE_OVERRIDES='1'` is set at the top of `collector.test.mjs`.
  - In `fakeWorld`, `run` sets `DAYFLOW_AUDIT_HOME` per call, restores it afterwards, and takes an optional `{auditHome}` override.
  - The direct uninstall call now passes `--settings`.
  - New: `run --config` and `worker` refuse ports 4319 and 4320 before binding.
  - New: explicit overrides equal to the default data, install or settings location are refused. This covers `projects`, `status`, `telemetry status`, `run --config` and `worker`. The defaults are computed from the sandbox environment.
  - New: a second test passes the account's real default paths, taken from `userInfo().homedir`, to read-only commands that must be refused. This deliberately passes real paths as arguments. Nothing is read or created unless the guard is broken, and the test checks the real locations are unchanged. Tell me if you would rather drop it.
- **R1 install refusal and status note:**
  - A different or an unset `DAYFLOW_AUDIT_HOME` makes install exit 1.
  - The message must contain "Dayflow hooks would not find the data", name `DAYFLOW_AUDIT_HOME` and say "Nothing was installed".
  - The test checks that no install dir, no data dir, no task and no collector start exist afterwards.
  - Status mentions `DAYFLOW_AUDIT_HOME` on a mismatch and not when the two agree. `report.hook_data_dir` is asserted.
  - New unit test for `hookDataDir`.
- **R3 and R9 lock:**
  - Corrupt, empty and partial content is taken over.
  - A lock naming our own instance counts as acquired.
  - Two acquirers racing for one stale lock yield exactly one owner, over 8 rounds with a yielding probe.
  - Heartbeat republishes a deleted lock, and never overwrites a foreign lock.
  - The existing flake retry stays. Its comment now says why it cannot mask a wrong outcome.
- **R3 read I/O error:** I found an OS-level way to test it.
  - A PowerShell child holds the lock file with sharing denied.
  - `acquire` must return `wait`, and the file must be untouched.
  - Heartbeat must return true and keep the lock.
  - The test is Windows-only and skipped elsewhere.
- **R2:**
  - In the startup-sweep test, new unknown sessions do not change `/health` `unknown_sessions` or `last_sweep`. `store.registered_events` stays null across 4 polls.
  - A store-level test checks that `registered_events` is null by default and counts only with `{registeredEvents:true}`.
- **R4:**
  - No `.sweep-*` residue remains after a sweep.
  - A pre-created tombstone named `.sweep-<digest>.<uuid>` is not counted as a session.
  - A leftover tombstone without `session.json` is deleted.
  - A leftover tombstone with `session.json` is restored, and merged when the session directory has come back.
  - A stress test sweeps in a child process while the parent registers 40 sessions. No successful registration may lose its session record.
- **R5:**
  - A failing first install leaves no `install.json` and no app copy, `status` exits 2, and a clean retry installs.
  - On a failing update, `scheduler.run(previous task)` is called after the failed create, and the previous collector is healthy again.
- **R6:**
  - The store-level test expects `SETTINGS_DIR_MISSING`, with a message that names the folder, `--settings` and "start Claude once". Nothing is written.
  - The CLI test expects the message to mention `--settings`, with no stack trace.
- **R7:** a record for another settings path throws `RECORD_MISMATCH`. The message contains `telemetry revert --settings` and the recorded path. Nothing is written, and after a revert the other file can be set up.
- **R10:**
  - `restartDelay` first delay is exactly 1000.
  - `mentionsPath` has a boundary test (`collector2`, `-old`, case on win32 only, quoting, trailing separator).
  - `install` and `uninstall` only treat a task as ours when it runs this install directory: `install2` is left alone and an upper-cased path is ours.
  - A `CLAUDE_CONFIG_DIR` warning appears in plan, apply and status. It is a warning only, and the value is never printed.
  - A bind whose later `registerSession` fails with `EIO` keeps the binding, exits 0 and warns. A bind with an unreadable store binds in the checkout only, with a warning and exit 0.

## Assumptions and untestable items
- **Untestable:**
  - The "supervise logs after 5 consecutive waits" message. There is no seam, and a real lock wait takes too long.
  - A session whose `session.json` appears while a tombstone rename is in flight. The stress test is the nearest approximation, and it cannot give a false failure on a correct product.
  - The `verifySupervisor` installed-command-line branch, which needs PowerShell and has no injection point.
- **Assumptions beyond the contracts:**
  - A failed install may either throw the scheduler error or exit non-zero. The test accepts both.
  - The missing-settings-directory error may surface as a rejected promise or as exit 1. Both are accepted.
  - The R5 first-install test also asserts the app directory is gone (current behavior).
  - The bind test patches the fixture's own `audit-store.mjs` copy with a regex on `registerSession, sessionRecord`. It fails loudly if that export shape changes.
  - `status` after R1 prints no `DAYFLOW_AUDIT_HOME` text when the directories agree.

Files are in `c:\Users\mmiha\Programming\Dayflow\tools\workflow`:
- `collector.test.mjs`
- `collector-lifecycle.test.mjs`
