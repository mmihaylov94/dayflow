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
| Prompt 003: root cause probes | [evidence/p003/014-locale-probe.md](evidence/p003/014-locale-probe.md) (API 32, 36), [016](evidence/p003/016-locale-probe-api26.md) (API 26) | `fw` is ignored on API 26–32 and `rg=gbzzzz` gives Monday; formats are unchanged across 8 locales |
| Prompt 003: RED on unfixed code (API 32) | [evidence/p003/015-red-api32-instrument.txt](evidence/p003/015-red-api32-instrument.txt), [015-red-host](evidence/p003/015-red-host-MondayFirstLocaleTest.xml) | Both en-US device tests failed with headers Sunday to Saturday; the en-GB controls passed; 4 host tag tests failed |
| Prompt 003: host tests, lint, build, device-test APK (snapshot 018) | [agents/052-test-writer-result.md](agents/052-test-writer-result.md), [evidence/p003/017-host-MondayFirstLocaleTest.xml](evidence/p003/017-host-MondayFirstLocaleTest.xml), [evidence/018-content.json](evidence/018-content.json) | Pass: 636 host tests across 41 suites, 0 failed/skipped; lint 0 errors, 2 known warnings; schemas unchanged |
| Prompt 003: device regression `MondayFirstDatePickerAcceptanceTest` | [evidence/p003/017-green-emulator-5556.txt](evidence/p003/017-green-emulator-5556.txt) (API 32), [5558](evidence/p003/017-green-emulator-5558.txt) and its [run2](evidence/p003/017-green-emulator-5558-run2.txt) and [run3](evidence/p003/017-green-emulator-5558-run3.txt) (API 26), [5554](evidence/p003/017-green-emulator-5554.txt) (API 36) | Pass, 4 of 4 on API 32 and 36. On API 26 the first run timed out once (R3-3) and two reruns passed. Not run by CI |
| Prompt 003: manual acceptance, API 32, real system locale | [evidence/p003/019-api32-manual-acceptance.md](evidence/p003/019-api32-manual-acceptance.md), screenshots 30–44 | Pass: en-US and en-GB, both pickers. Monday first; 12/11/2026 and 11/12/2026; save and reopen select Dec 11. Locale restored to en-US |
| Prompt 003: final content (snapshot 021, comments and prose since 018) | [evidence/021-delta-from-018.json](evidence/021-delta-from-018.json), [evidence/p003/020-d057-check.log](evidence/p003/020-d057-check.log) | Compile plus `MondayFirstLocaleTest` 8 of 8; the snapshot 018 build and device results are retained |
| Prompt 003: code review | [reviews/007-code.md](reviews/007-code.md) | Gate closed on snapshot 021 including the manual acceptance (D058); its prose finding was applied in 022 ([delta](evidence/022-delta-from-021.json)) |
| Spoken TalkBack | — | Deferred as instructed |
