# F001 device verification and prototype comparison

Recorded 2026-12-07. Pixel_8 emulator, API 36, 1080×2400 at 420 dpi (411 dp), clock Mon 7 Dec 2026, Europe time zone.
The FU1–FU4 walks below used an APK built from f1813a5 in the a1 worktree (`scratchpad/f001-f1813a5.apk`). The final
build, 45cd28f (`scratchpad/f001-45cd28f.apk`), was used for the upgrade from the published head, the R5 pill check
and the device test reruns ("Final build" sections). The commits between them change the reminder rule (R3, host
tested), add schema v8 (R1) and stack option pills (R5); the dates and FU2 recovery paths are unchanged. Prototype
captures: [001-reproduction.md](001-reproduction.md), section "Prototype references".

## Upgrade

| Check | Expected | Actual | Evidence |
| --- | --- | --- | --- |
| v6 (main build) → F001 build, data kept | The task survives; schema 6 → 7 runs | "Migrated report" with its deadline is present after `install -r`; no crash. Its row label now follows the locale ("Due Monday, December 7") | [m01](device/m01-v6-before-upgrade.png), [m02](device/m02-after-upgrade-f1813a5.png) |
| Published 0496a0d (v7) → final 45cd28f (v8), from a clean install of 0496a0d | Schema 7 → 8 runs; the saved task and the unsaved draft survive | After `install -r` and launch: no crash, no Room errors in logcat; the "Unsaved draft" new-task editor is restored (Shopping); Save puts it beside "Published v7 task" in the week of 23 Nov | [u02](device/u02-0496a0d-to-45cd28f.png), [u03](device/u03-after-upgrade-back.png), [u04](device/u04-after-upgrade-week.png) |

The intermediate local builds f1813a5–62112c5 changed `7.json` in place and were never pushed; a device that ran one
of them would need its app data cleared. The published head went from 0496a0d straight to the v8 build.

## FU1 explicit reminder on a recurring schedule change

| Step | Expected | Actual | Evidence |
| --- | --- | --- | --- |
| Daily "Stretch", Fri 11 Dec occurrence → Weekly, Choose days Tue/Thu, reminder explicitly Tue 15 Dec 09:00, Save → This and following | Saved; row on Tue 15 Dec; reminder Tue 15 Dec 09:00 | Saved. Details: "Dec 14–20, 2026", "Weekly · Tue, Thu · This occurrence: Tue", "Reminder · 12/15/2026, 9:00 AM"; snackbar "Saved to Dec 14–20, 2026." | [v02](device/v02-fu1-tue-thu-chosen.png), [v03](device/v03-fu1-explicit-reminder-editor.png), [v04](device/v04-fu1-scope-prompt.png), [v05](device/v05-fu1-after-save.png) |
| Scheduled notification | An alarm at Tue 15 Dec 09:00 | `dumpsys alarm`: app.dayflow REMINDER, origWhen 2026-12-15 09:00:00 | this file |
| Next generated occurrence | Thu 17 Dec with reminder Thu 17 Dec 09:00 | Thu row, "Reminder · 12/17/2026, 9:00 AM" | [v06](device/v06-fu1-next-week.png), [v07](device/v07-fu1-thu-occurrence-detail.png) |
| Earlier occurrences | Mon–Thu of 7–13 Dec kept, Fri–Sun removed | Fitness "0 of 4" in the week of 7 Dec | this file |

The inherited-reminder case, the repository persistence and the window refusal are covered by host tests
(TaskSplitReminderTest, WeeklyPlannerEditorMoreTest, TaskSeriesStartReminderTest, SeriesStartTest), not by this walk.

## FU2 draft while the checklist is unavailable

| Step | Expected | Actual | Evidence |
| --- | --- | --- | --- |
| Edit an existing task's title ("Stretch daily"), wait, force-stop, relaunch | The editor is restored with the edited title | Restored in a new process with "Stretch daily" | [v30](device/v30-fu2-restored-after-force-stop.png) |
| Cancel → Discard | The draft is cleared, the saved task unchanged | Back on details with "Stretch" | this file |

