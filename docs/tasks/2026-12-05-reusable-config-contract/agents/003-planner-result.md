<!-- Coordinator note: actual planner report for resume D003 (runtime ID a1e9dc4d7f862fdcc), saved from the task notification. The harness HTML-escaped "<", ">" and "&" in transit; decoded below. No other text was changed. Reported usage (cumulative for the agent): 106335 subagent tokens, 5 tool uses in this resume, 95954 ms. -->

**Outcome:** All 11 accepted findings (D-04) are resolved below, and no "depends on Q1" placeholder remains. I dispute none of them. The catalogue in section 3 can now be frozen for parallel work.

I checked only the sources these fixes depend on:
- `agent-audit.mjs:73,80,99-101,114-116`
- `docs/CI.md:69-71`
- `evidence/001-step2-closeout-import.md`
- The critique and D-04

## Revision delta

### §3 replacements (frozen interface)

**Q1 incorporated (user answer: "Narrow only").** Tasks may only narrow. A task may change a role's model or effort only on an explicit user instruction, and the change is recorded as an override. Raising a cap or removing a gate needs a reviewed change to the shared defaults.

**Project file catalogue changes:**
- The `delivery` object is removed from the project file (finding 6). Delivery mode becomes a shared default (`pull-request`) plus a task-only narrowing.
- IDs for commands, `verification.rules[].id` and `manual_acceptance[].id` must match `^[a-z][a-z0-9]*(-[a-z0-9]+)*$`. This pattern cannot collide with `$comment` or `$schema` (finding 11).
- `repository.protected_branches` defaults to `[]`. Dayflow's value is `[]`, because `main` and `master` become a shared refusal rule (finding 10).

**Task override record.** This is not a file. It is captured at launch or from the prompt and recorded in the audit. Each entry has the form `{pointer, value, source: "launch-argument" | "user-instruction", evidence: <prompt path>}`.

**Task combine rules** (a new column in the field catalogue; finding 1):

| Field | Task rule |
|---|---|
| `branch`, `base`, `workflow` | Set from launch arguments only. Fixed for the life of the task (see the conflict rules below). |
| `delivery_mode` | Only `local-commit`, and only from a user instruction. The task ends as "committed locally; CI not run; not ready" (finding 6). |
| `concurrency.max_active_agents`, `concurrency.max_implementers` | Cap: must be at or below the resolved lower-layer value, otherwise an error. |
| `agents.profiles.<role>.max_turns` | Cap: same rule. |
| `agents.profiles.<role>.model`, `.effort` | Only from a user instruction; a launch-argument source is an error. Recorded in `applied_overrides`. |
| `extra_verification` | Additive list of existing command IDs, merged as a union. An unknown ID is an error. |
| `verification.rules`, `ci.required_checks`, `manual_acceptance`, `docs`, `commands`, `tasks.*`, `repository.*`, `project.*` | The task cannot set these. Any attempt is an error. |

Machine-local still cannot set any project policy field. Merge rules for project over shared defaults are unchanged (scalars replace, objects merge, arrays replace, `null` invalid). Caps are also checked against the shared limits (3 active agents, 2 implementers).

**Conflicts (finding 3).**

1. *Cross-field rules after merging.* A failure is an error that names both JSON pointers and their layers. Nothing silently wins.
   - `concurrency.max_implementers` ≤ `concurrency.max_active_agents`.
   - When `workflow` is `bug`, the branch must start with `tasks.branch_prefixes.bug`.
   - `base` together with a reused existing branch is an error.
   - The branch must not be the default branch, a protected branch, `main`, `master` or the origin HEAD default.
   - Every command ID referenced in `verification.rules` or `extra_verification` must exist.
   - `tasks.scratch_dir` must not equal or lie inside `tasks.root`.
2. *Conflicts within the task layer.* Branch, base and workflow are fixed at launch. A later explicit instruction may only narrow further: caps, `local-commit`, extra verification, or a user-requested profile change. The superseded value is recorded.
   - An attempt to change a fixed field is an error: "branch/base/workflow are fixed for this task; start a new task".
   - Of two instructions, the later one wins only if it is still a valid narrowing of the resolved lower layers.

**Execution model (findings 2 and 8; replaces the earlier `execFileSync` and `cmd.exe /d /s /c` text).**
- **Who runs commands.**
  - In v1, configured commands are run by an agent through its normal permission-checked shell tool. A step 5 helper may render or select commands, but it is itself invoked through that tool.
  - Nothing spawns configured commands outside Claude's permission checks.
  - Configuration grants no permission and allowlists nothing. Any step 8 derivation of permission rules from `commands` is a separate reviewed change.
