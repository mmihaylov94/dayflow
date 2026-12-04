# Evidence 010: publication of the implementation commit

Observed by the coordinator on 2026-12-04.

**Implementation commit:** `2c3c28ddeaac06925bd4b9ece134343c1db3db3b`, "Toggle weekly task completion with a left-to-right swipe", on `feat/2026-12-04-task-deletion-swipe`.
- Its content matches the verified final fingerprint `ddb9682c…` (evidence/009-content.json), checked just before staging.
- The untracked `docs/DESIGN.md` was not committed.

**PR:** https://github.com/mmihaylov94/dayflow/pull/11, base `main`.
- The PR was converted to draft with `gh pr ready 11 --undo` before the push.
- Pushed with `git push origin HEAD:refs/heads/feat/2026-12-04-task-deletion-swipe` (9680bec..2c3c28d).
- PR head confirmed as `2c3c28d…`.
- The PR body gained an "Update 2" section.

**Hosted checks for head `2c3c28d`** (`gh run list --commit 2c3c28d…`):
| Run | Workflow | Event | Conclusion |
| --- | --- | --- | --- |
| [47418712152](https://github.com/mmihaylov94/dayflow/actions/runs/47418712152) | Dayflow CI (Android checks) | pull_request | success |
| [47418712272](https://github.com/mmihaylov94/dayflow/actions/runs/47418712272) | Workflow tooling CI (Linux, Windows) | pull_request | success |
| 47418633025 / 47418633061 | Dayflow CI / Workflow tooling CI | pull_request | cancelled; superseded by the runs above on the same SHA after the PR body edit |

**Readiness:**
- One audit-only closure commit follows this observation. Its own head checks and the transition back to ready are recorded in the PR body and the final report.
- PR #11 is left open for the user's review, as the prompt asks, and is never merged.
