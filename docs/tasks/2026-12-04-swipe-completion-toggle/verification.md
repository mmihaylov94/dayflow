# Verification index

**Environment:**
- Windows 11 amd64
- Gradle 9.8.1 and Kotlin 2.4.10
- Daemon toolchain configured for Java 21; launcher JVM 25.0.4.1. The daemon JVM was not confirmed separately.
- Node v26.13.1
- emulator-5554: Pixel_8 AVD, Android 16, gesture navigation

Fingerprints cover tracked and nonignored files except docs/tasks/. They include the user's untracked draft docs/DESIGN.md, which never changed during the task and is not committed.

| Content | Check | Outcome | Evidence |
| --- | --- | --- | --- |
| Integrated join (before the freeze) | `testAndroidHostTest --tests 'app.dayflow.planner.*'` | Pass: 204 tests, 0 failures. One test was renamed first because of the Windows path-length limit. | agents/008-test-writer-result.md |
| Snapshot 1, a30aea3e… (evidence/001-content.json) | `gradlew build` and `assembleDebug` | Pass: 302 host tests, 0 failures. Lint: 0 errors, 2 expected warnings. Fingerprint stable. | agents/009-test-writer-result.md |
| Snapshot 2, 7c789897… (evidence/002-content.json; repair round 1) | `gradlew build` and `assembleDebug` | Pass: 304 tests, 0 failures. Lint unchanged. Fingerprint stable. | agents/015-test-writer-result.md |
| Snapshot 2 APK | Emulator acceptance | Toggle flow passed. **Stuck-row defect found** (3 of 12 swipes). That led to repair round 3 (Q1, K10). | evidence/004-emulator-snapshot2.md |
| Snapshot 3, 369593a5… (evidence/003-content.json; repair round 2) | `gradlew build` and `assembleDebug` | Pass: 305 tests, 0 failures. `checkSharedSources` executed. Fingerprint stable. | agents/019-test-writer-result.md |
| **Snapshot 4, 37d837e8… (evidence/005-content.json; round 3, final code)** | `gradlew build` and `assembleDebug` | **Pass: 305 tests, 0 failures. Lint: 0 errors, 2 expected warnings. Fingerprint stable.** | agents/021-test-writer-result.md |
| **Snapshot 4 APK** | Emulator acceptance and stuck-row regression | **Pass:** 24 of 24 toggle swipes returned to rest. Checkbox, position and count were correct after each swipe. The task stayed incomplete after an offline restart. Both reveals showed. The right-to-left dialog worked, and a short drag did nothing. | evidence/006-emulator-snapshot4.md |
| Docs, 084f5f61… (evidence/007-content.json) | Comparison with 005: only 5 Markdown files changed. `node tools/workflow/validate.mjs` run. | Pure prose delta; validator passed. The reviewer confirmed D021 and evidence 006 still apply (D022, item 6). | evidence/008-docs-apply.md; agents/022-reviewer-result.md |
| **Final content, ddb9682c… (evidence/009-content.json)** | Comparison with 007: only docs/V1_SPEC.md changed (the reviewer's exact D1 wording) | Pure prose delta. Snapshot-4 checks and emulator evidence retained (K11). | decisions.md K11 |

## Not run and limitations
- **Host-tested only:** failure and Retry paths, the deferred deletion Retry and a failed swipe reopen cannot be induced on a device.
- **No automated UI test for the stuck-row fix:** there is no Compose UI-test setup (automation obstacle, K10). An `enabled` flip during an active drag was verified by code reading only.
- **Not run on device:** TalkBack, large text and dark theme.
- **No RED run on old code:** the new regression tests were not run against the pre-change ViewModel. The reviewer's reading (D010) identifies which of them fail on the old code.
- **Not run:** the Node workflow test suite. No workflow code changed; the validator was run.
- **Remote CI:** hosted `Android checks` and `Workflow tooling` results for the PR head are recorded in delivery.md.