- **Choosing the command.** The platform variant is chosen by OS (`windows` or `linux`; otherwise the base form, or an error if there is none). The rendering is chosen by the shell actually used.
- **PowerShell rendering:**
  - `Set-Location -LiteralPath '<abs cwd>'; & '<a0>' '<a1>' …`
  - Each element is single-quoted, with `'` doubled. The call operator `&` is always present.
- **POSIX shell rendering (bash or sh, including Git Bash):**
  - `cd -- '<abs cwd>' && '<a0>' '<a1>' …`
  - Each element is single-quoted, with `'` rendered as `'\''`.
  - Variables are not expanded and globs are not matched.
- **Rejected argument content:**
  - Empty elements (Windows PowerShell 5.1 drops them).
  - Control characters, CR and LF.
  - When the Windows target `a0` ends in `.bat` or `.cmd`: any element containing `% ! ^ & | < > "`, because cmd.exe re-parses those arguments.
- **Example.** The argv element `app.dayflow.task.* extra` renders as one literal argument in both shells. It is valid, and no glob is expanded.
- **Dayflow argv0.** The Windows variant uses `./gradlew.bat` and the Linux variant uses `./gradlew`. `./gradlew.bat` works in both PowerShell and Git Bash; checking that is a step 5 Windows acceptance test.
- **Exit status.** The command's own exit status is what counts. Checking that it propagates through each shell tool is a step 5 acceptance test.

**Machine-local precedence (finding 8).** For each machine-local value, highest first:
1. An explicit invocation flag, such as `--data-dir`.
2. The existing environment variable (`DAYFLOW_AUDIT_HOME`, `DAYFLOW_COLLECTOR_HOME`). It must be absolute, as `agent-audit.mjs:325` already requires.
3. The machine-local file.
4. The built-in default.

The audit records the source label (for example `env:DAYFLOW_AUDIT_HOME`) and the value as `<redacted>`. Step 5 renames these variables and keeps reading the old names during the transition. `CLAUDE_CODE_EFFORT_LEVEL`, `CLAUDE_CODE_SUBAGENT_MODEL*` and similar are not config inputs; they are observed-only and show up in `observed_*`.

**CI readiness (finding 5; replaces "absent produces a warning").**
- Readiness requires every check in the union of declared and GitHub-required checks to be present and successful on the current PR head. A missing, pending, failed or inaccessible check blocks readiness.
- A check that GitHub requires but the config does not declare still blocks, plus a drift warning.
- Warnings only:
  - a declared check that is not in GitHub's required set;
  - a required set that cannot be read, recorded as "required set not observed". Declared checks are still enforced in that case.

**Audit provenance (findings 4 and 9; replaces the earlier text).**
- `config-resolution` contains:
  - `schema_version`, `project.id`, `repository.slug`, and the sources (layer, path label, `sha256-utf8-lf-v1` hash);
  - the shared-defaults version and safe effective settings;
  - `applied_overrides[]` entries of the form `{layer, pointer, value or "<redacted>", source, evidence}`.
- The model and effort fields reuse the existing `agent-audit.mjs` meanings:
  - **`configured_*`** is the resolved project and shared value *before* any task override. This matches today's source, agent frontmatter (`:73`). After migration, frontmatter or the plugin is generated from the same resolved project value, so the meaning is unchanged.
  - **`requested_*`** is what the dispatch actually sent (`:99-100`).
  - **`observed_*`** comes from telemetry or hooks (`:101,114,116`), and is null when unknown.
- A task profile change is an `applied_overrides` entry and normally also appears in `requested_*`. It never changes what `configured_*` or `requested_*` mean. Historical records are not rewritten.
- **Identity (finding 9).** From step 5, task identity is the pair (`project.id`, task ID). Historical task IDs and paths are never renamed.
- **Changing `tasks.root`.** Moving `tasks.root` while task records exist is unsupported in v1. Resuming or recording against a record outside the configured `tasks.root` fails with a diagnostic: "record is outside tasks.root; changing tasks.root with existing records is unsupported in v1".

### Mapping table: changed and added rows

