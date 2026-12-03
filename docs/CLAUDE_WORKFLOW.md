# Claude development workflow

Use this workflow for one bounded development task at a time. It replaces Worca orchestration for
new Dayflow work. It is repository tooling; it adds nothing to the Android app.

## Start a task

Prerequisites: Git, Node.js 22 or newer, native Claude Code, and authenticated GitHub CLI for publishing.
Keep the Android prerequisites in the [README](../README.md) for tasks that build the app.
The setup was checked with Claude Code 2.1.334; all agents inherit your selected model.

After this setup is merged, run from a clean Dayflow repository in a terminal **outside Claude**:

~~~text
node tools/workflow/start-task.mjs category-picker --prompt "Add the agreed category picker"
~~~

For a longer prompt, save it as UTF-8 outside the repository or inside ignored .dayflow/:

~~~text
node tools/workflow/start-task.mjs category-picker --prompt-file .dayflow/task.md
~~~

The launcher fetches origin, resolves origin/main, creates feat/YYYY-MM-DD-category-picker, saves the
exact prompt and opens a new interactive Claude conversation with a fresh session ID. Dates in task
IDs use UTC. It refuses dirty work, duplicate names and a base without the workflow. It never stashes,
deletes work or changes your existing commits. Use a separate Git worktree when another task is active.

To build deliberately on another branch, add --base origin/<branch>. This still makes a new feature
branch and records the exact base commit. Before the setup PR is merged, use a base containing this
workflow (for example its local feature branch), or wait until it lands. A PR to main from an unmerged
feature base includes that base's commits; record the dependency and do not present them as new work.

--no-launch creates the task branch and record without starting Claude. It still fetches origin.
The launcher preserves a record if Claude fails to start; recovery is below.

## Context and recovery

A new CLI invocation with a fresh UUID starts a new conversation. The launcher never uses --continue,
--resume or --fork-session for a new task. Inside an existing Claude session, /clear starts an empty
conversation; a skill cannot execute that reset on itself. Save the prompt before clearing, then
invoke /dayflow-task with its task directory.

Project auto-memory is disabled. Agents do not have persistent memory enabled. CLAUDE.md, AGENTS.md,
user/managed instructions and the current task's files still load as appropriate; “fresh” does not
mean ignoring project guidance or resetting permissions.

For the **same interrupted task**, stay on its branch and start a fresh terminal session with:

~~~text
claude "/dayflow-task docs/tasks/YYYY-MM-DD-category-picker"
~~~

Alternatively, resume its known session with claude --resume <session-id>. Reusing context is allowed
within the same task. The coordinator reads status.md, verifies the branch/diff, and continues the
unfinished stage. It never reruns the new-task launcher on the now-dirty tree or rewrites old records.
A materially different task gets its own fresh session and record.

## Stages and ownership

| Stage | Owner | Saved result |
| --- | --- | --- |
| Draft plan | dayflow-planner | Numbered draft, questions and acceptance criteria |
| Clarification | Coordinator and user | Exact questions/options and actual answers |
| Finalize | dayflow-planner | New plan revision incorporating answers |
| Critique | dayflow-plan-critic | Independent numbered findings |
| Resolve critique | Coordinator | Accept/reject/defer with evidence; revised plan if needed |
| Implement | dayflow-implementer | Changed paths and focused check results |
| Write tests | dayflow-test-writer | Behavior/regression tests or justified no-new-test result |
| Review and fix | dayflow-code-reviewer, then implementer | Findings, dispositions, fixes and rechecks |
| Update docs | dayflow-docs-updater | Concise docs aligned with delivered behavior |
| Deliver | Coordinator using dayflow-commit and dayflow-ci | Feature commit, push and PR to main |

Planning, critique and code review have only Read/Glob/Grep tools. Other role boundaries are workflow
instructions, not filesystem isolation. All roles use the session's selected model; no model IDs or
effort levels are pinned. Normal Claude permission controls remain in effect; no broad allow list or
permission bypass is installed.

Default to one implementer. At most two may work concurrently when their file ownership and
dependencies do not overlap. Run integration and Gradle checks sequentially in one checkout.
No nested agent trees. Each agent has a turn bound; a partial result is never a completed gate.

Ask only material questions; record routine choices as agent decisions. One critique pass is the
default, followed only by targeted review of a disputed blocker. Allow at most two repair rounds after
test/review findings; if blockers remain, save a checkpoint with the exact problem and needed decision.
Do not start a fresh broad plan to avoid acknowledging a blocker. Larger work should be split into
reviewable tasks. These limits prevent uncontrolled loops; they are not wall-clock guarantees.

