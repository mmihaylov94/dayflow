package app.dayflow.data

import app.dayflow.lists.AlreadyScheduled
import app.dayflow.lists.ItemAdded
import app.dayflow.lists.ItemList
import app.dayflow.lists.ItemScheduled
import app.dayflow.lists.ItemsImported
import app.dayflow.lists.ListCreated
import app.dayflow.lists.ListId
import app.dayflow.lists.ListItem
import app.dayflow.lists.ListItemId
import app.dayflow.lists.ListKind
import app.dayflow.lists.Trip
import app.dayflow.lists.TripAlreadyActive
import app.dayflow.lists.TripId
import app.dayflow.lists.TripPhase
import app.dayflow.lists.TripStarted
import app.dayflow.lists.TripUpdated
import app.dayflow.task.Category
import app.dayflow.task.ChangeScope
import app.dayflow.task.Task
import app.dayflow.task.TaskCreated
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskId
import app.dayflow.task.WeekStart
import app.dayflow.testing.FakeListOperations
import app.dayflow.testing.TestClock
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Keeps [FakeListOperations] faithful to the [ListRepository] contract: the same scripted scenarios run against the fake
 * and against the real repository, and every observable outcome (result types, which preconditions throw, lists and their
 * order, trips, tasks created) must be identical. The scenarios are duplicate scheduling, the trip lock, skip clearing
 * bought and import deduplication. The fake's documented limit (a deleted linked task keeps no last state) is left
 * out of the script.
 */
@RunWith(RobolectricTestRunner::class)
class ListOperationsParityTest {

    private val start = Instant.parse("2026-12-05T09:00:00Z")
    private val current = weekOf("2026-12-07")
    private val next = weekOf("2026-12-14")
    private val last = weekOf("2026-11-30")
    private val harnesses = mutableListOf<ListHarness>()

    @AfterTest
    fun tearDown() {
        harnesses.forEach { it.close() }
    }

    private fun Task.line() =
        "$title|${category.id}|$weekStart|notes=$notes|due=$dueDate|reminder=$reminderAt|done=${completedAt != null}|series=${occurrence != null}"

    private fun ListItem.line() = "$title#$position checked=$isChecked linked=${link != null} week=${link?.weekStart} taskDone=${link?.completedAt != null}"

    private fun Trip.line() = "$phase " + items.joinToString { item ->
        item.title + buildString {
            if (item.isExtra) append("+extra")
            if (item.skipped) append("+skipped")
            if (item.isBought) append("+bought")
        }
    }

    private fun ItemList.line() = "$name/${kind.id}"

    private fun missingItem(n: Int) = ListItemId("00000000-0000-4000-8000-0000000000a$n")

