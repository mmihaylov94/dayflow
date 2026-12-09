# D001 — kordrun:implementer (W-implementer), lightweight route

Task: docs/tasks/2026-12-09-pilot-new-profile-version (feature, branch feat/2026-12-09-pilot-new-profile-version).
Request: prompts/001.md. Coordinator defaults C1–C9: decisions/001-coordinator-defaults.md (read it; follow it).
Lightweight route: no planner or critic; you own code, focused tests and the affected docs.

## Goal

Below "Log out" on the Profile tab, show a small centered caption "Version <versionName>" (e.g. "Version 0.1.0") in the
secondary text color. The value comes from the Android app's `versionName` in `apps/mobile/androidApp/build.gradle.kts`
and is passed into the shared `ProfileScreen` as a parameter. Shared code must not reference Android APIs.

## Code map (verified by the coordinator)

- `apps/mobile/androidApp/build.gradle.kts`: `defaultConfig.versionName = "0.1.0"`. Enable `buildFeatures { buildConfig = true }` (C2).
- `apps/mobile/androidApp/src/main/kotlin/app/dayflow/MainActivity.kt` (~line 100): calls `App(...)`; pass `versionName = BuildConfig.VERSION_NAME`.
- `apps/mobile/composeApp/src/commonMain/kotlin/app/dayflow/App.kt`: `App(...)` (line ~97) → `PlannerRoot(...)` → `ProfileScreen(...)` (line ~396). Thread a required `versionName: String` (C3); update the KDoc.
- `apps/mobile/composeApp/src/commonMain/kotlin/app/dayflow/planner/ProfileScreen.kt`: add `versionName: String` parameter; render the caption after the Log out `ProfileRow` inside the same scrolling `Column` (C5, C6); update the KDoc.
- `apps/mobile/composeApp/src/commonMain/kotlin/app/dayflow/planner/PlannerText.kt`: add `fun versionCaption(versionName: String): String` in the Profile section (C4).
- Theme: `LocalDayflowColors.current.secondaryText` (`theme/DayflowTheme.kt`).
- `apps/mobile/composeApp/src/androidDeviceTest/kotlin/app/dayflow/acceptance/AcceptanceSupport.kt` (~line 59) calls `App(...)`: pass a fixed test version string. Check every other `App(` / `ProfileScreen(` call site compiles.
- `apps/mobile/composeApp/src/androidDeviceTest/.../ProfileSemanticsAcceptanceTest.kt`: add the caption case (C8). Make sure the existing "Log out is the last row" test still holds (the caption is not a row).

## Tests

- Host test in `apps/mobile/composeApp/src/commonTest/...` for `PlannerText.versionCaption` formatting (e.g. "0.1.0" → "Version 0.1.0"; another value such as "1.2.3-beta" → "Version 1.2.3-beta"). Put it beside the existing PlannerText assertions (e.g. `WeeklyPlannerNavigationTest.kt` ~line 291 asserts `PlannerText.LOG_OUT`) or in a small new test class — your choice.

## Docs (C7)

Update the docs that describe the Profile page: `docs/V1_SPEC.md` AC-TF11, `docs/DESIGN.md` (line ~14 and any Profile section),
`docs/task-flow-prototype.html` `profile()` (add the caption below Log out, matching the app), `docs/DECISIONS.md` (add the
next decision ID recording this owner-requested addition: caption text, source of the value, shared parameter, accessibility),
and any other doc line that enumerates Profile page contents (grep README.md, docs/ARCHITECTURE.md, docs/PRODUCT_SPEC.md,
docs/ROADMAP.md, AGENTS.md). Keep edits minimal and factual; do not describe undelivered behavior.

## Exclusions

No other Profile changes, no new dependencies beyond the BuildConfig feature, no networking, no localization infrastructure,
no changes under docs/tasks/ (the coordinator owns the audit). Do not commit, push or open a PR.

## Acceptance criteria

1. The Profile page shows "Version 0.1.0" (from Gradle `versionName`) centered below Log out, small, in the secondary text color.
2. `ProfileScreen` and `App` receive the version as a `String` parameter; no Android API in shared source sets (`checkSharedSources` passes).
3. `PlannerText.versionCaption` holds the text; a commonTest host test covers its formatting.
4. TalkBack reads the caption once as plain text: no button role, no click action, not merged into the Log out row.
5. Docs describing the Profile page are updated consistently.

## Checks (scoped, you may run them; the coordinator runs the recorded verification afterwards)

From `apps/mobile`: `./gradlew.bat :composeApp:testAndroidHostTest --tests "<your test class>"`, `./gradlew.bat :composeApp:checkSharedSources`,
and a compile of the app and device tests (e.g. `./gradlew.bat :androidApp:assembleDebug :composeApp:assembleAndroidDeviceTest` if that task exists).
Do not run Gradle concurrently with another Gradle process. Do not touch the emulator; the coordinator does device acceptance.

## Report

List changed files, the exact checks you ran with their outcomes, and any limitation or deviation from C1–C9 with reasons.
