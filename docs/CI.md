# Pull request CI

[Dayflow CI](../.github/workflows/android-ci.yml) checks the source branch of every pull request
whose **target is `main`**. It checks out the exact `pull_request.head.sha`, so results correspond to
the proposed branch commit. It does not test GitHub's synthetic merge commit or wait for a merge.

## When it runs

Android CI runs when a PR targeting `main` is opened, receives a new source commit
(`synchronize`), or is reopened. Draft PRs and documentation-only commits run normally; there are
no path filters or draft skips. Title/description edits and draft/readiness changes do not start
runs or cancel checks already running. A new qualifying run cancels an older run for the same PR.
Closing or merging is not a trigger.

Retargeting an existing PR to `main` is an edit and does not trigger a run by itself. If current-head
checks are missing, close and reopen the PR (or push the next source commit) to run Android CI.
Missing required checks block merging. Existing branches must include this workflow change to use
these triggers; an older workflow revision can still run on metadata edits.

## Checks

The stable job name is **Android checks**. One Ubuntu 24.04 job uses Java 21, the repository Gradle
wrapper and explicitly installed SDK Platform 37.1 / Build Tools 36.0.0. It runs from `apps/mobile`:

~~~bash
./gradlew --no-daemon --stacktrace --continue build
~~~

This runs shared `commonTest` and Robolectric/Room host tests, the shared-source Android-import
check, Android lint, debug/release assembly and compilation of the device-test APK
(`assembleAndroidDeviceTest`). CI does not run the device tests, which need an emulator and are run
manually (see the README). Gradle continues independent work after a failure
to expose more diagnostics, but a failed required task still fails the job. The job also fails if
Room regenerates changed or new schema files that were not committed with the source change.

HTML/XML test and lint reports are uploaded even after failure when available and retained for
seven days. Find them in the workflow run's artifacts. These checks do not replace device/emulator
interaction, accessibility or persistence acceptance. There is no release signing, deployment or release upload.

Actions are pinned to verified commit SHAs. The token has read-only repository access, checkout
credentials are not retained, and no repository secrets are referenced. The workflow uses
`pull_request`, not a trusted `pull_request_target` execution context. Gradle uses GitHub's basic
cache provider; same-repository PRs can save PR-scoped caches, and forks restore only. This does not
enable Gradle's configuration cache or publish Build Scans. Update the SDK package pins alongside
`libs.versions.toml`/AGP changes, and review action release notes when updating their pins.

## Required merge check

The [Protect main ruleset](https://github.com/mmihaylov94/dayflow/rules/28598367) should require **Android checks** from GitHub Actions on the current commit. Keep the branch up to date with `main`. GitHub manages the ruleset separately from the workflow YAML.

## Monorepo CI (v3, planned)

Planned for [V3-02](V3_TASKS.md#v3-02--monorepo-tooling-contracts-package-and-path-aware-ci) (proposal P-88, pending owner review); nothing in this section is implemented. Until V3-02 merges, the behavior described above applies: Android checks runs on every pull request to `main`, with no path filters.

- **Android checks becomes path-aware.** The workflow keeps triggering on every pull request, runs a `changes` job and builds only for mobile, contracts, workflow or `.gitattributes` changes. An always-running gate job keeps the name **Android checks**, so the required check always reports and never stays Pending. Pushes to `main` and manual runs always build.
- **Backend checks is added** by V3-02 as a second workflow with its own always-running gate. Like Android checks, it runs all its jobs on pushes to `main` and on manual (`workflow_dispatch`) runs. It joins `ci.required_checks` in `kordrun.config.json` in that PR and the Protect main ruleset only after the PR merges.
- **Concurrency.** Each workflow's concurrency group will include the workflow name, so the two workflows never cancel each other.

The path maps, the gate pattern and the rejected alternatives are specified in [MONOREPO](MONOREPO.md#7-continuous-integration).

## Local verification

Use `.\gradlew.bat --no-daemon --stacktrace --continue build` from `apps/mobile` in PowerShell
(or `./gradlew` on Linux). Review `git status --short --untracked-files=all -- composeApp/schemas`
from that directory after building. An empty result means committed schemas still match.
For workflow syntax, run `actionlint .github/workflows/android-ci.yml` from the repository root.
The [task audit](https://github.com/mmihaylov94/dayflow/blob/fa2cb1dfca34626ac69db0d066b44aa349f39076/docs/tasks/2026-12-03-android-pr-ci/verification.md) records what was actually verified.

References: [pull request triggers and head SHA](https://docs.github.com/en/actions/reference/workflows-and-actions/events-that-trigger-workflows#pull_request),
[required status checks](https://docs.github.com/en/repositories/configuring-branches-and-merges-in-your-repository/managing-protected-branches/about-protected-branches#require-status-checks-before-merging),
[Gradle action configuration](https://github.com/gradle/actions/blob/v6.4.1/docs/setup-gradle.md).