## The audit record

Each task lives in docs/tasks/YYYY-MM-DD-slug/. Read only relevant records, not the entire history.

| File | Contents |
| --- | --- |
| task.json | Immutable identity, creation time, branch, base SHA, first session ID and delivery mode |
| prompts/001.md, 002.md, ... | Original prompt and every later task instruction, verbatim |
| clarifications.md | Timestamped questions/options, actual answers and pending status |
| plans/001-draft.md, 002-final.md, ... | Immutable plan revisions with author and reason for revision |
| agents/NNN-role-prompt.md and -result.md | Delegated brief and actual returned report, including partial results |
| reviews/NNN-plan.md or -code.md | Original critique/review findings |
| decisions.md | Material choices and finding dispositions, with reasons and evidence |
| verification.md | Commands, scope, environment, results, freshness hashes and limitations |
| delivery.md | Publication attempts, commit/check observations and PR link |
| status.md | Current stage, latest plan, open items and exact next action |

Create records as their stages happen; no fake approvals or empty “passed” templates. Never edit old
prompts, plans or reports to make them agree with the final result. Append corrections/superseding
entries. Distinguish user decisions from agent assumptions; the latter are not confirmed product scope.
A decision log contains concise rationale and evidence, not private chain-of-thought.

Preserve prompt text except secrets: redact credentials/private data before committing and mark what
was redacted and why. Do not copy entire credential logs or unrelated conversation transcripts.
Attachments can be referenced by an accessible path/link and description; record if unavailable.
Store bulky local screenshots/logs under ignored .dayflow/ or mobile build output; include the selected
non-sensitive evidence needed for review. Executable code/fixtures must not live under docs/tasks/.

## Verification and publication

dayflow-test selects checks for the current behavior. It records exact commands and content hashes
before/after checks. The fingerprint includes tracked and nonignored new files except audit records;
it detects changed evidence, but is not a security boundary or proof that a test is meaningful.
Ignored dependencies/build output and machine setup are outside the hash, so record the environment.
Staged content must also match the tested working files before commit. Review/link-check audit changes.

Required automated local checks and resolved implementation findings precede commit. Pending
manual/device checks may be carried on a draft PR; confirmed failures block delivery. Publishing is authorized when the
user explicitly invokes the full task workflow, unless their task says otherwise. Ordinary coding,
review-only or local-commit requests keep their narrower scope. Do not ask for permission again at
every internal stage; wait where the user requested approval or a material answer is missing.

Push the feature branch and create a draft PR to main. Remote CI is then checked for that exact head.
Missing, pending, inaccessible and failed results are distinct; an empty list is not proof of no CI.
When no CI is configured and that can be established, record it plainly and rely on local checks.
Mark ready only when applicable checks and required local/manual acceptance are complete. Never merge
automatically. CI that can only start after marking ready needs an explicit recorded decision about
that trigger dependency; it is not silently treated as passed. If a necessary UI/device check is unavailable, keep draft and state the small remaining
manual check. See dayflow-ui-review for native Android interaction, not browser emulation.

### Closing the audit without an endless commit loop

The implementation commit contains the plans, answers, decisions, reviews and local verification.
After it is pushed, record its SHA/PR/observed CI outcome in delivery.md and make one audit-only closure
commit if needed. Recheck remote CI for that closure commit too. Its final SHA/check observation goes
in the PR body and final user report, linked to the committed audit; it cannot be inside its own commit.
A later real fix gets a new evidence entry and commit. Never claim an older head's CI passed for a new head.

## Maintaining the workflow

Run from the repository root:

~~~text
node --test tools/workflow/workflow.test.mjs
node tools/workflow/validate.mjs
~~~

Tests use temporary Git repositories and a fake Claude launcher; they do not consume model calls or
publish. The validator checks this project's small frontmatter schema, required files and role tools,
not every Claude feature. A real Claude run still needs acceptance testing; static validation cannot
guarantee an agent will obey every instruction. GitHub branch rules can enforce merge gates separately.

The source review and reuse choices are in [WORKFLOW_SOURCES.md](WORKFLOW_SOURCES.md).
Official references: [Claude skills](https://code.claude.com/docs/en/skills),
[subagents](https://code.claude.com/docs/en/sub-agents),
[context clearing](https://code.claude.com/docs/en/commands),
[memory](https://code.claude.com/docs/en/memory) and
[GitHub checks](https://cli.github.com/manual/gh_pr_checks).
