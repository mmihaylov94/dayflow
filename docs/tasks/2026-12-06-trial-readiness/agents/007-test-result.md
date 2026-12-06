**Outcome:** The phase-1 data and domain tests are written and green on a scratch copy, 426 tests, 0 failures. They have not passed in the shared checkout: the last run there stopped at a compile error in implementer B's `commonTest/planner/ZzImplBScratchTest.kt:88` (type inference).

**Coordinator's five items:** I checked each, and none was a product defect.
1. Long Robolectric database paths (six `SQLiteCantOpen`): I renamed every test method over 60 characters. The old names ran up to 95.
2. `ReminderTest` 02:00 on 25 Oct: my error, you and A are right. 02:00 exists only in GMT, so it resolves to 02:00Z. Fixed.
3. `TaskInboxRepositoryTest` review check: my error. A far-future review correctly lists the week-assigned task, so the test now expects it and asserts the Inbox task is absent.
4. `TaskOperationsParityTest` step 9: the moved list is ordered by task ID, which differs between fake and repository, so the script now sorts those lines.
5. `TaskSeriesReminderTest` moving an occurrence: my error. Preparing through 22 Jan correctly generates 7 rows, so the test expects 7.

I also fixed a bug in `TaskMigrationV3Test` where two undated one-offs counted as duplicates. No data/task test assumes a "forget" entry is removed from the store.

**Files** (all under `apps/mobile/composeApp/src/`):
- `androidHostTest/.../data/TaskMigrationV3Test.kt` (12): a real v2 file built from `2.json` (split weekly chain, stopped daily series, completed rows, notes, deadlines). Covers AC-45 and AC-55: every row, ID and series field is preserved, history is intact, generation continues without duplicates and is idempotent across a reopen, a split still works, reopen and complete work, Inbox rows and templates are accepted, and a newer database version is not wiped. `TaskMigrationTest` already covers v1 to v3 (user_version 3), so I did not edit it.
- `TaskInboxRepositoryTest.kt` (15), AC-35 to AC-38: Inbox storage, no week list, the due overview, scheduling, and preconditions that throw before any write.
- `TaskMoveReviewRepositoryTest.kt` (21), AC-39 to AC-42 and C-7: the review lists, a no-write review, same-week no-op, missing IDs, and atomicity via a SQLite trigger that aborts the second update. A moved occurrence is never regenerated, and C-7 is covered.
- `TaskHistoryRepositoryTest.kt` (13), AC-43 and AC-44.
- `TaskReminderRepositoryTest.kt` (16): minute precision, independence from week and deadline, and candidates.
- `TaskSeriesReminderTest.kt` (33): template, window, scopes, C-2, restart, C-8, catch-up rows through `planReminders`, and `hasActiveReminderTemplate`.
- `TaskOperationsParityTest.kt` (1, extra): runs one script against `FakeTaskOperations` and the real repository and requires identical outcomes.
- `TrialReadinessTestSupport.kt`: shared helpers.
- `commonTest/.../task/ReminderTest.kt` (43): London gap and overlap, New York, the cap of 50, missed delivery by reason, the delivered record, forget versus cancel, and the template helpers.

**Checks** (from `apps/mobile`, `./gradlew :composeApp:testAndroidHostTest --tests 'app.dayflow.data.*' --tests 'app.dayflow.task.*'`):
- **Scratch copy** (the working tree with `planner/*`, `App.kt`, `androidApp` and `libs.versions.toml` reset to HEAD plus two nullable-week fixes, since B's code didn't compile): exit 0, 426 tests, 0 failures, 0 skipped. This is not delivery evidence.
- **Shared checkout:** exit 1, `compileAndroidHostTest` fails on the B file above. Earlier it failed on B's `compileAndroidMain` errors. I have not retried since.

**Product defects:** none. **Fake changes:** none. The parity test found no divergence.

**Gaps:** I did not mutate production code to prove the tests catch regressions. Planner tests are not written (they wait for B's API).
