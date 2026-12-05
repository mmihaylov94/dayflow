Design the reusable project configuration contract for our shared Claude workflows (roadmap step 3).

Save this full brief verbatim in the task audit, in addition to the message that references it. Start in this fresh Claude conversation and follow the current repository-local task workflow. Use the normal launcher with --no-launch to create a new feature branch from origin/main; no branch reuse is requested. Preserve the full audit, configured role profiles, independent plan critique and implementation review. Reuse agents within this task, run independent work in parallel, and use compact handoffs and the existing critique/repair limits.

First incorporate the prepared step 2 closeout AFTER task initialization. Read .dayflow/step2-closeout-handoff.json in the primary Dayflow checkout. It lists exactly three prepared documents under .dayflow/step2-closeout, their original hashes and their prepared hashes. Bring those changes into your task branch; compare against current files and preserve any newer changes. Do not copy the whole working tree or its Git metadata. Include the closeout in this task's reviewed PR. If the handoff is missing, report that instead of inventing or discarding its decisions.

Goal: design a small, versioned configuration contract that lets the same workflows serve Dayflow and other repositories. Deliver a concrete, reviewable specification and illustrative configurations. This task does not wire a new configuration loader into the running workflows.

Read the current guidance and relevant parts of WORKFLOW_PLATFORM_ROADMAP, CLAUDE_WORKFLOW, WORKFLOW_EXECUTION, WORKFLOW_AUDIT_RECORDS and AGENT_AUDIT. Inspect current launchers, profiles, checks and paths as needed. Reuse their established behavior; avoid broad historical-audit discovery or unrelated app design documents.

The contract must define:
- Stable project identity, repository identity, default branch, task/audit locations, and branch/new-task/resume policies.
- Build, test and quality-check commands, working directories, platform-specific choices, scoped verification, required CI names and manual acceptance requirements. CI declarations describe expected checks; GitHub remains authoritative for merge rules.
- Documentation paths and when each applies, agent model/effort profiles, and concurrency limits.
- The boundary between shared workflow defaults, committed project settings, machine-local installation/settings/credentials and explicit task overrides. Specify precedence, merge/replacement rules, allowed overrides, path resolution and secret handling. Configuration must not silently expand permissions or bypass required gates.
- Schema versioning, required/optional fields, types, defaults, unknown fields, invalid values, incompatible versions and actionable diagnostics. Define command quoting/execution semantics for Windows and Linux without executing example commands.
- What resolved configuration and provenance should enter the audit: version, applicable overrides and safe effective settings, with configured/requested/observed model values kept distinct. Preserve unknown measurements and historical task identities.

Deliver:
1. A concise contract in docs/WORKFLOW_CONFIG_CONTRACT.md, with a field catalogue, explicit decisions and worked precedence examples. Choose and justify the simplest suitable file format. Record material alternatives and critique dispositions without speculative extension systems.
2. Clearly labelled, inactive examples for Dayflow and one small hypothetical non-Android project. Derive Dayflow's values from the repository. Mark hypothetical commands as illustrative, not verified support. Add a machine-readable schema if appropriate to the chosen format; keep examples outside active runtime configuration.
3. Validation cases covering valid examples, invalid/missing fields, conflicting overrides, platform/path behavior and version mismatch. The test writer should validate the design/examples and identify implementation acceptance tests; do not add production code or artificial tests merely to fill a workflow stage.
4. A mapping from current Dayflow assumptions to proposed configuration fields and a short implementation/migration sequence for roadmap steps 4–5. Keep existing audits intact and distinguish designed behavior from delivered functionality.
5. Updated roadmap status and task audit. Step 2 follow-ups F-02 through F-05 remain assigned to packaging/support work. Use this real feature run for F-01; record observed planning/critique/reuse/verification behavior and provisional token/timing evidence without claiming controlled savings. Leave owner acceptance of the run explicit.

Keep the scope to the contract, examples, validation evidence and documentation. Do not create the separate repository, refactor runtime tooling, change the app, install/update the collector, change global settings, build packages or add PostgreSQL. Ask only material clarification questions; record routine choices as agent decisions. Use existing telemetry and report capture gaps honestly.

Complete the full task workflow. Verify the actual document/example changes, obtain independent review, commit and push the feature branch, and open a PR to main. All three required CI checks must pass for the final head before marking ready. Do not merge. Finish with the PR link, key contract decisions, validation results, audit location and remaining owner decisions.
