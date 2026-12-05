<!-- Coordinator note: actual planner report (runtime ID a1e9dc4d7f862fdcc), saved from the task notification. The harness HTML-escaped "<", ">" and "&" in transit (e.g. &lt;remote&gt;); those escapes are decoded below. No other text was changed. Reported usage: 86346 subagent tokens, 30 tool uses, 291772 ms. -->

**Outcome:** Draft plan is complete. It covers every "must define" and "Deliver" item in the brief. There is one material question (Q1). Nothing was written or executed.

## 1. Goal and exclusions

**Goal (confirmed, from `docs/tasks/2026-12-05-reusable-config-contract/prompts/001-brief.md`).** Design a small, versioned project configuration contract so the shared workflows can serve Dayflow and other repositories. The deliverables are:
- the contract document;
- a schema;
- two inactive examples;
- validation cases and acceptance tests for the later implementation;
- a mapping of current Dayflow assumptions, with a step 4–5 migration sequence;
- a roadmap update and F-01 evidence.

**Excluded (confirmed):**
- No loader wired into the running workflows, no runtime tooling refactor, no app change.
- No new repository, no collector install or update, no global settings change, no packages or dependencies, no PostgreSQL.
- F-02 to F-05 stay with packaging/support.
- No production code, and no tests added just to fill a stage.

**Scope guard:** no edits under `tools/`, `.claude/`, `.github/` or `apps/`, and no `package.json`. Existing `docs/tasks/*` audits are not touched. The step 2 closeout text already in the working tree is treated as current.

## 2. Current behavior: Dayflow assumptions with file references

| Assumption | Source | Proposed destination |
|---|---|---|
| Task root `docs/tasks`, ID `YYYY-MM-DD-slug` (UTC, slug at most 60 characters) | `tools/workflow/start-task.mjs:43,58,69`; `task-record.mjs:60`; `agent-audit.mjs:209` | `tasks.root` (project). The ID format is a shared rule. |
| Fingerprint excludes `docs/tasks/` | `fingerprint.mjs:17,42` | Derive from `tasks.root` in step 5 |
| Default branch `main`, base `origin/main`; refuses main, master and the origin default branch | `start-task.mjs:84,117`; `.claude/skills/dayflow-commit/SKILL.md:52`; both workflows' `branches: [main]` | `repository.default_branch`, `repository.remote`, `repository.protected_branches`, `tasks.new_task.base` |
| Branch prefixes `feat/` and `bug/`; bug work must use `bug/` | `start-task.mjs:59,63` | `tasks.branch_prefixes` |
| Clean tree, fetch, fast-forward only, no tracking, no stash; resume by record with the branch fixed | `start-task.mjs:66,81,137-146`; `docs/CLAUDE_WORKFLOW.md:65-69,93-96` | Shared rules that cannot be overridden |
| Delivery by pull request | `start-task.mjs:157` | `delivery.mode` (narrowing only) |
| Ignored scratch directory `.dayflow/` | `.gitignore:9`; `agent-audit.mjs:13`; `docs/WORKFLOW_AUDIT_RECORDS.md:8` | `tasks.scratch_dir` |
| Android commands run from `apps/mobile` (`gradlew build`, host tests, `checkSharedSources`, `assembleDebug`, `installDebug`), with Windows `.bat` and Linux `./gradlew` variants | `README.md:78-90`; `.github/workflows/android-ci.yml:25,57`; `.claude/skills/dayflow-test/SKILL.md:26-33` | `commands.*` with platform variants |
| Gradle must not run concurrently in one checkout | `dayflow-test/SKILL.md:39` | `commands.*.exclusive_group` |
| Tooling checks: `node --test …`, `node tools/workflow/validate.mjs` from the repository root | `.github/workflows/workflow-tools.yml:58,61` | `commands.*` |
| Map from change type to minimum check | `dayflow-test/SKILL.md:17-24` | `verification.rules` |
| Three required CI check names | `android-ci.yml:19`; `workflow-tools.yml:20`; `docs/CI.md:64-79` | `ci.required_checks` (declared expectation; GitHub is authoritative) |
| UI work needs device/emulator review | `.claude/skills/dayflow-ui-review/SKILL.md`; `AGENTS.md:26` | `manual_acceptance[]` |
| Which docs apply when (specs always; DESIGN.md for UI only; workflow docs for tooling work) | `AGENTS.md:5-7,24`; `docs/WORKFLOW_EXECUTION.md:60-72` | `docs[]` |
| Seven role model/effort profiles and maxTurns; planner, critic and reviewer are read-only | `validate.mjs:10-15,43-44`; `.claude/agents/*.md` frontmatter | `agents.profiles` (project). Tool sets stay shared and not configurable. |
| At most 3 active agents, 2 implementers | `docs/WORKFLOW_EXECUTION.md:76` | `concurrency` (shared caps) |
| One critique pass, at most two repair rounds | `docs/CLAUDE_WORKFLOW.md:115-117` | Shared rules, not configurable in v1 |
| Launcher uses `claude.exe` on Windows, `claude` elsewhere; auto-memory disabled; slash commands `/dayflow-*` | `start-task.mjs:30-36` | Shared runtime. The `dayflow-` names are a step 5 rename, not a field. |
| `DAYFLOW_AUDIT_HOME`, `DAYFLOW_COLLECTOR_HOME`, `%LOCALAPPDATA%\Dayflow\…`, port 4320, `~/.claude/settings.json`, scheduled task name | `docs/AGENT_AUDIT.md:66-80`; `audit-store.mjs:45`; `collector.mjs:856-908` | Machine-local layer, outside project config. Stays tied to F-03 and F-05; not implemented here. |
| Hooks and settings pinned with no permission expansion | `.claude/settings.json`; `validate.mjs:59-78` | Remains Claude settings (steps 6 and 8). The config has no permission fields. |
| Node 22 | `workflow-tools.yml:53`; `CLAUDE_WORKFLOW.md:33` | Prerequisite documented in `docs[]` or README; not a resolved field |

