Assignment: D008, dayflow-docs-updater, W-docs, new, verify (READ ONLY draft)
Goal and done condition: Propose exact documentation edits (old text -> new text) reflecting that plain `collector.mjs status` now prints the pending-update warning; do NOT edit the working tree. A reasoned "no change" for any file is valid.
State: FROZEN fingerprint 5d2be7ce05831c137431f3e852887779235f0065087600b882e8680b559599d3; diff docs/tasks/2026-12-04-plain-status-pending/evidence/001-diff.patch. Behavior: when telemetry configuration is pending (interrupted setup update), plain status prints one line `  Warning: A previous telemetry setup update did not complete; rerun telemetry setup or telemetry revert.` after the `Telemetry:` line; JSON, exit codes, setup/revert unchanged. The running installed collector copy is not reinstalled by this task, so an installed copy shows the new line only after a later user-run reinstall (mention only if the docs describe installed-copy behavior).
Targets (user scope):
- docs/AGENT_AUDIT.md ~lines 121-122: the documented plain-status limitation — remove/replace it accurately.
- docs/WORKFLOW_PLATFORM_ROADMAP.md ~line 24: the sentence "the remaining collector display issue is the omitted pending-configuration warning in plain status output" — update that item only; do not mark unrelated work complete.
- Check README.md, docs/CLAUDE_WORKFLOW.md, AGENTS.md, CLAUDE.md for other mentions; historical docs/tasks/* records stay unchanged.
Ownership: READ ONLY.
Return: for each file, the exact old string and exact replacement (copy-paste ready), or a reason for no change; any other stale mention found; about 150-300 words plus patches.
