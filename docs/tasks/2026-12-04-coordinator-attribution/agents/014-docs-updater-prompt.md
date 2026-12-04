Assignment: D014, dayflow-docs-updater, W-docs, RESUME of D011, phase Repair round 1 (docs only)

Goal and done condition: Apply three small accuracy fixes from the independent gate review to
docs/AGENT_AUDIT.md; report the exact diff.

Delta since your last assignment: Gate review closed with no blockers; DEC-6 accepts its optional docs findings:
1. ~L248-249: replace "(and refuses if a previously recorded source event of such a session is
   missing)" with "(subject to the refusal rules above)" — the full rule is already at ~L231-237.
2. ~L248: make clear a re-export also includes later local requests of that session, so its totals
   can change for reasons other than attribution (e.g. "recomputes attribution for sessions with
   local observations and includes their later local requests, so totals can change ...").
3. Table row `sdk`, Evidence column: "VS Code: observed in captured sessions; `claude -p`/SDK apps:
   Claude Code source only".
Keep everything else unchanged; keep line lengths similar to the surrounding text.

Ownership: write ONLY docs/AGENT_AUDIT.md. Checks: NO COMMANDS.

Return: exact old/new text for each change.
