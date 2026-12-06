**D010 verification: PASS.** The full build succeeded with no failures, and the fingerprint is unchanged. I edited no files.

**Command** (cwd `C:\Users\mmiha\Programming\Dayflow\apps\mobile`, run in Git Bash): `./gradlew --no-daemon --stacktrace --continue build --console=plain`
- This is the CI-equivalent from `docs/CI.md`, which uses the same flags and has no separate schema command. The `--console=plain` flag only affects log format.
- Start: 2026-12-06T18:19:54+02:00.
- Exit code 0, BUILD SUCCESSFUL in 6m 50s (wall time 6m51s). 156 actionable tasks: 41 executed, 115 up-to-date.

**Versions as printed**
- Gradle 9.8.1.
- Kotlin 2.4.10.
- JDK: OpenJDK 25.0.4.1 (build 25.0.4.1+-16960414-b635.79), which is the launcher JVM.
- Windows 11 (10.0.26300).

**Tasks seen executing in the log**
- `:composeApp:testAndroidHostTest`
- `:androidApp:assembleDebug`
- `:androidApp:assembleRelease`
- `:composeApp:assembleAndroidDeviceTest`, the device-test APK compile; it was not run on a device
- `:androidApp:lint`
- `:composeApp:lintAnalyzeAndroidHostTest`

`:composeApp:checkSharedSources` was UP-TO-DATE. It was not re-executed in this run, so its pass comes from Gradle's cache against unchanged inputs.

**Host tests** (XML in `composeApp/build/test-results/testAndroidHostTest/`)
- 74 classes, 1210 tests, 0 failures, 0 errors, 0 skipped.
- The count matches my earlier scoped run, as expected for the same content.

**Lint**
- `:androidApp:lint` completed. I did not parse the lint report, so I have no issue count.
- No lint failure appeared in the log: it has no `FAILED` and no `e:` or `error:` lines.

**Room schema check**
- `git status --short --untracked-files=all -- composeApp/schemas` shows only `?? .../5.json` both before and after the build.
- `5.json` is the new, uncommitted v5 schema. `git status` therefore cannot be empty until it is committed.
- A sha256 comparison of every schema JSON before and after the build is identical. Gradle neither regenerated nor changed any schema.
- The build kept `5.json` unchanged. Committing `5.json` is the remaining step for CI's "empty status" expectation.

**Fingerprint**
- Before: `73511121eb9e5774110840ddb5157ec2186fcb1a1a20dbfd66958945fff5d05f`.
- After: `73511121eb9e5774110840ddb5157ec2186fcb1a1a20dbfd66958945fff5d05f`.
- Both equal the frozen snapshot.

**Not run**
- No emulator or device tests.
- Node workflow tests and the tooling validator, which were outside this assignment.
- AC-74 (manifest has no INTERNET permission) has no automated check.

**Logs** (in `C:\Users\mmiha\AppData\Local\Temp\claude\s\212662658297\scratchpad\`)
- `d010-build.log`
- `d010-versions.txt`
- `d010-time.txt`
- `schemas-before.txt`
- `schema-status-before.txt`

The earlier D009 report (the scoped host run, 1210 tests passed) still stands.
