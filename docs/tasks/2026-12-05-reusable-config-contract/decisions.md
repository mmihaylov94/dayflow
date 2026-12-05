# Decisions

Times are coordinator recording times.

## D-01 (user, 2026-12-05T06:34:43.659Z) Task overrides narrow only
Per clarifications Q1: task overrides may lower concurrency, narrow delivery to local commit and add checks; role profile changes only on explicit user instruction, recorded as requested overrides; raising caps or removing gates requires a reviewed shared-defaults change.

## D-02 (coordinator, 2026-12-05T06:34:43.659Z) Draft 001 is the final plan
The user's answer equals the draft's recommendation and no facts changed, so no unchanged finalization pass was dispatched (WORKFLOW_EXECUTION.md, unchanged-plan shortcut). Final plan reference: plans/001-draft.md → agents/001-planner-result.md. Independent critique still applies.

## D-03 (agent choices, planner D001) Routine design choices
JSON + JSON Schema 2020-12; `$comment` annotation key; examples under docs/workflow-config/examples/ with .example.json suffix; active filename deferred to step 4 (placeholder only); no committed parse test; machine-local layer cannot change commands; env vars recorded as observed environment, not a config layer; GitHub only host; windows/linux platform keys; hypothetical Python CLI not naming a real project; task.json unchanged. Open to critique (see agents/001-planner-result.md, "Routine choices").

## D-04 (coordinator, 2026-12-05T06:40:14.973Z) Critique dispositions (reviews/001-plan.md)
- F1 blocker (task overrides not constrained to narrowing): **accept**. Required by user answer Q1 and the brief's no-gate-bypass rule. Planner to add a per-field task-combine rule (caps ≤ resolved lower value; additive extra verification of existing command IDs; task cannot set rules/required checks/manual acceptance/docs; model/effort only from explicit user instruction, recorded as override) and two worked error examples.
- F2 major (executor/quoting model undefined): **accept**. Verified dayflow-test runs commands as shell lines via agent tools; contract must state commands run through the permission-checked agent shell tool (or a runner invoked through it), define PowerShell and POSIX rendering of argv, and state configuration grants no permission (step 8 derivation is a separate reviewed change). Add a validation case for an argv element containing `*` and a space.
- F3 major (conflicting overrides undefined): **accept**. Define post-merge cross-field conflicts (error naming both pointers/layers) and task-layer fixed-at-launch fields; add a worked example.
- F4 major (configured/requested/observed not tied to existing fields): **accept**. Verified tools/workflow/agent-audit.mjs:73,80,99,101 (configured from agent frontmatter, requested from dispatch input, observed from telemetry). Contract must reuse those meanings; task profile changes are applied_overrides entries.
- F5 minor (CI readiness wording, matrix template name): **accept**. Missing/unsuccessful declared or GitHub-required check blocks; warnings only for declared-not-required or unreadable rule set; Dayflow example uses exact names from docs/CI.md.
- F6 minor (project-level local-commit): **accept**. Delivery narrowing becomes task-only from an explicit request; project file has no delivery mode field (or only pull-request).
- F7 minor (AC7 vs closeout import): **accept**. Exempt the three files in evidence/001-step2-closeout-import.md; docs updater preserves closeout text.
- F8 minor (env var vs machine-local file precedence): **accept**. State precedence; CLAUDE_CODE_* overrides observed-only.
- F9 minor (task identity across projects, tasks.root change): **accept**. Provenance includes project.id and repository.slug; identity (project.id, task ID); historical IDs unchanged; tasks.root change with existing records unsupported in v1 with a diagnostic.
- F10 minor (mapping gaps): **accept**. Add one-check-runner, workflow entrypoint list, and master rule (declare shared or Dayflow protected_branches).
- F11 optional (schema keyword allowlist, command ID pattern): **accept** as a scratch validation step and a command-ID pattern; no committed test.

## D-05 (coordinator, 2026-12-05T07:06:16.738Z) Join reconciliation of test-writer findings (agents/006-test-writer-result.md)
This is implementation-join reconciliation (plan §6 join: mismatches return to the owner), not a verification repair round; the two-round repair limit starts at the stable verification wave. All 13 design-gap findings are accepted and routed to the implementer (D007). Coordinator choices given to resolve open points, chosen for the simplest gate-preserving behaviour:
- F1: v1 supported platforms are windows and linux; another OS is refused at load with a diagnostic. A command whose resolved form for the current platform lacks argv is a load-time error.
- F8: no clamping. A merged max_implementers above max_active_agents is an error naming both pointers/layers (nothing silently wins).
- F10: remove manual_acceptance[].blocks_ready; every declared manual acceptance entry blocks readiness (no advisory knob in v1). Catalogue/schema change is confined to deleting that optional field.
- F11: a missing docs[].path or procedure file is a load-time error.
- F12: config-resolution recorded at initialization; on resume the configuration is re-resolved and, if any source hash changed, a new immutable resolution record is appended with a diagnostic; fixed task fields still cannot change.
- F13: an unsupported/missing schema_version is the only diagnostic reported; otherwise all errors are collected in document order.
- F2–F7, F9: implementer's choice within the frozen interface, stated in the contract.

