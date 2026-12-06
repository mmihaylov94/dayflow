# F001 plan 002 (delta to plan 001 after critique D018)

Plan 001 stands except:
- **S-F1-1 field rule:** `reopened_at` is set only by `markIncomplete` (`reopened_at = :updatedAt`, the same UPDATE that clears `completed_at`). Every other UPDATE keeps it (`updateDetails`, `updateDetailsInSeries`, `updateWeek`/`moveTasks`, `updateSeriesLink`, `markCompleted`); only newly inserted rows (`createTask`, generated occurrences) start null. A split or adoption never resets it (CF-2).
- **Settled interface:** entity column `reopened_at INTEGER` (nullable, epoch ms), `Task.reopenedAt: Instant? = null` (default to limit churn, CF-6), mapped both ways. Schema v4 via `AutoMigration(3,4)`, `4.json` exported.
- **F1-2 order:** the stale-notification cancel runs after missed reminders are posted and compares against a fresh read of the delivered record, before pruning (CF-1).
- **Tests added:** CF-1 regression (W-test); repository `reopened_at` set/keep tests (W-test); `TaskMigrationV4Test` v3→v4 and the `aNewerDatabaseVersionIsNotWiped` stamp at current + 1 (W-impl-A, CF-3).
- **Device step:** compare emulator v3 identity hashes before installing the v4 build (CF-4).
- **Parallel work:** W-impl-A (production, migration tests, mechanical updates) and W-test (new tests against the settled interface) run at once on disjoint files; W-test does not run Gradle until A reports, then runs the new tests; the coordinator then runs GREEN and the full host check.
