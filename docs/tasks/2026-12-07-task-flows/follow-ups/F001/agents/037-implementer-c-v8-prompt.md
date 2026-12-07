F001 review repair R1 for W-impl-C (resumed). Read follow-ups/F001/decisions/001-review-dispositions.md (R1) and the
review follow-ups/F001/agents/035-code-reviewer-f001-result.md.

Problem: your FU2 change added `editor_draft.checklist_pending` by regenerating schema 7.json in place. PR head 0496a0d
was published with v7 identity hash cb7f832b266f6dc6d5ce32689c7187e6. A device that ran it now crashes at launch,
because the hash is 91c3c18e… under the same version and there is no destructive fallback.

Worktree: C:/Users/mmiha/Programming/dayflow-task-flows-a1, branch wip/task-flows-a1, reset to 62112c5. You are its
only Gradle runner. Commit there (never push) and report the SHA. W-impl-A is changing task/Recurrence.kt and its
callers in the main task worktree; do not touch those.

Fix:
- Restore schemas/app.dayflow.data.DayflowDatabase/7.json exactly as at 0496a0d (`git show 0496a0d:<path>`).
- Bump DayflowDatabase to version 8 with `AutoMigration(from = 7, to = 8)` adding `checklist_pending INTEGER NOT NULL
  DEFAULT 0`. Keep 6→7 unchanged. Export 8.json through the build.
- Migration tests: v7 (old hash, with an existing editor_draft row and items) → v8 keeps the draft and reads it as
  not pending, and v6 → v8 works (extend TaskMigrationV7Test or add TaskMigrationV8Test, following the existing
  migration test style). Move the `checklist_pending` schema assertion to v8.
- Update any KDoc or comment that says the column is in v7.

Acceptance: `./gradlew.bat :composeApp:testAndroidHostTest` and `:composeApp:checkSharedSources` green in your
worktree. Report files, test counts, the new 8.json identity hash and the SHA.
