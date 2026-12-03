The plan is sound. Four details need tightening before implementation:

1. **High — Test evidence needs a precise freshness contract.** A fingerprint alone does not establish which checks ran against which content. Record the command, working directory, exit status, scope and fingerprint before/after execution. Reject evidence if content changed during testing or if the proposed commit contains different tested content. Exclude only documented audit/generated artifacts.

2. **Medium — Define the CI completion rule.** An empty check list can mean “not started yet” or insufficient access, rather than “no CI.” Inspect the repository’s configured workflows, distinguish pending/missing/failed checks, and bind results to the PR’s current head. After a fix or additional commit, reassess that new head before marking ready.

3. **Medium — Preserve follow-up instructions, not just the initial prompt.** Require append-only records for every subsequent task instruction and each clarification question with the user’s actual answer. Record agent assumptions separately. A resumed task should continue its existing record rather than reconstructing or overwriting earlier entries.

4. **Medium — Specify launcher bootstrap and recovery behavior.** Before switching branches, confirm the selected base contains the workflow files; otherwise an unmerged setup branch could launch Claude on a base without its skills. Explain how to restart the same task after interruption without invoking the new-task launcher, which should correctly reject its now-dirty tree.

The separate worktree protects the UI branch, and the proposed one-critique/two-repair bounds are appropriate. Keep those bounds; no additional framework is needed.
