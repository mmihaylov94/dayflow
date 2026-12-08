# 005: Final device pass on the repaired build

Date: 2026-12-07, about 18:20–18:55 local time (emulator clock Mon 7 Dec 2026).

**Build under test.** `:androidApp:assembleDebug` output of the repaired head cb3e8b3. The code is unchanged since then: later commits are audit records only. The content manifest is `evidence/004-verification-manifest.json`.

Screenshots are under `evidence/device/` with the prefix `f`. The prototype references are under `evidence/prototype/`.

**Devices**
- **A:** Medium Phone, Android 16 (API 36), emulator-5556, 1080×2400 at 420 dpi, which is 411 dp wide. It holds the data from device walk 1.
- **B:** Dayflow_API_26, Android 8.0, emulator-5558, 411 dp, with its existing v6 install and data.
- **C:** Pixel 8, Android 16, emulator-5554, used for the acceptance class only.

| # | Check | Device | Result | Evidence |
|---|---|---|---|---|
| 1 | Restored new-task draft from an earlier session: the editor reopens with Title focused and the keyboard open | A | Pass | f01 |
| 2 | **F2.** Subtask rows are compact borderless inline rows with dividers and a filled "Add subtask" trailing row. Typing, Enter to advance and the appended row work with Gboard. Compared with `prototype/en-US/13`. | A | Pass. Differs from the prototype in having a leading ring marker (P-34 item 9) | f02 |
| 3 | **R7.** With the keyboard open and focus in a subtask row, tap Change week (picker, then Cancel), Pick date (dialog, then Cancel) and the Monday chip. The keyboard stays open and focus stays in the row each time. | A | Pass: no regression from the D1 change | f03, f04 |
| 4 | Undated Choose days Mon/Wed/Fri created on Monday of the current week: three rows "Scheduled Mon/Wed/Fri", each with its own checklist 0/2, none in a due overview | A | Pass | f05 |
| 5 | Header range and caption against `prototype/en-US/01` at 411 dp: "Dec 7–13, 2026" / "Current week" | A | Pass. The dash spacing is the owner's example (Q3). The selected weekday chips are tinted, not filled as in the prototype (P-34 visual default). | f05 |
| 6 | **F1.** Dark theme, 360 dp (density 480) and 200% text: the range wraps after the dash ("Dec 7–" / "13, 2026"), not inside the year | A | **Pass** (failed in walk 1) | f06 |
| 7 | Dark theme, 360 dp and 200% text: week picker. All rows, week numbers 49–53, This week/Next week and Cancel/Show week are usable. | A | Pass. Cosmetic: at 200% some weekday headers are clipped to two letters ("Mo", "Tu") while "Fri" and "Sat" fit | f07 |
| 8 | Dark theme, 360 dp and 200% text, keyboard open: editor opened from a category's plus, with Title focused and Cancel/Save pinned above the keyboard | A | Pass | f08 |
| 9 | Profile page against `prototype/en-US/07`: "Dayflow user", enabled Lists, Completion history and Review; Categories, Profile settings and Log out disabled | A | Pass | f09 |
| 10 | Back paths: Lists → Profile → Weekly (the last tab) | A | Pass | — |
| 11 | Template picker: create a Checklist template "Groceries" (Eggs, Apples, Rice). A new Shopping task offers "Use a checklist template"; deselect Apples, "Use 2 items" copies Eggs and Rice, then a task-only row "Bananas" is typed. Saved with 3 items. Compared with `prototype/en-US/14` and `15`. | A | Pass | f10, f11 |
| 12 | Manual completion from the row checkbox ticks all three items. Details show "Task completed 3 of 3". Unticking Rice reopens the task (2 of 3). Ticking Rice, now the last item, completes it. A manual reopen from Weekly then unticks only Rice (2/3). | A | Pass (AC-TF24, AC-TF25 last-item case) | f12, f13 |
| 13 | Inbox creation: "Add to Inbox", then category, then editor. More shows "No week · Inbox". The task saves to Inbox with Schedule. | A | Pass (AC-TF13) | f14 |
| 14 | Saving from details returns to the updated details page, and Back returns to Inbox | A | Pass | — |
| 15 | Reminder: set 18:40 on the Inbox task and allow notifications at the runtime prompt. The notification is posted. Tapping it while another task's editor has an unsaved title change asks "Discard changes?". Discard opens the reminder task's details, and the edited task is unchanged. | A | Pass (AC-TF23c, D-64) | f18, f19 |
| 16 | **Device upgrade v6 → v7.** The installed v6 build on Android 8.0 (`user_version` 6; 3 tasks, 3 task checklist items, 1 list, 3 list items, no series) is replaced by the v7 APK with `install -r` and launched. Every row of `tasks`, `task_series`, `task_checklist_items`, `series_checklist_items`, `lists` and `list_items` is identical. `task_series` gains `weekdays` and `due_offset_days`. `editor_draft` and `editor_draft_items` exist and are empty. `user_version` is 7. | B | Pass (AC-TF35 device part; no series rows were present on this device) | database copies compared with a script; summary here |
| 17 | en-GB on Android 8.0: header "7–13 Dec 2026"; picker "Selected week: 14–20 Dec 2026" with spoken names "Week 51, 14 to 20 December 2026"; week 53 "28 Dec 2026 – 3 Jan 2027" with no caption three weeks away | B | Pass (AC-TF3, AC-TF4 on API 26) | f15, f16, f17 |
| 18 | **N2.** `WeekPickerSemanticsAcceptanceTest` (`connectedAndroidDeviceTest`, class filter) | C | Pass, 9/9 | test XML in the build output |

**Not run on a device**
- API 32.
- en-GB on Android 16.
- The Saturday relocation (needs a clock change; host-tested in `TaskWeekdayScheduleTest` and `TaskWeekdayAcceptanceTest`).
- Landscape with the keyboard open.
- The R5 red divider while a row is focused (host-reviewed only; no row error was produced on the device).
- Spoken TalkBack (deferred by the owner).

**Device state changed for the pass**
- emulator-5556: notification permission granted to Dayflow; density, font scale and night mode were restored afterwards.
- emulator-5558: switched to en-GB and adbd restarted as root.
