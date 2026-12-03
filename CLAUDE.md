# Dayflow

Read and follow [AGENTS.md](AGENTS.md) for shared project guidance, scope, architecture and verification rules.

Start with [README.md](README.md) for documentation links. A minimal Android app scaffold exists in `apps/mobile`; build commands are in the README. Planner features are not implemented yet. Development orchestration is repository-local; the app has no dependency on Claude or Worca.

For a full development task, use the [Claude workflow](docs/CLAUDE_WORKFLOW.md) and `/dayflow-task`. Start new tasks through `node tools/workflow/start-task.mjs`; resume an existing task from its `docs/tasks/` record. The coordinator uses the six `dayflow-*` agents and the task, test, commit, CI and UI-review skills in `.claude/`. Do not substitute global skills with another project's branch or test rules.
