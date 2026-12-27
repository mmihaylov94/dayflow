package app.dayflow.task

import app.dayflow.testing.testChecklistItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Instant

/**
 * The pure rules of V2 section 2 beyond the basics in [TaskChecklistPlanTest]: how a completion choice composes with
 * later ticks and reopens (AC-TA38 to AC-TA50), and how reordering keeps what a subtask is (AC-TA32, AC-TA33).
 */
class SubtaskListPlanTest {

    private val before = Instant.parse("2026-12-08T10:00:00Z")
    private val now = Instant.parse("2026-12-09T09:00:00Z")

    private fun items(vararg ids: String) = ids.mapIndexed { i, id -> testChecklistItem(id, position = i) }

    private fun List<ChecklistItem>.state() =
        map { "${it.id.value}:${if (it.isChecked) "x" else "-"}${if (it.checkedByCompletion) "!" else ""}" }

    // Which rows were moved (F001-1)

    /** Moves [steps] (id to index) in a to d, as the editor records them: the order and the moves a save counts. */
    private fun moves(vararg steps: Pair<String, Int>, opened: List<String> = listOf("a", "b", "c", "d")): Pair<String, List<String>> =
        steps.fold(opened to emptyList<String>()) { (order, moved), (id, to) ->
            val next = moveSubtask(order, order.indexOf(id), to)
            next to recordMove(moved, id)
        }.let { (order, moved) -> order.joinToString("") to movesBehind(opened, order, moved) }

    @Test
    fun aSaveCountsOnlyTheMovesTheOthersDoNotExplain() {
        assertEquals("bacd" to listOf("b"), moves("b" to 0))
        assertEquals("bacd" to listOf("a"), moves("a" to 1))
        assertEquals("abcd" to emptyList<String>(), moves("b" to 0, "b" to 1))
        assertEquals("abcd" to emptyList<String>(), moves("b" to 0, "a" to 0), "the other row put the order back")
        assertEquals("bacd" to listOf("b"), moves("a" to 1, "a" to 0, "b" to 0))
        assertEquals("bcda" to listOf("a"), moves("b" to 0, "a" to 3), "the older move no longer matters")
        assertEquals("dbac" to listOf("b", "d"), moves("b" to 0, "d" to 0))
        assertEquals("dbac" to listOf("d", "b"), moves("d" to 0, "b" to 1))
        assertEquals("dabc" to listOf("a", "b", "c"), moves("a" to 3, "b" to 3, "c" to 3), "the moved rows, not the fewest")
    }

    @Test
    fun rowsOutsideTheRecordedOnesAlwaysStandInTheirOpenedOrder() {
        val random = kotlin.random.Random(20261227)
        val opened = ('a'..'f').map { it.toString() }
        repeat(500) {
            var order = opened + "new"
            var moved = emptyList<String>()
            repeat(random.nextInt(1, 8)) {
                val id = order.random(random)
                val next = moveSubtask(order, order.indexOf(id), random.nextInt(order.size))
                if (next != order) moved = recordMove(moved, id)
                order = next
                val counted = movesBehind(opened, order, moved)
                assertEquals(opened - counted.toSet(), order - "new" - counted.toSet(), "$order, moved $moved")
                assertTrue(moved.containsAll(counted))
                assertFalse("new" in counted, "a new row has no opened place")
                if (order - "new" == opened) assertEquals(emptyList(), counted)
            }
        }
    }

    @Test
    fun aRestoredRowCountsAsMovedOnlyInAnotherPlace() {
        val opened = listOf("a", "b", "c", "d")
        assertEquals(emptyList(), recordRestore(opened, listOf("a", "b", "c", "d"), emptyList(), "b"))
        assertEquals(listOf("d"), recordRestore(opened, listOf("d", "a", "b", "c"), listOf("d"), "b"))
        assertEquals(listOf("d", "b"), recordRestore(opened, listOf("d", "b", "a", "c"), listOf("d"), "b"))
    }

    /** D022-3: b is removed after a moved past it. Its Undo must not make b the moved row, whatever a did meanwhile. */
    @Test
    fun undoOfARowThatWasPassedStillBlamesTheRowThatPassedIt() {
        val opened = listOf("a", "b", "c", "d")
        // a down: b a c d. Remove b, then a down and up again among a c d. Undo: b a c d.
        val away = recordMove(recordMove(recordMove(emptyList(), "a"), "a"), "a")
        val back = listOf("b", "a", "c", "d")
        assertEquals(listOf("a"), movesBehind(opened, back, recordRestore(opened, back, away, "b")))
        // a down, remove b, d to the front: d a c. Undo at index 0: b d a c.
        val both = recordMove(recordMove(emptyList(), "a"), "d")
        val front = listOf("b", "d", "a", "c")
        assertEquals(listOf("a", "d"), movesBehind(opened, front, recordRestore(opened, front, both, "b")))
    }

    @Test
    fun completeAllKeepsEarlierTicksAndFlagsAndFlagsOnlyTheNewOnes() {
        val start = items("a", "b", "c").mapIndexed { i, item ->
            when (i) {
                0 -> item.copy(checkedAt = before)
                1 -> item.copy(checkedAt = before, checkedByCompletion = true)
                else -> item
            }
        }

        val done = planCompletion(start, now, OpenSubtaskChoice.COMPLETE_ALL)

        assertEquals(listOf("a:x", "b:x!", "c:x!"), done.state())
        assertEquals(before, done[0].checkedAt)
        assertEquals(before, done[1].checkedAt, "an earlier flagged tick keeps its time")
        assertEquals(now, done[2].checkedAt)
    }

