# Pull request CI

[Dayflow CI](../.github/workflows/android-ci.yml) checks the source branch of every pull request
whose **target is `main`**. It checks out the exact `pull_request.head.sha`, so results correspond to
the proposed branch commit. It does not test GitHub's synthetic merge commit or wait for a merge.

## When it runs

Opening a PR, pushing commits, reopening it, marking it ready or editing it triggers the workflow.
The edit event also covers retargeting a PR to `main`. Draft PRs run normally. There are no path
filters or draft-only skips, so a required check will not remain missing on documentation-only PRs.
A newer run cancels an older run for the same PR. Closing/merging a PR is not a trigger.

## Checks

The stable job name is **Android checks**. One Ubuntu 24.04 job uses Java 21, the repository Gradle
wrapper and explicitly installed SDK Platform 37.1 / Build Tools 36.0.0. It runs from `apps/mobile`:

~~~bash
./gradlew --no-daemon --stacktrace --continue build
~~~

This runs shared `commonTest` and Robolectric/Room host tests, the shared-source Android-import
check, Android lint and debug/release assembly. Gradle continues independent work after a failure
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

It has its own concurrency group, so it never cancels Android checks, which are unchanged. The opt-in
real scheduled-task and real-Claude tests do not run there. These checks are not required by any
repository rule; making them required is a separate GitHub setting, to be chosen after a hosted run
using the exact check names above.

Hosted results are recorded per pull request in the task's delivery record, not in this guide.

## Merge requirement and activation

The file must be committed to a branch and included in a PR targeting `main` for its first hosted run.
After that run succeeds, merge the workflow through normal review. Existing PRs may need to bring in
the workflow from `main` and push an update to get their first run; no old result is invented.

Running CI and requiring CI are separate GitHub settings. To block merging on failed/missing CI,
add **Android checks** from GitHub Actions to the existing `main` ruleset's required status checks.
Select the exact check GitHub presents after the first run; keep the job name stable. Require branches
to be up to date if checks must cover the latest `main` incorporated into the source branch. This
workflow deliberately checks the source commit; it does not itself prove compatibility with later
changes to `main`. Manual closing without merging is separate from merge protection.

No repository rule is changed by adding this file. Hosted execution and rule activation must be
recorded separately; a local Gradle build is not proof of a successful GitHub-hosted run.

## Local verification

Use `.\gradlew.bat --no-daemon --stacktrace --continue build` from `apps/mobile` in PowerShell
(or `./gradlew` on Linux). Review `git status --short --untracked-files=all -- composeApp/schemas`
from that directory after building. An empty result means committed schemas still match.
For workflow syntax, run `actionlint .github/workflows/android-ci.yml` from the repository root.
The [task audit](tasks/2026-12-03-android-pr-ci/verification.md) records what was actually verified.

References: [pull request triggers and head SHA](https://docs.github.com/en/actions/reference/workflows-and-actions/events-that-trigger-workflows#pull_request),
[required status checks](https://docs.github.com/en/repositories/configuring-branches-and-merges-in-your-repository/managing-protected-branches/about-protected-branches#require-status-checks-before-merging),
[Gradle action configuration](https://github.com/gradle/actions/blob/v6.4.1/docs/setup-gradle.md).
