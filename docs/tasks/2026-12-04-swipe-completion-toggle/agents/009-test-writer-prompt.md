Assignment: D009, dayflow-test-writer, W-test-writer, resume, phase verify (group G6; you are the sole check runner)
State: all non-audit writes are FROZEN.
- Fingerprint: a30aea3efc1ed781e716b3c00676759413a42add80d1c4fc0587bd55f2bf17c8
- Manifest: docs/tasks/2026-12-04-swipe-completion-toggle/evidence/001-content.json
- Diff: .dayflow/swipe-toggle-001.diff
- Running in parallel, read-only: the independent code reviewer (D010) and the docs updater (D011).
Goal: delivery-grade checks on this snapshot, following the dayflow-test rules.
1. From the repository root, run `node tools/workflow/fingerprint.mjs` immediately before and after the Gradle checks.
2. From `apps/mobile`, run `./gradlew build --console=plain`. It covers lint, release assemble, checkSharedSources and all host tests.
3. Then run `./gradlew :androidApp:assembleDebug --console=plain`.
Do not install anything on the emulator.
Ownership: READ ONLY. Do not edit any files. If a check fails, report it with evidence and do not fix it.
Return:
- environment (OS, Gradle, Kotlin, JDK as reported)
- each command, with exit status, host-test totals (tests/failures/skipped from build/test-results), lint errors and warnings, and the APK path
- the before and after fingerprints, and whether they match
- any failures or limitations
