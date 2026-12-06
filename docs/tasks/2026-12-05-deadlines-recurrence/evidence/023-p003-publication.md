# 023 Prompt 003 publication and CI observation

The coordinator observed this at 2026-12-06T06:11Z (UTC, machine clock).

- **PR:** https://github.com/mmihaylov94/dayflow/pull/18. It was returned to draft (`gh pr ready 18 --undo`) before the push.
- **Pushed head:** `e463f1b2114b5fe261b50df0da630cfdfe5ab465`, "Start the date pickers on Monday on Android 8 to 12L".
  - Pushed with `git push -u origin HEAD:refs/heads/feat/2026-12-05-deadlines-recurrence` (`fc26ce9..e463f1b`).
  - The PR `headRefOid` matched.
- **Committed content:** fingerprint `03235e089f02fee06f1df8b13874397aa70d17b78ed941c6d013ad3d43f9ec4b` ([022-content.json](022-content.json)). The clean tree after the commit compares unchanged with that manifest.
- **Content chain:**
  - Snapshot 018 was fully checked.
  - 021 adds comment and prose changes only ([021-delta-from-018.json](021-delta-from-018.json)).
  - 022 adds prose only ([022-delta-from-021.json](022-delta-from-021.json)).
- **PR body:** updated with the prompt 003 section, the verified APIs, the RED and GREEN results and the limitations.

## Required checks on e463f1b (pull_request event)

| Check | Result | Link |
| --- | --- | --- |
| Android checks (Dayflow CI 47616368512) | SUCCESS, 2 m 28 s | https://github.com/mmihaylov94/dayflow/actions/runs/47616368512/job/145977301897 |
| Workflow tooling checks (Linux) | SUCCESS, 42 s | https://github.com/mmihaylov94/dayflow/actions/runs/47616368507/job/145977301710 |
| Workflow tooling checks (Windows) | SUCCESS, 1 m 34 s | https://github.com/mmihaylov94/dayflow/actions/runs/47616368507/job/145977301884 |

The uploaded report `android-reports-pr-18-1` contains:
- 41 suites with 636 tests, 0 failures, 0 errors and 0 skipped;
- `lint-results-debug.xml` with 2 warnings (OldTargetApi, MissingApplicationIcon) and no errors.

This matches the local evidence ([agents/052-test-writer-result.md](../agents/052-test-writer-result.md)).

CI does not run device tests. The device regression and the manual acceptance are in [p003/017-green-emulator-5556.txt](p003/017-green-emulator-5556.txt), [p003/017-green-emulator-5558-run2.txt](p003/017-green-emulator-5558-run2.txt), [p003/017-green-emulator-5554.txt](p003/017-green-emulator-5554.txt) and [p003/019-api32-manual-acceptance.md](p003/019-api32-manual-acceptance.md).

## Gates

**Closed:**
- The prompt 003 bug on API 26–32. It was RED on API 32 before the fix and GREEN on API 26, 32 and 36 afterwards. The en-US and en-GB formats and reopening were checked in the device test and by hand on API 32.
- Host tests, lint, build and the Room schema check on the pushed head.
- The review 007 gate (D058).
- K-6, which prompt 003 resolves.

**Open:**
- API 27–31 and 33–35 were not run. They are expected to match.
- R3-3: making the API 26 first-run timeout in the device test less likely (follow-up).
- Owner review of the remaining P-21 defaults and of the K-4 confirmation (P-22).
- Spoken TalkBack, which is deferred as instructed.
- Milestone follow-ups: Inbox, unfinished-task review, completion history and one reminder per task.
- A final agent-audit export after capture stops. The export in metrics/ is provisional.

## Environment

- **emulator-5556 (API 32) and emulator-5558 (API 26):** created for this task, and stopped after the run. Their AVDs remain.
- **emulator-5554 (API 36, owner data):** only the test APK was installed and later uninstalled. No data was cleared.
- **Physical device:** not used.
