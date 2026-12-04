# Verification index

Environment: Windows 11 amd64; Gradle 9.8.1, Kotlin 2.4.10, daemon toolchain configured Java 21 (launcher JVM 25.0.4.1; daemon JVM not separately confirmed); Node v26.13.1; emulator-5554 Pixel_8 AVD, Android 16, gesture navigation.

| Content | Check | Outcome | Evidence |
| --- | --- | --- | --- |
| Snapshot 1, fingerprint 543589ad… (manifest evidence/002-content.json) | `gradlew build` (lint, release assemble, checkSharedSources, host tests) + `assembleDebug` | Pass: 282 host tests, 0 failures; lint 0 errors / 2 expected warnings; fingerprint unchanged | agents/009-test-writer-result.md |
| Snapshot 1 | Emulator acceptance (editor, dialog, colours light/dark, dismissals, swipe directions, offline restart) | Pass | evidence/003-emulator-snapshot1.md |
| Snapshot 2 (repair round 1), fingerprint b7341966… (manifest evidence/005-content.json) | Planner-scoped + full `testAndroidHostTest` (pre-freeze, same content) | Pass: 292 tests, 0 failures | agents/014-test-writer-result.md |
| Snapshot 2 | `gradlew build` + `assembleDebug` | Pass: 292 host tests, 0 failures; lint 0 errors / 2 expected warnings; fingerprint unchanged before/after | agents/015-test-writer-result.md |
| Snapshot 2 | Emulator gesture acceptance (scroll, diagonal, short/fast/abandoned drags, taps, checkbox, directions, rotation, edges, deletes, offline restart) | Pass; edge drags go to system Back (documented known limit); post-delete flicker not observable on device (host-tested) | evidence/006-emulator-snapshot2.md |
| Docs content, fingerprint 321b964f… (manifest evidence/007-content.json) | Delta vs snapshot 2 = 7 Markdown files only (CLAUDE.md, README.md, docs/ARCHITECTURE, DATA_MODEL, DECISIONS, IMPLEMENTATION_PLAN, V1_SPEC); `node tools/workflow/validate.mjs` | Pure prose delta; validator passed. Snapshot-2 build/test/emulator evidence retained for unchanged code; docs delta reviewed by W-reviewer (D016 patch review, D017 applied-diff review) | evidence/004-docs-patch-modifications.md; agents/016-reviewer-result.md; agents/017-reviewer-result.md |
| Snapshot 2 build (code unchanged) | Repaired-build held-drag reveals (D017 finding 1, option B) | Pass: trash at right edge, checkmark at left edge; release under threshold fires nothing | evidence/008-emulator-reveals-repaired.md |
| Final content, fingerprint eb9a9299… (manifest evidence/009-content.json) | Delta vs 321b964f = docs/IMPLEMENTATION_PLAN.md only (reviewer D017 optional sentence, exact text) | Pure prose delta; delta vs snapshot 2 still the same 7 Markdown files | agents/017-reviewer-result.md; decisions.md |

Not run / limitations: failure and Retry paths cannot be induced on device (host-tested only); no TalkBack or large-text pass; Node workflow test suite not run (no workflow code changed; validator run because CLAUDE.md changed); hosted "Android checks" is recorded in delivery.md for the PR head.