    private suspend fun script(ops: ListOperations, taskOps: TaskOperations, clock: TestClock): List<String> {
        val log = mutableListOf<String>()
        suspend fun result(label: String, block: suspend () -> Any) {
            log += "$label: " + try {
                block().let { it::class.simpleName }
            } catch (_: IllegalArgumentException) {
                "IllegalArgumentException"
            }
        }
        suspend fun newList(name: String, kind: ListKind): ItemList {
            clock.advanceBy(1.minutes)
            return assertIs<ListCreated>(ops.createList(name, kind)).list
        }
        suspend fun add(list: ListId, title: String): ListItem = assertIs<ItemAdded>(ops.addItem(list, title)).item
        suspend fun detail(list: ListId) = awaitMatching(ops.observeList(list)) { true }
        suspend fun trip(list: ListId) = detail(list)?.trip
        suspend fun task(title: String, week: WeekStart?): Task {
            clock.advanceBy(1.minutes)
            return assertIs<TaskCreated>(taskOps.createTask(TaskDraft(title, Category.RANDOM.id, null, week))).task
        }

        // Duplicate scheduling and linked completion (AC-62 to AC-65).
        val features = newList("Dayflow features", ListKind.LIST)
        val roadmap = add(features.id, "Write roadmap")
        val other = add(features.id, "Other idea")
        val third = add(features.id, "Third idea")
        result("check before scheduling") { ops.setItemChecked(roadmap.id, true) }
        clock.advanceBy(1.minutes)
        val first = ops.scheduleItem(roadmap.id, Category.WORK_TASKS, next)
        log += "schedule a checked item: ${first::class.simpleName} " + ((first as? ItemScheduled)?.let { it.task.line() + " | " + it.item.line() })
        val again = ops.scheduleItem(roadmap.id, Category.FITNESS, current)
        log += "schedule again: ${again::class.simpleName} " + ((again as? AlreadyScheduled)?.let { it.task.line() + " | " + it.item.line() })
        repeat(3) { result("schedule yet again #$it") { ops.scheduleItem(roadmap.id, Category.RANDOM, last) } }
        log += "tasks next week: " + awaitMatching(taskOps.observeWeek(next)) { true }.joinToString { it.line() }
        log += "tasks current week: " + awaitMatching(taskOps.observeWeek(current)) { true }.joinToString { it.line() }
        log += "tasks last week: " + awaitMatching(taskOps.observeWeek(last)) { true }.joinToString { it.line() }
        result("schedule a missing item") { ops.scheduleItem(missingItem(1), Category.RANDOM, next) }
        log += "items: " + detail(features.id)!!.items.joinToString { it.line() }
        clock.advanceBy(1.minutes)
        result("check the linked item") { ops.setItemChecked(roadmap.id, true) }
        result("check it again") { ops.setItemChecked(roadmap.id, true) }
        log += "after check: " + detail(features.id)!!.items.first().line() + " history=" + awaitMatching(taskOps.observeCompleted()) { true }.joinToString { it.title }
        clock.advanceBy(1.minutes)
        result("uncheck the linked item") { ops.setItemChecked(roadmap.id, false) }
        result("uncheck it again") { ops.setItemChecked(roadmap.id, false) }
        val linkedTask = awaitMatching(taskOps.observeWeek(next)) { true }.single()
        taskOps.completeTask(linkedTask.id)
        log += "after planner completion: " + detail(features.id)!!.items.first().line()
        taskOps.reopenTask(linkedTask.id)
        log += "after planner reopen: " + detail(features.id)!!.items.first().line()
        result("check an unlinked item") { ops.setItemChecked(other.id, true) }
        result("check it again") { ops.setItemChecked(other.id, true) }
        result("uncheck it") { ops.setItemChecked(other.id, false) }
        taskOps.deleteTask(linkedTask.id, ChangeScope.THIS_OCCURRENCE)
        log += "after deleting the open linked task: " + detail(features.id)!!.items.first().line()
        result("schedule it again") { ops.scheduleItem(roadmap.id, Category.EVENTS, current) }
        log += "tasks current week: " + awaitMatching(taskOps.observeWeek(current)) { true }.joinToString { it.line() }
        result("delete the linked item") { ops.deleteItem(roadmap.id) }
        log += "tasks survive item deletion: " + awaitMatching(taskOps.observeWeek(current)) { true }.joinToString { it.line() }
        log += "items after: " + detail(features.id)!!.items.joinToString { it.line() }
        result("move out of range") { ops.moveItem(third.id, 5) }
        result("move to the front") { ops.moveItem(third.id, 0) }
        result("move in place") { ops.moveItem(third.id, 0) }
        result("move a missing item") { ops.moveItem(missingItem(2), 0) }
        log += "items moved: " + detail(features.id)!!.items.joinToString { it.line() }

        // The trip lock and trips (AC-66, AC-69, AC-70).
        val shop = newList("Usual groceries", ListKind.SHOPPING)
        add(shop.id, "Bread")
        val eggs = add(shop.id, "Eggs")
        add(shop.id, "Yogurt")
        result("trip on a List") { ops.startTrip(features.id) }
        result("trip on a missing list") { ops.startTrip(ListId("00000000-0000-4000-8000-0000000000b1")) }
        result("check off in a shopping list") { ops.setItemChecked(eggs.id, true) }
        result("schedule in a shopping list") { ops.scheduleItem(eggs.id, Category.SHOPPING, next) }
        val started = ops.startTrip(shop.id)
        log += "start: ${started::class.simpleName} " + (started as TripStarted).trip.line()
        val resumed = ops.startTrip(shop.id)
        log += "start again: ${resumed::class.simpleName} " + (resumed as TripAlreadyActive).trip.line()
        log += "overview: " + awaitMatching(ops.observeLists()) { true }.joinToString { "${it.list.line()} n=${it.itemCount} trip=${it.tripPhase}" }
        result("locked add") { ops.addItem(shop.id, "Milk") }
        result("locked add blank") { ops.addItem(shop.id, "  ") }
        result("locked edit") { ops.editItem(eggs.id, "Free-range eggs") }
        result("locked edit blank") { ops.editItem(eggs.id, "") }
        result("locked delete") { ops.deleteItem(eggs.id) }
        result("locked move") { ops.moveItem(eggs.id, 0) }
        result("locked move out of range") { ops.moveItem(eggs.id, 9) }
        result("locked missing edit") { ops.editItem(missingItem(3), "x") }
        result("locked rename") { ops.renameList(shop.id, "Weekly shop") }
        result("locked rename again") { ops.renameList(shop.id, "Weekly shop") }
        log += "locked items: " + detail(shop.id)!!.items.joinToString { it.line() }

        // Skip clears bought (disposition 5).
        val tripStarted = (started as TripStarted).trip
        val bread = tripStarted.items.first { it.title == "Bread" }
        val yogurt = tripStarted.items.first { it.title == "Yogurt" }
        result("buy bread") { ops.setTripItemBought(bread.id, true) }
        result("buy bread again") { ops.setTripItemBought(bread.id, true) }
        result("skip yogurt") { ops.setTripItemSkipped(yogurt.id, true) }
        result("skip yogurt again") { ops.setTripItemSkipped(yogurt.id, true) }
        result("buy skipped yogurt") { ops.setTripItemBought(yogurt.id, true) }
        result("unbuy skipped yogurt") { ops.setTripItemBought(yogurt.id, false) }
        clock.advanceBy(1.minutes)
        result("skip bought bread") { ops.setTripItemSkipped(bread.id, true) }
        log += "after skipping a bought row: " + trip(shop.id)!!.line()
        result("unskip bread") { ops.setTripItemSkipped(bread.id, false) }
        log += "after unskipping: " + trip(shop.id)!!.line()
        result("buy bread once more") { ops.setTripItemBought(bread.id, true) }
        val extra = assertIs<TripUpdated>(ops.addTripExtra(tripStarted.id, " Coffee ")).trip
        log += "extra: " + extra.line()
        val coffee = extra.items.first { it.title == "Coffee" }
        result("extra invalid") { ops.addTripExtra(tripStarted.id, " ") }
        result("extra on a missing trip") { ops.addTripExtra(TripId("00000000-0000-4000-8000-0000000000b2"), "Tea") }
        result("buy the extra") { ops.setTripItemBought(coffee.id, true) }
        result("skip the bought extra") { ops.setTripItemSkipped(coffee.id, true) }
        log += "after skipping a bought extra: " + trip(shop.id)!!.line()
        result("remove a reusable row") { ops.removeTripExtra(bread.id) }
        result("remove the extra") { ops.removeTripExtra(coffee.id) }
        result("remove the extra again") { ops.removeTripExtra(coffee.id) }
        result("phase to shopping") { ops.setTripPhase(tripStarted.id, TripPhase.IN_PROGRESS) }
        result("phase to shopping again") { ops.setTripPhase(tripStarted.id, TripPhase.IN_PROGRESS) }
        result("phase back") { ops.setTripPhase(tripStarted.id, TripPhase.PREPARING) }
        log += "before finishing: " + trip(shop.id)!!.line()
        result("finish") { ops.finishTrip(tripStarted.id) }
        result("finish again") { ops.finishTrip(tripStarted.id) }
        log += "after finishing: " + detail(shop.id)!!.items.joinToString { it.line() } + " trip=" + trip(shop.id)
        result("add after finishing") { ops.addItem(shop.id, "Milk") }
        val second = assertIs<TripStarted>(ops.startTrip(shop.id)).trip
        log += "second trip: " + second.line()
        result("finish the second trip") { ops.finishTrip(second.id) }
        log += "overview after: " + awaitMatching(ops.observeLists()) { true }.joinToString { "${it.list.line()} n=${it.itemCount} trip=${it.tripPhase}" }

        // Import and deduplication (AC-71).
        val breadNow = task("Bread", current)
        val breadOld = task("Bread", last)
        taskOps.completeTask(breadOld.id)
        clock.advanceBy(1.minutes)
        val eggsTask = task("Eggs", current)
        val notes = task("Pack the bag", null)
        val casing = task("bread", next)
        log += "candidates: " + awaitMatching(ops.observeImportCandidates()) { true }.joinToString { "${it.title}@${it.weekStart}/${it.isCompleted}" }
        val groceries = newList("Pantry", ListKind.CHECKLIST)
        add(groceries.id, "Eggs")
        val imported = ops.addFromTasks(groceries.id, setOf(breadNow.id, breadOld.id, eggsTask.id, notes.id, casing.id, TaskId("00000000-0000-4000-8000-0000000000c1")))
        log += "import: " + (imported as ItemsImported).let { "${it.added.joinToString { item -> item.line() }} skipped=${it.skippedDuplicates} missing=${it.missing.size}" }
        val importedAgain = ops.addFromTasks(groceries.id, setOf(breadNow.id, breadOld.id, eggsTask.id, notes.id, casing.id))
        log += "import again: " + (importedAgain as ItemsImported).let { "added=${it.added.size} skipped=${it.skippedDuplicates} missing=${it.missing.size}" }
        result("import nothing") { ops.addFromTasks(groceries.id, emptySet()) }
        result("import into a missing list") { ops.addFromTasks(ListId("00000000-0000-4000-8000-0000000000b3"), setOf(breadNow.id)) }
        log += "pantry: " + detail(groceries.id)!!.items.joinToString { it.line() }
        val packing = newList("Packing", ListKind.CHECKLIST)
        add(packing.id, "Passport")
        ops.startTrip(packing.id)
        result("import during a trip") { ops.addFromTasks(packing.id, setOf(notes.id)) }
        log += "planner after imports: " +
            awaitMatching(taskOps.observeInbox()) { true }.joinToString { it.line() } + " / " +
            awaitMatching(taskOps.observeWeek(current)) { true }.joinToString { it.line() }

        // Deleting lists.
        result("delete the pantry") { ops.deleteList(groceries.id) }
        result("delete the packing list during its trip") { ops.deleteList(packing.id) }
        result("delete a missing list") { ops.deleteList(groceries.id) }
        result("rename a missing list") { ops.renameList(groceries.id, "x") }
        result("blank list name") { ops.createList("  ", ListKind.LIST) }
        log += "final overview: " + awaitMatching(ops.observeLists()) { true }.joinToString { "${it.list.line()} n=${it.itemCount} trip=${it.tripPhase}" }
        return log
    }

