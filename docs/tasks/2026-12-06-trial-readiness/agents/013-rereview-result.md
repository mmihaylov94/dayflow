**Gate: approve.** All ten repairs hold up at fingerprint `62da90bd…`, with one condition: the coordinator's `checkSharedSources build assembleAndroidDeviceTest` run on this content is still pending, so I'm going on implementer A's report of 930 green tests and clean lint until it lands. The repairs introduced no regressions and nothing new needs fixing. I made about 25 read-only calls and ran nothing.

## Verdicts

**R1-1, background generation: fixed.**
- The reconciler now calls `prepareReminderOccurrences` (`ReminderReconciler.kt:89-92`). That uses a new query, `findReminderSeriesToGenerate`, which adds `reminder_offset_days IS NOT NULL` (`TaskDao.kt:192-199`).
- It shares `generateThrough` with `prepareOccurrences`, so the catch-up floor and the single transaction are unchanged (`TaskRepository.kt:152-181`).
- The regression test is meaningful: after 10 days of alarms only, the daily series without a reminder still has just its first row, and the weekly series with one keeps delivering (`ReminderReconcilerTest.kt:358-379`).
- Relaxing U-1 for series with a reminder is recorded for owner review (decisions.md R1-1).

**R1-2, stale `forget` KDoc: fixed.**
- `forget` is renamed `pending`. The KDoc now says these entries stay in the scheduled record with their alarm untouched, until they are delivered, cancelled or more than the late window late (`Reminder.kt:95-99`, `:116-130`, `:146-150`).
- The reconciler uses `plan.pending` (`ReminderReconciler.kt:101-104`).
- The plan wording is left for the docs pass, as decided.

**R1-3, restart template: fixed.**
- `takesReminderTemplateFromDraft` now returns true for any task that isn't recurring (`Reminder.kt:78-83`), and `restart` uses `details.draftTemplate()` (`TaskRepository.kt:474`). The window is enforced through the shared precondition and the editor's `startSave`. Splits still go through `pieceTemplate` (C-2, `:563-564`).
- **New tests:** an edit made while stopped, then a restart, gives the edited reminder; an edit outside the window followed by a restart is rejected and leaves the raw snapshot unchanged (`TaskSeriesReminderTest.kt:395-431`).
- **The changed `ReminderTest` assertion matches the new rule.** In `ReminderTest.kt:600-609`, "unchanged" now expects true for every scope, and the "changed" and "none" cases are kept. The split assertions at `:579-590` are untouched.
- `TaskSeriesReminderTest.kt:361-370` is still consistent with the new rule but can't tell the old rule from the new one, because both templates are the same. The test at `:395` covers the difference.

**R1-4, side effect of the C-5 rule: partially fixed, which is what the disposition asked for.** The code KDoc states the side effect (`ReminderReconciler.kt:34-40`). The DATA_MODEL/DECISIONS entry for owner review is still owed by the docs pass. This doesn't block.

**R1-5, the cap splitting equal instants: fixed.** Reminders at the same instant as the last one kept are kept too (`Reminder.kt:178-180`). The test covers both a small limit and a crowded minute of 52 reminders against the cap of 50 (`ReminderTest.kt:178-188`). `aCustomLimitIsHonoured` still passes.

**R1-6, the collector ending on one error: fixed.**
- `runReminderChecks` uses `retryWhen` with a 5-second delay. A `started` flag makes sure the start-up check runs only once (`ReminderChecks.kt:27-47`). `DayflowApplication.kt:59-62` calls it.
- `reconcileSafely` still catches errors from the checks themselves.
- The test covers an error before the first emission and another after a change: it expects 3 subscriptions and the reasons `[AppStart, DataChanged]` (`ReminderReconcilerTest.kt:382-407`).

**R1-7, the exported VIEW filter: fixed.** The filter is gone (`AndroidManifest.xml:22-27`). The notification still uses an explicit intent (`DayflowApplication.kt:71-75`), and `openTaskIdFrom` is unchanged.

**R1-8, the "Moved N" count: fixed.**
- `move()` counts only tasks whose week differs from the one the planner last showed for them. If nothing changed, no message is shown. If every task is gone, "Those tasks no longer exist." remains (`WeeklyPlannerViewModel.kt:1185-1201`, `:1216-1222`).
- Tests cover one changed task with one already in place ("Moved 1 task") and none changed (no message) (`WeeklyPlannerReviewTest.kt:413-450`).

**R1-9, the bell reading the system clock: fixed.**
- New state field `reminderNow` and `showsReminderBell` (`PlannerUiState.kt:78-84`). It is filled from `localNow()`, which uses the injected clock and time zone (`WeeklyPlannerViewModel.kt:801`).
- It refreshes on date checks, navigation, and week, due-overview and Inbox updates (`:318`, `:819`, `:909`, `:938`, `:1086`, `:1112`).
- `InboxScreen.kt:114` and `WeeklyPlannerScreen.kt:190` use it, and no `Clock.System` read is left in `planner/`.

**R1-10, lint `UseKtx`: fixed.** The flagged calls now use `toUri()` and `edit {}` (`DayflowApplication.kt:74`, `MainActivity.kt:169`, `:182`, `:190`). The clean lint result is A's report and will be confirmed by the coordinator's pending build.

## New findings
All three are nits and optional; none blocks.

1. **A huge same-minute group could exceed the platform's alarm limit.** Because a group is no longer cut, one minute holding more than 500 reminders would hit AlarmManager's per-app limit. `set` would then throw, and every check would only log the failure (`Reminder.kt:178-180`). This can't happen in practice. If wanted, add a hard limit (for example 400) on top of the group rule.
2. **Another app can still open a task through an explicit intent.** `MainActivity` stays exported for the launcher, so another app can still start it explicitly with `dayflow://task/{id}`, and `openTaskIdFrom` accepts it. The effect is the same harmless one as before: it opens an editor, or asks "Discard changes?" first if the open editor has edits. The disposition's goal of no implicit or link entry is met, so no action is needed.
3. **The "Moved N" count relies on the planner's last snapshot.** It compares against the weeks the lists last showed, not the repository's actual change set. A list update that hasn't arrived yet could miscount the snackbar. The more robust option is to have `MoveTasksResult` report the changed IDs, which the repository already computes as `toMove`.

Still outstanding: the coordinator's build result, the docs-pass items (R1-4, the plan wording from R1-2, and the U-1 relaxation note), and device and UI evidence, which this re-review doesn't cover.
