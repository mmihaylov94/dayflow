# Reuse, parallel work and compact handoffs

This is the coordinator's execution protocol for both [feature and bug workflows](CLAUDE_WORKFLOW.md).
Read it once at task entry. Send each worker only its applicable instructions and compact assignment;
do not make every worker reread this guide or the whole task archive. These are Claude instructions,
not a Node scheduler or a guarantee of runtime enforcement.

## Reuse within one task

Create one instance per needed role/implementation slice and keep its returned runtime ID. Resume
that same instance for follow-ups: planner for finalization and plan corrections, investigator for
regression confirmation, implementer for repairs, test writer for verification, reviewer for fix
checks, and docs updater for applying its draft. Keep each role's configured model/effort.

Use the runtime's supported resume mechanism with the actual returned ID. Current Claude Code uses
`SendMessage` with that ID as `to`; repeating an `Agent` call with the same `subagent_type` creates a
new instance. Dispatch independent workers before waiting for their results. Resume an idle worker
only after its previous assignment has finished; do not give one worker concurrent assignments.
Do not guess a handle from a role name or assume an ID survived a new session.

The critic must be independent of the planner, and the code reviewer independent of implementers
and test writers. Never recycle one of those workers into its own reviewer. Start each independent
review with requirements, the relevant diff/source and evidence, not the author's conversation.
Subsequent targeted review resumes that reviewer.

If resume is unavailable, the handle cannot be recovered, or the context is demonstrably stale,
record why and create a replacement with a compact recovery handoff. Link old and new identities;
do not relabel a replacement as a resume. A replacement or resume does not reset investigation/repair
limits or make a partial result a pass. Across tasks, use fresh instances and conversations. Do not
enable persistent memory, forks or model overrides as part of this protocol. Context reuse can avoid
rediscovery; cache hits and token savings must be measured, not assumed.

## Schedule by dependencies

Default to one implementer. Allow at most **three active subagents**, at most two of them implementers.
Use fewer when there is no useful independent work or the runtime has a lower limit. No nested agents.
The coordinator alone assigns ownership, integrates results and writes task records.

| Phase | Work that can overlap | Barrier before continuing |
| --- | --- | --- |
| Plan or diagnose | Unrelated read-only discovery when it has a concrete purpose | Feature answers, final plan and critique dispositions; for bugs, confirmed reproduction/cause and RED evidence before the fix plan |
| Implement | Implementer(s) plus test writer preparing cases from agreed interfaces; disjoint test files may be written when ownership is explicit | All writers finish, contracts agree and test writer checks integrated code |
| Verify and review | One check runner, independent code reviewer, and docs updater inspecting/drafting read-only | All results collected for the same stable content; missing check results are delivered to the reviewer |
| Repair and document | Resume the owners for affected fixes; apply the documentation draft after the read-only wave | Relevant checks and review cover the final integrated changes |
| Deliver | No outstanding worker may still change files | Existing audit, local verification, PR and CI gates |

Before each parallel group, record its dependencies, workers, read/write paths, check runner and join
condition. Ownership covers build/config files, fixtures and generated tracked files, not just product
source. Two writers cannot own the same file. A worker needing an unassigned file returns a request;
the coordinator waits for its current owner, then explicitly reassigns it. Never revert someone else's
edits to make a task easier. If work cannot be separated, serialize it and record a short reason.

Test preparation can overlap feature implementation only after interfaces/expected behavior are
settled. It is not verification of unfinished code. Do not read changing implementation files as a
stable snapshot; use the agreed contract and stable source references, then inspect integrated code.
Keep bug diagnosis, the original failing regression and its cause confirmation ahead of fix planning
and production edits. There is no speculative fix/test race in the bug workflow.

## Stable verification and review

After implementation and test-writing finish, stop **all non-audit writers**, capture the current
fingerprint, base/current SHA, changed-file list and full diff (including untracked additions).
Assign one check runner via `dayflow-test`. Run code review and read-only documentation inspection
alongside it; reviewers may initially record checks as pending. The docs updater returns proposed
edits in its report during this phase, not working-tree edits. Do not run competing Gradle jobs or
let implementers run checks independently while another worker owns the check slot.

