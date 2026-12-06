**D009 outcome: the test tree compiles and passes.** No product defects found, and no test needed fixing.

**Command** (from `C:\Users\mmiha\Programming\Dayflow\apps\mobile`): `./gradlew :composeApp:testAndroidHostTest --console=plain`
- Result: BUILD SUCCESSFUL in 1m 57s, exit 0.
- Counts: 74 test classes, 1210 tests, 0 failures, 0 errors, 0 skipped. These come from the XML results in `apps/mobile/composeApp/build/test-results/testAndroidHostTest/`.
- I ran it once. I did not run the full `build`.
- The log has only warnings. They are `ExperimentalCoroutinesApi` opt-in notices in the existing `WeeklyPlannerWeekNavigationTest` and similar files.
- The log is at `C:\Users\mmiha\AppData\Local\Temp\claude\s\212662658297\scratchpad\host1.log`.

**Files added or changed** (under `apps/mobile/composeApp/src/`)
- commonTest, new:
  - `commonTest/kotlin/app/dayflow/testing/FakeListOperations.kt`
  - `commonTest/kotlin/app/dayflow/lists/ListValidationTest.kt`
  - `commonTest/kotlin/app/dayflow/lists/ui/ListsRowsTest.kt` (27 tests)
  - `commonTest/kotlin/app/dayflow/lists/ui/ListsViewModelTest.kt` (49 tests)
  - `commonTest/kotlin/app/dayflow/planner/WeeklyPlannerListsTest.kt` (16 tests)
- commonTest, edited: `commonTest/kotlin/app/dayflow/planner/PlannerRowsShortcutsTest.kt`. Four tests now include the Lists chip.
- androidHostTest, new, all in `androidHostTest/kotlin/app/dayflow/data/`:
  - `ListTestSupport.kt`
  - `ListRepositoryTest.kt`
  - `ListTripRepositoryTest.kt`
  - `ListLinkedTaskTest.kt`
  - `ListImportTest.kt`
  - `ListPersistenceTest.kt`
  - `ListMigrationV5Test.kt` (10 tests)
  - `ListOperationsParityTest.kt` (2 tests). It runs the same script against the fake and the real repository.
- androidHostTest, edited, in the same folder:
  - `TaskMigrationTest.kt`
  - `TaskMigrationV3Test.kt`
  - `TaskMigrationV4Test.kt`
  - Each now expects user version 5 and checks that the empty list tables are created.
  - `TaskMigrationV3Test` also gained the sentinel fix. A version 6 database must fail with a "from 6 to 5" migration error and must not be wiped.

**Coverage (AC-57 to AC-71 and AC-73)**
- All of AC-57 to AC-71 and AC-73 are covered at host or common level.
- AC-72 wording and AC-75 spoken labels are checked as text only.

**Not covered**
- AC-74, that the manifest has no INTERNET permission, is not host-tested here.
- The device and visual parts of AC-72, 75, 76 and 77 are not host-testable.
- I did not run the regression-catches-the-defect mutation check. The tests ran against the integrated, unmutated code.

**Observations for the coordinator (not defects)**
- AC-65 says "the next write to that item clears the stored link". The code clears it only on `setItemChecked(true)` and `scheduleItem`. `editItem`, `moveItem` and `setItemChecked(false)` leave it. The tests cover only the two paths that clear it. This is worth a check against the intended wording.
- `FakeListOperations` reads a deleted linked task as unlinked and unchecked. Only the real repository tests prove that the item keeps the task's last completion state.
- The tests assume `editTask` and `deleteTask` have default scope parameters. That held in the integrated code.