No config file or loader exists today. All of these values are hardcoded.

## 3. Settled interface for parallel work (agent design choices; the critic may challenge them)

**Format: JSON (`schema_version: 1`), with a JSON Schema 2020-12 file.**
- Why: Node 22 parses it with `JSON.parse` and no dependency, and the repository's existing machine data is already JSON (`task.json`, `records/*.json`, Claude settings).
- Alternatives to record and reject: YAML and TOML need a parser dependency; JSONC is non-standard for `JSON.parse`; a JS module is executable config; env-only config cannot express structure.
- JSON has no comments. Instead, the reserved key `$comment` (any string) is allowed at any object level and ignored. `$schema` is optional at the top level.

**Project file catalogue.** Unknown keys are errors at every level.
- `schema_version` (integer, required, const 1).
- `project`: `id` (required, `^[a-z0-9]+(-[a-z0-9]+)*$`, stable, never reused) and `name` (required).
- `repository`:
  - `host` (enum `["github"]`), `slug` (`owner/name`) and `default_branch` are required;
  - `remote` defaults to `"origin"`;
  - `protected_branches` defaults to `[]` and is added to the default branch.
- `tasks`:
  - `root` (required, repository-relative);
  - `scratch_dir` (optional, must be git-ignored);
  - `branch_prefixes` `{feature, bug}`, defaulting to `feat/` and `bug/`;
  - `new_task.base`, defaulting to `<remote>/<default_branch>`.
- `delivery`: `mode` (`"pull-request"` by default, or `"local-commit"`). There is no merge option anywhere.
- `commands`: a map from ID to:
  - `argv` (non-empty array of strings) and `cwd` (repository-relative, default `.`);
  - optional `platforms.windows` and `platforms.linux` (`{argv?, cwd?}`);
  - optional `exclusive_group`, `extra_args` (boolean, default false) and `description`.
- `verification.rules[]`: `{id, applies_when (text), commands: [command ids]}`. An empty list means review only. No glob matching in v1.
- `ci.required_checks`: unique, non-empty, exact names.
- `manual_acceptance[]`: `{id, applies_when, requirement, procedure? (repository-relative doc path), blocks_ready (default true)}`.
- `docs[]`: `{path, when}`, where `when` is `"always"` or a condition string.
- `agents.profiles`: for the fixed seven roles, `{model, effort, max_turns}`. `effort` is an enum of Claude's documented levels; the implementer must cite the source.
- `concurrency`: `{max_active_agents 1..3 (default 3), max_implementers 1..2 (default 2)}`.

**Layers, highest precedence first.** Each field lists the layers allowed to set it. A disallowed layer is an error, never silently ignored.
1. **Explicit task override.** Comes from launcher arguments or an explicit user instruction and is recorded in the audit. It may set branch, base, workflow, delivery narrowing, concurrency lowering and additional verification commands. Profiles depend on Q1.
2. **Machine-local.** An untracked user-level file with absolute native paths only (audit data directory, Claude executable). It cannot change project policy, commands, CI or gates.
3. **Project.** The committed file.
4. **Shared defaults.** Part of the workflow package, with caps and gates that cannot be overridden.

**Merge rules:** scalars replace, objects merge per key, arrays replace as a whole, and `null` is invalid (no deletion marker).

