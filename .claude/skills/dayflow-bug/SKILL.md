---
name: dayflow-bug
description: Diagnose a Dayflow bug, establish its root cause and preferably a failing regression before planning and implementing a minimal fix. Audit and deliver on a bug branch.
argument-hint: "[--branch bug/<name>] [--base <ref>] <bug report> | docs/tasks/<task-id>"
---

# Diagnose before fixing

Read AGENTS.md and docs/CLAUDE_WORKFLOW.md. Apply dayflow-task's entry/continuity and audit rules
using workflow bug, the /dayflow-bug entrypoint and a bug/ branch. A new task needs a fresh conversation.
Use the same launcher with --workflow bug --no-launch for fresh extension sessions; pass --branch
when supplied. No branch means a new bug/YYYY-MM-DD-slug. Never silently reuse the current branch.
An existing record must be workflow bug (legacy records need an explicit recorded classification).
You coordinate; independent agents execute their assigned roles. No product fixes before step 4.
After initialization, bind the actual session before delegation:
`node tools/workflow/agent-audit.mjs bind <task-dir> --session "${CLAUDE_SESSION_ID}"`.
Do the same when resuming in a new session. Do not invent an unavailable session ID or rebind one to
another task. Follow docs/AGENT_AUDIT.md and export the token/lifecycle snapshot before delivery;
missing telemetry stays unavailable. No dollars/credits or guessed totals.

1. **Triage:** save the exact report. Clarify only missing inputs needed to reproduce or determine
   intended behavior. Log actual questions/answers. Do not ask for a fix design yet.
2. **Investigate:** delegate to dayflow-bug-investigator. Save the brief/result and diagnosis evidence.
   If NOT A BUG, report the discrepancy with the spec; do not turn it into an unauthorized feature.
   If BLOCKED, save a checkpoint with the reproduction gap. At most two targeted investigation
   rounds for one report; missing evidence stops fix planning rather than triggering an endless loop.
3. **Prove:** delegate a minimal failing regression to dayflow-test-writer on unfixed production
   code. Record its command, failing assertion, environment and content fingerprint. Have the
   investigator check that the failure confirms the diagnosed cause, not a setup problem.
   Prefer this RED test before any fix plan. If it cannot be automated, record why and concrete,
   repeatable alternative reproduction plus root-cause evidence. Automation difficulty does not
   waive diagnosis. Without confirmed cause and reproduction, stop here; no speculative fix.
4. **Plan:** only after CONFIRMED, write a short numbered fix plan: cause/evidence, affected files,
   smallest behavior change, regression and related checks, data/compatibility risks. Routine fixes
   use the coordinator's plan, not a separate planner/finalizer/critic cycle. If a fix requires a
   schema migration, destructive operation, architecture change or materially uncertain design,
   use one targeted plan critique and record its dispositions before implementation. Honor any
   user-requested approval; do not invent additional approval gates.
5. **Fix and verify:** delegate to dayflow-implementer, one by default. Keep the regression intact.
   Use dayflow-test to run it GREEN plus related scoped checks, and record before/after evidence.
   A failed pre-fix test is useful evidence, never permission to deliver a still-failing change.
6. **Review and docs:** delegate to dayflow-code-reviewer; resolve findings, rerun affected checks
   and allow at most two targeted repair rounds. Delegate relevant docs to dayflow-docs-updater;
   a reasoned no-doc-change result is valid. Preserve diagnosis, plans and review dispositions.
7. **Deliver:** invoke dayflow-commit and dayflow-ci on the recorded bug/ branch. A full workflow
   invocation authorizes verified commit/push/PR to main unless scope says otherwise. Reuse an open
   PR for this branch, never merge. Required final checks follow the same gates as feature work.

Keep diagnosis.md (append dated evidence, do not erase rejected hypotheses), numbered plans, exact
prompts/Q&A, agent briefs/results, decisions, verification, delivery and status in the task directory.
Checkpoint the next action before handoffs. Record role model/effort requested and any known runtime
override; do not claim a resolved model or executed test that was not observed.
