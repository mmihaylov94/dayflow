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
| Spoken TalkBack | — | Deferred as instructed |
