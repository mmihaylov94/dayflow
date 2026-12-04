# Code re-review — repair round 1 (D021, W-reviewer a7603ba44a020ef65)

Snapshot 87dc51083c8b8c79e3c7b64614df689ae7d4cc657d181ebd5633d8c67e3d00e2 (frozen 2026-12-04T07:56:46Z). Completed
~08:03Z; runtime-reported 302226 ms, 11 tool uses; subagent_tokens 356827 (final-request figure). Saved verbatim;
harness HTML escapes restored. Gate: open pending D020 results.

---

**Verdict: approve with fixes, conditional on D020.** Repair round 1 resolves all ten findings (R1–R10) in the product code, and I found no new product must-fix. One new test bug will very likely fail D020 and needs a test-only fix. My gate stays open until I see the D020 results.

Scope: frozen snapshot 87dc5108…00e2. I read the repair delta, the R-series and J2 entries in `decisions.md`, the D014/D015 contracts and both implementer results. I ran no commands.

## Per-finding results

| Finding | Result | Evidence and anything left over |
|---|---|---|
| R1: data directory hooks would not find | Resolved | `collector.mjs:574-584`: new `hookDataDir` resolves the directory the way the hook does. `install` refuses a mismatch before writing anything (`:639`); `status` adds a note (`:753-758`). Left over: the check can only see the CLI's own environment, so docs must say a non-default directory needs a user-level `DAYFLOW_AUDIT_HOME`. |
| R2: periodic full scans block the worker | Resolved | `audit-store.mjs` `scan()` checks `session.json` first and skips per-file stats for registered sessions. `registered_events` is only counted on request. `/health` serves counts cached at the last sweep. The per-scan cost now grows with the number of sessions, not event files, which is acceptable. Count lag of up to 60 s is the accepted deviation. |
| R3: I/O errors read as a stale or lost lock | Resolved | `readLockState` (`collector.mjs:~109-124`) separates "missing", "I/O error" and "corrupt". Acquire answers `wait` on an I/O error; heartbeat keeps the lock. Corrupt content is taken over at once. Our own `instance_id` counts as acquired, and a missing lock is republished. Leftover: new finding 2. |
| R4: sweep re-check was not race-safe | Resolved | The sweep renames a session folder to a tombstone (`.sweep-<digest>.<uuid>`), re-checks for `session.json`, then restores or merges it. Leftover tombstones are settled at the start of each sweep. On Windows, renaming a folder with an open file fails and is retried, which is safe. Window: after a failed restore, `session.json` sits in the tombstone until the next sweep (≤60 s), so the session looks unregistered and export can undercount (or refuse a refresh). Acceptable; worth a docs line. |
| R5: rollback left the collector stopped | Resolved | Rollback removes `app.new`, restores the old app and `install.json`, then tries `scheduler.run(previous.task_name)`. A stopped (disabled) task stays off because `/Run` fails and only a warning is printed. A failed first install removes `install.json`. Nit: if the restore rename itself fails, the original error is lost. |
| R6: missing settings folder | Resolved | `SETTINGS_DIR_MISSING` is thrown before anything is read or written; the message names the folder. |
| R7: record for another settings file | Resolved | `RECORD_MISMATCH` is thrown and nothing is written. The message names the file to revert first; that is a path, not a secret. |
| R8: guard gaps | Resolved | `run --config` and `worker` now refuse ports 4319/4320 and real default directories. Explicit overrides equal to real defaults are refused; defaults are computed from both the environment and `os.userInfo().homedir`. The test process sets the guard at the top of the file. Leftover: new finding 4. |
| R9: exclusive takeover | Resolved for two acquirers | Takeover now moves the stale lock aside under a unique name, verifies it is the lock it judged, then publishes by link; a fresh lock moved by mistake is put back. The new test covers interleavings at `await` points only, which is sufficient for the key case. Leftover: new finding 3 (needs three or more starters). Supervisor now logs every 5 waits. |
| R10: nits | Resolved | `bind` warns and exits 0 after a non-conflict registration failure, and still exits 1 on a conflict. `mentionsPath` matches whole paths only. The `restartDelay` assertion is now exact. The CLAUDE_CONFIG_DIR warning never prints the value. `state.json` is dropped, so docs must not claim persisted counters. |

