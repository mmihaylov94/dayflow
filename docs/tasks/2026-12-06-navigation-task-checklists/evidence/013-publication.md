# Publication 013: PR #22

- **Branch and PR.** The branch `feat/2026-12-06-navigation-task-checklists` was pushed with an explicit refspec. The draft PR is https://github.com/mmihaylov94/dayflow/pull/22, against base `main`.
- **Feature commit.** `8e86b692d12a6c98410fc756ab41804141e0ba2e`, "Add bottom navigation, task checklists and week-bounded deadlines". Its code matches snapshot `47dc4929…115a` (manifest [004](004-repair1-manifest.json)), which the D026 build and the D028 code gate verified. The only differences are the reviewed prose changes in [011](011-final-prose-delta.json) and [reviews/003-final-review.md](../reviews/003-final-review.md).
- **Observed checks.** On head `8e86b69`, event `pull_request`, all three required checks passed:

  | Check | Workflow | Result | Run |
  | --- | --- | --- | --- |
  | Android checks | Dayflow CI | success | https://github.com/mmihaylov94/dayflow/actions/runs/47762081277 |
  | Workflow tooling checks (Linux) | Workflow tooling CI | success | https://github.com/mmihaylov94/dayflow/actions/runs/47762081397 |
  | Workflow tooling checks (Windows) | Workflow tooling CI | success | https://github.com/mmihaylov94/dayflow/actions/runs/47762081397 |

- **Next commit.** One audit closure commit follows. It contains only this file, the delivery record, and the regenerated status and audit views. Its own checks must pass on the PR before the PR is marked ready. The PR's final head and checks decide readiness. This task never merges the PR.