**Paths:**
- Project paths are repository-relative with POSIX `/` separators, resolved against the worktree root.
- Rejected: absolute paths, drive letters, backslashes, `..`, empty strings, and paths outside the repository after resolution. This is the same intent as `safePath` in `fingerprint.mjs:14`.
- Machine-local paths must be absolute; `~` is rejected and never expanded.

**Commands:**
- Run as argv without a shell, the same way as `execFileSync` in `start-task.mjs:12`.
- A platform variant replaces the base form for that platform. An unsupported platform with no base form is a diagnostic error.
- Windows `.bat`/`.cmd` files need `cmd.exe /d /s /c`, because Node refuses to spawn them with `shell:false`. Arguments containing `% ! ^ & | < > "`, CR or LF are rejected; quoting otherwise follows the documented rules.
- `extra_args` permits appending separate argv elements, never a parsed string.
- Example commands are never executed.

**Versioning and diagnostics:**
- `schema_version` that is missing, not an integer, or not supported is refused, with no migration guessing.
- Diagnostics: all errors are collected as `<file>:<json-pointer>: <problem>; expected <x>; fix <y>`. They never echo machine-local values or anything secret-shaped, and no partial configuration is used.

**Secrets and gates:**
- No field accepts credentials. Command strings that look like credentials produce a warning, which is a documented limit.
- The config cannot add permissions, allowlist commands, disable critique, review, CI or manual acceptance, or enable merging.
- Readiness requires the declared checks plus GitHub's required checks. A declared check absent from GitHub produces a warning.

**Audit provenance (designed for step 5):**
- A `config-resolution` evidence file containing:
  - the schema version;
  - sources with layer, path label and a `sha256-utf8-lf-v1` hash;
  - the shared-defaults version;
  - applied overrides `{layer, pointer, safe value or "<redacted>"}`;
  - the safe effective settings;
  - per role, `configured` / `requested` / `observed` model and effort, with `observed` set to null when unknown.
- Historical tasks without this file stay valid and are reported as "not recorded"; there is no backfill. `task.json` is not changed in this task.

## 4. Acceptance criteria (testable; V1_SPEC does not apply because this is tooling-only)

- **AC1** `docs/WORKFLOW_CONFIG_CONTRACT.md`:
  - opens with a "Design only, not implemented" status line;
  - contains: format decision and alternatives; layer and precedence table; field catalogue (name, type, required, default, allowed layers, merge rule); command semantics for Windows and Linux; versioning and diagnostics; secrets and permission or gate invariants; audit provenance; at least 6 worked precedence examples; a critique-dispositions section.
  - The worked examples are: default resolution; task lowers implementers; task asks for more than 3 agents; machine-local tries to set `ci.required_checks` (error); machine-local audit directory (redacted); env-forced subagent model (configured, requested and observed shown separately); task `--branch` reuse.
- **AC2** The schema parses with `JSON.parse`. Every object sets `additionalProperties:false` (with `$comment` allowed). `schema_version` is const 1. Its field set equals the catalogue in both directions.
- **AC3** Both examples parse and pass the structural cross-check.
  - Every Dayflow value traces to a row in the mapping table.
  - The hypothetical example's commands are labelled illustrative.
  - Neither contains secrets or absolute machine paths, and both are labelled inactive by path, filename and `$comment`.
- **AC4** The examples are outside active configuration: not under `.claude/`, not at the designed active path, and no tool references them (a grep of `tools/` and `.claude/` finds nothing).
- **AC5** The validation cases cover:
  - valid cases: both examples;
  - schema errors: missing required field, wrong type, unknown key, bad enum;
  - override errors: conflicting overrides, disallowed-layer override;
  - path errors: absolute, `..`, backslash, drive letter;
  - platform cases: missing platform variant, Windows `.bat` argument with a metacharacter;
  - version cases: newer, older, missing and string `schema_version`;
  - a credential-shaped value.

  Each case gives the input fragment, expected outcome and required diagnostic content, and is marked executed or documented. The cases end with a list of acceptance tests for the step 5 implementation.
- **AC6** The mapping table covers every row in section 2, with file references.
- **AC7** The steps 4–5 sequence separates designed from delivered behavior, and `git diff` shows no edits to earlier task audits.
- **AC8** Roadmap: step 3 is marked "contract designed; not implemented"; the contract is added to the references as design; F-01 has evidence noted with owner acceptance pending; F-02 to F-05 are unchanged.
- **AC9** No changes under `tools/`, `.claude/`, `.github/` or `apps/`, and no new dependency.
- **AC10** The task audit records the F-01 observations: planner and critic calls, reuse, dispositions, independent review, verification and provisional tokens, with no savings claim.

## 5. Material question

