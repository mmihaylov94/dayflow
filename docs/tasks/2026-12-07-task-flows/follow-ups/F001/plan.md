# F001 plan

Requested delta: fix the four review findings on PR #23 ([prompt](prompt.md)), reproduce each first, compare Android
with the HTML prototype at matched width, locale and selection, and republish the same PR. No scope expansion: the
owner's answers in `questions/001.md` and decisions 001–006 stand. Ordinary feedback, so no planner or critic.

## Findings and acceptance

### FU1 Explicitly picked reminder on a "This and following" schedule change

Rule (one pure function in `task/Recurrence.kt`, used by both the editor pre-check and `TaskRepository.split`):
- A reminder is **explicit** when the draft's reminder differs from the stored row's reminder (the user picked it in
  this save). It is kept exactly as entered; it does not move by the split's k weeks. The series template is measured
  from the moved deadline, or from the new occurrence date S when undated.
- A reminder is **inherited** when the save leaves it unchanged. It moves with the occurrence by keeping its offset
  from its base. A dated row's base is the deadline, which moves by k weeks, so the reminder moves by k weeks, as
  today. An undated row's base is the occurrence date, so the reminder moves by the days from D to S. Today it moves
  by k weeks, which put an inherited Fri 11 Dec 09:00 on Fri 18 Dec rather than on the new day, Tue 15 Dec.
- The template-window check (`reminderTemplateFor`) applies to the resulting reminder in both places, so an explicit
  reminder outside the window is still refused, with the same error in the editor and in storage.

Acceptance:
- The reproduction (undated Friday 11 Dec 2026 occurrence of a Daily task, changed to Tue/Thu, reminder explicitly
  Tue 15 Dec 09:00, This and following) saves. The row is on Tue 15 Dec in week 14–20 Dec with its reminder at
  Tue 15 Dec 09:00, and the scheduler holds that alarm. The next generated occurrence (Thu 17 Dec) has the reminder
  Thu 17 Dec 09:00.
- Inherited case: the same change without touching the reminder (stored Fri 11 Dec 09:00) moves it with the row to
  Tue 15 Dec 09:00, and the next occurrence's reminder is Thu 17 Dec 09:00. A dated row's inherited reminder still
  moves by k weeks with its deadline.
- The WeeklyPlannerEditorMoreTest test that expects refusal is replaced by one that expects the save. Other split
  tests stay green.

### FU2 No silent draft loss while an existing checklist is unavailable

Preferred approach: while the checklist of an existing task is pending or failed, the editor still writes a draft of
the fields it has. The draft records that its checklist is **unknown** (a pending flag, not an empty list). The flag
is a new column on `editor_draft`, which exists only in this PR's unreleased schema v7, so v7.json is regenerated and
no new version is needed.
- On restore, a pending-checklist draft takes the stored task's items when they load: original item IDs, order and
  checked states. Restored title, notes and other fields are kept. Subtask edits stay unavailable until the load.
- While the checklist is unknown, Save is held as today ("Try again", with Save waiting), and the subtask inputs are
  not editable. An unloaded checklist is never treated as empty. Retry loads the items; a successful load then writes
  a complete draft.
- Discard clears the draft and leaves the stored task and its items untouched.

Acceptance: host tests for delayed load, failed load, retry, process restart (title edit recovered) and Save after the
load, plus Discard. Each checks item IDs, order and checked states. The m1 test that asserts the lost title is
replaced.

### FU3 Task dates follow the phone's locale

- Replace the fixed English formats in `WeekLabels.kt` (due labels, short and editor dates, reminder text, History
  date headings) with a locale-aware formatter provided like `LocalWeekRangeFormat`. Android uses the platform's
  best pattern for the configured locale (weekday, day, abbreviated month, year only when needed). Shared code still
  never reads a locale or time zone.
- The reminder time follows the system 12/24-hour setting, matching the picker (C-11). History times stay 24-hour,
  following the prototype's `hour12:false`.
- Preserve the Monday-first calendars, ISO week numbers, the week-range examples ("Dec 7–13, 2026",
  "7–13 Dec 2026") and the compact weekday labels, which are already locale-aware.
