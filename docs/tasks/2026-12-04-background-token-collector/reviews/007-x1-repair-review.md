# Review 007 — X1 repair (W-reviewer a7603ba44a020ef65, D033 + D034)

Gate verdict: APPROVED, no must-fix (second D033 notification, after the D034 relay). Reviewed production content
claude-settings.mjs sha256 597d4523…63af; tests collector.test.mjs 9d3410b5…7e95. Full text of both notifications:
agents/033-code-reviewer-result.md (first) and below (gate-closing).

---

**D033 gate closed: approved, no must-fix.** The production file is still `597d4523…63af`, which is the content I reviewed, so my source findings from D033 still apply. I read W-tests' new test changes in `.dayflow\review\x1-test-delta-d032.diff`.

**The three new tests check real behaviour:**
- **Status after the failed settings replacement** (from `collector.test.mjs:~1306`):
  - First it asserts that a plain setup leaves `record_pending` false.
  - After the EPERM it asserts `record_pending` is true, the warning appears and `configured` is false, because the file still holds the first port.
  - After the retry it asserts `record_pending` is false and `configured` is true.
  - The retry is a port update that carries `previous`. If the clean-record write were ever dropped, `done.record_pending` would stay true and this test would fail. That covers my D033 finding 4, which is now resolved.
- **Interruption after the settings rename** (`{ skip: 1 }` on the record path):
  - The first record write, the pending one, goes through; the second write, which makes the record final, fails.
  - It asserts the error is `RECORD_NOT_FINALIZED`, the message does not say "nothing was changed" and does say to rerun, and the settings hold the new values. Status shows pending while the new port is configured.
  - Rerunning setup finalizes the record without changing the settings bytes. A further rerun rewrites neither file, and revert restores the original exactly.
  - It checks results rather than the order of writes. If the order changed, the "settings hold new values" check would fail and say why.
- **Revert while the record is not finalized:** no drift, every managed key removed, the original restored and the record gone.
- **The `skip` option** in the injection helper is sound: it counts only renames to the target path.

**Check results.** I didn't run these myself; they are W-tests' report.
- 192 of 192 tests pass in the workflow, agent-audit and collector test files, with none skipped.
- The validator passed.
- Both hashes were the same before and after the run.
- The opt-in real lifecycle and Claude tests were not rerun. I accept that, because no scheduler or process code changed. The real A6 telemetry setup and revert check was last run on the pre-X1 settings code, so the record should say the two-phase record write has only been checked in simulation.

**Optional findings still open from D033 (none blocking):**
1. In `claude-settings.mjs:92-93`, a drifted revert keeps `previous`. In that narrow case status keeps showing a pending warning that rerunning setup or revert won't clear. The fix is to drop `previous` from drifted entries.
2. The human-readable `status` (`collector.mjs:834-837`) doesn't show `record_pending`. Only `status --json` and `telemetry status` do.
3. When `writeRecord` fails at `claude-settings.mjs:159-164`, it leaves a `.tmp` file behind. This is an old issue, but the finalize write adds a second place it can happen. The new interruption test doesn't check for leftover files.
4. No test covers repeated failures at different ports. I checked that path by reading the code only.
5. `docs/AGENT_AUDIT.md:117-119` still says revert removes keys that "still hold the recorded value". While a record is pending it also removes an earlier setup value.

**Still pending, and not covered by this approval:**
- Hosted CI on the new PR head, both the Linux and Windows workflow tooling jobs. The local runs were Windows only, so the EPERM injection has only been run on Windows. From the source, I expect it to work on Linux.
- The remaining M1 manual acceptance items from earlier gates.

(Notification metadata: runtime 209814 ms, 18 tool uses, subagent_tokens 83082.)
