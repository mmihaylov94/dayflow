# 012 Prompt 003 emulator acceptance (coordinator index)

Covers [prompts/003.md](../prompts/003.md). Exact check reports: [013](013-p003-checks.md) (first snapshot) and [015](015-p003-final-checks.md) (final snapshot, used here). The screenshots and logs from the final run are in [p003/](p003/).

## Snapshot and device

- **Code snapshot:** fingerprint `529493386edf93e8deb912a3e617f1854ae5145a811e2ee0f9cdfb9401af8eb9` ([014-content.json](014-content.json)), base `8d9b8ea`.
- **Docs-only delta:** the published content is `c535a9d6…` ([016-content.json](016-content.json)). It changes only README.md, docs/DECISIONS.md and docs/IMPLEMENTATION_PLAN.md. The reviewer confirmed this delta (D042, decision P3-17).
- **Device:** Pixel 8 profile emulator `emulator-5554`, Android 16 (API 36), 1080×2400 at 420 dpi, Gboard (`com.google.android.inputmethod.latin`). A physical device was also attached and was not used.
- **Method:** a test-only instrumented harness (`composeApp/src/androidDeviceTest`). It hosts the production `App(tasks, backHandler)` root, with the real ViewModel and screens, around `FakeTaskOperations` in `AcceptanceHostActivity`. This activity copies MainActivity's `adjustResize`, edge-to-edge dark status bar and light theme parent.
- **Fidelity limits:** there is no `DayflowApplication` and no night launch theme. Content is set after the activity resumes. The fake returns at once, so in-flight states are never shown. Compose runs on a test clock while Gboard animates in real time, so the tests prove end states, not production timing.
- **Production isolation:** the debug APK's dex has no `FakeTaskOperations`, `app/dayflow/acceptance` or `app/dayflow/testing` (control: `WeeklyPlannerViewModel` is found). The release APK was not dex-checked (P3-8).
- **Taps:** real taps use `input tap` through the window manager. Bounds are logged in px under the logcat tag `DayflowAcceptance`.

## Retry (RetryAcceptanceTest, font scale 1.0, portrait): 6/6 pass

Each scenario asserts that one Retry makes exactly one further call, that the call succeeds, and that the stored data is preserved. The stored `Task` values are compared whole; R5 compares everything except `completedAt` and `updatedAt`. Output: [p003/R-instrument.txt](p003/R-instrument.txt), [p003/R-logcat.txt](p003/R-logcat.txt).

| ID | Failure injected | Before Retry | After one Retry | Screenshot |
| --- | --- | --- | --- | --- |
| R1 load | `failObserve` | "Couldn't load tasks for this week." with Try again; 1 observeWeek call | 2 calls (both the current week), 1 active observer, the row is shown, the stored task is unchanged | [r1](p003/r1-retry-before-after.png) |
| R2 save (create) | one `saveFailures` | banner "Couldn't save the task. Your changes are still here."; createCalls 1; nothing stored; fields kept | createCalls 2, second draft equals the first, one task stored with its title, category, notes and week; the editor closes and the row is shown | [r2](p003/r2-retry-before-after.png) |
| R3 save (edit) | one `saveFailures` | editCalls 1; stored task unchanged | editCalls 2, createCalls 0; same id and createdAt, new title; the planner shows it | [r3](p003/r3-retry-before-after.png) |
| R4a delete (editor) | one `deleteFailures` | delete banner; deleteCalls 1; the task and the editor fields are intact | deleteCalls 2 with no second dialog, deletedIds [A, A], only B is stored; the editor closes; A's row is gone | [r4a](p003/r4a-retry-before-after.png) |
| R4b delete (list swipe) | one `deleteFailures` | snackbar "Couldn't delete “A”." with Retry | same counters and data as R4a | [r4b](p003/r4b-retry-before-after.png) |
| R5 completion | one `changeFailures` | snackbar "Couldn't mark “A” complete."; completeCalls 1; incomplete | completeCalls 2, reopenCalls 0; completed; label "Reopen “A”"; the header shows 1/1 | [r5](p003/r5-retry-before-after.png) |

## Editor validation (EditorValidationAcceptanceTest, font scale 2.0, landscape, Gboard): 2/2 pass

The test asserts the environment before it starts and fails rather than skips if it does not hold. Window 2400×1080 px, status-bar bottom 74 px. In both states the editor top bar has scrolled out with the form (P-16 short mode), so the status-bar bottom is the upper bound. Output: [p003/V-instrument.txt](p003/V-instrument.txt), [p003/V-logcat.txt](p003/V-logcat.txt).

