<!-- Coordinator note: actual test-writer report for resume D006 (runtime ID a3e0c57b07a999655), saved from the task notification. The harness HTML-escaped "<", ">" and "&" in transit; decoded below. No other text was changed. Reported usage (cumulative for the agent): 264144 subagent tokens, 44 tool uses, 485007 ms. -->

**Outcome:** The integrated validation is done. The scratch run gives 161 PASS, 0 FAIL and 8 NOTE, with no failing case IDs. The contract, schema and examples are structurally consistent with each other and with the cited repository sources. The mismatches below are design gaps in the contract, not run failures.

**Command, run on the final `VALIDATION_CASES.md`**
- `cd c:\Users\mmiha\Programming\Dayflow && node .dayflow/config-contract/check.mjs > .dayflow/config-contract/run-001.txt 2>&1`. Exit status 0.
- Node v26.13.1 on win32 (CI uses Node 22; scratch evidence only).
- LF-normalised SHA-256 of the inspected files (`last-run.json` records the full values):

| File | Prefix |
| --- | --- |
| schema | `dbd366e5…` |
| Dayflow example | `c7bbef73…` |
| hypothetical example | `0192e6e4…` |
| contract | `aa776b25…` |
| `VALIDATION_CASES.md` | `5ce97b9a…` |

**Run details**
- The 8 NOTEs are:
  - the keywords the schema uses (H-03);
  - the seven explicit role keys under `agents.profiles` (H-04);
  - the effort enum, which matches `agent-audit.mjs:15` (H-04);
  - P-08a-d, where the schema accepts `docs:stream`, `CON`, `dir.` and `~/x`;
  - C-02, where the schema accepts a command with only a Windows variant.
- Negative control: a deliberately broken copy of the schema and Dayflow example, made in the scratchpad and not in the checkout, produced 28 FAIL lines. They covered an open object, dropped path rule, raised cap, extra field, a keyword outside the allowlist and a short CI list. The remaining FAILs are the same defects surfacing through other checks. The 25 FAILs shown in the control output are all attributable to those defects or to `docs/tasks` not being copied into the broken copy, so the checker can fail.
- Run `--show-refs` to print each cited `file:line` for spot-checks. I read about 50 of them and every one landed on the cited content. `docs/AGENT_AUDIT.md` has uncommitted lines in the working tree, so its cited lines are only checked in-range.
- Earlier exploratory output is in `.dayflow/config-contract/run-000-explore.txt`. It came from an earlier script version and is not evidence.
- Script bugs I fixed in my own file:
  - The H-08 status regex did not accept "Design only;".
  - The H-04 and H-08 heuristics were too strict. They wanted backticked bare names and example headings, but the contract uses code spans and lettered bullets.
  - I added the C-08 and C-09a-e control-character cases and renamed some IDs.
  - I did not weaken any check that rejects invalid input.

**Changed paths**
- `c:\Users\mmiha\Programming\Dayflow\docs\workflow-config\VALIDATION_CASES.md` was rewritten.
  - It now has 141 case rows plus 15 acceptance tests. The previous draft had 310 rows.
  - 52 rows are marked `executed (scratch)`, some with "loader documented" for the part the schema cannot express. The other rows are `documented (needs step 5 loader)`.
  - 8 rows are marked `open`: P-08, C-10j, C-14, T-11, L-06, G-03, Q-08 and D-03.
- `c:\Users\mmiha\Programming\Dayflow\.dayflow\config-contract\check.mjs` is edited. It is ignored by git. `run-001.txt` and `last-run.json` are alongside it.

**Findings for the implementer (D004)**

All of these are contract-only unless a schema file is named. No schema, example or catalogue mismatch was found.

1. **Contract §3 line 76 against §7 "Selection":** it is unclear whether a missing platform form fails at load or at selection. Both examples use only `windows` and `linux` variants with no base `argv`, so a macOS run fails for every command or is undefined. Expected: state the timing and the supported operating systems.
2. **Contract §3 (platform row) and the schema `platformVariant`:**
   - A variant of `{cwd}` with no base `argv` anywhere passes the schema but is unusable.
   - It is not stated whether variant fields override the base field by field.
   - Expected: state the inheritance rule and add a validator rule that the resolved form has `argv`.
3. **Contract §7, POSIX rendering:** the `cd -- '<abs cwd>'` form under Git Bash on Windows does not say which path form to use, and backslashes would fail. Expected: state the form.
4. **Contract §7, `.bat`/`.cmd` rule:** it is silent on three gaps.
   - An extensionless argv0 such as `npm` that resolves to `npm.cmd` through PATHEXT.
   - Case-insensitivity of the suffix.
   - Embedded `"` or a trailing backslash passed to non-batch native programs under PowerShell 5.1.
   - Expected: state each rule, or name it as a step 5 probe.
5. **Contract §2 path rule against the schema `relativePath`:**
   - The schema also rejects empty segments (`a//b`) and a trailing `/`. The contract names neither.
   - The schema accepts `docs:stream`, `CON`, `dir.` and `~/x`.
   - Expected: name those two rules, say `~` is a literal directory name in project paths, and say whether Windows-reserved names are a loader rule or unsupported.
6. **Contract §4 against example (g):** §4 requires `{pointer, value, source, evidence}`, but example (g) omits `evidence`. Expected: state what `evidence` is for a launch argument, or make it optional.
7. **Contract §5 and §8 against examples (e) and (k):** the machine-local source labels are inconsistent. Example (e) uses `machine-local-file` and §8 uses `machine-local`. Also `pointer: "audit data directory"` is not a JSON pointer, although `applied_overrides.pointer` is defined as one. Expected: one label set and a stated pointer form.
8. **Contract §3 and §6, `max_implementers` ≤ `max_active_agents` after merging:** it is unclear what happens when a project sets only `max_active_agents: 1` and `max_implementers` falls back to the shared default 2. Expected: state whether this errors or `max_implementers` is clamped.
9. **Contract §3 (unique IDs) and §8:** `JSON.parse` keeps the last duplicate key and rejects a UTF-8 BOM. Unique-ID checking on the command map therefore needs a duplicate-aware parse, and the contract says nothing on BOM handling for Windows-edited files. Expected: state both.
10. **Contract §3 and §9, `blocks_ready: false`:** the catalogue allows it, but §9 says configuration cannot disable manual acceptance. Expected: define what a non-blocking entry means.
11. **Contract §3 validator rules:** it does not say whether a missing `docs[].path` or `procedure` file is an error or a warning. Expected: state which.
12. **Contract §10:** there is one `config-resolution` file per task, but it does not say whether it is fixed at initialization or re-recorded when a resume follows a changed project file.
13. **Contract §8:** the error order is unspecified, and it does not say that a version failure is the only diagnostic. Expected: state both.

Also accepted as written, with no finding: the project-file-wide credential warning scope, a relative `DAYFLOW_*` value being an error, task delivery narrowing being `local-commit` only, no prefix rule for feature tasks, and the machine-local file's keys being deferred to packaging.

**Remaining documented-only areas:** the loader, merge engine and launcher behavior (layers, task combine, conflicts, lifecycle, resume and identity), PowerShell and POSIX rendering and the real-shell probes, CI readiness, audit provenance, diagnostics wording, credential warnings, and path containment (symlink and junction escape). These are the step 5 acceptance tests AT-01 to AT-15 at the end of the file.

**Next action:** route findings 1 to 13 to D004. After the contract is revised, I re-run `check.mjs` and update the `open` rows and the statuses. The AC7, AC8 and AC9 git checks stay with the coordinator and reviewer.
