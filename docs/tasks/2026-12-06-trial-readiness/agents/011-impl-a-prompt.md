Assignment: D011, dayflow-implementer, logical worker W-impl-A, resume (runtime aabf95af7db9f33ef), phase repair (round 1 of at most 2).

Goal and done condition: fix review-001 findings R1-1, R1-2, R1-3, R1-5, R1-6, R1-7 and R1-10 as dispositioned in docs/tasks/2026-12-06-trial-readiness/decisions.md ("Code review 001 dispositions"); the review itself is agents/009-review-result.md. Each fix has a regression test. `./gradlew :composeApp:checkSharedSources :androidApp:assembleDebug :composeApp:testAndroidHostTest` must pass from apps/mobile.

Fixes:
- **R1-1:** the reconciler must generate occurrences only for series that have a reminder template. Add a repository call for this (for example `prepareReminderOccurrences(today, through)`, or a flag on the existing one), implemented with the existing query plus `reminder_offset_days IS NOT NULL`. Series without a template keep D-36 unchanged. Test: a daily series without a template and a weekly series with one, then 10 days of DailyWake only. The series without a template gains no rows; the template series keeps delivering.
- **R1-2:** reword the `task/Reminder.kt` KDoc at the places the review cites, so it says that passed reminders which may still fire stay in the record with their alarm untouched until they are delivered, cancelled or more than `lateWindow` late. Rename `forget` to `pending` if that is cheap: you own the callers, and tests that use the name may be updated mechanically.
- **R1-3:** on restart, when a repeat is re-enabled on a former series row, the new piece takes the draft's reminder as its template, with the −6..+6 window enforced, exactly as for a task that never had a series. C-2 still governs splits. Test: the edit-after-stop sequence from the review.
- **R1-5:** at the cap, never cut a group of reminders with equal instants. Test in `commonTest/.../task/ReminderTest.kt`.
- **R1-6:** the `DayflowApplication` candidates collector survives storage errors (`retryWhen` with a delay; log each one).
- **R1-7:** remove the exported `dayflow://task` VIEW intent filter from the manifest, keeping explicit-intent handling. `openTaskIdFrom` and its tests stay.
- **R1-10:** fix the four lint `UseKtx` warnings in `DayflowApplication.kt` and `MainActivity.kt`.

Ownership (write) for this round: `task/Reminder.kt`, `data/*`, androidMain `reminder/*`, androidApp (`AndroidManifest.xml`, `DayflowApplication.kt`, `MainActivity.kt`), and tests: `androidHostTest/.../reminder/*`, `androidHostTest/.../data/TaskSeriesReminderTest.kt`, `commonTest/.../task/ReminderTest.kt` (additions, plus mechanical renames), and the fake only if a renamed or added repository-only call needs it (it shouldn't, because these are not `TaskOperations` calls). Not yours: `planner/*` and `App.kt` (implementer B works there in parallel on R1-8 and R1-9), `docs/`.

Checks: Gradle is shared with implementer B. Run scoped first, then the full command once at the end. Report exact commands, exit codes and test counts.

Return (≈200 words): what changed per finding, the new tests, checks, deviations.