    @Test
    fun theFakeBehavesLikeTheRepository() = runTest {
        val harness = ListHarness(start).also { harnesses += it }
        val repositoryLog = script(harness.lists, harness.tasks, harness.clock)

        val fakeClock = TestClock(start)
        val fake = FakeListOperations(fakeClock)
        val fakeLog = script(fake, fake.tasks, fakeClock)

        assertEquals(repositoryLog.size, fakeLog.size)
        repositoryLog.zip(fakeLog).forEachIndexed { index, (expected, actual) -> assertEquals(expected, actual, "step $index") }
        assertEquals(repositoryLog, fakeLog)
    }

    @Test
    fun theScriptExercisesTheScenariosItClaimsTo() = runTest {
        val harness = ListHarness(start).also { harnesses += it }

        val log = script(harness.lists, harness.tasks, harness.clock)

        // A guard against a script that silently stops covering a scenario: the repository's own log must show each outcome.
        fun line(prefix: String) = log.first { it.startsWith(prefix) }
        assertTrue(line("schedule a checked item").startsWith("schedule a checked item: ItemScheduled"))
        assertTrue(line("schedule again").startsWith("schedule again: AlreadyScheduled"))
        assertEquals("locked add: IllegalArgumentException", line("locked add:"))
        assertEquals("locked move: IllegalArgumentException", line("locked move:"))
        assertEquals("buy skipped yogurt: IllegalArgumentException", line("buy skipped yogurt"))
        assertTrue(line("after skipping a bought row").contains("Bread+skipped"), line("after skipping a bought row"))
        assertTrue(line("import:").contains("skipped=1"), line("import:"))
        assertEquals(3, log.count { it.startsWith("schedule yet again") && it.endsWith(": AlreadyScheduled") })
    }
}
