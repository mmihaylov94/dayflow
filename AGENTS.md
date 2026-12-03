# Dayflow development guidance

## Source of truth

Read README.md, docs/PRODUCT_SPEC.md and docs/V1_SPEC.md before implementation. Consult docs/DECISIONS.md to distinguish confirmed scope from proposed defaults. The user's latest explicit direction takes precedence; update affected documentation when scope changes.

## Scope

Build only the active release. v1 is an offline Android weekly planner with fixed categories. Do not add daily planning, account screens, networking, MCP, web, category management or agent execution to v1. Worca is development tooling, not an app runtime dependency.

## Architecture

- Keep shared UI and business logic free of Android-specific imports. The `checkSharedSources` build task rejects `android.*` and `dalvik.*` references in shared source sets. It does not catch `java.*` or Android-only `androidx` APIs, so review those too.
- Keep persistence behind a repository; screen code must not directly access database tables.
- Use stable task and category IDs. Do not persist category enum ordinals.
- Treat assigned weeks as calendar dates and audit timestamps as instants.
- Preserve user data through schema changes; do not use destructive migration as a normal upgrade strategy.
- Introduce only abstractions and dependencies needed for the current behavior.

## Verification and documentation

Use docs/V1_SPEC.md acceptance criteria and docs/IMPLEMENTATION_PLAN.md verification guidance. Run relevant checks and report what actually ran, including limitations. Keep README setup instructions aligned with the real build. The Android app lives in `apps/mobile`; its verified build commands are in the README.

Update scope, model and architecture documents alongside changes that affect them. Do not report proposed or unimplemented behavior as delivered. Keep this guide and CLAUDE.md consistent by maintaining shared guidance here.

## Development orchestration

Use the repository-local Claude workflow for an explicitly requested full development task; see [docs/CLAUDE_WORKFLOW.md](docs/CLAUDE_WORKFLOW.md). It requires independent planning, critique, implementation, test writing, code review and documentation roles, with a bounded coordinator and a task audit under `docs/tasks/`. Start each new task with a fresh conversation; preserve the original prompt, follow-up instructions, actual clarification answers, plan revisions and material decisions.

An explicit full workflow invocation authorizes its verified feature-branch commit, push and PR to `main`, unless the task sets a narrower boundary. Ordinary coding or review requests do not grant publication permission by themselves. Never merge automatically. Keep required checks tied to current content and the current PR head; report missing verification honestly. Worca remains historical development tooling, not an app dependency. Do not deploy or send unrelated external messages.
