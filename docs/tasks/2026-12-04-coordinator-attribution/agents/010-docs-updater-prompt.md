Assignment: D010, dayflow-docs-updater, W-docs, RESUME of D009, phase Document (apply after G4 join)

Goal and done condition: Apply your D009 draft to docs/AGENT_AUDIT.md with the corrections below.
Done when the file states the coordinator evidence and the saved-snapshot refresh behavior accurately
and concisely. Report the exact diff.

State: G4 joined. Checks passed on the frozen snapshot (205/205 workflow tests, validate OK); the
independent review had no blockers. Code is frozen; only docs/AGENT_AUDIT.md may change now.

Delta / corrections to your draft (binding):
1. Table status: `sdk` → "Observed in captured VS Code sessions"; `repl_main_thread` → "Claude Code
   source and existing tests; not observed in captured data"; `repl_main_thread:<variant>` →
   "Claude Code source only; not observed". (No real terminal capture exists.)
2. Say `sdk` marks the main thread in SDK/headless mode (VS Code extension, `claude -p`, SDK apps),
   not VS Code specifically; attribution still requires an explicit task binding.
3. Replace "Identification relies on the installed 2.1.334/2.1.336 code, and unknown future labels
   stay unattributed until the rules are updated" with: labels were checked against Claude Code
   2.1.334 (CLI) and 2.1.336 (VS Code bundled binary) on 2026-12-04; unknown or future labels stay
   unattributed.
4. Edit 2 (saved snapshots), answering your question: a per-task re-export recomputes attribution for
   sessions with local observations (and, as L231-237 already says, refuses if a previously recorded
   source event of that session is missing). Sessions retained from the old snapshot without local
   observations keep their old scope, so a refreshed snapshot can contain both pre-fix and post-fix
   rows. Snapshots exported with older code elsewhere (e.g. on the Linux VM) keep their scopes. A
   saved `unattributed | sdk` row comes only from pre-fix exports. Do not aggregate a pre-fix and a
   post-fix snapshot of the same task together: the same requests would be counted twice (`--saved`
   reads one snapshot per task). Historical snapshots were not refreshed by this fix.
5. Keep it tight: prefer ≤ ~20 added lines total; the table is optional if prose is clearer.

Ownership: write ONLY docs/AGENT_AUDIT.md.

Checks: NO COMMANDS (the check runner will rerun validate/fingerprint afterwards).

Return: the exact applied diff (old/new text) and any statement you could not support.
