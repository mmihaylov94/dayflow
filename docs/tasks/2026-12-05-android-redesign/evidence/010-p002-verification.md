# Verification for prompt 002 (200% validation error)

Recorded 2026-12-05 by the coordinator. Base `3fb5061` (PR #17 head before this change). Final snapshot fingerprint `572975ec98561c64ac7554d74c7b62e580911281f437ed7dbdb2cd3996b3dcca` ([009-content.json](009-content.json)).

| Check | Snapshot | Result | Evidence |
| --- | --- | --- | --- |
| `./gradlew build` (lint, release assemble, checkSharedSources, host tests) | 10e14afe (D022 code) | PASS: 326 tests, 0 failures; fingerprint unchanged | [agents/025-test-writer-result.md](../agents/025-test-writer-result.md) |
| `./gradlew build` after the comment-only repair | d5910288 | PASS: Kotlin recompiled, 326 tests, 0 failures, lint 2 known warnings; fingerprint unchanged | [agents/029-test-writer-result.md](../agents/029-test-writer-result.md) |
| Prose-only delta d5910288 → 572975ec (DECISIONS.md, DESIGN.md, IMPLEMENTATION_PLAN.md) | 572975ec | D029 retained: the Gradle build does not read these files; reviewer D031 confirmed | [agents/031-reviewer-result.md](../agents/031-reviewer-result.md) |
| `node tools/workflow/validate.mjs` | working tree during audit writes | PASS ("Workflow definitions and required files are valid.") | coordinator run, 2026-12-05 ~16:47 local |
| `node --test tools/workflow/workflow.test.mjs tools/workflow/agent-audit.test.mjs tools/workflow/collector.test.mjs` | working tree; tooling source unchanged from `3fb5061` | PASS: 229 tests, 227 pass, 2 skipped (opt-in), 0 fail | coordinator run, 2026-12-05 ~16:47–16:51 local |
| Device: Pixel 8 emulator, Android 16, Gboard docked | 10e14afe code (D022/D024 installs) | See below; retained for d5910288 and 572975ec, because no executable code changed (P2-11, D030) | [002-ui-review.md](002-ui-review.md), section "Prompt 002" |
| Independent code review | 10e14afe → 572975ec | Approved (D026, D030, D031) | [reviews/003-code.md](../reviews/003-code.md) |

Device results: at 200% in landscape with the keyboard open, the complete error is visible in Edit and New, Title stays focused, and Cancel and Save are visible and tappable. Default landscape (keyboard open and closed) and default portrait pass. Known limit (user decision Q4/P2-8): at 200%, Save with the keyboard closed hides the error once the keyboard opens.

Not run: spoken TalkBack walkthrough, taller keyboard, right-to-left layout, Retry on a device (CR-4), Category and Notes error paths on the device (code only), and dark theme, 360 dp, split screen and 3-button navigation on this snapshot. Remote CI on the new PR head is checked after the push and recorded in the PR.
