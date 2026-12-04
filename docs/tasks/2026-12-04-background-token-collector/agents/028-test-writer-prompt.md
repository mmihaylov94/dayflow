D028 — W-tests (RESUME, 7th assignment). Repair round for external finding X1. Write the failing regression FIRST; no production change exists yet.

Read: docs/tasks/2026-12-04-background-token-collector/reviews/006-external-settings-update.md (finding + routing analysis), tools/workflow/claude-settings.mjs (applySetup/replaceIfUnchanged/writeRecord/planSetup/planRevert), existing settings tests in tools/workflow/collector.test.mjs (settingsFixture ~L1147, A10 tests ~L1171–1380).

Ownership (write): tools/workflow/collector.test.mjs only. No production files.

Task:
1. Add a regression in the settings section using settingsFixture (temporary sandbox only; never the real ~/.claude or %LOCALAPPDATA%):
   a. original() settings; applySetup on port 51234 succeeds.
   b. applySetup on 51235 with EPERM injected on the settings rename AFTER the record has been written (the record rename must succeed; only the rename whose destination is the settings path fails). Suggested cross-platform injection: `import fs from 'node:fs'` + `syncBuiltinESMExports()` from node:module to patch `fs.renameSync` for one call targeting settingsPath, restored in finally/t.after. Use another approach if better; keep it deterministic on Windows and Linux.
   c. Assert the failed call throws (EPERM surfaced), settings bytes unchanged (still 51234), no temp files left.
   d. Retry applySetup on 51235: must succeed (no conflict), settings hold 51235 values, unrelated keys/order and the secret-marker value preserved.
   e. applyRevert: removes all setup-owned keys, preserves unrelated settings exactly (compare to original()), record removed.
   f. Also a variant: after the failed 51235 attempt, revert directly (without retry) must remove the 51234 values and preserve unrelated settings.
   g. Simulated interruption variant: same state as a crash between record rename and settings rename (i.e. record written for 51235, settings still 51234) — covered by (b) if the injection happens after the record write; state that in the test name/comment.
2. Successful-update coverage: 51234 → 51235 → revert with no fault leaves the original settings; existing assertions on the exact record shape (e.g. L1186 deepEqual { before, written }) must not be weakened unless the fix legitimately changes the shape — if your new tests depend on a record shape, assert behavior (retry/revert outcomes), not internal fields.
3. Run only the new tests (node --test --test-name-pattern) on current code and confirm they FAIL for the reported reason (conflict on retry; drifted/kept on revert). Then run the full collector.test.mjs once to confirm nothing else changed (expected: all prior tests pass, new ones fail).

Constraints: do not touch port 4319/4320, real settings, real data dir or scheduled tasks (DAYFLOW_REQUIRE_OVERRIDES=1 is already set at the top of the file). No product fixes — report product observations separately.

Return (compact): test names + line range, injection method, exact failing assertion messages from the run on current code, full-file counts, any concern about the fix contract (e.g. which record fields tests rely on).
