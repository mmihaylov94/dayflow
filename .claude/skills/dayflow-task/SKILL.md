---
name: dayflow-task
description: Coordinate an audited Dayflow development task through planning, clarification, critique, implementation, tests, review, docs and a feature PR. Use for an explicitly requested full workflow or an existing task record.
argument-hint: "[--branch <name>] [--base <ref>] <task description> | docs/tasks/<task-id>"
---

# Audited task coordinator

Read AGENTS.md and docs/CLAUDE_WORKFLOW.md. Interpret $ARGUMENTS as an existing task directory or
new task text with optional --branch/--base; do not treat options as shell code.
You coordinate; the specialized agents perform their assigned work. Use the Agent tool with the
exact names below. Do not replace independent critique/review with your own verdict.

## Entry and continuity

- New task: use the fresh-session launcher from a terminal outside Claude. A skill cannot erase its own
  conversation. If invoked in an old conversation for a new task, preserve the new prompt first and
  tell the user to run `/clear`, then invoke this skill with that record. Do not claim context was cleared.
- Existing record: read task.json, status.md, prompts, latest plan, clarifications and decisions.
  Confirm branch/base and working-tree changes match the record. Resume the next unfinished stage,
  not a new task. Unfinished existing work is not automatically disposable.
- For a new task in a fresh extension conversation (or after `/clear`), save the exact new request
  in a UTF-8 prompt file under ignored .dayflow/. Run the launcher with a unique slug, --prompt-file,
  --no-launch and supplied --branch/--base options. Pass arguments safely; never interpolate prompt
  text as shell commands. This uses the same branch checks as terminal entry without nesting Claude.
  A skill cannot prove or clear its own context: if freshness is uncertain, preserve the request and
  ask for a new conversation first. Do not fabricate a session ID for the extension.
- No --branch creates a new feat/YYYY-MM-DD-slug from origin/main (or --base). --branch explicitly
  reuses that local/origin branch, or creates it if missing. Never infer reuse from the current branch.
  Existing branches cannot also take --base. Fetch/fast-forward only, no reset, stash or forced switch.
  Use a separate worktree for concurrent work; do not override an occupied branch check.
- Resume by record path without new branch/base options. Verify workflow matches this entrypoint;
  legacy feature records without workflow remain valid. The recorded branch is immutable.
  A new task on a reused branch still gets a fresh conversation and separate audit.
- Append every later user instruction to the next prompts/NNN.md before acting on it. Store verbatim
  questions and actual user answers in clarifications.md, with pending/answered status and timestamps.
  Never turn silence, a recommendation or an agent assumption into an answer.
- Read only the records relevant to this task. Auto-memory is disabled; repository guidance and
  explicit records supply continuity. Global/managed instructions still apply.

## Execution measurements

After task initialization and before the first delegation, bind this actual session with:
`node tools/workflow/agent-audit.mjs bind <task-dir> --session "${CLAUDE_SESSION_ID}"`.
Use the supported substituted session ID; if it is unavailable, record the gap rather than invent one.
Repeat binding on same-task recovery in a new session. Never rebind a session to a different task.
See docs/AGENT_AUDIT.md for token capture setup. Hooks record lifecycle metadata automatically;
cumulative tokens need the local telemetry receiver and a correctly launched Claude session.
Do not start a second receiver or change global settings from inside a task.
Before delivery export `node tools/workflow/audit-report.mjs <task-dir>`. Preserve missing/partial
capture warnings; do not substitute Agent-result final-request tokens for cumulative usage.
After capture stops, a later final export can include buffered/final requests; in-session exports
are provisional. Metrics supplement exact briefs/reports and never replace them.

## Sequence

1. **Draft:** delegate to dayflow-planner with the original prompt, current code and product docs.
   Save its output as plans/001-draft.md. Record the exact delegated brief and returned report under
   agents/NNN-role-prompt.md and agents/NNN-role-result.md.
2. **Clarify:** ask one compact batch of material questions via AskUserQuestion (chat if unavailable).
   Capture exact questions, options and answers. Work independently where possible; wait on decisions
   affecting scope/data/UX. If no questions are needed, record that explicitly.
3. **Finalize:** have dayflow-planner incorporate answers into a new numbered plan. The coordinator
   records bounded implementation choices in decisions.md. Do not request approval just to repeat an
   already authorized task; if the user requested plan approval, wait for that recorded approval.
4. **Critique:** delegate the finalized revision to dayflow-plan-critic. Save its report in reviews/.
   Give every finding an ID and accept/reject/defer disposition in decisions.md, with a concise reason
   and evidence. Revise into a new numbered plan, or explain why no revision is justified. Never silently
   discard critique. One critique pass by default; only disputed blockers get a targeted follow-up.
5. **Implement:** delegate to dayflow-implementer. One agent by default. Use at most two in parallel
   only for disjoint file ownership and independent dependencies; record the division. Integrate before
   testing, and do not run conflicting Gradle jobs or allow two writers on one file.
6. **Test:** delegate to dayflow-test-writer. It writes/tests; an implementer fixes product bugs.
   Use dayflow-test to capture current-content evidence. "No new tests warranted" needs a reason.
7. **Review and repair:** delegate to dayflow-code-reviewer, supplying the actual full diff, new-file
   list and verification. Record the original findings and every fix/disposition. Re-run affected
   checks after fixes. At most two targeted repair rounds; unresolved blockers leave a checkpoint and
   a clear question/blocker rather than another planning loop. Optional nits need not block delivery.
8. **Document:** delegate to dayflow-docs-updater. Review its diff and record its report. If documentation
   exposes a code/behavior change, return to the relevant implementation/test/review step.
9. **Deliver:** invoke dayflow-commit, then dayflow-ci. The explicitly requested full workflow authorizes
   a feature commit, push and PR to main after gates pass, unless this task says plan-only, review-only,
   local-only or asks to wait. Never merge. A standalone coding request does not automatically authorize
   publication merely because this skill exists.

## Audit and checkpoints

Use the record layout in docs/CLAUDE_WORKFLOW.md. Before every handoff save stage, latest plan,
changed files, pending questions/findings, verification and next action in status.md.
Preserve numbered plans, prompts, agent briefs/reports and reviews once written; corrections are new
entries. Timestamp decisions and identify user decisions versus agent choices.
Record each assigned role's configured model/effort and any observed runtime override; do not claim
an effective model you could not verify. Do not override named agent profiles with the coordinator's
model/effort by default. Record outcomes and concise reasons, not hidden chain-of-thought, secrets or
raw credential logs.
If a record is redacted, mark the redaction and reason without repeating the secret.
A subagent hitting maxTurns has a partial result, not a pass. Do not automatically resume it endlessly.
No nested agent trees, background memory mining or automatic tooling retrospectives after each task.
