Changed only tools/workflow/workflow.test.mjs.

- node --test tools/workflow/workflow.test.mjs: 34 passed, 0 failed.
- node tools/workflow/validate.mjs: passed.

Added coverage for existing/new/remote branches, ahead/behind/diverged history, protected branches, occupied worktrees, bug workflow routing, duplicate records, CLI flags, model/effort profiles, and null session IDs for prepare-only runs.

No unresolved defects in tested behavior. Tests ran on Windows using temporary Git repositories and stubbed Claude calls. No live Claude, GitHub publication, Linux runtime, or Android testing.
