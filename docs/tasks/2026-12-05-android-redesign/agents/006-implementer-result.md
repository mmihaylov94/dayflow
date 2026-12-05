I've applied T-05 and T-06. The planner now shows the outlined briefcase and the leaf. Compile, the shared-source check and all 305 existing host tests pass. I made no ViewModel, test, build or doc changes.

**Changed paths**
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\PlannerIcons.kt`
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\TaskEditorScreen.kt`

**1. T-05 leaf icon:** Personal Development now uses the outlined `eco` leaf in place of the interim `school` icon. Its path is copied from the pinned SVG at commit `10ecc14790612ca8fd164e3f4ffe9c16fc50d5b7`, leaving out the transparent rect. A comment next to the icon names the repo, path, commit and Apache 2.0. The header comment now names this second source. A script confirmed the SVG has one path and that it matches the Kotlin string exactly.

**2. T-06 labels:** Title, Category and Notes each have a visible label 4 dp above the field. The floating label is gone.
- **Label style:** same as the existing Week label (14/20 medium, `titleSmall`). It turns the error colour while the field shows an error.
- **Accessible names:** each field carries its label as hint text, which is how an Android edit box is normally labelled. I used hint text instead of a content description. On the emulator, a content description only showed up as a separate child node; the hint text sits on the edit box itself. A UI dump confirmed it: the "Review the budget" box has hint "Title", "Work Tasks" has hint "Category", and the empty Notes box has hint "Notes (optional)".
- **No double announcement:** the visible label's own semantics are cleared, so only the field's hint text names it.
- **Errors:** the error state, error text and error semantics on each field are unchanged.
- **Focus and scroll (D-29):** focus still lands on the field. The bring-into-view area now covers the label, the field and its error or counter, so the label scrolls into view too.
- No `TextFieldState` migration.

**3. Briefcase:** the solid briefcase in `01-planner-light.png` was out of date. I took that screenshot before switching the Work icon to `work_outline`. The new screenshot shows the outlined briefcase, the outlined leaf, and the other outlined icons.

**Checks:** from `apps/mobile`, I ran `./gradlew :composeApp:testAndroidHostTest :composeApp:checkSharedSources :androidApp:assembleDebug` once after the final edit. BUILD SUCCESSFUL, 305 tests, 0 failures, 0 errors. An earlier identical run, before I switched to hint text, also passed. I then installed the APK on emulator-5554, with no data cleared.

**Screenshots** in `c:\Users\mmiha\Programming\Dayflow\.dayflow\redesign-evidence\impl\`:
- `10-planner-light.png`: loaded planner.
- `11-edit-light.png`: edit editor with visible labels and empty Notes.
- `12-planner-loading-light.png`: taken by accident while the week was loading; it does show the loading state on the panel.

**Gaps**
- TalkBack speech isn't checked on a device. The UI dump only shows the hint text is set, and the exact announcement order is up to TalkBack. The UI review should confirm it.
- The label typography (14/20 medium) is my reading of DESIGN.md, which gives no specific label style.
- Still open from D004: keyboard insets, 3-button navigation, 200% text and 360 dp width, a device check of snackbar clearance, and Retry on a device.