    @Test
    fun keepingOpenReturnsTheSameItemsAndAFullListIsNotAskedAbout() {
        val start = items("a", "b")
        assertSame(start, planCompletion(start, now, OpenSubtaskChoice.KEEP_OPEN))

        val full = start.map { it.copy(checkedAt = before) }
        assertEquals(0, openSubtaskCount(full))
        assertEquals(full, planCompletion(full, now, OpenSubtaskChoice.COMPLETE_ALL), "nothing open: nothing changes")
        assertEquals(full, planCompletion(full, now, OpenSubtaskChoice.KEEP_OPEN))
    }

    @Test
    fun anItemTickedAfterKeepOpenNeverFlagsAndTheLastOneIsTheOnlyAutoCompleter() {
        val kept = planCompletion(items("a", "b", "c"), now, OpenSubtaskChoice.KEEP_OPEN)

        val first = planTick(kept, ChecklistItemId("a"), true, now)
        val second = planTick(first.items, ChecklistItemId("b"), true, now)
        val last = planTick(second.items, ChecklistItemId("c"), true, now)

        assertFalse(first.completes)
        assertFalse(second.completes)
        assertTrue(last.completes, "as a pure plan; storage ignores it for a task that is already completed")
        assertEquals(listOf("a:x", "b:x", "c:x!"), last.items.state())
    }

    @Test
    fun aReopenAfterKeepOpenAndTickingTheRestUnticksNothing() {
        // AC-TA50: Keep open, check every remaining item (the checks are the user's, never flagged), reopen.
        val kept = planCompletion(items("a", "b"), now, OpenSubtaskChoice.KEEP_OPEN)
        val ticked = kept.map { it.copy(checkedAt = before) }

        val reopened = planReopen(ticked)

        assertEquals(listOf("a:x", "b:x"), reopened.state())
        assertEquals(0, openSubtaskCount(reopened))
    }

    @Test
    fun tickingAnItemThatIsAlreadyCheckedChangesNothingSoNoTickCanAutoCompleteAFullList() {
        val full = items("a", "b").map { it.copy(checkedAt = before) }

        val plan = planTick(full, ChecklistItemId("b"), true, now)

        assertEquals(full, plan.items)
        assertFalse(plan.completes)
        assertFalse(plan.reopens)
    }

    @Test
    fun anUntickClearsEveryFlagAfterACompleteAll() {
        val done = planCompletion(items("a", "b", "c"), now, OpenSubtaskChoice.COMPLETE_ALL)

        val plan = planTick(done, ChecklistItemId("b"), false, now)

        assertTrue(plan.reopens)
        assertEquals(listOf("a:x", "b:-", "c:x"), plan.items.state(), "the other ticks stay, now as the user's own")
    }

    @Test
    fun aManualReopenUnticksOnlyTheItemsTheCompletionChecked() {
        val start = items("a", "b", "c").mapIndexed { i, item -> if (i == 0) item.copy(checkedAt = before) else item }

        val reopened = planReopen(planCompletion(start, now, OpenSubtaskChoice.COMPLETE_ALL))

        assertEquals(listOf("a:x", "b:-", "c:-"), reopened.state())
    }

    @Test
    fun movingKeepsEveryItemWithItsIdTickAndFlag() {
        val start = listOf(
            testChecklistItem("a", "A", checkedAt = before, checkedByCompletion = true, sourceListId = "l", sourceItemId = "s"),
            testChecklistItem("b", "B"),
            testChecklistItem("c", "C", checkedAt = before),
        )

        val moved = moveSubtask(start, 0, 2)

        assertEquals(listOf("b", "c", "a"), moved.map { it.id.value })
        assertEquals(start.toSet(), moved.toSet(), "the same items, untouched")
        assertEquals(start, moveSubtask(moved, 2, 0), "moving back restores the order")
    }

    @Test
    fun movingInEmptyOneAndTwoItemListsIsSafe() {
        assertEquals(emptyList(), moveSubtask(emptyList<String>(), 0, 0))
        assertEquals(listOf("a"), moveSubtask(listOf("a"), 0, 5))
        assertEquals(listOf("b", "a"), moveSubtask(listOf("a", "b"), 0, 1))
        assertEquals(listOf("b", "a"), moveSubtask(listOf("a", "b"), 1, -3), "a negative target is clamped to the first row")
    }

    @Test
    fun aMoveAndARemovalCommuteOnTheRemainingOrder() {
        // AC-TA34 at the list level: removing row "b" then moving "d" first equals moving first then removing.
        val rows = listOf("a", "b", "c", "d")

        val removeThenMove = moveSubtask(rows - "b", (rows - "b").indexOf("d"), 0)
        val moveThenRemove = moveSubtask(rows, rows.indexOf("d"), 0) - "b"

        assertEquals(listOf("d", "a", "c"), removeThenMove)
        assertEquals(removeThenMove, moveThenRemove)
    }
}