## Accepted deviations

All four are acceptable:
- **Tombstone name** `.sweep-<digest>.<uuid>`: the digest is needed to restore a leftover.
- **`bind` with an unreadable store**: binds in the checkout and warns (exit 0). The session simply stays unregistered, and hooks register it once the store is readable. No event can reach the wrong task this way.
- **`/health` count lag** of up to one 60 s sweep.
- **No `registered_events` in status.**

## New findings in the delta

1. **Must-fix for the D020 gate (test bug, not a product defect).**
   - `c:\Users\mmiha\Programming\Dayflow\tools\workflow\collector.test.mjs:2568-2569` asserts `sameRoot(agreeingJson.hook_data_dir, w.dataDir)` when the directories agree.
   - The product only sets `hook_data_dir` on a mismatch (`collector.mjs:753-755`), which matches the D015 contract.
   - So `pathKey(undefined)` throws a TypeError and the test fails.
   - Fix in the test: assert that `hook_data_dir` is undefined and that no DAYFLOW_AUDIT_HOME note appears in the agreeing case.

2. **Minor.**
   - In `acquireLock`, link or temp-write errors other than EEXIST still propagate (`collector.mjs:~127-139` and the loop at `~352/385`).
   - A transient EPERM while publishing therefore crashes the supervisor (exit 1) instead of answering `wait`. It recovers at the next 5-minute trigger.
   - Fix: catch these errors in the acquire path and return `wait`.

3. **Optional (improbable).** Ending with zero owners is still possible after a brief period with two owners.
   - A worker that finds the port "already served for this data directory" exits 0. Its supervisor then breaks out of its loop, releases the lock and exits.
   - Meanwhile the displaced owner stops when its heartbeat sees a foreign lock.
   - This needs three concurrent starters, or an owner resuming after a stall of more than 15 s.
   - Later fix: the supervisor treats "already served" as wait and retry.

4. **Optional.**
   - The guard cannot detect a non-standard real `LOCALAPPDATA`/`XDG_DATA_HOME` once the environment has been redirected to a sandbox.
   - The test "the account's real default locations are refused" (`collector.test.mjs`, near the R8 tests) computes the real default from the parent's variables. If CI sets `XDG_DATA_HOME`, the test would fail. Its commands are read-only, so nothing would be created.

5. **Nits.**
   - The R1 refusal says "DAYFLOW_AUDIT_HOME is not set" even when the variable is set to a relative path.
   - `.stale-<uuid>.lock` files are left behind if their deletion fails.
   - Missing space in `const WF =dirname(` in `collector.test.mjs`.

## Safety checks
- **Hook path:** unchanged; only `bind` changed in `agent-audit.mjs`, and the J2 live hook check passed.
- **Privacy:** new messages show paths and key names only. The CLAUDE_CONFIG_DIR value is never printed. `/health` only gains `counted_at`.
- **Events:** I found no new path that sends events to the wrong task or loses them silently.
- **Android CI and apps:** `collector-g9-diff.patch` contains no `android-ci.yml` or `apps/` paths.

## Still pending
- **D020 results:** the full simulated suite, the validator and the 63 existing tests. Finding 1 is expected to fail there until the test is fixed.
- **Real lifecycle rerun on this snapshot:** recommended, because the lock, startup sweep and guard code changed.
- **Never exercised for real:** the R5 restart-previous path (fake scheduler only).
- **Windows-only:** the I/O-error lock test.
- **Real Claude check:** passed on G7. A rerun is optional; it is your call.
- **CI and the `setup-node` SHA:** still pending, as before.
