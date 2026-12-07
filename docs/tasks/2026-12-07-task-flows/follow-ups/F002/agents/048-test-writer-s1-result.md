S1 is repaired. All the checks you asked for pass.

## Change
Only `apps/mobile/composeApp/src/androidHostTest/kotlin/app/dayflow/planner/WeeklyPlannerRepositoryIntegrationTest.kt` changed. No assertion was removed or weakened, and nothing is committed.
- **Scope join:** a new helper `CoroutineScope.stop()` calls `coroutineContext.job.cancelAndJoin()`. Every `scope.cancel()` before a `databases.close(...)` now calls `scope.stop()`. That covers the G1 test and the three existing tests that had the same pattern.
- **`tearDown`:** it now runs `runBlocking { scopes.forEach { it.stop() } }` before `closeAndDeleteAll()`. This also covers `assertSplitRefused`, whose scope was never cancelled before.
- **Fixed delay removed:** the `delay(300.milliseconds)` and the earlier `message != null` wait are replaced by `vm.awaitState { it.editor == null && it.message != null }`. The editor closes and the saved message is set only after the repository's edit has returned, so this signals that the save finished. The `delay(10.milliseconds)` poll interval in `awaitState` stays.

## Runs from `apps/mobile`
All runs used `--rerun`, so the tests really ran.
| Run | Exit | Counts |
|---|---|---|
| `WeeklyPlannerRepositoryIntegrationTest`, run 1 | 0 | 9 tests, 0 failures |
| `WeeklyPlannerRepositoryIntegrationTest`, run 2 | 0 | 9 tests, 0 failures |
| `WeeklyPlannerRepositoryIntegrationTest`, run 3 | 0 | 9 tests, 0 failures |
| `TaskReminderRepositoryTest` | 0 | 20 tests, 0 failures |
| full `:composeApp:testAndroidHostTest` | 0 | 1709 tests, 0 failed, 0 errors, 0 skipped |

My first attempt at the three runs used an invalid Gradle flag and never started the tests. It is not counted above.
