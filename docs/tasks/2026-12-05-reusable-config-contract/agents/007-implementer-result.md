<!-- Coordinator note: actual implementer report for resume D007 (runtime ID a53795d9dcfc66568), saved from the task notification. The harness HTML-escaped "<" and ">" in transit; decoded below. No other text was changed. Reported usage (cumulative for the agent): 128687 subagent tokens, 28 tool uses, 157538 ms. -->

All 13 findings now have a concrete rule in the contract, applying the D-05 choices exactly. The only schema change is deleting `manual_acceptance[].blocks_ready`.

**Changed files:**
- `c:\Users\mmiha\Programming\Dayflow\docs\WORKFLOW_CONFIG_CONTRACT.md`
- `c:\Users\mmiha\Programming\Dayflow\docs\workflow-config\project-config.v1.schema.json`: removed `blocks_ready` from `manualAcceptance`.
- `c:\Users\mmiha\Programming\Dayflow\docs\workflow-config\examples\dayflow.example.json`: removed `"blocks_ready": true`.
- `c:\Users\mmiha\Programming\Dayflow\docs\workflow-config\examples\hypothetical-notes-cli.example.json`: unchanged.

**How each finding is resolved:**
1. **Platforms (§7):** only `windows` and `linux` are supported. Any other OS is refused at load with one diagnostic and no fallback to the base form. A resolved form without `argv` is a load-time error.
2. **Variant inheritance (§3 platform row, §7):** variant fields override the base field by field. A variant's `argv` replaces the base `argv` whole, and `cwd` falls back from variant to base to `.`. A command whose resolved form has no `argv` fails at load.
3. **Git Bash paths (§7):** under Git Bash on Windows, `<abs cwd>` is the native path with every `\` changed to `/`, keeping the drive letter (`C:/…`). Backslashes are never rendered. The renderer never converts argv elements; Git Bash's own path conversion is a step 5 probe.
4. **Windows argument rules (§7):**
   - On Windows, any element containing `"` or ending in `\` is rejected for every target. This covers how PowerShell 5.1 passes quotes to native programs.
   - The batch metacharacter rule applies when `a0` ends in `.bat` or `.cmd` (any case), or has no extension, since PATHEXT can turn `npm` into `npm.cmd`.
   - Step 5 probes on PowerShell 5.1, PowerShell 7 and Git Bash confirm these rules. Relaxing any of them needs a reviewed contract change.
5. **Paths (§2):** the contract now names the schema's rejection of empty segments and a trailing `/`. The loader rejects these on every OS:
   - `:` anywhere, which covers `docs:stream`;
   - a segment ending in `.` or a space;
   - Windows reserved device names in any case, with or without an extension;
   - any path whose real path, following symlinks and junctions, leaves the worktree.

   `~` in a project path is a literal directory name.
6. **Launch-argument evidence (§4, example g):** `evidence` is always required. For a launch argument it is the task's `task.json` (`start-task.mjs:154-159`); for a user instruction it is the prompt file. In audit records, machine-local entries have `evidence: null`.
7. **Labels and pointers (§5, §8, examples d/e/k):** there is now one label set:
   - task: `launch-argument` and `user-instruction`;
   - machine-local: `flag:<flag>`, `env:<NAME>`, `machine-local-file` and `default`;
   - project: the project file's repository path;
   - shared: `shared:<version>`.

   Machine-local values use JSON pointers under `/machine/` (`audit_data_dir`, `collector_install_dir`, `claude_executable`). A machine-local attempt to set a project field is reported at that field's pointer.
8. **Concurrency (§6):** nothing is clamped. A project that sets only `max_active_agents: 1` inherits the shared `max_implementers: 2` and fails, with both pointers and layers named. The same applies when a task lowers only `max_active_agents`.
9. **Reading the file (§1):** invalid UTF-8 is an error. One leading BOM is stripped before parsing but kept in the source hash, following the existing pattern in `fingerprint.mjs:108` and `task-record.mjs:13,312`. Duplicate keys at any level are errors, so the step 5 loader needs a parse that detects them.
10. **Manual acceptance (§3, §9, schema, Dayflow example):** `blocks_ready` is removed. Every entry that applies to a task blocks readiness; v1 has no advisory entries.
11. **Referenced files (§3):** a missing `docs[].path` or `procedure` file is a load-time error.
12. **Resolution lifecycle (§10):** the configuration is recorded at initialization and resolved again on every resume. If a source hash changed, a new immutable record is appended with a diagnostic naming the changed sources. A failed re-resolution stops the resume. If the new configuration conflicts with the fixed branch, base or workflow, the resume fails with "start a new task".
13. **Diagnostic order (§8):**
    - A parse failure reports only its parse diagnostics.
    - A missing or unsupported `schema_version` reports only that one diagnostic.
    - Otherwise, errors come in this order: project file, machine-local sources, task record, then the cross-field rules. Within each source they follow document order.

The new statements in §1–§10 are listed above. I also added a short D-05 note at the end of §14.

**Checks run:** the same `node -e "for (const f of process.argv.slice(1)) { JSON.parse(...) }"` on the schema and both examples. All three printed `ok`.

**Schema changes beyond deleting `blocks_ready`:** none. The new path rules (`:`, reserved names, trailing `.` or space) are loader rules, not schema patterns. This keeps the test writer's current schema results valid: `docs:stream`, `CON` and `dir.` still pass the schema and now fail at load.

**Next action:** the test writer reconciles its `open` rows against the revised contract and reruns its check.
