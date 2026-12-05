Assignment: D003, dayflow-planner, W-planner, resume (after D001), plan correction
Goal and done condition: Revise your plan for the accepted critique findings so the field catalogue/interface can be frozen for parallel implementer + test-writer work. Return a revision delta (replacement text for changed sections of your §3, §4 ACs, §6 and mapping rows), not a full repeat of unchanged material. Done when every accepted finding below has a concrete resolution and no "depends on Q1" placeholder remains.
State: branch feat/2026-12-05-reusable-config-contract, base 53f6178, WRITING (audit only; no deliverables yet).
Decisions (binding): User Q1 answer = "Narrow only (Recommended)" (clarifications.md): tasks may only narrow; profile model/effort change only on explicit user instruction, recorded as an override; raising caps/removing gates needs a reviewed shared-defaults change. Scope exclusions unchanged.
Read: docs/tasks/2026-12-05-reusable-config-contract/agents/002-critic-result.md (findings 1–11, with evidence) and decisions.md D-04 (all accepted). Check only the source each fix depends on; the coordinator verified tools/workflow/agent-audit.mjs:73 (configured_* from agent frontmatter), :99 (requested_model from dispatch input), :101/:116/:161 (observed_* from telemetry).
Delta since your last assignment — accepted findings to resolve:
1. Per-field task-combine rule: caps (concurrency.*, agents.profiles.*.max_turns) ≤ resolved lower-layer value else error; additive extra-verification list of existing command IDs (union); task cannot set verification.rules, ci.required_checks, manual_acceptance, docs; model/effort task-settable only from explicit user instruction, recorded in applied_overrides. Worked error examples: task verification.rules: [] and task concurrency above project value.
2. Execution model: commands run through the agent's permission-checked shell tool (or a later runner invoked through it); define argv→PowerShell and argv→POSIX shell rendering; configuration grants no permissions; step 8 derivation separate. Add `*`+space case. Reconcile with your .bat/cmd.exe text.
3. Conflicts: post-merge cross-field rules (max_implementers ≤ max_active_agents, bug prefix, base with reused branch, branch not default/protected) → error naming both pointers/layers; task-layer branch/base/workflow fixed at launch, later instructions only narrow, change attempt → error "start a new task". One worked example.
4. configured/requested/observed defined against existing agent-audit fields; task profile change = applied_overrides entry; historical meanings unchanged. State whether configured is pre- or post-task-override.
5. CI: missing/unsuccessful declared or GitHub-required check blocks readiness; warn only for declared-not-required or unreadable rules ("not observed"); Dayflow example names exactly as docs/CI.md.
6. Delivery narrowing task-only from explicit request; local-commit ends "committed locally; CI not run; not ready".
7. AC7 exempts the three closeout files (evidence/001-step2-closeout-import.md); docs updater preserves them.
8. Env var (DAYFLOW_AUDIT_HOME, DAYFLOW_COLLECTOR_HOME) vs machine-local file precedence; CLAUDE_CODE_* observed-only.
9. Provenance includes project.id and repository.slug; identity (project.id, task ID); historical IDs untouched; tasks.root change with existing records unsupported in v1 → diagnostic.
10. Mapping rows: one check runner; workflow entrypoint list (start-task.mjs:122-131); master rule (shared vs protected_branches).
11. Scratch-only schema keyword allowlist check; command ID pattern that cannot collide with $comment.
Ownership: READ ONLY. Checks: NO COMMANDS.
Return: outcome; revision delta; any finding you dispute (with evidence) instead of silently dropping it.
