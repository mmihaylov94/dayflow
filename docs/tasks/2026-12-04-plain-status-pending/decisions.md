# Decisions

All decisions below are coordinator (agent) choices unless marked as user decisions. No clarification
questions were needed; the report and acceptance criteria (prompts/001.md) were sufficient.

| ID | Recorded | Decision | Reason / evidence |
| --- | --- | --- | --- |
| C1 | 2026-12-04 | No clarification questions | Report gave reproduction path, expected behavior and acceptance; see prompts/001.md. |
| C2 | 2026-12-04 | Routine bug: coordinator plan [plans/001-fix.md](plans/001-fix.md), no plan critique | No migration, destructive operation, architecture change or uncertain design. |
| C3 | 2026-12-04 | Render the warning in `printStatus` only, from an exported constant; do not change `report.notes`/JSON or print the whole `warnings` list | Preserves JSON; avoids adding the managed-settings/environment warnings to every status (D001 risks). |
| C4 | 2026-12-04 | Accept investigator hardening items 1-3 (JSON precondition, exactly-once JSON count, `freePort`) in D005; core plain assertions unchanged | [agents/003-investigator-result.md](agents/003-investigator-result.md). Final test's RED is inferred for the hardened preconditions (they pass on unfixed code per D003 scratch run); reviewer accepted without rerun against base. |
| C5 | 2026-12-04 | Reviewer finding 1 (stale docs): accepted; applied the reviewed prose patch a-d | [agents/009-reviewer-result.md](agents/009-reviewer-result.md); docs draft [agents/008-docs-result.md](agents/008-docs-result.md). |
| C6 | 2026-12-04 | Reviewer nit 2 (assert `Warning:` prefix): declined | Line format is not an acceptance requirement; JSON exactly-once already catches a notes-based fix; reviewer accepted the decline (D009). |
| C7 | 2026-12-04 | Docs-updater optional reinstall sentence: not added | Unverified proposal; plain status already prints a stale-install note when the installed copy differs. |
| C8 | 2026-12-04 | Roadmap: update item 2 sentence, status line and item 1 progress note only; item 1 stays partial | User scope: corresponding item only, no unrelated work marked complete; reviewer accepted (D009 c-d). |
| C9 | 2026-12-04 | Retain D006 check evidence after the docs patch | Manifest delta [evidence/002-docs-delta.json](evidence/002-docs-delta.json) changes only docs/AGENT_AUDIT.md and docs/WORKFLOW_PLATFORM_ROADMAP.md; reviewer confirmed no test or validator reads their content (D009). |
| C10 | 2026-12-04 | Installed collector not reinstalled/restarted | User constraint; it keeps capturing this task's telemetry and shows the new line only after a later user-run reinstall. |
