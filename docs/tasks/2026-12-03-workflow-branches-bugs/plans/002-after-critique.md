# Plan 002 — branch-aware workflows and confirmed bug fixes

Author: Codex coordinator. Date: 2026-12-03. Status: revised after independent critique.
Original prompt: ../prompts/001.md. No unanswered product questions; choices below are agent defaults.

## Outcomes
- New feature tasks accept --branch in the launcher and /dayflow-task. Reuse an existing local or origin branch; create the named branch if missing. Omit it to create feat/YYYY-MM-DD-slug from origin/main (or --base).
- New /dayflow-bug and launcher --workflow bug use bug/ branches and a fresh audit/session. Reproduce and establish root cause before writing a short fix plan. Prefer an automated failing regression before planning; document concrete obstacles and alternative reproduction evidence if infeasible.
- Explicit per-role model/effort: Opus High planner/implementer; Opus XHigh critic/reviewer/bug investigator; Sonnet High tests; Sonnet Medium documentation. Keep coordinator selection and permissions unchanged.

## Implementation
1. Extend launcher with workflow and optional branch. Validate names, refuse main/master/origin default, dirty work, duplicate records, conflicting base on an existing branch and diverged local/origin history. Fast-forward only; never reset/stash/force. Git must refuse branches used by another worktree. Check selected target has workflow before branch mutation.
2. Save branch mode, workflow and starting ref/SHA. Existing records resume by path without overriding immutable branch. Fresh extension sessions invoke the same launcher with --no-launch; no separate branching logic.
3. Add bug investigator and bug coordinator skill. Stages: clarify necessary reproduction inputs; investigate; write red regression; confirm root cause; short plan; implement; green scoped checks; independent review; docs; existing verified delivery. No mandatory broad planner/critic loop. Escalate only material architecture/data-risk cases, record why. Bounded diagnosis returns a blocked checkpoint if evidence insufficient, never a speculative fix.
4. Configure supported agent frontmatter and update validator. Alias opus/sonnet currently resolves to 5.5 on direct Anthropic; document aliases and environment overrides honestly.
5. Update guide, AGENTS, CLAUDE, README, test writer and commit skill. Reuse/update existing open PR on a named branch, handle closed PR explicitly, never merge.
6. Independent test writer extends real temporary-Git tests. Independent implementation review and documentation review. All audit prompts/reports/dispositions saved here.

## Acceptance and verification
- Existing feature work/history retained; local, remote-only, named-new and default-new branch paths tested; no upstream to main for new branches.
- Bug launch routes /dayflow-bug and uses bug/; invalid/protected branch, dirty/divergent history and missing workflow stop safely.
- Tests verify supported profiles and reject drift/permission expansion.
- Run Node tests, definition validator, git diff --check; no Gradle because no mobile changes. Real Claude model invocation is not simulated as a successful runtime test.
- Delivery within the existing full workflow authorization: explicit-path commits, push feature branch, PR to main, observed current-head checks; never merge. Keep current UI checkout untouched.

## Audit
Preserve prompt, plan revisions, actual agent briefs/results, critique dispositions, verification and delivery. This is a Codex-assisted workflow update, not proof of a real Claude multi-agent session.

## Accepted critique (supersedes plan 001 where relevant)
- P1: --workflow bug requires bug/ even for an explicitly supplied branch.
- P2: Before publishing further work on an open ready PR, convert it to draft. Recheck the new head before restoring readiness.
- P3: Ordinary bug delivery uses confirmed diagnosis, reproduction, short plan and passing checks in place of mandatory plan critique. Preserve original expected RED evidence; require GREEN before delivery.