**Q1. Can an explicit task instruction go above the shared limits (more than 3 active agents or 2 implementers) or change role model/effort profiles?**
- **Recommendation:** tasks may only narrow (lower concurrency, local-commit delivery, more checks). A profile change is allowed only on an explicit user instruction and is recorded as a requested override. Raising the caps or removing a gate is not a task-level setting in v1; it needs a reviewed change to the shared defaults.
- **Consequence:** `AGENTS.md:5` ("the latest explicit direction takes precedence") then works through a recorded rule change, not a silent per-task override. The alternative, allowing user-instructed raises as recorded overrides, is more flexible but could exceed the runtime's limits and weakens comparability between runs.

## 6. Steps, ownership and joins

1. **Coordinator:** record the Q1 answer, finalize the plan and run the critique. *Join:* the catalogue in section 3 is frozen.
2. **Implementer (W-impl)**, run in parallel with step 3. Owns:
   - `docs/WORKFLOW_CONFIG_CONTRACT.md`
   - `docs/workflow-config/project-config.v1.schema.json`
   - `docs/workflow-config/examples/dayflow.example.json`
   - `docs/workflow-config/examples/hypothetical-notes-cli.example.json`
   - The hypothetical project is a Python CLI with default branch `trunk`, task root `.workflow/tasks`, Linux and Windows `pytest`/`ruff` commands marked illustrative, and no manual acceptance.
   - The implementer adds the critique-dispositions section and the mapping and migration sections in the contract.
3. **Test writer (W-test).** Owns `docs/workflow-config/VALIDATION_CASES.md`.
   - Drafts cases from the frozen catalogue.
   - After the implementer finishes, validates the integrated files: runs the parse and structural checks and fact-checks Dayflow values against the section 2 references.
   - Scratch scripts live only in the ignored `.dayflow/`, with the exact command and output recorded in evidence. Nothing executable goes under `docs/tasks/`.
   - *Join:* the two writers' results are reconciled, and mismatches go back to the original owner.
4. **Stable snapshot:** checks, independent code review and a read-only docs updater draft run in parallel. The draft covers the roadmap step 3, F-01 and references, plus one README docs link.
5. **Coordinator** applies the reviewed prose patch to `docs/WORKFLOW_PLATFORM_ROADMAP.md` and `README.md`, then writes the audit and F-01 evidence, then delivers.

**Steps 4–5 migration sequence (goes into the contract):**
- **Step 4:** the schema and contract move to the new repository as the authoritative source; Dayflow keeps its example and audits.
- **Step 5:**
  - (a) A strict loader and validator, built from VALIDATION_CASES, running on Linux and Windows CI.
  - (b) Replace hardcoded consumers one at a time, in order: launcher, task recorder, fingerprint root, validator profiles, test and CI skills. Existing `workflow.test.mjs` must pass unchanged, and the resolved Dayflow config must equal today's constants.
  - (c) Activate Dayflow's file at the final path, chosen alongside the package name, only once it is consumed.
  - (d) Add `config-resolution` audit evidence.
  - (e) Rename the shared `dayflow-*` names and `DAYFLOW_*` variables, reading the old names during transition.
  - (f) A real second project waits for step 10.

## 7. Verification, risks and rollback

**Verification route** (one route, prose plus inert JSON):
- `JSON.parse` of the schema and both examples.
- Structural cross-check of each example against the schema: required keys, unknown keys, enums, const version, paths.
- Fact and link review of the Dayflow mapping.
- A grep confirming nothing references the examples.

**Executable vs documented:** full JSON Schema conformance and all invalid or override cases stay documented. Running them needs a validator dependency (excluded) or a hand-written loader (which is step 5's job). No local Node suite or Android build is needed, because no tooling or app files change; the three required CI checks on the PR head cover regressions. No device check.

**Risks:**
- Readers may take the design as delivered support. Mitigation: status labels and the designed-vs-delivered split.
- Schema and doc may drift apart. Mitigation: the two-way catalogue check in AC2.
- The Windows `.bat` semantics are unverified until step 5. Mitigation: mark them as design and as a named acceptance test.
- Over-design. Mitigation: no globs, extension system or permission fields.

**Rollback:** a documentation-only revert with no runtime effect.

## Routine choices I made (agent decisions, open to critique)

- JSON with a `$comment` annotation key.
- Examples live under `docs/workflow-config/examples/` with an `.example.json` suffix.
- The final active filename is deferred to step 4. Until then the contract is path-agnostic, with `.workflow/config.json` as a placeholder.
- No committed parse test. This risks drift until step 5, but avoids a de facto partial loader.
- The machine-local layer cannot change commands, and environment variables are recorded as observed environment, not as a config layer.
- GitHub is the only `repository.host`.
- Platform keys are `windows` and `linux` only.
- The hypothetical project is a Python CLI and does not name DueNote.
- `task.json` is unchanged in this task.