| ID | Steps | Result (px) | Screenshot |
| --- | --- | --- | --- |
| V1 Notes | Valid title; 10,001 notes characters; focus moved to Title with Gboard open; Save tapped with a real tap | createCalls 0. Focus moves to Notes. The complete "Notes are too long: 10,001 of 10,000 characters." is at 170–254, and Cancel and Save are at 254–394, above the Gboard top at 394. A second real Save from Title brings focus back to Notes with the error. A real Cancel opens "Discard changes?". | [v1 error](p003/v1-notes-error-gboard.png), [v1 discard](p003/v1-discard-dialog.png) |
| V2 Category | Two scripted `CategoryUnknown` rejections; Gboard asserted visible on Title before each Save | createCalls 1, then 2; nothing stored. Focus is on Category, and the complete "Choose a category." is at 170–254. **Gboard closes once focus moves to the read-only Category field** (logged: closed within 4 s). Cancel and Save are at 877–1017, inside the bottom limit of 1017 (window height minus the larger of the IME and navigation-bar insets). After Title is tapped to reopen Gboard, real taps on Save (createCalls 2, error stays) and Cancel (discard dialog) worked with the keyboard open. | [v2 error](p003/v2-category-error-ime-closed.png), [v2 Gboard reopened](p003/v2-title-gboard-before-cancel.png) |

**V2 for the owner (interpretation, not a pass of "with Gboard open" for the error state; P3-5, P3-12, P3-16):**
- **Keyboard:** Gboard was open when Save was tapped. The focus scroll placed the error for the keyboard-open viewport (74–254). The keyboard then closed because Category is read-only, and the form did not scroll again. So in the final state the field's value is cut in half under the status-bar strip, with empty Notes space below.
- **What the check proves:** the check that "the Category field's clipped height is above 0" uses the field node, which includes its error text. It proves only that this node is not empty. The partial visibility of the field box itself (about 74–155 px) rests on the screenshot and the logged bounds.

## Right-to-left (P-15 C8): stays left-to-right, no change (P3-9)

- **Manifest:** the merged debug and release manifests have no `supportsRtl` attribute.
- **Device runs:** the production debug APK at `8d9b8ea` was installed on emulator-5554 (app data kept). It was checked with (a) the per-app locale `ar` and (b) system Force RTL after a reboot, with the configuration reporting `ldrtl` and the status bar mirrored.
- **Result in both:** the week header (previous on the left), the task rows (checkbox on the left), the editor (Cancel on the left, trash start-aligned) and the category menu kept the LTR layout. A held right-to-left drag revealed the trash at the right edge, and a held left-to-right drag revealed the check at the left. Both drags were moved back before release, so no data changed.
- **Restored:** Force RTL 0 with a reboot, and app locales [].
- **Screenshots:** [planner, both swipes, editor and after, Force RTL](p003/rtl-force-rtl-planner-swipes-editor.png), [category menu, Force RTL](p003/rtl-force-rtl-category-menu.png), [planner, app locale ar](p003/rtl-app-locale-ar-planner.png).

## Open items found (not changed in this task)

- **Failure banner can be off screen (owner; P3-10):** after a storage failure in the editor, the failure banner and its Retry can sit above the visible part of the form, and nothing scrolls them into view. This was seen intermittently: once in D039's R2 run, only 16 of Retry's 105 px were visible ([p003/R-logcat-r2-intermittent.txt](p003/R-logcat-r2-intermittent.txt)). In the final run Retry was fully visible (479–584 against a viewport top of 248; [r2 before scroll](p003/r2-banner-before-scroll.png)). It was left to the owner earlier, in the 2026-12-03 refinements plan.
- **Spoken TalkBack:** not run; pending the owner's manual result.

## Failures and reruns

- **No product failure.** Nothing in R or V failed against the app.
- **Environment:** "Pixel Launcher/System UI isn't responding" dialogs appeared right after the emulator reboots. They were dismissed and the affected runs repeated. The final runs are clean.
- **Rerun on the final snapshot:** D039's runs recorded a fingerprint that could not be reproduced after the docs patch, so R and V were rerun on the final code snapshot (P3-15).

## Settings restored

font_scale 1.0, user_rotation 0, accelerometer_rotation 1, Gboard still default, Force RTL 0, app locales [], test package `app.dayflow.composeapp.test` uninstalled, `/sdcard/Download/dayflow-acceptance` cleared.
