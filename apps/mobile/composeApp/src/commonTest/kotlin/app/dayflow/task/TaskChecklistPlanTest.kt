package app.dayflow.task

import app.dayflow.testing.testChecklistItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Instant

/** The pure checklist rules I1, I2 and I4 (plan 003 section 8): what a tick, a manual completion and a reopen do. */
class TaskChecklistPlanTest {

    private val before = Instant.parse("2026-12-08T10:00:00Z")
    private val now = Instant.parse("2026-12-09T09:00:00Z")

    private fun open(vararg ids: String) = ids.map { testChecklistItem(it) }.mapIndexed { i, item -> item.copy(position = i) }

    private fun List<ChecklistItem>.state() = map { "${it.id.value}:${if (it.isChecked) "x" else "-"}${if (it.checkedByCompletion) "!" else ""}" }

    @Test
    fun aTickThatLeavesItemsOutstandingChangesOnlyThatItem() {
        val plan = planTick(open("a", "b", "c"), ChecklistItemId("b"), true, now)

        assertEquals(listOf("a:-", "b:x", "c:-"), plan.items.state())
        assertFalse(plan.completes)
        assertFalse(plan.reopens)
        assertEquals(now, plan.items[1].checkedAt)
    }

    @Test
    fun theLastTickCompletesAndFlagsOnlyTheCompletingItem() {
        val items = open("a", "b").mapIndexed { i, item -> if (i == 0) item.copy(checkedAt = before) else item }

        val plan = planTick(items, ChecklistItemId("b"), true, now)

        assertEquals(listOf("a:x", "b:x!"), plan.items.state())
        assertTrue(plan.completes)
        assertEquals(before, plan.items[0].checkedAt, "the earlier tick keeps its time")
    }

    @Test
    fun anUntickClearsTheItemEveryFlagAndReopens() {
        val items = listOf(
            testChecklistItem("a", checkedAt = before),
            testChecklistItem("b", checkedAt = before, checkedByCompletion = true),
        )

        val plan = planTick(items, ChecklistItemId("a"), false, now)

        assertEquals(listOf("a:-", "b:x"), plan.items.state(), "b stays ticked but is no longer flagged")
        assertTrue(plan.reopens)
        assertFalse(plan.completes)
    }

    @Test
    fun aRequestMatchingTheItemsStateOrAnUnknownIdChangesNothing() {
        val items = listOf(testChecklistItem("a", checkedAt = before), testChecklistItem("b"))

        val sameTick = planTick(items, ChecklistItemId("a"), true, now)
        val sameUntick = planTick(items, ChecklistItemId("b"), false, now)
        val unknown = planTick(items, ChecklistItemId("zzz"), true, now)

        listOf(sameTick, sameUntick, unknown).forEach {
            assertEquals(items, it.items)
            assertFalse(it.completes)
            assertFalse(it.reopens)
        }
    }

    @Test
    fun aManualCompletionTicksAndFlagsOnlyTheOutstandingItems() {
        val items = listOf(testChecklistItem("a", checkedAt = before), testChecklistItem("b"), testChecklistItem("c"))

        val done = planCompletion(items, now)

        assertEquals(listOf("a:x", "b:x!", "c:x!"), done.state())
        assertEquals(before, done[0].checkedAt)
        assertEquals(now, done[1].checkedAt)
    }

    @Test
    fun completingAnEmptyChecklistChangesNoItems() {
        assertEquals(emptyList(), planCompletion(emptyList(), now))
        assertEquals(emptyList(), planReopen(emptyList()))
    }

    @Test
    fun aReopenUnticksTheFlaggedItemsAndKeepsTheHandMadeTicks() {
        val done = planCompletion(listOf(testChecklistItem("a", checkedAt = before), testChecklistItem("b")), now)

        val reopened = planReopen(done)

        assertEquals(listOf("a:x", "b:-"), reopened.state())
        assertEquals(before, reopened[0].checkedAt)
    }

    @Test
    fun completingAndReopeningTwiceIsStable() {
        val items = listOf(testChecklistItem("a", checkedAt = before), testChecklistItem("b"))

        val once = planReopen(planCompletion(items, now))
        val twice = planReopen(planCompletion(once, now))

        assertEquals(items.state(), once.state())
        assertEquals(once.state(), twice.state())
    }
}
