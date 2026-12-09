# Test writer brief (D006, W-tests)

Task docs/tasks/2026-12-09-pilot-old-profile-version, repo root C:/Users/mmiha/Programming/dfp-old.
Plan: plans/002-plan.md on top of agents/002-planner-result.md. Request: prompts/001.md.

Settled interface (being implemented in parallel by the implementer; do not edit production code):
- `PlannerText.versionLabel(versionName: String): String = "Version $versionName"` (commonMain, app.dayflow.planner)
- `App(tasks, lists, drafts, backHandler, versionName: String, dateChangeEffect = ..., ...)` — required, after backHandler
- `ProfileScreen(..., onOpenReview, versionName: String)`; the caption is a plain Text directly below the
  Log out row, no click action, no Role, not merged with Log out.

Owned files (edit only these):
- apps/mobile/composeApp/src/commonTest/kotlin/app/dayflow/planner/PlannerTextTest.kt — add a test that
  `versionLabel("0.1.0") == "Version 0.1.0"` and `versionLabel("1.2.0-beta.1") == "Version 1.2.0-beta.1"`, following the file's style.
- apps/mobile/composeApp/src/androidDeviceTest/kotlin/app/dayflow/acceptance/AcceptanceSupport.kt —
  `const val TEST_VERSION_NAME = "0.0.0-test"` and pass `versionName = TEST_VERSION_NAME` in `startApp`'s `App(...)` call (named argument).
- apps/mobile/composeApp/src/androidDeviceTest/kotlin/app/dayflow/acceptance/ProfileSemanticsAcceptanceTest.kt —
  new test: exactly one node with text `PlannerText.versionLabel(TEST_VERSION_NAME)`, displayed (scroll to it
  if needed), no click action, no Role (`SemanticsMatcher.keyNotDefined(SemanticsProperties.Role)`), its top at
  or below Log out's bottom, and the Log out node's text does not contain "Version". Extend the 360 dp / 200%
  test so the caption scrolls into view, is displayed and lies within the window width. Update the class KDoc.
  Keep existing assertions; never weaken them.

Do not run Gradle: the implementer is the only Gradle runner in this wave and the coordinator's check runner
compiles and runs your tests after the join. Read existing tests and helpers carefully so the code compiles.
Do not commit. Report: files changed, what each test proves, and anything you could not verify.
