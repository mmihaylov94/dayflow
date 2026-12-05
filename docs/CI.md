# Pull request CI

[Dayflow CI](../.github/workflows/android-ci.yml) checks the source branch of every pull request
whose **target is `main`**. It checks out the exact `pull_request.head.sha`, so results correspond to
the proposed branch commit. It does not test GitHub's synthetic merge commit or wait for a merge.

## When it runs

Both workflows run when a PR targeting `main` is opened, receives a new source commit
(`synchronize`), or is reopened. Draft PRs and documentation-only commits run normally; there are
no path filters or draft skips. Title/description edits and draft/readiness changes do not start
runs or cancel checks already running. A new qualifying run cancels an older run for the same PR.
Closing or merging is not a trigger.

Retargeting an existing PR to `main` is an edit and does not trigger a run by itself. If current-head
checks are missing, close and reopen the PR (or push the next source commit) to run both workflows.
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

## Workflow tooling CI

[Workflow tooling CI](../.github/workflows/workflow-tools.yml) checks the repository's Node workflow
tooling on pull requests targeting `main`. It uses the same triggers as Android checks (drafts
included), checks out the exact `pull_request.head.sha` and runs Node 22 without installing packages.
Two matrix jobs, **Workflow tooling checks (Linux)** (ubuntu-24.04) and **Workflow tooling checks
(Windows)** (windows-2025), each run:

~~~bash
node --test tools/workflow/workflow.test.mjs tools/workflow/agent-audit.test.mjs tools/workflow/collector.test.mjs
node tools/workflow/validate.mjs
~~~

It has its own concurrency group, so it never cancels Android checks. The opt-in real scheduled-task
and real-Claude tests do not run there. Both tooling jobs are required by the active `main` ruleset,
alongside Android checks.

Hosted results are recorded per pull request in the task's delivery record, not in this guide.

## Required merge checks

The active [Protect main ruleset](https://github.com/mmihaylov94/dayflow/rules/28598367) requires
these exact check names from GitHub Actions (app ID 15368), verified on 2026-12-05:

- **Android checks**
- **Workflow tooling checks (Linux)**
- **Workflow tooling checks (Windows)**

Branches must be up to date with `main`, and the ruleset has no bypass actors. Pull requests remain
required; branch deletion and force pushes remain blocked. Manual closing without merging is separate.
Preserve the stable job names and verify checks for the current PR head before merging.

Workflow files define execution; the GitHub ruleset separately enforces merge requirements.
The task audit contains [before](tasks/2026-12-05-required-ci/evidence/ruleset-before.json) and
[after](tasks/2026-12-05-required-ci/evidence/ruleset-after.json) ruleset snapshots.
A local test pass does not prove a hosted run passed. These workflows check the source commit;
the up-to-date rule ensures later changes to `main` must be incorporated before merging.

## Local verification

Use `.\gradlew.bat --no-daemon --stacktrace --continue build` from `apps/mobile` in PowerShell
(or `./gradlew` on Linux). Review `git status --short --untracked-files=all -- composeApp/schemas`
from that directory after building. An empty result means committed schemas still match.
For workflow syntax, run `actionlint .github/workflows/android-ci.yml .github/workflows/workflow-tools.yml` from the repository root.
The [task audit](tasks/2026-12-03-android-pr-ci/verification.md) records what was actually verified.

References: [pull request triggers and head SHA](https://docs.github.com/en/actions/reference/workflows-and-actions/events-that-trigger-workflows#pull_request),
[required status checks](https://docs.github.com/en/repositories/configuring-branches-and-merges-in-your-repository/managing-protected-branches/about-protected-branches#require-status-checks-before-merging),
[Gradle action configuration](https://github.com/gradle/actions/blob/v6.4.1/docs/setup-gradle.md).
