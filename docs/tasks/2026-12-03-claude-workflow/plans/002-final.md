# Claude workflow: implementation plan

Author: Codex coordinator. Supersedes 001-draft without deleting it. No material clarification was
needed. Independent critique and all four dispositions are in reviews/001-plan-critique.md and decisions.md.

Implement the eight steps and acceptance checks in 001-draft, with these concrete refinements:

- The launcher rejects dirty trees, duplicate task branches, invalid names and a base lacking the
  workflow. It preserves the exact initial prompt and uses a new UUID without resume/fork flags.
- Skills require all later prompts and actual Q/A to be appended; agent assumptions remain decisions.
  Recovery reads the existing checkpoint and current diff, never recreates completed records.
- Test evidence includes commands, scope, environment, cwd, exit status and before/after content
  fingerprints. The fingerprint covers tracked and nonignored new files except docs/tasks/ audit
  records. Audit-only changes require review/link validation; executable code cannot live there.
- CI distinguishes absence of configuration from missing results; failures and unavailable evidence
  keep the PR draft. Any new commit invalidates the previous remote-head check.
- Deliver six agent definitions, five skills (task, test, commit, CI, Android UI review), a new-task
  launcher, fingerprint and static validation helpers with isolated Node tests, and concise guides.
- Do not add a package manager manifest, mobile dependencies, blanket tool permissions or a CI workflow.

Validation: Node tests using temporary repositories; tooling validation; independent implementation
review; documentation consistency. A live paid Claude implementation run is not part of this bootstrap;
record that limitation rather than claiming the entire agent sequence has already run in Claude.
