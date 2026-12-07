# Device walk 1 (coordinator, pre-review)

- **Snapshot and APK:** commit c94df07, debug APK built in the `dayflow-task-flows-a1` worktree.
- **Emulator:** `Medium_Phone_API_36.1` (emulator-5556), 1080×2400 at 420 dpi (411 dp wide), en-US, emulator clock Mon 7 Dec 2026.
- **Screenshots:** `evidence/device/NN-*.png`.
- **Driving and inspection:** adb input and `uiautomator` dumps; observed node attributes are quoted where they matter.
- **Gboard setup:** stylus handwriting was turned off on the emulator (`settings put secure stylus_handwriting_enabled 0`), because adb taps had triggered Gboard's stylus onboarding.

## Results

| # | Flow | Result | Evidence |
|---|---|---|---|
| 1 | Header shows "Dec 7–13, 2026" and "Current week"; spoken "December 7 to 13, 2026, Current week, choose week"; chevrons; no calendar icon | Pass | 01, 02 |
| 2 | Category order Work Tasks, Personal Development, Fitness, Events, Shopping, Random; global plus opens "Choose a category" | Pass | 02, 03 |
| 3 | After a category is chosen, Title is focused and the keyboard is open (`mInputShown=true`); Cancel/Save stays pinned above the keyboard | Pass | 04 |
| 4 | Subtasks: typing the first character into the trailing row appends one empty row, and focus stays in the typed row | Pass | 06 |
| 5 | Subtasks: Enter/Next moves to the next row | Pass | 07 |
| 6 | Gboard composition from real key taps (`squa…` composing with suggestions while the new row is appended) finishes as "squats" | Pass | 08 |
| 7 | Manual complete ticks the outstanding items (0/2 → 2/2); Reopen restores 0/2 | Pass | dumps |
| 8 | Details: compact page with progress; ticking the last item completes the task ("Task completed", 2 of 2); unticking reopens it | Pass | 10, 11 |
| 9 | Edit task opens with the keyboard closed (`mInputShown=false`) and no focused node | Pass | 12 |
| 10 | More holds Week (Change), Due date, Repeat, Reminder | Pass | 13, 14 |
| 11 | Weekly → Choose days; chips are `checkable`, `checked=true` when selected, and their child is described as "Monday" etc.; help text "Repeats on Mon, Wed, Fri." | Pass | 15 |
| 12 | Undated Mon/Wed/Fri (edit adds repeat, clock Monday): rows "Scheduled Mon/Wed/Fri", each with its own checklist; details "Weekly · Mon, Wed, Fri · This occurrence: Mon"; no Due today section | Pass | 16, 17 |
| 13 | Friday change (Monday completed): Fri → Tue/Thu, "This and following" prompt. Mon (completed) and Wed stay this week, Friday is removed, and the row moves to Tue 15 Dec with "Saved to Dec 14–20, 2026." and Show; next week shows Tue and Thu | Pass | 18–21 |
| 14 | Week picker: Monday-first, ISO week numbers W49–W53 for December 2026; whole-row targets "Week 53, December 28, 2026 to January 3, 2027"; Show week goes to W53; next chevron goes to "January 4 to 10, 2027"; the picker then shows W53 and W1 (checked) | Pass | 22–24 |
| 15 | Profile: "Dayflow user", outlined rows with icons; Categories, Profile settings and Log out have `enabled=false` | Pass | 25 |
| 16 | Draft after `am kill` in the background (pid gone): relaunch restores the editor with title, category, Subtasks mode and row, with Title focused and the keyboard open | Pass | 26, 27 |
| 17 | Draft after `am force-stop` in the foreground, 1.5 s after typing: relaunch restores "Concert tickets VIP" | Pass | 28 |
| 18 | Cancel shows "Discard changes?"; Discard, then force-stop and relaunch, opens on Weekly with no editor (the draft was cleared) | Pass | dumps |
| 19 | Dark theme, 360 dp (density 480) and font scale 2.0: Weekly header range | **Fail (F1)**: the range wraps inside the year ("Dec 7–13, 202" / "6") instead of at the dash | 29, 29b, 30 |
| 20 | Dark theme, 360 dp and 200%: editor fields and pinned Cancel/Save | Pass (the keyboard was not captured in that frame) | 31 |

## Findings for the repair round

- **F1 (B1 header, AC-TF3 display form):** at narrow width with large text the header breaks the range inside a word. Wrap at the dash, or otherwise keep date tokens whole.
- **F2 (B2 subtasks, request flow 6 "compact inline inputs"):** each subtask row is a full outlined text field, about 56 dp, with a box per row. The prototype (`prototype/en-US/13`, `16`) uses compact divider rows with a filled "Add subtask" field. Match the compact inline style while keeping the IME behaviour.
- **Minor, for owner review (P-34 candidates):**
  - The Week field puts "Change" next to the range instead of right-aligned.
  - "Dayflow user" is drawn in a muted colour, while the prototype shows the name in full-contrast text.

## Not yet covered on device

The template picker, because no checklist templates existed; en-GB; API 26 and 32; the reminder tap; dated Choose-days relocation on Saturday; Inbox creation. These go to the final device pass.
