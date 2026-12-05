Assignment: D040, dayflow-test-writer, W-tests, resume, phase verify (repair round 1 recheck, prompt 003).
Goal: Final verification of the frozen snapshot 529493386edf93e8deb912a3e617f1854ae5145a811e2ee0f9cdfb9401af8eb9 (manifest docs/tasks/2026-12-05-android-redesign/evidence/014-content.json). Since your D039 runs, the coordinator applied a prose-only docs patch (README, docs/*.md). Restoring the old docs did not reproduce your recorded 41f4020e fingerprint, so the device evidence is rerun on this exact snapshot (decision P3-15).
1. Print the fingerprint; it must equal 529493386edf93e8deb912a3e617f1854ae5145a811e2ee0f9cdfb9401af8eb9.
2. Full CI-equivalent build with --rerun-tasks from apps/mobile, plus the schema status check.
3. Debug-APK dex check.
4. Install the freshly built device-test APK on emulator-5554 and run R (font 1.0, portrait), then V (font 2.0, landscape, Gboard), once each. Prefix the saved outputs with the fingerprint, and overwrite .dayflow/p003-evidence/{R,V}-instrument.txt and {R,V}-logcat.txt. Clear /sdcard/Download/dayflow-acceptance before the runs, pull the screenshots to .dayflow/p003-evidence/screens/ (replace them), then clear it again.
5. Restore the settings, uninstall the test package, and verify.
6. Print the fingerprint after; it must still equal 529493386edf93e8deb912a3e617f1854ae5145a811e2ee0f9cdfb9401af8eb9.
Write the report docs/tasks/2026-12-05-android-redesign/evidence/015-p003-final-checks.md, with the same fields as 013 plus the R/V results and the key V bounds.
Ownership: NO source writes; only that report. Use only emulator-5554, with MSYS_NO_PATHCONV=1. You are the only check runner.
Return: outcome, the report path, results, fingerprints before and after (about 200 words).
