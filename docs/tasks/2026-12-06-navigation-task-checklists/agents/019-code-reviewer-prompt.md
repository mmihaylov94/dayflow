Assignment: D019, dayflow-code-reviewer, W-reviewer, new, verify phase.

Goal and done condition: Independently review the complete uncommitted change against the final plan and owner decisions. Return prioritized findings (blocker / should-fix / nit), each with file:line evidence and a concrete failure scenario. Do not rely on test reports. Record checks as pending: the full-build result will be sent to you before your gate closes.

State: branch feat/2026-12-06-navigation-task-checklists, base 5292be1 (main, PR #20). The snapshot is FROZEN. Manifest: docs/tasks/2026-12-06-navigation-task-checklists/evidence/001-verify-manifest.json.

Read (task dir = docs/tasks/2026-12-06-navigation-task-checklists):
- Request: prompts/001.md. Decisions and answers: decisions.md (U-1..U-4 owner, C-1..C-5 coordinator) and clarifications.md.
- Plan: plans/003-final.md amends plans/002-final.md, which amends plans/001-draft.md. Read the sections that 003 marks "unchanged" from 002. ACs are in section 12 (AC-78..AC-109), and the settled interfaces are in section 13.
- Changed-file list: evidence/001-verify-files.txt (106 files, 27 added).
- Full diff, including new files: .dayflow/nct-verify.diff (about 17.7k lines). Prefer reading the current files directly.

Focus, in priority order, with a bounded budget (you have 40 turns, so reserve the final turns for the report):
1. Storage integrity: Migration5To6Spec and 6.json (v5 data preserved, kind mapping, trip tables kept, mismatches grandfathered per C-1); checklist entities, orphan sweep and atomic create.
2. The completion path: TaskCompletionWriter, planTick/planCompletion/planReopen, U-1 (reopen unticks only the items that completion ticked), I3/I5, an empty checklist never completes, linked List item and reminder cancellation, and idempotence on retry/restart.
3. The week-bounded deadline write boundary: validateTaskDraft for create/edit, Inbox scheduling, week change, moveTasks bulk with the reminder shift (C-4), and recurrence generation. Regression: 30 Nov–6 Dec rejects Mon 7 Dec.
4. Recurrence: per-occurrence checklist copies, series sources, changesSeries split.
5. View model and UI: navigation/back keeps the week, the disabled entries are semantically disabled, U-2 mode-switch confirmation, the conflict dialog (choose/clear/cancel preserves the task), the Show guard, import counts.
6. Tests: are the assertions meaningful, and which risky paths are missing?

Ownership: READ ONLY.

Dependencies: a check runner (full Gradle build) and a docs drafter run in parallel.

Checks: NO COMMANDS.

Return: verdict (pass / pass with fixes / blocked), findings in priority order, the ACs you could not verify statically, and the paths you read.
