# Test writer result (D006, W-tests aa2e943a53848a14f) — completed

Actual report as returned in the completion notification:

---

Files changed (no Gradle run, per brief; nothing compiled or executed):

1. `apps/mobile/composeApp/src/commonTest/kotlin/app/dayflow/planner/PlannerTextTest.kt` — added `theVersionLabelIsTheWordVersionBeforeTheVersionName`: asserts `versionLabel("0.1.0") == "Version 0.1.0"` and `versionLabel("1.2.0-beta.1") == "Version 1.2.0-beta.1"`.

2. `apps/mobile/composeApp/src/androidDeviceTest/kotlin/app/dayflow/acceptance/AcceptanceSupport.kt` — added `const val TEST_VERSION_NAME = "0.0.0-test"`; `startApp` passes `versionName = TEST_VERSION_NAME` to `App(...)` (named argument).

3. `apps/mobile/composeApp/src/androidDeviceTest/kotlin/app/dayflow/acceptance/ProfileSemanticsAcceptanceTest.kt`:
   - New test `theVersionCaptionIsPlainTextBelowLogOutAndNotPartOfIt`: proves the label equals `"Version 0.0.0-test"`; exactly one node carries it; it is displayed after scrolling; no click action; no Role (`SemanticsMatcher.keyNotDefined(SemanticsProperties.Role)`); its top is at or below Log out's bottom; Log out's merged text does not contain "Version" (not merged).
   - 360 dp / 200% test extended: scrolls the caption into view, asserts displayed, and asserts its window bounds lie within `0..windowWidth`. All existing assertions kept.
   - Class KDoc updated; added `onAllNodesWithText` import.

Not verified:
- `PlannerText.versionLabel`, the `versionName` parameter on `App`, and the caption in `ProfileScreen` are the implementer's work and did not exist yet in the code I read; compilation depends on them matching the settled interface.
- Actual on-device semantics; if the caption ends up merged, clickable or given a Role, the new device test should fail.
- No other test code calls `App(` or `ProfileScreen(` (only comments in `HarnessSmokeTest.kt` and `AcceptanceHostActivity.kt`).
- No commit made.

usage: subagent_tokens 34768, tool_uses 13, duration_ms 34203
