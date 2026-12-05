# Local verification (stable snapshot)

Environment: Windows 11 10.0.26300, Node v26.13.1; no `DAYFLOW_*` opt-in variables (real scheduled-task
and real-Claude collector checks not run); isolated fake fixtures only; running collector untouched.

## RED (pre-fix, D002/D003)

- `node --test --test-name-pattern "plain status shows the pending-update warning" tools/workflow/collector.test.mjs`
- Fingerprint cd9bbd2450e02173f6f0aed32c73f39e4b5dd5369b27f6af01da67ac81902dca (production unchanged).
- Result: 1 fail, `0 !== 1` at collector.test.mjs:2874 (plain warning count). Evidence:
  [agents/002-test-writer-result.md](../agents/002-test-writer-result.md), [agents/003-investigator-result.md](../agents/003-investigator-result.md).

## GREEN (D006) on frozen fingerprint 5d2be7ce05831c137431f3e852887779235f0065087600b882e8680b559599d3

| Command | Exit | Result |
| --- | --- | --- |
| `node --test --test-name-pattern "plain status shows the pending-update warning" tools/workflow/collector.test.mjs` | 0 | 1 pass |
| `node --test tools/workflow/workflow.test.mjs tools/workflow/agent-audit.test.mjs tools/workflow/collector.test.mjs` | 0 | 227 pass, 0 fail, 2 skip (Windows exec-mode, symlink) |
| `node tools/workflow/validate.mjs` | 0 | valid |

Fingerprint unchanged before/after each command. Evidence: [agents/006-test-writer-result.md](../agents/006-test-writer-result.md).
Manifest: [001-content.json](001-content.json); diff: [001-diff.patch](001-diff.patch).

## Post-check delta

Reviewed prose-only patch: [002-docs-delta.json](002-docs-delta.json) — changed only docs/AGENT_AUDIT.md and
docs/WORKFLOW_PLATFORM_ROADMAP.md; resulting fingerprint ca388b95d3805f0da024929a7f235f645b8691e5cf768ea549cccd7c0299299b.
Reviewer (D009) confirmed no test/validator reads their content; GREEN evidence retained (decision C9), not rerun.

## Not run locally

Android Gradle build (no app code changed; `Android checks` CI runs on the PR). Linux run of the workflow
tooling suites: remote CI only.
