# Planner resume (D004, W-planner, resume of D001): revise the plan

The user answered your questions ([questions/001.md](../questions/001.md)): Q1 = C (custom Dayflow date calendar for
due, reminder and conflict dates; no typed-date mode), Q2 = (a) (delete dialog unchanged; record the slot difference
as an implementation default).

The independent critic's findings are in [agents/003-critic-result.md](003-critic-result.md); all are accepted with
the notes in [decisions/001-critique-dispositions.md](../decisions/001-critique-dispositions.md). Revise your plan to
incorporate them. Specifically:

1. Gesture mechanism: `awaitFirstDown(requireUnconsumed = false)`; only consumed position changes count as a child
   claim; an explicit `Modifier.blocksPeriodSwipe()` on overview rows, the category plus button, show-due, Overdue
   header and the due-failure row; pending (disabled) task rows still block week swipes (minimal `SwipeActionRow`
   change or wrapper, thresholds/actions unchanged); header consumes the slop-crossing move in either direction.
2. `periodSwipeStep(dx, dy, threshold)` and `subtaskSwipeToggles(dx, dy, threshold)` with the 1.5 ratio at release.
3. Edge zone in window coordinates (and only where it applies); update the interface.
4. A concrete custom-calendar sub-plan: state location, a pure `browsableMonths`-style helper with signature, confirm
   labels (with your evidence-based choice), both call sites, Monday-first and locale digits, and which existing
   tests/acceptance tests it replaces.
5. Removal guard on `isChecklistLoaded`; `currentDraft()` writes empty removals with `checklistPending`.
6. Agreed test tags; one-shot focus request in state; derived `weeklyTabReturnsToCurrentWeek`; AutoMigration 8→9 with
   `8.json` unchanged; AC-TF59 stored-row note; trailing-row Next unchanged; added device checks.
7. Confirm the code-map entries the critic could not read (`TaskDetailScreen.kt`, `WeekPickerDialog.kt`,
   `WeekChooserSheet.kt`, `App.kt`).

Return the complete revised plan (it supersedes the draft) with an updated ownership split (one implementer, one test
writer, disjoint files) and the full agreed interface block. Keep it concise; no new questions unless truly material.
