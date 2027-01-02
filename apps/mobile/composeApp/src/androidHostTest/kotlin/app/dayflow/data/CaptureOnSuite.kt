package app.dayflow.data

import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.test.runTest
import org.junit.AfterClass
import org.junit.BeforeClass
import org.junit.runner.RunWith
import org.junit.runners.Suite
import org.robolectric.RobolectricTestRunner

/**
 * The repository behavior tests once more, with change capture on in every database they open ([TestDatabases]): the
 * planner must behave the same, and every database must end with a consistent outbox ([assertCaptureConsistent]). Each
 * class also runs on its own, with capture off as in production.
 */
@RunWith(Suite::class)
@Suite.SuiteClasses(
    CaptureModeTest::class,
    CategoryDeleteImpactTest::class,
    CategoryDeleteReassignTest::class,
    CategoryRepositoryTest::class,
    DataEpochWriteCheckTest::class,
    EditorDraftUnknownCategoryTest::class,
    EditorMergeRepositoryTest::class,
    GoalEditOrderTest::class,
    GoalFormDraftStoreTest::class,
    GoalRepositoryTest::class,
    GoalSeriesLinkTest::class,
    ListImportTest::class,
    ListLinkedTaskTest::class,
    ListOperationsParityTest::class,
    ListPersistenceTest::class,
    ListRepeatEndTest::class,
    ListRepositoryTest::class,
    ListSubtaskChoiceRepositoryTest::class,
    PlannerPreferencesTest::class,
    RecurrenceReviewRegressionTest::class,
    RoomEditorDraftStoreRaceTest::class,
    RoomEditorDraftStoreTest::class,
    SearchKeyInvariantTest::class,
    SortKeyWritesTest::class,
    TaskChecklistRecurrenceTest::class,
    TaskChecklistRepositoryTest::class,
    TaskCompletionChoiceRepositoryTest::class,
    TaskDeadlineRepositoryTest::class,
    TaskDeadlineWeekRepositoryTest::class,
    TaskHistoryRepositoryTest::class,
    TaskInboxRepositoryTest::class,
    TaskMoveReviewRepositoryTest::class,
    TaskOccurrenceGenerationTest::class,
    TaskOperationsParityTest::class,
    TaskReminderRepositoryTest::class,
    TaskReopenedAtRepositoryTest::class,
    TaskRepeatEndRepositoryTest::class,
    TaskRepositoryTest::class,
    TaskScheduleV2RepositoryTest::class,
    TaskSearchRepositoryTest::class,
    TaskSeriesChainTest::class,
    TaskSeriesOperationsTest::class,
    TaskSeriesReminderTest::class,
    TaskSeriesStartReminderTest::class,
    TaskSplitContentUnitTest::class,
    TaskSplitMovedRowTest::class,
    TaskSplitReminderTest::class,
    TaskStoragePersistenceTest::class,
    TaskSubtaskActionsRepositoryTest::class,
    TaskWeekdayAcceptanceTest::class,
    TaskWeekdayScheduleTest::class,
)
class CaptureOnSuite {
    companion object {
        @BeforeClass
        @JvmStatic
        fun captureOn() {
            System.setProperty(CAPTURE_PROPERTY, "on")
        }

        @AfterClass
        @JvmStatic
        fun captureOff() {
            System.clearProperty(CAPTURE_PROPERTY)
        }
    }
}

/**
 * Turns capture off again, also in the suite: a local restore is refused while it is on (`AccountRestoreGuardTest`), so a
 * test that restores a backup needs a database without an account.
 */
internal suspend fun DayflowDatabase.disableCapture() =
    exec("UPDATE sync_state SET capture_enabled = 0, binding_state = 'none' WHERE id = 1")

/** That the suite really captures, that a run outside it does not, and that the suite misses no repository test. */
@RunWith(RobolectricTestRunner::class)
class CaptureModeTest {
    private val harness = RepositoryHarness()

    @AfterTest
    fun tearDown() = harness.close()

    @Test
    fun theModeDecidesWhetherAWriteIsCaptured() = runTest {
        harness.create(harness.draft())
        val expected = if (System.getProperty(CAPTURE_PROPERTY) == "on") listOf("create") else emptyList()
        assertEquals(expected, harness.database.outbox().map { it.kind })
    }

    @Test
    fun theSuiteRunsEveryRepositoryTest() {
        val listed = CaptureOnSuite::class.java.getAnnotation(Suite.SuiteClasses::class.java)!!.value.map { it.simpleName }.toSet()
        val tests = File("src/androidHostTest/kotlin/app/dayflow/data").listFiles { file -> file.name.endsWith("Test.kt") }.orEmpty()
            .map { it.name.removeSuffix(".kt") }
        // Not repository behavior: files of older schemas, the account binding (which needs capture off and nothing bound),
        // and the tests of schema 16 that turn capture on themselves.
        val others = tests.filter { "Migration" in it }.toSet() + setOf(
            "CaptureOffParityTest", "CategorySeedTest", "GeneratedIdsTest", "MovedSubtaskReproTest", "RoomAccountBindingTest",
            "SeriesChainIntentTest", "SubtaskIdentityTest", "SyncCaptureTest", "SyncStatementsTest",
            "TaskTransactionBudgetTest", "TransactionBudgetTest", "WriteGroupsTest",
            "WriteHelperGateTest",
        )
        assertEquals(tests.toSet() - others, listed - "CaptureModeTest")
    }
}
