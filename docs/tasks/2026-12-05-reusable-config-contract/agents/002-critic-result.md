<!-- Coordinator note: actual plan-critic report (runtime ID a0ad6a0b76d555f81), saved from the task notification. The harness HTML-escaped "<" and ">" in transit; decoded below. No other text was changed. Reported usage: 62465 subagent tokens, 12 tool uses, 246963 ms. -->

**Outcome: one blocker and three major findings.** The plan covers every item in the brief and keeps to scope: docs-only, no dependencies, no runtime edits. JSON with a JSON Schema is a reasonable and well-argued choice. Running W-impl and W-test in parallel is fine, but only after the frozen catalogue in plan §3 is fixed. Finding 1 must be resolved first, because the catalogue is the shared interface for that parallel work. I found no unnecessary dependency and no speculative extension system.

## Findings

**1. BLOCKER: task overrides cannot be limited to narrowing under the stated merge rules, and the Q1 answer is not in the frozen catalogue.**
- **Where:** plan §3 ("Layers" item 1 and "Merge rules"), §6 step 1 join; `docs/WORKFLOW_CONFIG_CONTRACT.md` and the schema.
- **Evidence:**
  - Plan §3 lets a task set "concurrency lowering and additional verification commands. Profiles depend on Q1", but the only merge rules are "scalars replace, … arrays replace as a whole".
  - Concurrency is validated only against the shared range `1..3` / `1..2`.
  - `agents.profiles` includes `max_turns`, which is a turn cap.
  - Decision D-02 says the final plan is the draft unchanged, so the "depends on Q1" placeholder is still in the interface the two writers will freeze.
- **Consequence:**
  - A task could set `max_active_agents: 3` over a project value of 1. That passes validation but widens project policy.
  - "Additional verification" either replaces `verification.rules` (dropping project checks) or has no defined form.
  - A profile override could raise `max_turns`.
  - This conflicts with the user's binding answer that task overrides only narrow, and with the brief's rule that configuration must not silently bypass gates.
- **Smallest fix:** add a "task combine" column to the field catalogue:
  - **Caps** (`concurrency.*`, `agents.profiles.*.max_turns`): the task value must be at or below the resolved lower-layer value, otherwise it is an error.
  - **Extra verification:** a separate additive list of existing command IDs, merged as a union.
  - **Task layer cannot set** `verification.rules`, `ci.required_checks`, `manual_acceptance` or `docs`.
  - **Profile `model`/`effort`:** task-settable only when the source is an explicit user instruction, and recorded as an override.
  - **Raising caps or removing gates:** only through a reviewed shared-defaults change.
  - **Worked examples to add:** a task tries `verification.rules: []`, which is an error; a task sets concurrency above the project value, which is an error.

**2. MAJOR: the plan never says who runs configured commands, so the quoting rules target the wrong executor.**
- **Where:** plan §3 "Commands", §7 risks; the contract's command-semantics section.
- **Evidence:**
  - The plan's model is Node `execFileSync` with no shell, plus `cmd.exe /d /s /c` for `.bat` files.
  - Today, agents run commands as shell lines through their shell tool. `.claude/skills/dayflow-test/SKILL.md:26-34` shows PowerShell lines such as `.\gradlew.bat :composeApp:testAndroidHostTest --tests 'app.dayflow.task.*'`, and `docs/CI.md:85` does the same.
  - Roadmap step 8 (`docs/WORKFLOW_PLATFORM_ROADMAP.md:50`) plans "reviewed permissions for … configured checks".
- **Consequence:**
  - Turning an argv list into a PowerShell or bash line is undefined. For example, `*` gets expanded by bash, and quoting rules differ between the two shells.
  - If a step 5 Node runner executed argv directly, it would bypass Claude's permission prompts. A committed config would then effectively grant permission to run commands.
  - The "config cannot allowlist commands" rule is not connected to step 8.
- **Smallest fix:**
  - State the v1 execution model: commands run through the agent's normal permission-checked shell tool, or through a step 5 runner that is itself invoked through that tool.
  - Define how each argv element is quoted for PowerShell and for POSIX shells.
  - State that any step 8 derivation of permission rules from `commands` is a separate reviewed change, and that configuration itself grants nothing.
  - Add a validation case for an argv element containing `*` and a space.