| Assumption | Source | Destination |
|---|---|---|
| Refuse `main`, `master` and the origin HEAD default branch | `start-task.mjs:84-86` | **Shared rule** that cannot be removed, combined with `default_branch` and `protected_branches`. Dayflow: `protected_branches: []`. |
| Delivery by pull request; local commit only on an explicit narrower request | `start-task.mjs:157`; `CLAUDE_WORKFLOW.md:243-244` | Shared default plus task-only `delivery_mode` narrowing. No project field. |
| One check runner per stable snapshot | `.claude/skills/dayflow-test/SKILL.md:8`; `WORKFLOW_EXECUTION.md:103` | Shared rule, not configurable. `exclusive_group` additionally serializes Gradle. |
| Required workflow entrypoints checked on the base (`dayflow-*` skill and agent, launcher, two docs) | `start-task.mjs:122-131` | Shared package manifest in steps 5–6. The project config file joins the required set only once it is active. Not a project field. |
| Required CI names | `docs/CI.md:69-71` (not the `workflow-tools.yml:20` matrix template) | `ci.required_checks`: exactly `Android checks`, `Workflow tooling checks (Linux)`, `Workflow tooling checks (Windows)` |
| `DAYFLOW_AUDIT_HOME` / `DAYFLOW_COLLECTOR_HOME` | `agent-audit.mjs:325`; `collector.mjs:905-908` | Machine-local inputs with the precedence above, recorded as `<redacted>` |
| `CLAUDE_CODE_EFFORT_LEVEL`, forced subagent model | `CLAUDE_WORKFLOW.md:171-173` | Observed-only (`observed_*`). Not a config layer. |
| `configured_*` / `requested_*` / `observed_*` fields | `agent-audit.mjs:73,80,99-101,114-116` | Provenance meanings as defined above, unchanged |

### §4 acceptance criteria: replaced or added

- **AC1** Worked examples add:
  - (h) a task sets `verification.rules: []`, which is an error (the task layer cannot set it);
  - (i) the project sets `max_active_agents: 2` and the task sets 3, which is an error naming both pointers and layers;
  - (j) a conflict: launched as `--workflow bug --branch feat/x`, or a later instruction to switch branch. Each is an error with the cited message, and the second says "start a new task";
  - (k) `DAYFLOW_AUDIT_HOME` set alongside the machine-local file: the environment variable wins and is recorded `<redacted>`.

  The field catalogue has a "task combine" column, and the contract has an "execution model" section.
- **AC3** The Dayflow example has no `delivery` field, has `protected_branches: []`, and lists `ci.required_checks` exactly as in `docs/CI.md:69-71`.
- **AC5** The validation cases also cover:
  - argv rendering: an element with `*` and a space (one literal argument in both shells); an empty argument; a `"` or `%` argument to a `.bat` target; CR or LF;
  - every cross-field rule;
  - each field the task cannot set; a task launch-argument source for model or effort; a task cap above the lower layer;
  - a change to a fixed task field;
  - environment variable vs file precedence;
  - a record outside `tasks.root`;
  - a command ID beginning with `$`.
- **AC7** `git diff` shows no edits to earlier task audits, **except** the three files listed in `evidence/001-step2-closeout-import.md`. Those files must still match its "after" hashes, unless a reviewed change is recorded.
- **AC11 (new)** The contract states that configuration grants no permissions, that commands run only through the permission-checked agent shell tool, and that any step 8 derivation is a separate reviewed change.
- **AC12 (new, scratch only)** Every schema position uses only a listed 2020-12 keyword that the schema actually uses. Any other keyword fails the check.

### §6 changes

- Step 1 join: the catalogue is frozen with the changes above. The Q1 answer is incorporated.
- Step 2 (W-impl): no change in ownership. Adds the execution-model, conflict, combine-rule and identity sections, and examples (h) to (k).
- Step 3 (W-test): no change in ownership. The scratch checks add the keyword allowlist and the ID pattern. These checks live only in ignored `.dayflow/`, with the exact commands and outputs recorded in evidence, and are not committed (D-04 finding 11).
- Step 4 (docs updater, read-only draft): must keep the step 2 closeout text already in `docs/WORKFLOW_PLATFORM_ROADMAP.md` and `docs/AGENT_AUDIT.md`. Its patch may only add the step 3 status, the F-01 evidence note and the contract reference. F-02 to F-05 stay untouched.
- Join conditions are unchanged. If the test writer's cases disagree with the implementer's files, the disagreement goes back to the file's owner.

### Superseded routine decision

"Machine-local cannot change commands; environment variables are observed environment" is replaced. Machine-local still cannot change commands. `DAYFLOW_*` variables are machine-local inputs with the precedence above, and only `CLAUDE_CODE_*` runtime overrides are observed-only.

**Disputed findings:** none.