A slow or failed checklist load cannot be produced on a device without test hooks. Delayed load, failed load, retry,
restart, Save, Discard and the item IDs, order and checked states are verified by WeeklyPlannerDraftTest (37 tests),
RoomEditorDraftStoreTest and TaskMigrationV7Test.

## FU3 locale task dates (Android vs prototype)

Same data in both: "Thursday shop" in the week of 28 Dec 2026 (ISO week 53), deadline Thu 31 Dec 2026, reminder
Wed 30 Dec 2026 09:00. Android locale set per app with `cmd locale set-app-locales`; prototype rendered with `--lang`.

| Label | Locale | Prototype | Android |
| --- | --- | --- | --- |
| Week · due (details) | en-US | Dec 28, 2026 – Jan 3, 2027 · Due Thu, Dec 31 | Dec 28, 2026 – Jan 3, 2027 · Due Thu, Dec 31 |
| | en-GB | 28 Dec 2026 – 3 Jan 2027 · Due Thu 31 Dec | 28 Dec 2026 – 3 Jan 2027 · Due Thu 31 Dec |
| | bg-BG | 28.12.2026 г. – 3.01.2027 г. · Due чт, 31.12 | 28.12.2026 г. – 3.01.2027 г. · Due чт, 31.12 |
| Editor Due date | en-US | Thursday, December 31, 2026 | Thursday, December 31, 2026 |
| | en-GB | Thursday, 31 December 2026 | Thursday, 31 December 2026 |
| | bg-BG | четвъртък, 31 декември 2026 г. | четвъртък, 31 декември 2026 г. |
| Reminder | en-US | 12/30/2026, 9:00:00 AM | 12/30/2026, 9:00 AM |
| | en-GB | 30/12/2026, 09:00:00 | 30/12/2026, 09:00 |
| | bg-BG | 30.12.2026 г., 09:00:00 ч. | 30.12.2026 г., 09:00 |
| Weekly row (visible / spoken) | en-US | Thu | Thu / "Due Thursday, December 31" |
| | en-GB | Thu | Thu / "Due Thursday 31 December" |
| | bg-BG | чт | чт / "Due четвъртък, 31 декември" |

Deviations: no seconds, and no Bulgarian "ч." suffix (ICU best pattern). Switching locale changed only the text;
the same stored task showed in all three. Screenshots: [v10 editor](device/v10-fu3-en-US-editor.png)
([en-GB](device/v10-fu3-en-GB-editor.png), [bg-BG](device/v10-fu3-bg-BG-editor.png)),
[v11 weekly](device/v11-fu3-en-US-weekly.png) ([en-GB](device/v11-fu3-en-GB-weekly.png),
[bg-BG](device/v11-fu3-bg-BG-weekly.png)), [v12 details](device/v12-fu3-en-US-detail.png)
([en-GB](device/v12-fu3-en-GB-detail.png), [bg-BG](device/v12-fu3-bg-BG-detail.png)); prototype
`prototype/<lang>-412/dates-*.png`.

## FU4 recurrence controls (Android vs prototype)

| State | Prototype (412 px) | Android | Evidence |
| --- | --- | --- | --- |
| Weekly → Choose days, Mon/Wed/Fri, 411 dp, default font, light | Equal-width outlined pills, solid plum fill; seven weekdays in one row | Same shape and fill; None/Daily/Weekly and Once per week/Choose days in equal-width rows; Mon–Sun in one row, Mon/Wed/Fri filled | [prototype](prototype/en-US-412/repeat-1-weekly-mwf.png), [v20](device/v20-fu4-mwf-411dp-light.png) |
| Same, dark | (no dark theme in the prototype) | Primary fill and outline from the dark theme roles; labels readable | [v21](device/v21-fu4-mwf-411dp-dark.png) |
| 360 dp (density 480), 200 % text | (the prototype does not wrap) | Weekdays wrap 4 + 3, equal 80 dp pills, 48 dp tall, all labels whole; option labels wrap inside their pills ("Once per / week") | [v22a](device/v22-fu4-360dp-200pct-a.png), [v22b](device/v22-fu4-360dp-200pct-b.png) |
| Semantics (uiautomator) | — | Each weekday pill is clickable, focusable and checkable with a CheckBox role and its full weekday name; options are RadioButton items | this file |