**3. MAJOR: "conflicting overrides" is a required validation case but has no defined meaning.**
- **Where:** plan §3, AC5; `docs/workflow-config/VALIDATION_CASES.md`.
- **Evidence:**
  - The brief (line 23) requires conflicting-override cases.
  - Plan §3 defines only replacement by precedence.
  - The launcher already has real conflicts:
    - bug workflow on a branch without the `bug/` prefix (`start-task.mjs:63-65`);
    - working on the default, main or master branch (`start-task.mjs:84-86`);
    - `--base` combined with a reused branch (`start-task.mjs:95-97`).
  - Within the task layer, `AGENTS.md:5` says "latest explicit direction takes precedence", while the branch is fixed on resume.
- **Consequence:** W-test cannot write deterministic expected outcomes, and an implementation could silently pick a winner.
- **Smallest fix:** define two kinds of conflict.
  - A cross-field rule that fails after merging is an error naming both pointers and layers. Include `max_implementers ≤ max_active_agents`, the bug prefix rule, base with reuse, and the branch not being the default or a protected branch.
  - For conflicts within the task layer: branch, base and workflow are fixed at launch. Later explicit instructions may only narrow further, and the superseded value is recorded. Trying to change a fixed value is an error ("start a new task").
  - Add one worked example.

**4. MAJOR: configured/requested/observed are not tied to the audit fields that already exist.**
- **Where:** plan §3 "Audit provenance"; the contract's provenance section.
- **Evidence:**
  - `tools/workflow/agent-audit.mjs:80,181-182` already writes `configured_model`, `configured_effort`, `requested_model`, `requested_effort`, `observed_model` and `observed_effort`.
  - `docs/CLAUDE_WORKFLOW.md:168-172` separates the requested profile from observed runtime overrides, including environment-forced model and effort.
  - The plan lists the three values but does not define them, and the Q1 wording says task changes are "recorded as requested overrides".
- **Consequence:** step 5 might write task overrides into `requested_*` or change what `configured_*` means. New records would then not be comparable with historical ones, which goes against the brief's requirement to keep the values distinct.
- **Smallest fix:** define each value against the existing field names:
  - **configured:** the resolved config value; state whether it is taken before or after a task override.
  - **requested:** what the dispatch actually sent.
  - **observed:** from telemetry, or null when unknown.
  - A task profile change is an `applied_overrides` entry, never a new meaning for "requested". Historical records keep their meaning.

**5. MINOR: the CI readiness wording is ambiguous, and the example could copy the matrix template name.**
- **Where:** plan §3 "Secrets and gates", AC3.
- **Evidence:**
  - The plan says "A declared check absent from GitHub produces a warning".
  - The job name in `.github/workflows/workflow-tools.yml:20` is the template `Workflow tooling checks (${{ matrix.label }})`.
  - The actual required names are in `docs/CI.md:69-71`.
- **Consequence:** "absent" could be read as "not reported on the head", which would downgrade a missing check from blocking to a warning.
- **Fix:**
  - Any declared or GitHub-required check that is missing or not successful on the current head blocks readiness.
  - Warn only when a declared check is not in GitHub's required set, or when that set cannot be read (record it as "not observed").
  - AC3: the Dayflow example must match `CI.md:69-71` exactly.

**6. MINOR: a project-level `delivery.mode: "local-commit"` goes beyond current behaviour and weakens gates.**
- **Evidence:**
  - `start-task.mjs:157` hardcodes `pull-request`.
  - Local-commit exists only as a narrower scope the user asks for (`docs/CLAUDE_WORKFLOW.md:244`; `.claude/skills/dayflow-commit/SKILL.md:10`).
  - `repository.host` allows only GitHub, so a pull request is always possible.
- **Consequence:** a committed setting could make every task skip the PR and CI with no per-task instruction.
- **Fix:** make delivery narrowing a task-only setting that comes from an explicit request. State that a local-commit task ends as "committed locally; CI not run; not ready".

