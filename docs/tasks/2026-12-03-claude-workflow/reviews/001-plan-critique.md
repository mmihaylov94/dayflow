# Independent plan critique

Reviewer: workflow_plan_critique (Codex subagent), 2026-12-03. Reviewed plans/001-draft.md.

1. High: a fingerprint alone does not identify checks. Record command, working directory, exit status,
   scope and before/after fingerprints; reject stale evidence and content changed during testing.
2. Medium: an empty CI list can mean delayed checks or insufficient access. Inspect configured
   workflows, distinguish missing/pending/failed, and verify the current PR head after every new commit.
3. Medium: preserve all follow-up instructions and actual clarification answers append-only. Keep
   assumptions separate and continue the existing record after interruption.
4. Medium: verify the selected base contains the workflow before switching branches. Document how to
   recover the same task without invoking the clean-tree-only new-task launcher.

The reviewer supported the separate worktree and one-critique/two-repair bounds.
