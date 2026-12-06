**Outcome:** No hard blockers. The plan covers every deliverable in prompts/001.md and its claims mostly hold against the code. Three major findings need a short rule or a fix written into the plan before the affected code is built. Finding 2 has to be settled before Phase 1, because the code it affects is in `TaskRepository`. Findings 1 and 3 can be settled before Phase 2.

**Claims I checked and found correct**
- **Launcher geometry.** The farthest point is 51.96 units, which is 31.2 dp against the 33 dp safe zone.
- **Splash geometry.** The bottom-left corner of the "D" sits at 111.6 units, which is 100.5 dp against a 96 dp radius. A uniform scale of 0.92 brings it to 92.4 dp. The emblem reaches at most 71 units and the "w" 104.1 units.
- **No duplicate occurrences.** Moved occurrences cannot be generated again, because inserts are skipped when the (series, occurrence date) pair already exists (`TaskDao.kt:47-49`).
- **Inbox in the due overview.** Its query has no week filter (`TaskDao.kt:60`), so Inbox tasks will appear there.
- **NULL weeks.** The week query uses `=` and the planned review query uses `<`, so both leave out rows with a NULL week.
- **Get and move.** `getTask` and `moveTask` already exist (`TaskRepository.kt:110,191`).
- **Robolectric** 4.18.1 is already set up for host tests (`composeApp/build.gradle.kts:61`).
- **Time zone handling.** `MainActivity` listens for time changes only while it is started (`MainActivity.kt:51-70`).

## Findings

**1. Major: recurring reminders stop when nothing wakes the app (plan 4.4, `ReminderReconciler`; AC-51).**
- **Evidence.**
  - The reconciler generates occurrences only through the end of next week (plan line 118). It runs only when the app's process is alive, at app start, on system broadcasts, or after an alarm fires (lines 132-136).
  - A reminder that was never scheduled and is already past is never delivered (line 93).
  - `prepareOccurrences` creates nothing past `through` (`TaskRepository.kt:92-107`).
  - Reminder offsets have no limit (line 90).
- **Example.** A weekly task is due on Mondays with its reminder 1 day before.
  1. The alarm fires on Sunday of week W for Monday of week W+1. The reconciler generates through Sunday of W+1, so the Monday W+2 occurrence does not exist yet.
  2. No alarm is left pending, so nothing wakes the app.
  3. When the app next opens, that occurrence is created with its reminder already past, and the reminder is never delivered.

  The same thing happens when the user completes the only pending occurrence early.
- **Consequence.** The owner chose series reminders (U-5) on the promise that "a weekly task keeps reminding you". In practice the reminders quietly stop unless the app is opened each week.
- **Smallest fix.** While any active series has a reminder template, also schedule one inexact alarm each day, for example just after local midnight, that only runs the reconciler. Then limit series offsets to −6 days or more, or extend `through` by the largest negative offset. Add a test where several days pass with no app open and the series has a negative offset.

**2. Major: a "This and following" deadline change quietly changes every future reminder (plan 4.2 lines 89-90; `TaskRepository.split`).**
- **Evidence.**
  - The plan says changing the deadline leaves the reminder unchanged, and that the series stores the reminder as an offset from the due date.
  - When the due date changes, a split anchors the new series at the new due date (`TaskRepository.kt:314`) and builds its template from the draft (`:316-325`).
  - If the template's offset is taken from the draft, a row due Monday with a Monday 09:00 reminder that moves to Tuesday ends up with an offset of −1 day. Every later occurrence would then remind the day before it is due, even though the user only changed the deadline.
- **Smallest fix.** State the rule before Phase 1: a new piece keeps the old series' offset and time unless the reminder itself was edited. The row being edited keeps its stored reminder. Add a test to AC-51 for it.

**3. Major: without exact-alarm access, reminders can be up to an hour late, not "a few minutes" (plan lines 126, 130; U-7; AC-48, AC-56).**
- **Evidence.**
  - The fallback uses `setAndAllowWhileIdle`.
  - From platform knowledge, not checked in the repo: Android lets an inexact alarm slip by up to 75% of the time remaining until it fires, capped at one hour, with at least a 10-minute window for apps targeting API 31 or later.
  - U-7 told the owner the delay would be "a few minutes".
  - The plan itself notes that exact alarms are denied by default on new installs on Android 14 and later (line 130). So a fresh install on the API 36 emulator runs the worked example on the fallback.
- **Consequence.** The owner made the U-7 choice on an inaccurate basis, and the worked example on API 36 may take up to about 10 minutes to deliver its reminder, or fail the ±1 minute check.
- **Smallest fix.**
  - Change the notice to "may arrive up to an hour late" and record the correction next to U-7.
  - In the device route, grant exact timing on API 36 through the in-app "Allow exact timing" button before the worked example. This also tests the button.
  - Record the denied case separately with the observed lateness.

**4. Minor: the alarm receiver and the reconciler can both deliver the same reminder (plan lines 92, 118, 120).**
- **Evidence.** Only the reconciler is protected by the mutex. If the clock is moved forward past a reminder, the system fires the alarm immediately, and the time-change broadcast also starts a check that delivers missed reminders.
- **Consequence.** The notification tag stops a second visible notification, but the user can be alerted twice, and the record of delivered reminders can be written twice.
- **Fix.** The receiver's check, post and "mark delivered" steps should run inside the reconciler's mutex. Add a Robolectric test for this.

