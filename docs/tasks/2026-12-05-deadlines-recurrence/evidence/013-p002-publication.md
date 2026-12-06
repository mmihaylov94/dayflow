# 013 Prompt 002 publication and CI observation

The coordinator observed this at 2026-12-06T03:54Z (UTC, machine clock).

- **PR:** https://github.com/mmihaylov94/dayflow/pull/18. It was returned to draft (`gh pr ready 18 --undo`) before the push.
- **Pushed head:** `525ec8440a0bc4e2c4a136621b3c9ee291fc4a22`, "Fix recurrence chain duplicates and restart history; refine due overview and pickers".
  - Pushed with `git push -u origin HEAD:refs/heads/feat/2026-12-05-deadlines-recurrence` (`c66badd..525ec84`).
  - The PR `headRefOid` matched.
- **Committed content:** fingerprint `8f5d4c85ddddede179312af8296e02b03c5555adebc5c4c0444a5d36bee18615` ([012-content.json](012-content.json)).
  - The staged tree matched that manifest.
  - The delta from the checked snapshot 010 is prose only ([012-prose-delta-from-010.json](012-prose-delta-from-010.json)).

## Required checks on 525ec84 (pull_request event)

| Check | Result | Link |
| --- | --- | --- |
| Android checks (Dayflow CI 47581961119) | SUCCESS, 2 m 58 s | https://github.com/mmihaylov94/dayflow/actions/runs/47581961119/job/145868201272 |
| Workflow tooling checks (Linux) | SUCCESS, 46 s | https://github.com/mmihaylov94/dayflow/actions/runs/47581961101/job/145868201453 |
| Workflow tooling checks (Windows) | SUCCESS, 1 m 8 s | https://github.com/mmihaylov94/dayflow/actions/runs/47581961101/job/145868201077 |

The uploaded report `android-reports-pr-18-1` contains:
- 41 suites with 635 tests, 0 failures, 0 errors and 0 skipped;
- `lint-results-debug.xml` with 2 warnings (OldTargetApi, MissingApplicationIcon) and no errors.

This matches the local evidence ([010-snapshot.md](010-snapshot.md)). CI does not run device tests. The emulator results are in [011-p002-emulator.md](011-p002-emulator.md).

## Gates

**Closed:**
- RED on c66badd and GREEN now for both owner review tests;
- host tests, lint, build and the Room schema check on the pushed head;
- the prompt 002 emulator evidence;
- the review 006 gate (D044).

**Open:**
- Owner review of the remaining P-21 defaults and of the K-4 confirmation (P-22).
- K-6: Monday-first on API 26–33 is not verified on a device.
- Spoken TalkBack, which is deferred as instructed.
- Milestone follow-ups: Inbox, unfinished-task review, completion history and one reminder per task.
- A final agent-audit export after capture stops. The export in metrics/ is provisional.
- CI for the audit closure commit and the draft-to-ready transition. PR #18 is authoritative for the final head.
