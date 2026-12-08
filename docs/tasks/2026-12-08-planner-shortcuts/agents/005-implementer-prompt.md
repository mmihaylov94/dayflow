# Implementer brief (D005, W-impl, new)

Task docs/tasks/2026-12-08-planner-shortcuts, branch feat/2026-12-08-planner-shortcuts (already checked out in
c:\Users\mmiha\Programming\Dayflow; work here, no worktree, no stash, no commits, no push).

Implement the final plan: [plan/002-final.md](../plan/002-final.md) → [agents/004-planner-revise-result.md](004-planner-revise-result.md).
Request: [prompts/001.md](../prompts/001.md). Design source: the committed `docs/task-flow-prototype.html`
(delta: `git diff d36d052 aa575f3 -- docs/task-flow-prototype.html`). Follow AGENTS.md architecture rules (no
android.*/dalvik.* in shared code; review androidx/java usage) and the relevant docs/DESIGN.md sections.

## Ownership

You own every production file in the plan's code map (under `apps/mobile/composeApp/src/commonMain/...`, the
`androidMain` TaskDateFormat override and CalendarLocale removal, and the generated Room `schemas/.../9.json`).
Do NOT edit any test source set (`commonTest`, `androidHostTest`, `androidDeviceTest`): a parallel test writer owns
them and writes against the plan's "Agreed interfaces" block. Keep those names and signatures exactly; if you must
deviate, stop and report the exact deviation instead of silently changing it. Do not edit `SwipeActionRow.kt` or
documentation (docs are a later phase). Leave `8.json` unchanged.

## Checks

You are the only Gradle user during this wave. From `apps/mobile` run focused checks: compile and
`./gradlew.bat :composeApp:checkSharedSources`, and `./gradlew.bat :androidApp:assembleDebug` (which generates the
v9 schema). You may run existing host tests (`:composeApp:testAndroidHostTest`) to see what your change breaks, but
report breakages rather than fixing test files. Device tests are not yours to run.

## Report

Files changed/added/removed; how each acceptance criterion (AC-TF45..61) is implemented; any deviation from the
agreed interfaces; checks run with exact commands and outcomes; existing tests you expect to break and why; open risks.
