# F001 reproduction (before any fix)

Recorded 2026-12-07. Code under test: the reviewed head 0496a0d (feature head 4b54a9a adds only audit files).

## FU1 and FU2: failing regressions

Written by W-test (D030; [result](../agents/030-test-writer-repro-result.md)) and committed locally as 928cbbd
"Add failing regressions for the F001 reminder and draft findings". Run from apps/mobile:
`./gradlew.bat :composeApp:testAndroidHostTest --tests app.dayflow.planner.WeeklyPlannerEditorMoreTest --tests
app.dayflow.planner.WeeklyPlannerDraftTest --tests app.dayflow.data.TaskSplitReminderTest`: exit 1, 53 tests, 15 failed.

| Finding | Expected | Actual on 0496a0d |
| --- | --- | --- |
| FU1 editor | Explicit Tue 15 Dec 09:00 on Fri 11 Dec's Daily row changed to Tue/Thu, This and following, saves | Refused as OUTSIDE_OCCURRENCE_WINDOW (editor stays open) |
| FU1 editor | Explicit Fri 11 Dec 09:00 saves unchanged | Saved as Fri 18 Dec 09:00 |
| FU1 editor and repository | Inherited Fri 11 Dec 09:00 moves with the row to Tue 15 Dec 09:00 | Fri 18 Dec 09:00 |
| FU1 repository | Explicit Tue 15 Dec 09:00 persisted; Thu 17 Dec gets Thu 17 Dec 09:00 | `IllegalArgumentException` "reminder must be within 6 days" from TaskRepository.kt:369 |
| FU2 | A title change while the checklist is loading or failed reaches the draft (debounce and flush) and survives a restart | Draft title null; no editor restored after the restart |
| FU2 | Discard while the checklist is unknown clears a draft and leaves the task intact | No draft was ever written |

The controls pass: an explicit reminder outside the new day's window is still refused; Save while the checklist is
unknown writes nothing; retry after a failed load carries the items.

## FU3: fixed English task dates (device)

Pixel_8 emulator (API 36, 1080×2400 at 420 dpi = 411 dp), APK built from 0496a0d
(`scratchpad/repro-0496a0d.apk`). Task "Stretch" (Fitness), deadline Mon 7 Dec 2026, reminder Tue 8 Dec 2026 09:00.

| Screen | Locale | Expected | Actual | Screenshot |
| --- | --- | --- | --- | --- |
| Editor Due date / Reminder | en-US | US order (prototype: "Monday, December 7, 2026"; "12/8/2026, 9:00 AM") | "Mon 7 Dec 2026"; "Tue 8 Dec 2026, 09:00" | [r02](device/r02-fu3-editor-en-US.png) |
| Details | en-US | "Due Mon, Dec 7" | "Dec 7–13, 2026 · Due Mon 7 Dec"; "Reminder · Tue 8 Dec 2026, 09:00" | [r03](device/r03-fu3-detail-en-US.png) |
| Details | bg-BG (app locale) | Bulgarian dates (prototype: "Due пн, 7.12") | Week range Bulgarian ("7.12–13.12.2026 г."), "Due Mon 7 Dec" and the reminder English | [r04](device/r04-fu3-detail-bg-BG.png) |
| Editor | bg-BG | Bulgarian dates | "Mon 7 Dec 2026"; "Tue 8 Dec 2026, 09:00" | [r05](device/r05-fu3-editor-bg-BG.png) |
| Weekly row | bg-BG | One locale in text and speech | Visible "пн", spoken "Due понеделник 7 December" | [r06](device/r06-fu3-weekly-bg-BG.png) |

The bg-BG run used `cmd locale set-app-locales app.dayflow --locales bg-BG`, which changes the app's configuration locale only.

## FU4: recurrence controls (device and prototype)

| State | Expected (prototype, 412 px) | Actual (Android, 411 dp, default font) | Screenshots |
| --- | --- | --- | --- |
| More → Repeat → Weekly → Choose days, Mon/Wed/Fri | Equal-width, fully rounded pills with a solid primary fill when selected; all seven weekdays on one row (each 51×40 px, 3 px gaps) | Content-width tinted FilterChips with small corner radius; Sunday wraps to a second row | [prototype](prototype/en-US-412/repeat-1-weekly-mwf.png), [Android](device/r01-fu4-repeat-mwf-411dp-light.png) |

## Prototype references

`prototype/cdp-f001.mjs <url> <out> <lang> [width]` renders the prototype in headless Edge with `--lang` and a locale
override. Outputs: `prototype/en-US-412`, `en-GB-412`, `bg-BG-412` (dates and recurrence) and `en-US-360`.
Each folder's `log.txt` records the visible text. The prototype has no dark theme. Its weekday pill labels are fixed
English in every locale; Android keeps the locale's short names (existing AC-102 behaviour).
