F001 review repairs R4 and R5 for W-impl-B (resumed). Read follow-ups/F001/decisions/001-review-dispositions.md and the
review follow-ups/F001/agents/035-code-reviewer-f001-result.md (the two nits).

Worktree: C:/Users/mmiha/Programming/dayflow-task-flows-a1, branch wip/task-flows-a1 at cbc6296 (62112c5 plus W-impl-C's
schema v8). You are its only Gradle runner. Commit there (never push) and report the SHA. W-impl-A is changing
Recurrence.kt in the main worktree; do not touch it.

- R4: TaskDateFormat.kt's KDoc (around line 44) claims bg-BG "09:00 ч."; make it match the implementation ("09:00").
- R5: `ChoicePillRow` in RepeatPills.kt relies on wrapping inside the pill. Use the same measured approach as the
  weekday rows: if any option's longest word would not fit its equal-width pill at the current font scale, lay the
  options out in fewer columns (down to one per row), keeping equal widths, the 48 dp targets and the
  selectable-group semantics. Never break a word mid-word. At 411 dp and the default font, and at 360 dp and 200 %,
  the current one-row layout for None/Daily/Weekly and Once per week/Choose days must stay one row if the words fit,
  as they did on the device (v22 screenshots). Add a pure test for the column choice (like WeekdayColumnsTest) and
  extend RepeatPillsAcceptanceTest only if cheap.

Run `./gradlew.bat :composeApp:testAndroidHostTest`, `:composeApp:checkSharedSources` and
`:composeApp:assembleAndroidDeviceTest`. Report files, tests and the SHA.