- Affected labels: editor Due date and Reminder values, task details (due and reminder lines), compact due labels in
  rows, overview, Inbox, Review and History, the deadline-outside-week error, and the reminder notification's text.
- Acceptance: host tests under en-US, en-GB and bg-BG for the same dates, including Tue 29 Dec 2026, Fri 1 Jan 2027
  and a Sun 3 Jan 2027 reminder in ISO week 53. A locale change re-formats only; stored values are unchanged.
  Device screenshots of the editor and details in the three locales sit beside the prototype rendered with the same
  `--lang`.

### FU4 Recurrence controls match the prototype

Prototype spec (`task-flow-prototype.html` `.choice`, `.days`):
- Repeat options (None/Daily/Weekly) and Weekly schedule options (Once per week/Choose days): equal-width outlined
  pills, radius 22 px, 1 px outline, minimum height 38 px (touch target stays 48 dp), 5 px gaps, 14 sp medium label.
  Selected: solid primary fill and border with white (on-primary) text, no check icon.
- Weekday pills: a seven-column equal-width row with 3 px gaps, 12 sp labels, minimum height 40 dp (48 dp touch),
  the same selected fill. The short weekday labels come from the locale.
- 411 dp, default font: one row, Mon–Sun. 360 dp at 200 % text: may wrap (for example 4 + 3); every label stays
  whole and readable, each pill keeps a 48 dp target, and its selected state and role stay accessible (toggleable,
  selected/not selected). Light and dark use theme roles (primary/onPrimary, outline, surface).
- Acceptance: device screenshots at 411 dp with Mon/Wed/Fri selected, light and dark, compared with the prototype in
  the same state. 360 dp / 200 % screenshot and semantics check. A Compose device test checks that the seven pills
  share one row at 411 dp and default font.

## Ownership and order

At most two implementers at once, and one Gradle runner per worktree.

| Step | Worker | Work | Owns |
| --- | --- | --- | --- |
| 0 | coordinator | Reproduction screenshots on Pixel_8 (current build) for FU3/FU4; prototype captures en-US, en-GB, bg-BG | evidence only |
| 0 | W-test (resume) | Failing regressions for FU1 (ViewModel and repository) and FU2 (draft tests), run once to show they fail | test files only |
| 1 | W-impl-A (resume, a1 worktree) | FU1 shared rule, repository persistence and the editor pre-check function | `task/Recurrence.kt`, `data/TaskRepository.kt`, `reminderFitsStorageBase` in the ViewModel |
| 1 | W-impl-B (resume, task worktree) | FU3 and FU4 | date formatting files, `WeekLabels.kt`, `CompactDueLabel.kt`, `PlannerText.kt` date text, `TaskDetailScreen.kt`, `TaskEditorScreen.kt`, History/Review/row call sites, `App.kt`, `ReminderNotifications.kt` |
| 2 | W-impl-C (resume, a1 worktree after A) | FU2 | the ViewModel draft and checklist code, `EditorDraftStore`/entities/DAO, the v7 schema JSON, `ChecklistEditorSection.kt` |
| 3 | W-test (resume) | FU3 locale tests, FU4 device row test, finishing FU1/FU2 cases against the final code | test files |
| 4 | coordinator | Configured checks on the stable snapshot; device verification and comparison screenshots | evidence |
| 4 | W-review (resume) | Independent review of the delta and each finding's disposition | read-only |
| 4 | W-docs (resume) | P-34 items 1, 20, 21, 23 (and 24 if affected), D-entries, AC-TF, DESIGN status | docs |

## Checks

- Configured: `:composeApp:testAndroidHostTest`, `:composeApp:checkSharedSources`, `:androidApp:assembleDebug`,
  `build`, selected through `verify select`.
- Device: the FU4 row test and the existing editor/draft acceptance tests on Pixel_8 (API 36), plus a migration
  check from v6 because v7 changes. Manual: FU1 Friday split on a device, FU2 restart, FU3 locale switch en-US →
  en-GB → bg-BG, FU4 light/dark and 360 dp / 200 %.
- CI: Android checks and Workflow tooling checks (Linux, Windows) on the final pushed head; fresh evidence under
  `evidence/ci/003`.
