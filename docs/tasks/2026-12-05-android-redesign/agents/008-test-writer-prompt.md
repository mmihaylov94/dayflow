Assignment: D008, dayflow-test-writer, W-tests, resume, verify (sole check runner)

Goal and done condition: run the verification route for the frozen snapshot using the dayflow-test skill and return an evidence report. Done when the check has run and you report command, environment, counts and before/after fingerprints.

State: snapshot frozen. Fingerprint 4399466ff89381ed198a7ecf73ddefe31e84c30b5379d719f439b898194f2835. Manifest docs/tasks/2026-12-05-android-redesign/evidence/001-content.json. Full product/test diff vs base 90fa682: .dayflow/redesign-full.diff. No writers active. Parallel peers: an independent code reviewer and a read-only docs updater (no commands). The coordinator will use adb only (no Gradle) on emulator-5554 during your run; do not install to devices.

Route (one per snapshot): from apps/mobile run the full ./gradlew build once (lint, release assemble, shared-source check, host tests). Justification: shared UI, theme, Android host activity and new test files changed; build covers lint plus the host suite, so do not also run testAndroidHostTest or assembleDebug separately. Record node tools/workflow/fingerprint.mjs (from repo root) immediately before and after.

Ownership: READ ONLY for repository files (no fixes). Do not write task records; return the evidence in your report.

Return: outcome; command and working directory; OS/JDK (daemon) info; exit status; host-test totals (from composeApp/build/test-results/testAndroidHostTest/), lint result/warnings (report paths); fingerprint before/after; failures with excerpts; limitations.
