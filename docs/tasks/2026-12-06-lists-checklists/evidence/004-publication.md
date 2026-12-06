# Publication 004: PR #20

- **Branch and PR.** Branch `feat/2026-12-06-lists-checklists`, pushed with an explicit refspec. Draft PR https://github.com/mmihaylov94/dayflow/pull/20, base `main`.
- **Feature commit.** `24a6ea86f3faa553e285e72a07e5a6622be57bd8`, "Add Lists with scheduling, reusable shopping trips and task import". Its content matches manifest [003](003-content.json) except for the reviewed prose fixes A–C in `docs/DECISIONS.md` and `docs/V1_SPEC.md` ([reviews/003-rereview.md](../reviews/003-rereview.md)).
- **Observed checks** on head `24a6ea8`, event `pull_request`, all three required checks:

  | Check | Workflow | Result | Run |
  | --- | --- | --- | --- |
  | Android checks | Dayflow CI | success | https://github.com/mmihaylov94/dayflow/actions/runs/47679165999 |
  | Workflow tooling checks (Linux) | Workflow tooling CI | success | https://github.com/mmihaylov94/dayflow/actions/runs/47679166082 |
  | Workflow tooling checks (Windows) | Workflow tooling CI | success | https://github.com/mmihaylov94/dayflow/actions/runs/47679166082 |

- **Next commit.** One audit closure commit follows. It holds only this file, the delivery record, the regenerated status and audit views, and the metrics export. Its own checks are verified on the PR before the ready transition, and the PR's final head and checks are the authority for readiness. The PR is never merged by this task.
