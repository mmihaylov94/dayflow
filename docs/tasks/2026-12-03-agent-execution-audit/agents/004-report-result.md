Implemented tools/workflow/audit-report.mjs only: per-task JSON/CSV/Markdown, local --all and separate --saved analysis, configured/requested/observed profiles, tokens/coverage, lifecycle timing and incomplete warnings. Identified requests are deduplicated; unidentified observations retain uncertainty. Safe paths, CSV escaping and fractional durations covered.

## Review repair
Empty local capture leaves existing artifacts unchanged. Earlier disjoint sessions retain their data and original provenance. Overlapping refresh requires every prior event ID locally; otherwise it stops before writing. Source IDs reference the actual saved snapshot using a stable opaque publication ID.
All 11 targeted preservation/snapshot tests passed. No other files changed.