## D-06 (coordinator, 2026-12-05T07:22:48.671Z) Code review 001 dispositions (reviews/001-code.md) — repair round 1
- R1 major (unreadable required set downgraded to a warning): **accept**. Verified against .claude/skills/dayflow-ci/SKILL.md (unverified required status leaves draft). Unreadable required set blocks readiness; "no CI configured" only when access establishes it. **Supersedes D-04 F5's warning wording** for the unreadable case; the declared-not-required drift warning stays. Q-05/S-05 updated by the test writer.
- R2 major (PowerShell continues after failed Set-Location; cwd existence unchecked): **accept**. Add -ErrorAction Stop; load-time check that every resolved cwd exists as a directory; add a missing-cwd case and AT coverage.
- R3 minor (missing evidence/004 file): **accept**. Coordinator write had failed silently; file written after D009 with a recording note and recorded in the result checkpoint. Fingerprint compare against evidence/002-content.json showed unchanged content.
- R4 minor (origin hardcoded): **accept** — use <repository.remote>.
- R5 minor (redaction of credential-shaped values in audit records): **accept**.
- R6 minor (launch-argument evidence): **accept** — step 5 records raw launch arguments (§13); state today's limit; user-instruction evidence may be a prompt or clarification record.
- R7 optional (Dayflow docs[] misses WORKFLOW_AUDIT_RECORDS.md, AGENT_AUDIT.md): **accept** (AGENTS.md requires them for full workflow tasks).
- R8, R9, R10 nits: **accept** (cheap accuracy fixes). R10 case-file parts go to the test writer.
- R11 optional (JSON rationale omits duplicate-key scanner cost): **accept** — one sentence.
Ownership: implementer D011 (contract, schema, examples); then test writer D012 (VALIDATION_CASES + rerun on stable content). Serialized because the rerun must follow the implementer's edits. Docs patch D010 applied by the coordinator in parallel (roadmap/README, disjoint files).

## D-07 (coordinator, 2026-12-05T07:23:44.302Z) Docs patch D010 applied verbatim
After the G8 wave joined, the coordinator mechanically applied the docs updater's exact hunks A–D to docs/WORKFLOW_PLATFORM_ROADMAP.md and its README row (agents/010-docs-result.md); no wording changed. Step 2 closeout text and F-02..F-05 untouched. AGENTS.md/CLAUDE.md: no change (design only, no behaviour change). The applied prose is included in reviewer D013's targeted re-review rather than another docs pass.

## D-08 (coordinator, 2026-12-05T07:30:07.906Z) Code review 002 dispositions — review gate closed after one repair round
- N1 nit (drift-warning sentence wording, contract §9): **defer**. Optional; the blocking rules in the same paragraph are unambiguous. Fixing would change the reviewed, checked snapshot and require another check/review pass for a wording-only nit. Recorded as an owner-visible follow-up for step 5 contract maintenance.
- N2 nit (branch refusal omits `HEAD`, which start-task.mjs:53 refuses): **defer** to the step 5 loader work, for the same reason; the current launcher keeps refusing HEAD, and step 5's acceptance criterion that the resolved Dayflow configuration reproduce today's launcher behaviour (contract §13) would expose the omission. Listed as an open item in delivery.
- Repair rounds used: 1 of 2.

## D-09 (Codex, 2026-12-05T07:53:23.310Z) PR review follow-up

Accept the follow-up findings on all-applicable CI readiness, required-but-undeclared outcomes, case-insensitive HEAD refusal, and F-01 summary accuracy. Apply [correction evidence 010](evidence/010-review-corrections.md). This supersedes D-08's N1/N2 deferral; both are resolved. Preserve original evidence and append the F-01 correction rather than rewriting the historical report. F-01 owner acceptance and the step 4 filename remain pending. Direct Codex work; no Claude agent dispatches or additional captured metrics are claimed.

## D-10 (owner, recorded by Codex 2026-12-05T08:50:36.158Z) F-01 accepted

The owner explicitly accepted F-01; see [prompt 003](prompts/003.md) and [acceptance evidence 012](evidence/012-owner-acceptance.md). This closes the owner-acceptance item left open in D-09. Preserve the corrected observations and their limits. Proceed to step 4 naming and extraction preparation; repository name, visibility and config filename remain undecided.

## D-11 (owner direction, recorded by Codex 2026-12-05T09:46:19.431Z) Kordrun and private packaging

Use `kordrun` as the repository/package name and `kordrun.config.json` as the project configuration filename. The owner wants private packaging, with no public distribution. See [prompt 004](prompts/004.md) and [decision evidence 013](evidence/013-kordrun-decision.md). This closes the filename decision; it does not implement the loader.

## D-12 (owner, 2026-12-05) Public Kordrun source

The owner authorized public GitHub visibility in [prompt 005](prompts/005.md), superseding D-11's private-repository choice. The npm package remains local and unpublished. Kordrun is now PUBLIC; active ruleset 28811356 requires both tooling checks and a PR with no bypass actors. See [Kordrun PR #1](https://github.com/mmihaylov94/kordrun/pull/1) for the documentation/audit follow-up. Earlier private-creation evidence remains historical.