### Final build (45cd28f, after R5)

| State | Expected | Actual | Evidence |
| --- | --- | --- | --- |
| Mon/Wed/Fri, 411 dp, default font, light | Unchanged from v20 | Repeat and schedule options one row each; Mon–Sun one row, Mon/Wed/Fri filled; "Repeats on Mon, Wed, Fri." | [v23](device/v23-final-411-light-mwf.png) |
| Same, dark | Unchanged from v21 | Same layout with the dark primary fill | [v24](device/v24-final-411-dark-mwf.png) |
| 360 dp, 200 % text | None/Daily/Weekly stay on one row with whole words; weekdays wrap | None/Daily/Weekly one row, each word whole; Once per week/Choose days one row, labels wrap inside the pills; weekdays 4 + 3, 240 px (80 dp) wide, 144 px (48 dp) tall | [v25](device/v25-final-360-200-repeat.png), [v26](device/v26-final-360-200-days.png) |

## Device tests on the final build (45cd28f)

| Class | Environment | Result |
| --- | --- | --- |
| RepeatPillsAcceptanceTest | 411 dp, default font | 2 / 2 passed |
| WeekdayChipSemanticsAcceptanceTest | 411 dp, default font | 4 / 4 passed |
| EditorFocusAcceptanceTest | 411 dp, default font (360 dp/200 % case sets its own window) | 10 / 10 passed |
| EditorValidationAcceptanceTest | landscape, font 2.0, Gboard | 2 / 2 passed ([xml](device-tests/45cd28f-editor-validation-landscape-200.xml)) |

Then the whole device suite, which was harder to get clean because of the emulator:

1. **Full suite** ([xml](device-tests/45cd28f-full-run-landscape.xml)): all 962 non-acceptance device tests passed.
   17 of 67 acceptance tests failed because the run was in landscape. `user_rotation` had stayed at 1 after the
   EditorValidation setup, and the emulator's window manager kept setting it back to 1 on every activity start.
   The node bounds in the failures are 2400 px wide. This run does not count for the acceptance classes.
2. **Acceptance package after an emulator reboot**, in portrait
   ([xml](device-tests/45cd28f-acceptance-after-reboot.xml)):
   - CompactRow, HarnessSmoke, HeaderSemantics, MondayFirstDatePicker, NavigationSemantics, ProfileSemantics,
     RepeatPills, Retry, SubtaskIme, TaskDetailSemantics and WeekdayChipSemantics all passed.
   - EditorValidation 0 / 2: its precondition failed, as expected outside its environment.
   - EditorFocus 7 / 10 ("IME did not become visible") and WeekPickerSemantics 8 / 9 (system Back left the sheet open).
     A "Pixel Launcher isn't responding" dialog held window focus during this run, so these are invalid.
3. **After a cold boot**, with no ANR dialog and the launcher focused:
   - WeekPickerSemantics 9 / 9 ([xml](device-tests/45cd28f-WeekPickerSemanticsAcceptanceTest-rerun.xml)).
   - EditorFocus 9 / 10 ([xml](device-tests/45cd28f-EditorFocusAcceptanceTest-rerun.xml)). The failure is in
     `aRefusedSaveWithADeadlineOutsideTheWeekFocusesPickDate`: the "Today" pill was not found for `performScrollTo`.
     That test then passed twice on its own ([xml](device-tests/45cd28f-editorfocus-deadline-isolated.xml)), and
     the class passed 10 / 10 on this build earlier the same evening (table above). It is recorded as intermittent,
     not as passing.

The emulator was left in portrait at default font and density, with Gboard and the light theme.
