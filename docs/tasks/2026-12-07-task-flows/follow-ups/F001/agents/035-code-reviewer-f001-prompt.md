Follow-up F001 review for W-review (resumed). Task docs/tasks/2026-12-07-task-flows, PR #23. Read
follow-ups/F001/prompt.md (the owner's four findings), plan.md (the agreed rules), and the results in
follow-ups/F001/agents/030–034. Read-only.

Snapshot: worktree C:/Users/mmiha/Programming/dayflow-task-flows at 62112c5. Review `git diff 4b54a9a..62112c5`
(4b54a9a is the reviewed head 0496a0d plus audit files only). Commits:
- 928cbbd: failing regressions (W-test)
- a95d8c7: FU3 TaskDateFormat and locale labels; FU4 RepeatPills (W-impl-B)
- 9b4893a: FU1 splitReminder/startReminder in Recurrence.kt, repository, ViewModel pre-check, fake (W-impl-A)
- f1813a5: FU2 pending-checklist drafts, schema v7 checklist_pending (W-impl-C)
- 62112c5: finishing tests (W-test)

Evidence so far:
- Full host suite on 62112c5's test content: 1679 tests, 0 failures (W-test, D034).
- Device (Pixel_8, API 36, 411 dp) on an f1813a5 APK:
  - FU1: Fri 11 Dec Daily row → Tue/Thu, explicit Tue 15 Dec 09:00, This and following → row on Tue 15 Dec (week
    14–20 Dec), reminder "12/15/2026, 9:00 AM", alarm scheduled 2026-12-15 09:00, Thu 17 Dec has "12/17/2026, 9:00 AM",
    Mon–Thu of the first week preserved.
  - FU3: en-US/en-GB/bg-BG details, editor and rows match the prototype except for no seconds and no Bulgarian "ч.".
  - FU4: seven pills on one row in light and dark; 4+3 wrap at 360 dp/200 %.
  - FU2: an existing-task draft restored after force-stop, and Discard kept the task.
  - v6 → v7 upgrade kept data.
  The device tests have not run yet.

Check each finding's disposition against the owner's wording and the plan, and look for regressions. In particular:
1. FU1: explicit vs inherited is identical in editor validation, the repository and the fake. Check the
   minute-rounding comparison and the inherited undated D→S move, including k = 0 with S ≠ D. Check the create,
   add-repeat and restart paths, and A's decision that on create a dated reminder still moves with its deadline: is it
   consistent with the owner's request? Check that reminders stay consistent with existing series templates and with
   adopted and regenerated rows.
2. FU2: an unloaded checklist can never be saved, restored or written as empty. Check pending → loaded transitions,
   failed → retry, a restored pending draft vs a restored draft with items, the draft init guard, the RoomEditorDraftStore
   column handling, the v7.json/identity hash change, and that unchanged R4/m1 behaviours are kept. Is the
   immediate-pending-draft write on opening an existing task acceptable?
3. FU3: no remaining fixed-English date or time formatting in task labels (grep WeekLabels, PlannerText, rows, details,
   History, Review, Inbox, notifications, Lists' scheduled labels if any). Locale comes only from the configuration.
   GMT use is safe for LocalDate, the year rule is right, 12/24-hour follows the system setting with History fixed
   24-hour, and spoken labels are single-locale.
4. FU4: shape, spacing and fill per plan.md; equal widths; the wrap logic at large text never clips; semantics
   (toggleable weekdays with full names and state; selectable options with a RadioButton role in a selectable group);
   theme roles only.
5. Tests whose expectations changed (listed in 032- and 033- results): each change follows from the agreed behaviour,
   and nothing was weakened.

Return prioritized findings (blocker/major/minor/nit) with file:line evidence and a per-finding disposition
(FU1–FU4: resolved / not resolved / partially), or state that there are none.
