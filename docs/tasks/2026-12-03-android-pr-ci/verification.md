# Verification

Recorded 2026-12-03T19:48:54.580536+00:00. Windows 11 / PowerShell. All commands used the isolated workflow checkout on
feat/android-pr-ci, based on main 7adaeb9af66eeae878f76894d74ace82f73d7766.

## Workflow configuration

- `go run github.com/rhysd/actionlint/cmd/actionlint@v1.7.12 -shellcheck= -pyflakes= .github/workflows/android-ci.yml`:
  PASS, exit 0. YAML, workflow expressions and action inputs validated. External shellcheck/pyflakes
  were disabled; the nontrivial shell step was executed separately below.
- `node tools/workflow/validate.mjs`: PASS.
- `git diff --check`: PASS. 32 local Markdown links/anchors resolve.
- Action releases resolved through official GitHub APIs and action.yml inputs read at their pins.
- Linux wrapper file is executable in Git (mode 100755).

## Android checks

From apps/mobile, with process-local ANDROID_HOME/ANDROID_SDK_ROOT pointing at the installed Windows SDK:

- `.\gradlew.bat --version`: Gradle 9.8.1; launcher JBR 25.0.4.1; daemon JVM criteria Java 21.
- `.\gradlew.bat --no-daemon --stacktrace --continue build`: PASS in 4m 12s,
  126 tasks executed. Shared-source check, common/Room host tests, lint and debug/release assembly ran.
- XML results: 8 suites, **98 tests**, zero failures/errors/skips.
- Existing lint findings: OldTargetApi and MissingApplicationIcon. Lint passed; these were not hidden
  or converted into new suppressions. Existing AGP deprecation/strip messages remain informational.
- Built androidApp/build/outputs/apk/debug/androidApp-debug.apk and
  androidApp/build/outputs/apk/release/androidApp-release-unsigned.apk.
- `git status --short --untracked-files=all -- apps/mobile/composeApp/schemas` from root: empty.
  No tracked or nonignored app file changed during validation.

The repository fingerprint observed during the build and again after completion was
5efcdbe7e7d799a2204503b575b96d17e855a5b58801d038b6a01b782292a9bd.
After a documentation-only correction (no release signing, while debug signing remains normal),
final content fingerprint is e6423ad3e261295ddc91530cae893c5d4e71ff38b06244aae0c55ad1e2fd5c34. YAML, source, tests and build inputs did not change;
earlier build/actionlint evidence remains applicable. Task audit edits are outside the fingerprint.

## Schema guard

The exact workflow Bash block ran under Git Bash in a temporary Git repository with an apps/mobile
layout. Unchanged schemas exited 0; a modified tracked schema and a new untracked schema each exited 1
with the expected error. All three behavior assertions passed. The first harness exited 1 during
cleanup of read-only Windows Git objects; native PowerShell cleanup subsequently removed only the
verified test directory. This was a fixture cleanup issue, not a workflow check failure.

## Limits

No hosted GitHub Actions run, Ubuntu runner/SDK provisioning, emulator/device test or required-check
rule activation was performed. No commit/push/PR was requested for this new task. Local success is
not a claim that hosted CI has run. The workflow is ready for publication and its first real PR run.

## Publication preflight

2026-12-03: Current fingerprint e6423ad3e261295ddc91530cae893c5d4e71ff38b06244aae0c55ad1e2fd5c34
still matches the reviewed content. Reuse the local checks above; only task audit files changed.
The user now authorized publication; the earlier local-only limit describes the initial phase.
Hosted execution remains pending until the PR is opened and its checks finish.

## First GitHub-hosted run

2026-12-03: [Run 47190560899](https://github.com/mmihaylov94/dayflow/actions/runs/47190560899)
completed successfully at 20:01:02 UTC for source commit
9b7ff02a247e51f7f7f73bf145c5fb6b4244b62c on PR #6. Started at 19:56:50 UTC.
Ubuntu 24.04 setup, Java/Android SDK setup, Gradle wrapper validation, the full build,
Room schema consistency and report upload all passed.
Downloaded android-reports-pr-6-1 and parsed the hosted JUnit XML: 8 suites, 98 tests,
zero failures, errors or skips. The Android lint HTML report is present.

The ruleset has no required-status-check rule; legacy branch protection returns 404.
The workflow inventory contains Dayflow CI only, and the commit has Android checks only,
with no external status contexts. These settings were inspected, not changed.

One audit-only closure commit follows. Its own hosted checks must pass before readiness;
the final SHA and run result belong in the PR/final report, avoiding recursive audit commits.
