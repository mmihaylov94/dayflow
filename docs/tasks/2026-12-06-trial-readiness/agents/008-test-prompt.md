Assignment: D008, dayflow-test-writer, logical worker W-test, resume (runtime a3401bfab607c40d6), phase test (after J2).

Goal and done condition: the planner tests, the worked-example integration test and a review of implementer A's reminder tests are complete. The full `./gradlew :composeApp:checkSharedSources :composeApp:testAndroidHostTest` from apps/mobile passes in the SHARED checkout, or fails only on product defects you report separately. Your data and task tests from D007 must pass there too: the last run you had was on a scratch copy, which is not evidence. Delete that scratch copy if it still exists. If it lives inside the repository, tell me its path.

Delta since D007:
- J2 is in. Implementer B's API is listed under "J2 API" in docs/tasks/2026-12-06-trial-readiness/agents/006-impl-b-result.md. Implementer A's Android runtime and its four reminder test classes are in (agents/005-impl-a-result.md). No other agent writes now, so you are the only writer and hold the only Gradle slot.
- Behaviours to test as built: tapping a review row toggles its selection; History and the reminder value use 24-hour HH:mm; a reminder change counts toward the scope question (BOTH); the editor keeps `reminderAt` on save; `startNewTask` from Inbox uses no week; and the C-5 rule in the reconciler (a late reminder posts only if `updatedAt` is at or before the reminder time).

Write (delta 4.8 "Phase 2 B"):
- `commonTest/kotlin/app/dayflow/planner/`:
  - `PlannerRowsShortcutsTest`: the shortcut counts; Review hidden at 0; Inbox excluded from category counts; the bell.
  - `WeeklyPlannerInboxTest` (AC-34..38 UI side): the Add fast path unchanged; Inbox capture with "Saved to Inbox."; Schedule keeps the ID and fields; a due Inbox task in Due today/Overdue on the current week and in no category count; completing it from the overview; repeat on an Inbox task sets the week of its first due date; "Move to Inbox" unavailable for repeating or series tasks.
  - `WeeklyPlannerReviewTest` (AC-39..41): opening, selecting, clearing and Back write nothing; nothing is preselected; Move makes one `moveTasks` call with a double tap guarded; the snackbar text; the move failure and Retry using the fake's `moveFailures` and `moveGate`.
  - `WeeklyPlannerHistoryTest` (AC-43/44 UI side): grouping Today/Yesterday/date; newest first; tap opens the editor; no completion control; reopening from the week view removes the entry.
  - `WeeklyPlannerReminderTest` (AC-46, 48 UI side): set, change and remove; the past-time error keeps everything entered; the window error; notices for notifications off and no exact timing; the permission request happens once, only when a time is confirmed, with no loop.
  - `WeeklyPlannerOpenTaskTest` (AC-47 UI side): opening an existing week task, an Inbox task, a missing task ("This task no longer exists."), and a dirty editor going through "Discard changes?".
  - Extend `EditorScopeTest` for reminders.
- `androidHostTest/kotlin/app/dayflow/planner/WorkedExampleIntegrationTest`. It runs the ViewModel with the real repository (in-memory Room) and the real `ReminderReconciler` with Robolectric shadows, against a fixed clock. Steps: Inbox capture with notes and a deadline → schedule into last week → reminder about 3 min ahead → move to this week in the review (same ID, notes and deadline) → the alarm is scheduled for the right instant → fire it through `deliverFromAlarm` → a notification is posted with tag = the task ID → the open-task path opens the editor → complete → History shows it under Today with its completion time; the scheduled record is empty and no second notification can fire.
- Review A's `androidHostTest/.../reminder/*` tests: add the missing cases you find for AC-49..51 (one delivery per value, the C-4 race, the 10-day run with no app open on a −1 offset, zone reschedule, westward no-refire, ≤24 h late only on Boot/Time/Zone). Edit those files only to add or strengthen tests, never to weaken one.

Ownership (write): the test files above, A's four reminder test files (additions only), `FakeTaskOperations.kt`, and shared test fixtures. Not production code or docs. Report product defects with evidence; keep the failing test, clearly marked.

Checks: scoped runs while you iterate, then the full command above once, on the final content. Report exact commands, exit codes and suite/test counts.

Return (≈300 words): outcome, files and the ACs each covers, product defects with evidence, additions to A's tests, the full-run result, and gaps.
