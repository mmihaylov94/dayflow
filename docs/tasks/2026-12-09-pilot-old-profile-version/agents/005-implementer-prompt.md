# Implementer brief (D005, W-impl)

Task docs/tasks/2026-12-09-pilot-old-profile-version, repo root C:/Users/mmiha/Programming/dfp-old,
branch feat/2026-12-09-pilot-old-profile-version. Plan: plans/002-plan.md (corrections) on top of
agents/002-planner-result.md (code map, settled interface, docs list). Request: prompts/001.md.

Owned files (edit only these):
- apps/mobile/androidApp/build.gradle.kts — `buildFeatures { buildConfig = true }` with a short comment
- apps/mobile/androidApp/src/main/kotlin/app/dayflow/MainActivity.kt — pass `versionName = BuildConfig.VERSION_NAME`
- apps/mobile/composeApp/src/commonMain/kotlin/app/dayflow/App.kt — required `versionName: String` after
  `backHandler` on `App` and `PlannerRoot` (positional call at ~117: matching slot or named), passed to ProfileScreen; KDoc
- apps/mobile/composeApp/src/commonMain/kotlin/app/dayflow/planner/PlannerText.kt — `fun versionLabel(versionName: String): String = "Version $versionName"` in the function section with a Profile/D-75 comment
- apps/mobile/composeApp/src/commonMain/kotlin/app/dayflow/planner/ProfileScreen.kt — `versionName: String` appended last;
  plain `Text` after the Log out row as a direct child of the outer Column: bodySmall, onSurfaceVariant,
  TextAlign.Center, fillMaxWidth, top padding 8.dp; no semantics/clickable/contentDescription; KDoc update
- Docs: docs/task-flow-prototype.html (Profile canvas: caption directly under Log out), docs/DESIGN.md,
  docs/V1_SPEC.md (AC-TF11 → (H, D, M)), docs/DECISIONS.md (D-75 per plan 002 item 2; Updated date
  2026-12-09), docs/ARCHITECTURE.md (lines ~89 and ~96), README.md (~128 and ~160 mandatory); check
  docs/IMPLEMENTATION_PLAN.md and DESIGN.md's implementation-status area for Profile wording. Describe
  the caption as delivered only for code you implemented; manual device acceptance is still pending.

Not yours (test writer, in parallel): PlannerTextTest.kt, androidDeviceTest AcceptanceSupport.kt
(passes `versionName = TEST_VERSION_NAME`, `const val TEST_VERSION_NAME = "0.0.0-test"`) and
ProfileSemanticsAcceptanceTest.kt. Do not touch tests or docs/tasks/.

Gradle: you are the only writer allowed to run Gradle in this wave (cwd apps/mobile, one command at a
time). Run `./gradlew.bat :androidApp:assembleDebug` and `./gradlew.bat :composeApp:checkSharedSources`
to confirm the buildConfig DSL and compilation. Do not run `build` or device-test compilation (it
depends on the test writer's AcceptanceSupport change); the coordinator's check runner does that after
the join. If `buildConfig` is rejected by AGP 9.4.1, use the plan's PackageManager fallback and report it.

Do not commit, push or publish. Report: files changed with a one-line summary each, commands run with
exit status, any deviation from the plan and why, and open limitations.
