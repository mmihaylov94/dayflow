# 007 Publication and CI observation

Observed by the coordinator at 2026-12-05T20:57Z (UTC).

- **PR:** https://github.com/mmihaylov94/dayflow/pull/18, created as a draft against `main`.
- **Pushed head:** `11b29a1293e76940e6d823faddd6ff77279598a6` ("Add deadlines, a due overview and daily/weekly recurrence"), pushed with `git push -u origin HEAD:refs/heads/feat/2026-12-05-deadlines-recurrence`. The PR `headRefOid` matched.
- **Committed content:** fingerprint `70a3f7f002111aee0fd6a5bf13d37c2830cddcb4d00c7ceb8067925d47f40c2c` ([005-content.json](005-content.json)), the same content as the staged tree.

## Android checks: failure, diagnosis and rerun

The run was Dayflow CI 47567284096 (pull_request).

1. **Attempt 1 failed after 54 s.**
   - Gradle stopped while evaluating `apps/mobile/settings.gradle.kts` line 15: `Plugin [id: 'org.gradle.toolchains.foojay-resolver-convention', version: '1.0.0'] was not found`. The repositories searched were Google, MavenRepo and the Gradle Central Plugin Repository.
   - No Gradle home was restored ("Entry not restored: no match found"), so the plugin was fetched from the network.
   - After the failure, setup-gradle saved a 151 MB entry for `refs/pull/18/merge`.
2. **Attempt 2 (failed job rerun) failed the same way.** It restored that 151 MB entry.
3. **Cause: not this change.**
   - `settings.gradle.kts`, the wrapper, `gradle.properties` and the workflow are unchanged since the last green Android run (47549522617 on 29844ce, PR #17, about 3 h earlier).
   - The plugin POM on plugins.gradle.org returned HTTP 200 from the coordinator's machine at the time of diagnosis.
   - Conclusion: plugin resolution failed transiently on the runner, and the second attempt reused a Gradle home saved by the failed run.
4. **Action.**
   - The coordinator deleted only the PR-scoped cache entry: key `setup-java-Linux-x64-gradle-ea6a8916…21eb`, ref `refs/pull/18/merge`, id 11637609862, 150980528 B.
   - It then reran the failed job. No commit, workflow or rule was changed.
5. **Attempt 3 passed in 4 min 57 s** on a clean Gradle home.
   - Every step succeeded, including "Check committed Room schemas match the build".
   - The uploaded report `android-reports-pr-18-3` (artifact 15953072364) contains 39 suites, 598 tests, 0 failures, 0 errors and 0 skipped.
   - Lint (`lint-results-debug.xml`) reports 2 warnings, MissingApplicationIcon and OldTargetApi, and no errors. This matches the local evidence ([006-local-verification.md](006-local-verification.md)).

## Required checks on 11b29a1 (pull_request event)

| Check | Result | Link |
| --- | --- | --- |
| Android checks (Dayflow CI, attempt 3) | SUCCESS | https://github.com/mmihaylov94/dayflow/actions/runs/47567284096/job/145823526922 |
| Workflow tooling checks (Linux) | SUCCESS | https://github.com/mmihaylov94/dayflow/actions/runs/47567284141/job/145821808662 |
| Workflow tooling checks (Windows) | SUCCESS | https://github.com/mmihaylov94/dayflow/actions/runs/47567284141/job/145821808416 |

CI does not run device tests. The emulator results are in [emulator-acceptance.md](emulator-acceptance.md).

## Gates

- **Closed:** host tests, lint, build, and the Room schema check on the pushed head (above); emulator acceptance; the code review gate (reviews/005).
- **Open:**
  - The owner's review of the seven implementation defaults (DECISIONS P-21) and the two emulator observations (the date picker follows the device locale; there is no collapse control after "Show all N").
  - Spoken TalkBack: deferred, as instructed.
  - Milestone follow-ups: Inbox, unfinished-task review, completion history, one reminder per task, and R-14 (relinking history on re-enable).
  - A final agent-audit export after capture stops. The export in metrics/ is provisional.
  - CI for the audit closure commit and the draft-to-ready transition. PR #18 is authoritative for the final head.
