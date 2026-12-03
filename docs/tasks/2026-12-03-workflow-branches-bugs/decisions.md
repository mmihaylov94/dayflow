# Decisions

## 2026-12-03 — user requirements
Named branch is optional; no branch creates a new one. Bug fixes use bug branches and require confirmed root cause before a fix plan. Prefer an automated failing regression first. Use different role models/efforts. These are explicit in prompts/001.md.

## 2026-12-03 — coordinator defaults
- An explicit absent branch is created from the chosen base; a present local/origin branch is reused. --base is only for a new branch. No hidden reuse of the checked-out branch.
- bug/ is the bug prefix. New feature tasks use feat/. Main/master/origin default are refused. Diverged branches stop without history rewriting.
- Agent profiles use supported opus/sonnet aliases with explicit effort; current direct Anthropic mappings are 5.5. Coordinator remains user's selection. Alias/version/provider/environment overrides are documented, not silently changed.
- Routine bugs use a short coordinator plan after diagnosis and RED evidence, with no mandatory separate planning/finalization/critique cycle. Risky design/data changes get targeted critique.
- Expected RED failures are retained as reproduction evidence, not final passing validation.
- --no-launch reserves a UUID but does not run that Claude session; the extension session ID is not fabricated.
- This change is made in a separate worktree from the running UI work. No changes to the UI checkout.

## 2026-12-03 — independent critique dispositions
- P1 ACCEPTED: launcher rejects a bug workflow on a non-bug/ branch; independent test requested.
- P2 ACCEPTED: commit skill now returns an existing ready PR to draft before publishing an update.
- P3 ACCEPTED: commit skill recognizes diagnosis/short-plan evidence for ordinary bugs and still requires final GREEN checks.

## Sources
Checked official Claude Code subagent and model configuration documentation on 2026-12-03:
https://code.claude.com/docs/en/sub-agents
https://code.claude.com/docs/en/model-config
Definitions support per-agent model and effort. Environment overrides can take precedence; static validation does not prove runtime model selection.

## 2026-12-03 — implementation review dispositions
- C1 ACCEPTED, superseding the earlier reserved-UUID default: --no-launch now records null session_id. No nonexistent session is advertised for resume. New tests assert this.
- C2 ACCEPTED: PR readiness aggregates outstanding gates from earlier tasks on a reused branch; a small new task cannot clear earlier manual acceptance or review blockers. Still-valid prior evidence may be reused.
- Independent reviewer rechecked both changes and reported no remaining blocking findings. Documentation reviewer aligned the guide.

## Execution provenance
This task used Codex agents for independent launcher implementation, test writing, plan critique, code review and documentation. No Claude subagent was invoked; role profiles are configured and statically validated, not claimed as runtime-observed. The coordinator implemented the new skill definitions and targeted review fixes. Delegated briefs and reports are under agents/.