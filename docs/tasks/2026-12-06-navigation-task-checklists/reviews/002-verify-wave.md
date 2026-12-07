# Verification wave 1: dispositions (coordinator)

Snapshot: `evidence/001-verify-manifest.json`, fingerprint `232adb8a…dd6df2`. It was unchanged after the build (`evidence/002-build-compare.json`).

Results:
- **Check runner:** `agents/018-test-writer-result.md`. `./gradlew build --continue` exited 0, with 1373 host tests and 0 failures. Lint and the Room schema check passed, and the build changed no files.
- **Code review:** `agents/019-code-reviewer-result.md`. Verdict: pass with optional fixes. The gate stays open until the build result has been delivered to the reviewer.
- **Docs draft:** D020 stopped partway (turn limit, no report). Its continuation D021 produced the draft in `agents/021-docs-updater-result.md`.

## Code review findings

| # | Finding | Disposition | Owner |
| --- | --- | --- | --- |
| 1 | Saving a deleted task that has a grandfathered deadline returns `DueOutsideWeek` instead of `TaskNotFound` (AC-105) | **Accept.** Return `TaskNotFound` when the stored row is missing, before the week rule runs. Add a regression test. | Implementer A, test writer |
| 2 | The fake and the repository handle move choices differently (choices for non-conflicting rows; the completed-task tick flag) | **Accept.** Make the fake mirror the repository, and add a view-model test for a choice from an earlier round that still applies in round 2. | Test writer |
| 3 | Every tick re-runs the reminder reconcile pass, because `checklistProgress` passes the `distinctUntilChanged` | **Accept.** The fix is small and lowers alarm churn. Reminder reconcile should ignore progress. | Implementer A |
| 4 | A checklist load failure is hidden in Notes mode, and Save then fails silently | **Accept.** Show the failure and Retry, or give Save feedback, in both modes. | Implementer B, test writer |
| 5 | The Retry on a failed tick can do nothing after the editor closes | **Accept.** Clear `ChecklistTickFailed` when the editor closes. | Implementer B, test writer |

## Docs draft notes

- **Apply** sections 1 to 6. Then a second DESIGN.md pass covers the adaptation items 6 and 7 and the remaining trip and shortcut wording in the Lists UI status, the Lists dialog row and the Inbox/Review/History intro.
- **Section 9, item 9, rejected:** do not add "shopping trips" to the AGENTS.md or CLAUDE.md exclusions. The owner did not state that as a prohibition. The docs record that trips were removed (D-51), which is enough.
- **Item 6 (README "Using the planner" was already stale before this task):** fix only the sentences this task changes. Pre-existing staleness is noted, not repaired.
- **P-12 icon count:** update the count if the docs updater confirms it in code; otherwise leave it.
- Status lines defer device claims to the task audit until device acceptance is recorded. The coordinator replaces those lines with observed results after the device run.