Wait for all three results before making fixes or applying docs. Send new check outcomes to the same
reviewer before closing its gate; no clean review may assume pending checks passed. Compare before/after
fingerprints. If non-audit content changed, invalidate affected evidence, identify the delta and rerun
or re-review it. A reviewer that inspected moving files cannot claim a stable review.

Resume the original implementer/test writer for affected repairs. If a repair changes an interface,
notify dependent workers and update the plan/decision before continuing. Resume the reviewer on the
actual changed diff and evidence. Apply the docs updater's draft only after the wave has joined;
confirm it still describes the final code. Pure prose deltas may retain earlier behavior-check evidence
with an explicitly reviewed delta; executable workflow/config/instruction changes need their relevant
checks. Follow `dayflow-test` and `dayflow-commit` freshness rules. Existing repair limits still apply.

## Compact assignment, complete history

Use `agents/NNN-role-prompt.md` as the **exact handoff sent**, for new calls and resumed messages alike.
Aim for roughly 200-400 words of task-specific context; include more when correctness requires it.
Do not duplicate whole files, prior reports or transcripts. Supply precise paths/sections and include
only required facts; a link alone is not enough for a binding constraint. The worker must inspect the
source relevant to its verdict rather than treating a summary as proof.

~~~text
Assignment: <dispatch ID, role, logical worker, new/resume/replacement, phase>
Goal and done condition: <bounded outcome and acceptance criteria>
State: <branch, checkout, base/current revision, snapshot fingerprint or WRITING>
Decisions: <binding answers/constraints and relevant decision IDs>
Read: <specific plan revision, source files/symbols, diff and evidence paths>
Ownership: <allowed writes or READ ONLY; shared/config/generated files excluded or assigned>
Dependencies: <what is stable, what may change, parallel peers, join condition>
Checks: <assigned check slot and commands, or PREPARE ONLY / NO COMMANDS>
Delta since your last assignment: <changes, findings, decisions; omit on first call>
Return: <outcome, changed/read paths, actual checks, findings/gaps, next action>
~~~

On resume, send just this assignment's delta plus still-binding constraints. The worker reuses prior
knowledge, checks changed source and rereads anything made uncertain by compaction or changed guidance.
Do not repeatedly reread unchanged documents merely because a new stage started. Verify relevant
current code and permissions; retained context is not authority to ignore new instructions.

## Audit every dispatch, including resumes

The coordinator appends `agents/execution.md` entries, with a unique dispatch ID and logical worker
ID. Before dispatch record timestamp, phase/parallel-group ID, dependencies, new/resume/replacement,
role, actual known session/agent ID, requested profile, ownership, snapshot and exact prompt path.
For first calls the runtime ID is initially pending; append it when returned. Never fabricate IDs.
Record completion/partial/failure/cancellation, finish time, exact result path, observed profile if
available, findings and the next action. Append corrections; keep original entries. `status.md` is the
small current index of active/idle workers, open findings and next actions, not a second history.

Every follow-up gets a new immutable prompt/result pair; reuse must not overwrite earlier reports.
Preserve numbered plans, verbatim user prompts and clarification answers, critique/review findings,
dispositions and verification. Only the coordinator writes shared audit files, so parallel workers
return reports for it to save. Keep interrupted/failed dispatches visible, even without a result.
On recovery reconcile active entries with actual runtime state before replacing or reassigning workers.

This ledger is coordinator-recorded evidence, separate from [automatic measurements](AGENT_AUDIT.md).
A `SendMessage` continuation may have no new `Agent` result. Lifecycle hooks and request telemetry
remain the source of observed timing/tokens; a dispatch entry does not prove execution or supply
missing measurements. Do not count summed parallel durations as wall time. Compare elapsed time,
new input/cache/output tokens and rework on similar tasks before claiming improvement.

For older task records, create the execution ledger at the next actual dispatch and label previous
handles/history unavailable where appropriate. Do not reconstruct calls or usage from guesses.

Source checked 2026-12-03: [Claude subagent resume and parallel execution](https://code.claude.com/docs/en/sub-agents).
Live Claude acceptance still needs a task demonstrating a planner resume, overlapping independent
workers, stable verification/review, repair follow-up and complete matching audit records.
