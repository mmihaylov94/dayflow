# Verification index

Concise index; the immutable evidence is in the linked files.

| Area | Evidence | Result |
| --- | --- | --- |
| Host tests, lint, build, device-test APK (snapshot 004) | [agents/026-test-writer-result.md](agents/026-test-writer-result.md), [evidence/004-snapshot.md](evidence/004-snapshot.md) | Pass: 598 host tests, 0 failed/skipped; lint 0 errors, 2 known warnings |
| Earlier snapshots | [001](evidence/001-snapshot.md) (548 tests), [002](evidence/002-snapshot.md) (581), [003](evidence/003-snapshot.md) (594) | Pass, superseded by later repairs |
| Final content (docs-only delta from 004) | [evidence/006-local-verification.md](evidence/006-local-verification.md) | Prose only; checks retained |
| Emulator acceptance, screenshots | [evidence/emulator-acceptance.md](evidence/emulator-acceptance.md), [evidence/screenshots/](evidence/screenshots/) | Pass (21 scenarios); one defect found and fixed (R-10/R-13) |
| Device test | evidence/emulator-acceptance.md #18 | HeaderSemanticsAcceptanceTest 3/3 |
| Code review | [reviews/002](reviews/002-code.md) → [003](reviews/003-code.md) → [004](reviews/004-code.md) → [005](reviews/005-code.md) | Gate closed on snapshot 004 |
| CI on published head 11b29a1 | [evidence/007-publication.md](evidence/007-publication.md) | Pass (all 3 required checks; Android passed on attempt 3 after a transient plugin-resolution failure and removal of the PR-scoped cache). Later heads: see PR #18 |
| Prompt 002: RED on c66badd | [evidence/p002/008-red-RecurrenceReviewRegressionTest.xml](evidence/p002/008-red-RecurrenceReviewRegressionTest.xml) | Both owner review tests failed before the fixes |
| Prompt 002: host tests, lint, build, device-test APK (snapshot 010) | [agents/042-test-writer-result.md](agents/042-test-writer-result.md), [evidence/010-snapshot.md](evidence/010-snapshot.md) | Pass: 635 host tests across 41 suites, 0 failed/skipped; lint 0 errors, 2 known warnings; schemas byte-identical. Earlier snapshot [009](evidence/009-snapshot.md) was superseded by repair round 1 |
| Prompt 002: final content (docs-only delta from 010) | [evidence/012-prose-delta-from-010.json](evidence/012-prose-delta-from-010.json), [evidence/012-content.json](evidence/012-content.json) | Prose only (8 docs); checks retained |
| Prompt 002: emulator (snapshot 010 APK) | [evidence/011-p002-emulator.md](evidence/011-p002-emulator.md), screenshots 17–29 | Pass: overview collapse/expand, row labels, en-US and en-GB pickers in both flows. Not on the device: the bug sequences (host only), the 200% second scroll, API 26–33 (K-6) |
| Prompt 002: code review | [reviews/006-code.md](reviews/006-code.md) | Gate closed on snapshot 010 including the emulator results (D044) |
| Prompt 002: CI on published head 525ec84 | [evidence/013-p002-publication.md](evidence/013-p002-publication.md) | Pass (all 3 required checks; 635 tests, lint 0 errors). Later heads: see PR #18 |
| Spoken TalkBack | — | Deferred as instructed |
