<!-- Coordinator note: actual test-writer report (runtime ID a3e0c57b07a999655), saved from the task notification. The harness HTML-escaped "<" and ">" in transit; decoded below. No other text was changed. Reported usage: 156397 subagent tokens, 34 tool uses, 758644 ms. -->

**Outcome:** The cases are written and the scratch script is prepared. Nothing has been run, and nothing is marked executed. Rows labelled `scratch` mean "will be run by the validation pass".

I ran three small commands during preparation: `ls` and `node --version` (read-only), and `mkdir` for the scratch directory. No checks and no script were run. The script has not even been syntax-checked, so the first run may expose typos in it.

**Changed paths**
- `c:\Users\mmiha\Programming\Dayflow\docs\workflow-config\VALIDATION_CASES.md` is new and tracked.
  - Sections 2 to 15 hold the cases. Section 16 lists 15 interpretation notes (N1 to N15). Section 17 lists the step 5 acceptance tests and ends the file.
  - It contains no credential-shaped literals. The tests build those from parts at run time.
- `c:\Users\mmiha\Programming\Dayflow\.dayflow\config-contract\check.mjs` is new and git-ignored.
  - It needs no dependency and only reads files, with no `child_process` import.

I did not read, edit or open the contract, schema or examples.

**Case counts (rows)**

| Category | Rows |
| --- | --- |
| Valid inputs and defaults (V) | 12 |
| Schema errors (S) | 53 |
| Version (R) | 11 |
| Path (P) | 25 |
| Platform and command execution (C) | 40 |
| Layer, override, merge and machine-local precedence (O, M) | 25 |
| Task combine (T) | 30 |
| Cross-field conflicts, fixed task fields, resume and identity (X, L) | 31 |
| Credentials, permissions and gates (K, G) | 22 |
| CI readiness, audit provenance, diagnostics (Q, A, D) | 38 |
| Hygiene and fact-checks (H, E) | 23 |
| **Total** | **310** |
| Step 5 acceptance tests (AT-01 to AT-15) | 15 |

About 120 rows are `scratch` and about 189 are `documented (needs step 5 loader)`.

Composite rows (G-05, C-18, X-06c, K-02, K-03, D-05, D-08, R-03, R-04) map to differently named result IDs such as H-10 and H-13, so the script's consistency check will print NOTEs for them.

**Prepared scratch command**

Run it from the repository root with Node 22 or later:
```
node .dayflow/config-contract/check.mjs [--root <repo>] [--out <json>] [--show-refs]
```
- Each result prints as `[PASS]`, `[FAIL]` or `[NOTE]` and carries a case ID. Exit status is 1 on any FAIL.
- It also writes `.dayflow/config-contract/last-run.json` with LF-hashes of the inspected files, as evidence.
- Checks it makes:
  - parsing, BOM and duplicate keys;
  - the schema shape rules and the AC12 keyword allowlist;
  - the two-way field catalogue check against the plan list and the contract text;
  - a built-in JSON Schema subset checker, which validates both examples and about 100 mutations of the Dayflow example;
  - semantic rules on the examples;
  - the Dayflow fact-check against README, the test skill, `docs/CI.md`, the agent frontmatter, `WORKFLOW_EXECUTION.md` and the `.gitignore`;
  - the hypothetical example's facts;
  - the AC4 grep of `tools/`, `.claude/` and `.github/`, plus the files-under-`docs` hygiene checks;
  - contract headings, the AC11 statements, links and `file:line` references.
- For rows where the schema may legitimately not enforce a rule (paths, empty strings, a missing argv), the script prints a NOTE saying the loader must enforce it. It does not fail.

**Questions and mismatches with the frozen interface**
1. **Node version:** this machine has Node v26.13.1, not 22. The pass should record that the script runs on a newer Node, or use a Node 22 binary.
2. **Machine-local file:** the plan names no field names or schema for it, so the O, M and P-21 to P-25 rows use purpose descriptions. They will need real pointers once the contract defines them.
3. **Platform variant fields (N1):** a variant is typed `{argv?, cwd?}` but "replaces the base form". I assumed field-by-field replacement. Please confirm.
4. **Git Bash on Windows (N4):** the POSIX rendering `cd -- '<abs cwd>'` needs forward slashes there, and the plan gives no form for it.
5. **`.bat` metacharacter rule (N5):** the rule is keyed to the literal argv0 suffix. A name such as `npm` that resolves to `npm.cmd` through PATHEXT slips past it. Embedded `"` and trailing backslashes to non-`.bat` native programs are also unprobed (N6).
6. **Paths (N8, N9):** the plan's rejection list misses the NTFS `docs:stream` form and Windows reserved names. It is also unclear whether `~` in a project path is literal.
7. **`blocks_ready: false` (N13):** it is allowed by the catalogue, but it may weaken a manual-acceptance gate. The plan also does not say what happens when a `procedure` or `docs` path is missing.
8. **Override record details (N11, N14, N15):**
   - whether `evidence` is required on a user-instruction override;
   - whether an explicit task value of `pull-request` is valid;
   - BOM handling in `sha256-utf8-lf-v1`;
   - whether the loader rejects duplicate JSON keys, which `JSON.parse` silently accepts.
9. **Scope of the scan (N7):** it is unclear whether the credential scan covers all strings or only argv.
10. **Unsupported version (N2):** I assumed it stops all other validation.
11. **Not covered by the script:** AC7 (the git diff of earlier audits), AC9 (no changes under `tools/`, `.claude/`, `.github/` or `apps/`) and the AC8 roadmap check. They need `git` and belong to the coordinator or reviewer.

**Next action:** when resumed after D004 finishes, I inspect the integrated contract, schema and examples. I reconcile the cases and N1 to N15 with them, then run the script and update the statuses. I will record the exact command, Node version, output and file hashes in the evidence, and send any mismatches back to D004.