**5. Minor: unclear whether reopening a task can deliver its past reminder straight away (plan line 88).**
- **Evidence.** The plan says reopening re-arms the reminder "or within the missed-delivery rule". If completing a task leaves it in the record of scheduled reminders, reopening it after its time posts the notification immediately, while the user is still in the app.
- **Fix.** Completing a task should remove its entry from that record, so a past reminder never fires after a reopen. Test it.

**6. Minor: a notification tap can be handled twice after the process is recreated (plan line 138).**
- **Evidence.** The plan only says the tap is ignored again after rotation. After process death, or when the app is relaunched from Recents, Android hands back the original notification intent, which reopens that task's editor.
- **Fix.** Handle the tap in `onCreate` only when `savedInstanceState == null` and the launch did not come from Recents (`FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY` not set).

**7. Minor: a later "This and following" edit can undo a review move (plan line 83; `TaskDao.kt:126-138`, `TaskRepository.kt:311,520`).**
- **Evidence.**
  - The user moves an old occurrence to this week in the review. They then edit an even older occurrence of the same series with "This and following".
  - The edit deletes unfinished later rows by occurrence date, whatever week they are in, and generates them again in their original week (`occurrenceRow`).
  - The moved task gets a new ID, returns to its old week and shows up in the review again. No duplicate is created.
- **Fix.** Record this as consistent with U-2: a moved occurrence counts as individually edited. Add one test.

**8. Minor: older unfinished rows taken over by a new piece keep their old reminder (`TaskRepository.kt:432-444`).**
- **Evidence.** `adoptFromChain` changes only the series link of the rows it moves (`TaskDao.kt:141-142`). These are the unfinished rows a reopen leaves past their own series' end (P-22). They keep their old `reminder_at`, not the new template's value. One alarm per date is still guaranteed.
- **Fix.** State that these rows keep their own reminder, and cover it in the AC-51 restart tests.

**9. Minor: parts of the device route may not work as written (plan section 6, items 6-8).**
- **Icon masks.** The `cmd overlay` icon-shape overlays were introduced in Android 10, so they don't exist on API 26. They may also be missing from the API 36 image.
- **Cold launch.** `am start -W` is not how a user launches the app. Capture cold launch from a launcher-icon tap as well.
- **Exact-alarm revocation.** Revoking exact-alarm access (the `appops … deny` step) cancels the app's exact alarms and sends no broadcast. The route needs an app restart after that step, or a reconcile when `MainActivity` resumes, before AC-48 can pass.
- **Fix.** Name a fallback for each of these, and record what is shown by geometry rather than on a device.

**10. Minor: the four branding files are missing from the code map (plan 4.8).**
- **Evidence.** The prompt requires them in the PR (prompts/001.md:10). Phase 2 lists only the `res/` copies.
- **Fix.** Add all four `docs/branding/*` files to the files owned for the PR.

**11. Minor: the 24-hour clock setting is detected in two places (plan lines 189, 271, 300).**
- **Evidence.** Implementer B writes the `TimeFormat` expect/actual, while A's `ReminderAccessController.is24Hour` duplicates it.
- **Fix.** Drop one of them before Phase 2.

**12. Optional: drop the reopen checkbox in History (plan line 210).**
- **Evidence.** With the chosen model (U-6), reopening clears `completed_at` (`TaskDao.kt:113-116`). One accidental tap in History permanently loses a known completion time, against "Preserve known completions". Reopening from History was not requested; reopening already works from the week view.
- **Fix.** Make History rows tap-to-open only, or ask for confirmation.

**13. Optional: core-splashscreen may not be needed (plan 4.10).**
- **Evidence.** The same result is possible without the library:
  - The platform `windowSplashScreen*` attributes in `values-v31`.
  - A layer-list window background on API 26-30.
  - `setTheme` before `super.onCreate`.

  This avoids a new dependency and any uncertainty about how the library sizes or masks the icon on API 26-30.
- **Fix.** Keep the library only if it's preferred as the documented route.

## Gaps (not checked)
- I did not read AGENTS.md, DESIGN.md (the Iris/I2 conformance of the new screens and shortcut row), DATA_MODEL.md, or the full text of P-17 to P-22. The grep cut those lines off, so I used the repository code instead.
- I did not read `TaskEntity`, `TaskSeriesEntity`, their foreign keys, or `2.json`. The claim that Room's auto-migration rebuild is safe is reasonable but unchecked.
- I did not check the claim that Inbox tasks add to no category count (`PlannerRows`, `App.kt`), or the manifest and themes.
- The Android behaviour behind findings 3 and 9 (inexact alarm windows, icon-shape overlays, what happens when exact-alarm access is revoked) comes from platform knowledge, not from anything in this repo.

## Main files
- `c:\Users\mmiha\Programming\Dayflow\docs\tasks\2026-12-06-trial-readiness\agents\001-planner-result.md`
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\data\TaskRepository.kt`
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\data\TaskDao.kt`
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\androidApp\src\main\kotlin\app\dayflow\MainActivity.kt`
- `c:\Users\mmiha\Programming\Dayflow\docs\branding\dayflow_splash_mark.xml`
- `c:\Users\mmiha\Programming\Dayflow\docs\branding\dayflow_launcher_foreground.xml`
