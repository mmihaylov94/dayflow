# Claude workflow: draft plan

Author: Codex coordinator. Base: origin/main at 312bd11. This is the bootstrap task; the new agents do
not exist yet. Preserve this draft rather than replacing it with the final plan.

## Outcome

A small repository-local Claude workflow replacing Worca for development, without changing the app.
Keep the current UI branch separate by using a dedicated worktree and feature branch.

## Design

1. Review agents and skills at pinned commits in duenote, my-portfolio and mk_portfolio. Adapt focused
   review/test/documentation/commit patterns; omit web, content, deploy, translation and marketing tools.
2. Define six project agents: planner, plan-critic, implementer, test-writer, code-reviewer, docs-updater.
   Inherit the selected model. Keep planning/critique/review read-only. Only the coordinator writes the
   audit and performs Git publication. One implementation agent by default; parallelize only disjoint work.
3. Provide a task skill orchestrating plan -> clarification -> final plan -> critique -> resolution ->
   implementation -> test writing -> review/fixes -> docs -> verified delivery. Default to one critique
   round and at most two targeted repair rounds. Stop with a useful checkpoint if a real blocker remains.
4. Provide a Node.js standard-library launcher that records the exact original prompt, creates a new
   feature branch from a selected base (main by default), and launches a new interactive Claude session
   with a fresh UUID. No resume/fork, no permission bypass. Disable auto-memory for auditable continuity.
5. Store records under docs/tasks/date-slug/: raw prompts, clarification Q/A, immutable numbered plan
   revisions, critiques and finding dispositions, agent decisions, verification, delivery and checkpoint.
   Record concise reasons/evidence, never private chain-of-thought or credentials.
6. Add test, commit and CI skills. Local checks precede commit; only current content counts as tested.
   Commit explicit paths on a feature branch, push it, create a draft PR to main, then inspect remote
   checks for the exact head and mark ready only when applicable checks pass. No automatic merge.
7. Add a content fingerprint helper to make stale test evidence detectable without re-running checks
   for audit-only edits. Add a small tooling validator and meaningful Node tests for the launcher and
   fingerprint. No new app dependency and no new hosted CI introduced as a side effect.
8. Update AGENTS.md, CLAUDE.md and README with one concise workflow guide and source inventory.

## Acceptance and checks

- Fresh session launch arguments, prompt fidelity, dirty-tree refusal, explicit base support and safe
  branch names are covered by isolated temporary Git repository tests; no real Claude calls in tests.
- Fingerprint changes for edits/additions/deletions and is stable for audit-only changes.
- Agent/skill definitions and references validate; roles and permission limits are clear.
- Exercise one independent plan critique and an implementation review, retain their reports.
- No Android source, Gradle dependency, Worca state or existing UI branch changes.
- Report actual checks and limitations; do not claim end-to-end Claude behavior from static checks.
