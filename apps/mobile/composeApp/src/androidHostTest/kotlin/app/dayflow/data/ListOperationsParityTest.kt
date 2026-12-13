package app.dayflow.data

import app.dayflow.testing.TestCategories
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
import app.dayflow.task.Category
import app.dayflow.task.ChangeScope
import app.dayflow.task.Task
import app.dayflow.task.TaskCreated
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskId
import app.dayflow.task.WeekStart
import app.dayflow.testing.FakeListOperations
import app.dayflow.testing.TestClock
import app.dayflow.testing.today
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
 * order, tasks created) must be identical. The scenarios are duplicate scheduling, linked completion, the Checklist
 * preconditions and import classification. The fake's documented limit (a deleted linked task keeps no last state) is left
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
        "$title|${categoryId.value}|$weekStart|notes=$notes|due=$dueDate|reminder=$reminderAt|done=${completedAt != null}|series=${occurrence != null}"

    private fun ListItem.line() = "$title#$position checked=$isChecked linked=${link != null} week=${link?.weekStart} taskDone=${link?.completedAt != null}"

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
        // The same ids in both runs: since v2 (U1) ties in the plan order fall to the id, not the creation time.
        var created = 0
        suspend fun task(title: String, week: WeekStart?): Task {
            clock.advanceBy(1.minutes)
            val id = TaskId("00000000-0000-4000-8000-" + (++created).toString().padStart(12, '0'))
            return assertIs<TaskCreated>(taskOps.createTask(TaskDraft(title, TestCategories.RANDOM.id, null, week), clock.today(), id)).task
        }

        // Duplicate scheduling and linked completion (AC-62 to AC-65).
        val features = newList("Dayflow features", ListKind.LIST)
        val roadmap = add(features.id, "Write roadmap")
        val other = add(features.id, "Other idea")
        val third = add(features.id, "Third idea")
        result("check before scheduling") { ops.setItemChecked(roadmap.id, true) }
        clock.advanceBy(1.minutes)
        val first = ops.scheduleItem(roadmap.id, TestCategories.WORK_TASKS.id, next)
        log += "schedule a checked item: ${first::class.simpleName} " + ((first as? ItemScheduled)?.let { it.task.line() + " | " + it.item.line() })
        val again = ops.scheduleItem(roadmap.id, TestCategories.FITNESS.id, current)
        log += "schedule again: ${again::class.simpleName} " + ((again as? AlreadyScheduled)?.let { it.task.line() + " | " + it.item.line() })
        repeat(3) { result("schedule yet again #$it") { ops.scheduleItem(roadmap.id, TestCategories.RANDOM.id, last) } }
        log += "tasks next week: " + awaitMatching(taskOps.observeWeek(next)) { true }.joinToString { it.line() }
        log += "tasks current week: " + awaitMatching(taskOps.observeWeek(current)) { true }.joinToString { it.line() }
        log += "tasks last week: " + awaitMatching(taskOps.observeWeek(last)) { true }.joinToString { it.line() }
        result("schedule a missing item") { ops.scheduleItem(missingItem(1), TestCategories.RANDOM.id, next) }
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
        result("schedule it again") { ops.scheduleItem(roadmap.id, TestCategories.EVENTS.id, current) }
        log += "tasks current week: " + awaitMatching(taskOps.observeWeek(current)) { true }.joinToString { it.line() }
        result("delete the linked item") { ops.deleteItem(roadmap.id) }
        log += "tasks survive item deletion: " + awaitMatching(taskOps.observeWeek(current)) { true }.joinToString { it.line() }
        log += "items after: " + detail(features.id)!!.items.joinToString { it.line() }
        result("move out of range") { ops.moveItem(third.id, 5) }
        result("move to the front") { ops.moveItem(third.id, 0) }
        result("move in place") { ops.moveItem(third.id, 0) }
        result("move a missing item") { ops.moveItem(missingItem(2), 0) }
        log += "items moved: " + detail(features.id)!!.items.joinToString { it.line() }

        // A Checklist has no check-off or scheduling.
        val shop = newList("Usual groceries", ListKind.CHECKLIST)
        add(shop.id, "Bread")
        val eggs = add(shop.id, "Eggs")
        add(shop.id, "Yogurt")
        result("check off in a checklist") { ops.setItemChecked(eggs.id, true) }
        result("schedule in a checklist") { ops.scheduleItem(eggs.id, TestCategories.SHOPPING.id, next) }
        log += "overview: " + awaitMatching(ops.observeLists()) { true }.joinToString { "${it.list.line()} n=${it.itemCount}" }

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
        log += "import: " + (imported as ItemsImported).let { "${it.added.joinToString { item -> item.line() }} skipped=${it.skippedAlreadyOnList} missing=${it.missing.size}" }
        val importedAgain = ops.addFromTasks(groceries.id, setOf(breadNow.id, breadOld.id, eggsTask.id, notes.id, casing.id))
        log += "import again: " + (importedAgain as ItemsImported).let { "added=${it.added.size} skipped=${it.skippedAlreadyOnList} missing=${it.missing.size}" }
        result("import nothing") { ops.addFromTasks(groceries.id, emptySet()) }
        result("import into a missing list") { ops.addFromTasks(ListId("00000000-0000-4000-8000-0000000000b3"), setOf(breadNow.id)) }
        log += "pantry: " + detail(groceries.id)!!.items.joinToString { it.line() }
        val packing = newList("Packing", ListKind.CHECKLIST)
        add(packing.id, "Passport")
        log += "planner after imports: " +
            awaitMatching(taskOps.observeInbox()) { true }.joinToString { it.line() } + " / " +
            awaitMatching(taskOps.observeWeek(current)) { true }.joinToString { it.line() }

        // Deleting lists.
        result("delete the pantry") { ops.deleteList(groceries.id) }
        result("delete the packing list") { ops.deleteList(packing.id) }
        result("delete a missing list") { ops.deleteList(groceries.id) }
        result("rename a missing list") { ops.renameList(groceries.id, "x") }
        result("blank list name") { ops.createList("  ", ListKind.LIST) }
        log += "final overview: " + awaitMatching(ops.observeLists()) { true }.joinToString { "${it.list.line()} n=${it.itemCount}" }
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
        assertTrue(line("import:").contains("skipped=1"), line("import:"))
        assertEquals(3, log.count { it.startsWith("schedule yet again") && it.endsWith(": AlreadyScheduled") })
    }
}
