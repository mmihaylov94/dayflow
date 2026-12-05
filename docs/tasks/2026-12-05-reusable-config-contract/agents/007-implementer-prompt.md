Assignment: D007, dayflow-implementer, W-impl, resume (after D004), join reconciliation
Goal and done condition: Resolve the 13 design gaps the test writer found in your files, so VALIDATION_CASES.md has no `open` rows caused by the contract. Done when each finding has a concrete statement in the contract (or schema, where named) and you report what changed.
State: branch feat/2026-12-05-reusable-config-contract, base 53f6178, WRITING (you are the only active writer).
Decisions (binding): final plan plans/002-final.md; Q1 narrow only; design only. Coordinator choices in decisions.md D-05:
- F1: v1 platforms are windows and linux; any other OS refused at load with a diagnostic; a command whose resolved form for the current platform lacks argv is a load-time error.
- F8: no clamping — merged max_implementers > max_active_agents is an error naming both pointers/layers.
- F10: delete manual_acceptance[].blocks_ready from catalogue, schema and examples; every declared manual acceptance entry blocks readiness.
- F11: missing docs[].path or procedure file is a load-time error.
- F12: config-resolution recorded at initialization; on resume re-resolve; if a source hash changed, append a new immutable resolution record with a diagnostic; fixed task fields still cannot change.
- F13: unsupported/missing schema_version is the only diagnostic reported; otherwise collect all errors in document order.
Read: agents/006-test-writer-result.md "Findings for the implementer" 1–13 (F2–F7, F9 are your choice within the frozen interface: variant inheritance + resolved-argv rule; Git Bash path form; .bat/.cmd PATHEXT, case-insensitive suffix, PowerShell 5.1 quote/backslash behaviour — state a rule or name it as a step 5 probe; path rules incl. empty segment, trailing slash, `~` literal, Windows reserved names/`:` stream; launch-argument `evidence`; one machine-local label set and pointer form; duplicate-key-aware parse and BOM handling). Re-read only the sections you change.
Ownership: same four files as D004 (contract, schema, two examples). Do NOT edit VALIDATION_CASES.md or audit files.
Dependencies: none active. Join: test writer will then reconcile its cases and rerun its check.
Checks: `node -e` JSON.parse on your JSON files only.
Return: outcome; changed paths; per-finding resolution (one line each); checks run; any catalogue/schema change beyond deleting blocks_ready; next action.
