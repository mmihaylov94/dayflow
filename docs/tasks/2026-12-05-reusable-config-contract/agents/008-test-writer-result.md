<!-- Coordinator note: actual test-writer report for resume D008 (runtime ID a3e0c57b07a999655), saved from the task notification. The harness HTML-escaped "<", ">" and "&" in transit; decoded below. No other text was changed. Reported usage (cumulative for the agent): 311162 subagent tokens, 52 tool uses, 148762 ms. -->

**Outcome:** The final scratch run on the revised content gives 164 PASS, 0 FAIL and 8 NOTE, and the content did not change during the run. No `VALIDATION_CASES.md` row is `open` any more. One thing I could not check: the contract and examples are consistent with each other and with the cited sources at the integrated-content level, but I did not re-read contract §11 (the worked examples) or §12 (the mapping) beyond what the script covers.

**Commands**
All commands ran from `c:\Users\mmiha\Programming\Dayflow`, on Node v26.13.1 (Windows). CI uses Node 22, so this is scratch evidence only.
1. `node tools/workflow/fingerprint.mjs --manifest > .dayflow/config-contract/manifest-before.json` exited 0. The fingerprint was `8e2c28ed07f5daee915913e219ef9e384797cf28862cba238a80b8b63804c61e`.
2. `node .dayflow/config-contract/check.mjs > .dayflow/config-contract/run-002.txt 2>&1` exited 0. Its summary was 164 pass, 0 fail, 8 note.
3. `node tools/workflow/fingerprint.mjs --compare .dayflow/config-contract/manifest-before.json` exited 0. It reported `unchanged: true` with nothing added, removed or changed, and the fingerprint after was the same `8e2c28ed…c61e`.

I made no edits after step 1. Before the formal sequence I ran the script twice for debugging; their output was not saved as evidence.

**Run details**
- The 8 NOTEs:
  - H-03: the keywords the schema uses.
  - H-04: the seven explicit role keys under `agents.profiles`.
  - H-04: the effort enum.
  - P-08a to P-08c: the schema accepts `docs:stream`, `CON` and `dir.`, which the contract now rejects in the loader.
  - C-01a and C-02: the schema accepts a command whose resolved form has no `argv`, which the loader rejects.
- Content hashes the run recorded in `last-run.json` (LF-normalised, first 16 characters):

| File | Prefix |
| --- | --- |
| schema | `3893008a…` |
| Dayflow example | `20964ee1…` |
| hypothetical example | `0192e6e4…` |
| contract | `9610a9a1…` |
| `VALIDATION_CASES.md` | `9f2ee4a4…` |

- Check changes from the contract revision:
  - **Removed `blocks_ready`:** I dropped it from the expected field list and added a check that it is absent from both the schema and the Dayflow example.
  - **Unknown-key case:** `blocks_ready` is now tested as an unknown key (S-03f).
  - **Loader path rules:** the examples are checked against the new `:`, trailing dot or space, and reserved-name rules.
  - **Windows argument rules:** the examples are checked against the `"` and trailing-backslash rules, and the extensionless batch rule.
  - **Resolved `argv` for both OSs:** every example command is checked to have one for both Windows and Linux.
  - **New mutation cases:** C-01a, and P-08d (`~/x` valid).
  - I did not weaken any check.

**Changed paths**
- `c:\Users\mmiha\Programming\Dayflow\docs\workflow-config\VALIDATION_CASES.md` was reconciled.
  - It now has about 140 rows plus 15 acceptance tests.
  - `blocks_ready` cases are dropped, and the old G-03 is removed, so G-03 and G-04 are renumbered.
  - The 8 former `open` rows (P-08, C-10j, C-14, T-11, L-06, G-03, Q-08, D-03) are closed against the contract. Q-08 became S-11.
  - New or reshaped rows cover C-01, C-01a, C-02 and C-03 (unsupported OS), X-01, D-01, D-03 and D-04.
  - Section 16 now lists the contract decisions the cases follow.
- `c:\Users\mmiha\Programming\Dayflow\.dayflow\config-contract\check.mjs` was updated. It is git-ignored.
- Evidence files in the same ignored directory: `run-002.txt`, `manifest-before.json`, `last-run.json`.

**Remaining open rows:** none.

**Documented-only areas:** the loader, merge engine, launcher and audit behavior, real-shell rendering and probes, path containment after resolution (symlinks and junctions), diagnostic wording, credential warnings and CI readiness. They stay documented until the step 5 loader exists, and are covered by acceptance tests AT-01 to AT-15.

**Findings for the implementer:** none. The contract, schema and examples agree with each other and with the cited sources.

**Next action:** the coordinator can use `run-002.txt` as the check evidence for this snapshot. The AC7, AC8 and AC9 git checks stay with the coordinator and reviewer. If any contract, schema, example or `VALIDATION_CASES.md` content changes, I re-run from the manifest step.
