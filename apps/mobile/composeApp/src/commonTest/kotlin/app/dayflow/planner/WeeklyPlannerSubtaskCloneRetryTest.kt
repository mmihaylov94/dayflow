package app.dayflow.planner

import app.dayflow.testing.FakePlannerPreferences
import app.dayflow.testing.FakeCategoryOperations
import app.dayflow.task.ChecklistItemId
import app.dayflow.testing.FakeEditorDraftStore
import app.dayflow.testing.FakeTaskOperations
import app.dayflow.testing.TestClock
import app.dayflow.testing.testChecklistItem
import app.dayflow.testing.testTask
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Instant
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.TimeZone

/**
 * Review finding m3: a failed subtask Clone keeps the id it generated for the copy, and Retry sends that same id, so a
 * write that did land is not copied twice (storage's "id already exists" no-op).
 */
class WeeklyPlannerSubtaskCloneRetryTest {

    private val clock = TestClock(Instant.parse("2026-12-09T09:00:00Z"))
    private val tasks = FakeTaskOperations(clock)

    private fun TestScope.vm(): WeeklyPlannerViewModel =
        WeeklyPlannerViewModel(tasks, clock, { TimeZone.UTC }, FakeEditorDraftStore(), FakeCategoryOperations(), FakePlannerPreferences(), backgroundScope).also { runCurrent() }

    @Test
    fun retryingAFailedCloneReusesTheCopysId() = runTest {
        val vm = vm()
        val task = testTask("c", weekStart = week("2026-12-07"))
        tasks.seedChecklistTask(task, listOf(testChecklistItem("x1", "Bread"), testChecklistItem("x2", "Eggs", position = 1)))
        vm.openTask(task)
        runCurrent()
        tasks.subtaskActionFailures += IllegalStateException("disk full")

        vm.cloneSubtask(ChecklistItemId("x1"))
        runCurrent()

        val failed = assertIs<PlannerMessage.SubtaskActionFailed>(vm.uiState.message)
        assertEquals(SubtaskAction.CLONE, failed.action)
        val copyId = assertNotNull(failed.newItemId)
        assertEquals(listOf(ChecklistItemId("x1") to copyId), tasks.cloneItemRequests)

        vm.onMessageAction(failed)
        runCurrent()

        assertEquals(listOf(ChecklistItemId("x1") to copyId, ChecklistItemId("x1") to copyId), tasks.cloneItemRequests)
        assertEquals(listOf("Bread", "Bread", "Eggs"), tasks.checklistOf(task.id).map { it.title })
        assertEquals(copyId, tasks.checklistOf(task.id)[1].id)
    }

    @Test
    fun deleteFailuresCarryNoCopyId() = runTest {
        val vm = vm()
        val task = testTask("c", weekStart = week("2026-12-07"))
        tasks.seedChecklistTask(task, listOf(testChecklistItem("x1", "Bread")))
        vm.openTask(task)
        runCurrent()
        tasks.subtaskActionFailures += IllegalStateException("disk full")

        vm.deleteSubtask(ChecklistItemId("x1"))
        runCurrent()

        assertNull(assertIs<PlannerMessage.SubtaskActionFailed>(vm.uiState.message).newItemId)
    }
}
