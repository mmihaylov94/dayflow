---
name: dayflow-task
description: Coordinate an audited Dayflow development task through planning, clarification, critique, implementation, tests, review, docs and a feature PR. Use for an explicitly requested full workflow or an existing task record.
argument-hint: "[docs/tasks/<task-id>]"
---

# Audited task coordinator

Read AGENTS.md and docs/CLAUDE_WORKFLOW.md. The task record is $ARGUMENTS.
You coordinate; the specialized agents perform their assigned work. Use the Agent tool with the
exact names below. Do not replace independent critique/review with your own verdict.

## Entry and continuity

- New task: use the fresh-session launcher from a terminal outside Claude. A skill cannot erase its own
  conversation. If invoked in an old conversation for a new task, preserve the new prompt first and
  tell the user to run `/clear`, then invoke this skill with that record. Do not claim context was cleared.
- Existing record: read task.json, status.md, prompts, latest plan, clarifications and decisions.
  Confirm branch/base and working-tree changes match the record. Resume the next unfinished stage,
  not a new task. Unfinished existing work is not automatically disposable.
- For manual entry after `/clear`, create a unique docs/tasks/date-slug record and a fresh feature branch
  before edits. Capture the original prompt verbatim; ask only if it is missing. Do not use a previous
  task's branch or reconstruct the prompt from memory. Default base origin/main; honor a named base.
- Append every later user instruction to the next prompts/NNN.md before acting on it. Store verbatim
  questions and actual user answers in clarifications.md, with pending/answered status and timestamps.
  Never turn silence, a recommendation or an agent assumption into an answer.
- Read only the records relevant to this task. Auto-memory is disabled; repository guidance and
  explicit records supply continuity. Global/managed instructions still apply.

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
Record outcomes and concise reasons, not hidden chain-of-thought, secrets or raw credential logs.
If a record is redacted, mark the redaction and reason without repeating the secret.
A subagent hitting maxTurns has a partial result, not a pass. Do not automatically resume it endlessly.
No nested agent trees, background memory mining or automatic tooling retrospectives after each task.