**7. MINOR: AC7 conflicts with the step 2 closeout import the brief requires.**
- **Evidence:**
  - Git status shows untracked `docs/tasks/2026-12-05-step2-closeout/` and modified `docs/AGENT_AUDIT.md` and `docs/WORKFLOW_PLATFORM_ROADMAP.md`.
  - Brief line 5 requires the closeout to be part of this PR.
  - AC7 requires that `git diff` shows no edits to earlier task audits.
- **Consequence:** the check either fails falsely or gets an undocumented exception.
- **Fix:** exempt the files listed in `evidence/001-step2-closeout-import.md`. Require the docs updater to keep the closeout edits already in the roadmap.

**8. MINOR: precedence between the machine-local file and existing environment variables is not stated.**
- **Evidence:**
  - Plan §3 puts the audit data directory in an untracked machine-local file.
  - A routine choice says environment variables are only "observed environment".
  - The plan's own §2 row cites `DAYFLOW_AUDIT_HOME` and `DAYFLOW_COLLECTOR_HOME` as today's mechanism.
- **Consequence:** one setting has two sources and no precedence. The brief requires precedence for the machine-local layer.
- **Fix:** add one sentence. These variables remain machine-local inputs with a stated precedence over the file, recorded as `<redacted>`. Only the `CLAUDE_CODE_*` runtime overrides are observed-only.

**9. MINOR: task identity across projects, and changes to `tasks.root`.**
- **Evidence:**
  - The task ID is date plus slug (`start-task.mjs:58`), which is unique only within one repository.
  - The provenance list in §3 does not explicitly include `project.id`.
  - Roadmap step 11 (line 62) needs stable project and task identities.
- **Fix:**
  - Record `project.id` and `repository.slug` in provenance, and define the step 5 identity as the pair (project.id, task ID).
  - Historical tasks keep their path-based IDs and are never renamed.
  - Changing `tasks.root` after task records exist is unsupported in v1 and produces a diagnostic.

**10. MINOR: gaps in the mapping table (AC6 only checks rows that are already listed).**
- **Evidence:**
  - "One check runner" per stable snapshot (`.claude/skills/dayflow-test/SKILL.md:8`; `.claude/skills/dayflow-bug/SKILL.md:50`) is missing.
  - The hardcoded workflow entrypoint list in `start-task.mjs:122-131` uses `dayflow-*` paths and is missing.
  - `master` is refused by a hardcoded rule (`start-task.mjs:84`). The plan's step 5b requires "resolved Dayflow config must equal today's constants", so the Dayflow example needs `protected_branches: ["master"]`, or the rule must be declared shared.
- **Fix:** add these three rows.

**11. OPTIONAL: a cheap sanity check on schema keywords.**
- **Evidence:** §7 runs only `JSON.parse` and a structural check.
- **Consequence:** a misspelled keyword (for example `additionalProperty`) is silently ignored by schema validators, so a schema can parse yet not enforce anything.
- **Fix:** in the scratch check, assert that keyword positions use only an allowlist of the 2020-12 keywords the schema actually uses. Also give `commands` IDs a pattern that cannot collide with `$comment`.

## Gaps I could not verify
- I relied on the assignment summary for Q1 and D-02 and did not open `clarifications.md` or `decisions.md`.
- Not inspected:
  - `fingerprint.mjs` (`safePath`);
  - `task-record.mjs`;
  - `agent-audit.mjs:209` and how it fills the configured/requested fields;
  - `docs/AGENT_AUDIT.md:66-80`;
  - `maxTurns` values in `.claude/agents/*.md`;
  - `.gitignore`;
  - the closeout import evidence file.

Verified directly:
- `start-task.mjs` line references (12, 30-36, 43, 58-69, 81-86, 95-97, 117, 122-131, 137-146, 157).
- `validate.mjs:10-15, 43-44, 59-78`.
- Workflow job names, and the required check names in `docs/CI.md:64-77`.
- `docs/WORKFLOW_EXECUTION.md:76`.
- The `dayflow-test` skill.
- Roadmap steps 3–5 and F-01 to F-05.

**Tool calls used:** 12 of 12.
