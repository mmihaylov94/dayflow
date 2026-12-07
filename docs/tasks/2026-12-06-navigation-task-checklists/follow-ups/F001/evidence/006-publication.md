# F001 publication

- **Branch:** `feat/2026-12-06-navigation-task-checklists`. **PR:** https://github.com/mmihaylov94/dayflow/pull/22. It is the same PR; no new one was opened.
- **Draft:** the PR was returned to draft at the start of the round (`gh pr ready 22 --undo`), before this push.
- **Fix commit:** `2636acee502fa2ea8e1ed0de713dcd5479db0e2d`, "Keep series content consistent when splitting a recurring task", pushed to the branch. The PR description was updated with a "Follow-up F001" section and the S-F1-2 pending-review item.
- **Required checks on `2636ace`:** all passed; `mergeStateStatus` CLEAN.

| Check | Workflow | Result | Run |
| --- | --- | --- | --- |
| Android checks | Dayflow CI | pass (3m33s) | https://github.com/mmihaylov94/dayflow/actions/runs/47768754711 |
| Workflow tooling checks (Linux) | Workflow tooling CI | pass (43s) | https://github.com/mmihaylov94/dayflow/actions/runs/47768754494 |
| Workflow tooling checks (Windows) | Workflow tooling CI | pass (1m29s) | https://github.com/mmihaylov94/dayflow/actions/runs/47768754494 |

- **This record:** committed once as an audit-only closure commit. Its own checks and the ready transition are observed on the PR, not recorded here, to avoid endless closure commits. The PR is never merged by the workflow.
- **Outcome:** [`outcomes/001.md`](../outcomes/001.md).
