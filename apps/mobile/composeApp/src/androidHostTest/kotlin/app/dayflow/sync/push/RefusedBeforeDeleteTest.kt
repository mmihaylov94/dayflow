package app.dayflow.sync.push

import app.dayflow.data.CategoryRepository
import app.dayflow.data.GoalRepository
import app.dayflow.data.GroupKind
import app.dayflow.data.ListRepository
import app.dayflow.data.TaskRepository
import app.dayflow.data.TestDatabases
import app.dayflow.data.WriteOrigin
import app.dayflow.sync.RowKey
import app.dayflow.sync.ServerRow
import app.dayflow.sync.SyncEntity.TASK
import app.dayflow.sync.bootstrap.BootstrapScene
import app.dayflow.sync.bootstrap.slot
import app.dayflow.sync.conflict.ConflictAction
import app.dayflow.sync.conflict.ConflictEntry
import app.dayflow.sync.conflict.ConflictKind
import app.dayflow.sync.conflict.PlannerRepositories
import app.dayflow.sync.conflict.ResolveOutcome
import app.dayflow.sync.conflict.RoomConflictResolver
import app.dayflow.sync.rows.BUY
import app.dayflow.sync.rows.CHECKLIST_TASK
import app.dayflow.sync.rows.ERRANDS
import app.dayflow.sync.rows.GOAL
import app.dayflow.sync.rows.NOTES_TASK
import app.dayflow.sync.rows.SEND
import app.dayflow.sync.rows.SUBTASK
import app.dayflow.sync.rows.generatedKey
import app.dayflow.sync.rows.gone
import app.dayflow.sync.rows.json
import app.dayflow.sync.rows.live
import app.dayflow.sync.rows.values
import app.dayflow.task.ChangeScope
import app.dayflow.task.OpenSubtaskChoice
import app.dayflow.task.SubtaskConverted
import app.dayflow.task.TaskContentMode
import app.dayflow.task.TaskDeleted
import app.dayflow.task.TaskId
import app.dayflow.task.TaskUpdated
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.flow.first
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * A change that the server refuses while the delete of its row waits, and that cannot be sent again with that delete. It is
 * a question with both values until the delete is applied, and then nothing is left of it.
 */
@RunWith(RobolectricTestRunner::class)
class RefusedBeforeDeleteTest {
    private val databases = TestDatabases()

    @AfterTest
    fun tearDown() = databases.closeAndDeleteAll()

    private fun phones(block: suspend Phones.() -> Unit) = databases.phones(block)

    private suspend fun Phone.answer(batch: FrozenBatch) = scene.apply(batch, scene.answer(batch))

    private suspend fun Phone.deleteTask() {
        scene.planner.clock.advanceBy(1.minutes)
        assertIs<TaskDeleted>(tasks.deleteTask(TaskId(pack.id), ChangeScope.THIS_OCCURRENCE))
    }

    private suspend fun Phone.completeAll() {
        scene.planner.clock.advanceBy(1.minutes)
        assertIs<TaskUpdated>(tasks.completeTask(TaskId(pack.id), OpenSubtaskChoice.COMPLETE_ALL))
    }

    private fun PushScene.resolver(tasks: TaskRepository = TaskRepository(device.database, planner.clock)) = RoomConflictResolver(
        device.database, epoch,
        PlannerRepositories(tasks, ListRepository(device.database, planner.clock), CategoryRepository(device.database, planner.clock), GoalRepository(device.database, planner.clock)),
        planner.clock, { LocalDate(2027, 1, 4) }, runtime = runtime,
    )

    private suspend fun PushScene.fields(): List<ConflictEntry> = entries().filter { it.kind == ConflictKind.FIELD }

    private suspend fun PushScene.assertAsks(key: RowKey, unit: String, mine: Any?, theirs: Any?, name: String = "") {
        val entry = fields().singleOrNull()
        assertEquals(listOf(key, unit, json(mine), json(theirs)), listOf(entry?.key, entry?.unit, entry?.local, entry?.server), name)
    }

    /** What the entry's page offers now. */
    private suspend fun PushScene.offered(id: String): Pair<Boolean, List<ConflictAction>> =
        resolver().observe().first().single { it.id == id }.let { it.isRowMissing to it.actions }

    private suspend fun PushScene.choose(action: ConflictAction) {
        planner.clock.advanceBy(1.minutes)
        assertEquals(ResolveOutcome.Done, resolver().resolve(fields().single().id, action, null))
    }

    /** What the user does after the title, so that the title cannot go again with the delete. */
    private enum class Way { TASK_DELETED, ALL_COMPLETED }

    private suspend fun Phone.remove(way: Way) = when (way) {
        Way.TASK_DELETED -> deleteTask()
        Way.ALL_COMPLETED -> {
            completeAll()
            delete()
            Unit
        }
    }

    /** B renames "Lamp" to "Head lamp". A names it "Torch" and removes it in one [way]; the title is sent alone or [together] with that. */
    private suspend fun Phones.refusedTitle(way: Way, together: Boolean = false) {
        b.scene.planner.edit(lamp, "title" to "Head lamp")
        b.sync()
        a.scene.planner.edit(lamp, "title" to "Torch")
        val batch = if (together) null else a.scene.device.freeze()
        a.remove(way)
        a.answer(batch ?: a.scene.device.freeze())
    }

    private fun titles(block: suspend Phones.(String) -> Unit) {
        for (way in Way.entries) phones { refusedTitle(way).also { block("$way") } }
    }

    @Test
    fun aTitleRefusedWhileTheRowIsAwayIsAQuestionAtOnce() = titles { name ->
        assertTrue(lamp.id !in a.database.taskChecklistDao().findItems(pack.id).map { it.id }, name)
        a.scene.assertAsks(lamp, "title", "Torch", "Head lamp", name)
        assertEquals(true to listOf(ConflictAction.DISCARD), a.scene.offered(a.scene.fields().single().id), name)
    }

    @Test
    fun theTitleCanBeChosenAfterTheRefusedDelete() {
        for (way in Way.entries) for (together in listOf(false, true)) for (isMine in listOf(true, false)) phones {
            val name = "$way, together $together, mine $isMine"
            refusedTitle(way, together)
            a.scene.pushAll()
            assertEquals(listOf("Socks", "Head lamp", "Map"), a.titles(), name)
            a.scene.assertAsks(lamp, "title", "Torch", "Head lamp", name)
            assertEquals(false to listOf(ConflictAction.KEEP_MINE, ConflictAction.KEEP_OTHER), a.scene.offered(a.scene.fields().single().id), name)
            assertEquals(listOf<String?>(CHANGED), a.scene.entries().filter { it.kind == ConflictKind.NOTICE }.map { it.code }, name)
            a.scene.choose(if (isMine) ConflictAction.KEEP_MINE else ConflictAction.KEEP_OTHER)
            converge()
            assertEquals(listOf("Socks", if (isMine) "Torch" else "Head lamp", "Map"), b.titles(), name)
            assertEquals(emptyList(), a.scene.fields(), name)
            assertEquals(emptyList(), b.scene.entries(), name)
        }
    }

    @Test
    fun aTitleDiscardedWhileTheRowIsAwayIsNotAskedAboutAgain() = titles { name ->
        a.scene.choose(ConflictAction.DISCARD)
        converge()
        assertEquals(listOf("Socks", "Head lamp", "Map"), b.titles(), name)
        assertEquals(listOf(ConflictKind.NOTICE), a.scene.entries().map { it.kind }, name)
    }

    /** The other device's newest title is the one to choose from. */
    @Test
    fun theQuestionFollowsTheOtherDevice() = titles { name ->
        b.scene.planner.edit(lamp, "title" to "Lantern")
        b.sync()
        a.sync()
        a.scene.assertAsks(lamp, "title", "Torch", "Lantern", name)
        a.scene.choose(ConflictAction.KEEP_MINE)
        converge()
        assertEquals(listOf("Socks", "Torch", "Map"), b.titles(), name)
    }

    /** Applied at last, by this device or by the other one, before the push or before the pull. */
    @Test
    fun nothingIsLeftToAskOnceTheRowIsDeleted() {
        for (end in listOf("deleted again", "deleted there", "pulled", "account forgot it")) titles { way ->
            val name = "$way, $end"
            a.scene.assertAsks(lamp, "title", "Torch", "Head lamp", name)
            when (end) {
                "deleted again" -> {
                    a.scene.pushAll()
                    if (way == "${Way.TASK_DELETED}") a.deleteTask() else a.delete()
                }
                "deleted there" -> b.apply { if (way == "${Way.TASK_DELETED}") deleteTask() else delete() }.sync()
                "pulled" -> {
                    account.commit(gone(lamp, 0))
                    a.scene.pull()
                }
                else -> account.commit(gone(lamp, 0)).also { a.scene.push() }
            }
            a.sync()
            assertEquals(emptyList(), a.scene.fields(), name)
            assertTrue(a.scene.isDeletedOnServer(lamp), name)
        }
    }

    @Test
    fun anUndoKeepsOneSubtaskAndOneQuestion() {
        for (isBefore in listOf(true, false)) phones {
            b.scene.planner.edit(lamp, "title" to "Head lamp")
            b.sync()
            a.scene.planner.edit(lamp, "title" to "Torch")
            val batch = a.scene.device.freeze()
            a.completeAll()
            val deleted = a.delete()
            if (isBefore) a.undo(deleted)
            a.answer(batch)
            if (!isBefore) a.undo(deleted)
            converge()
            assertEquals(listOf("Socks", "Head lamp", "Map"), b.titles(), "undo first: $isBefore")
            a.scene.assertAsks(lamp, "title", "Torch", "Head lamp", "undo first: $isBefore")
            assertEquals(1, a.scene.entries().size)
            assertEquals(lamp, a.id("Head lamp"))
        }
    }

    @Test
    fun aRefusedPlaceIsAQuestionToo() {
        for (way in Way.entries) for (isMine in listOf(true, false)) phones {
            val name = "$way, mine $isMine"
            b.scene.planner.edit(lamp, "sort_key" to "a")
            b.sync()
            a.scene.planner.edit(lamp, "sort_key" to "h")
            val batch = a.scene.device.freeze()
            a.remove(way)
            a.answer(batch)
            a.scene.assertAsks(lamp, "sort_key", "h", "a", name)
            a.scene.pushAll()
            assertEquals(listOf("Lamp", "Socks", "Map"), a.titles(), name)
            a.scene.choose(if (isMine) ConflictAction.KEEP_MINE else ConflictAction.KEEP_OTHER)
            converge()
            assertEquals(if (isMine) listOf("Socks", "Map", "Lamp") else listOf("Lamp", "Socks", "Map"), b.titles(), name)
            assertEquals(emptyList(), a.scene.fields(), name)
        }
    }

    /** A later title decides, and gets its own answer. */
    @Test
    fun aLaterTitleIsTheOneToAskAbout() = phones {
        b.scene.planner.edit(lamp, "title" to "Head lamp")
        b.sync()
        a.scene.planner.edit(lamp, "title" to "Torch")
        val batch = a.scene.device.freeze()
        a.scene.planner.edit(lamp, "title" to "Lantern")
        a.deleteTask()
        a.answer(batch)
        assertEquals(emptyList(), a.scene.fields())
        a.scene.pushAll()
        a.scene.assertAsks(lamp, "title", "Lantern", "Head lamp")
        converge()
    }

    // A refusal with another code.

    /** As for a row that is here: the entry holds the value, and it goes when the delete is applied. */
    @Test
    fun aChangeThatIsNotAcceptedStaysInAnEntry() {
        for (code in listOf("invalid", "invariant_conflict", "a_later_code")) for (isTaken in listOf(true, false)) titlesOfCode(code) {
            val name = "$code, delete taken $isTaken"
            val entry = a.scene.entries().single()
            assertEquals(lamp to (if (code == "invariant_conflict") ConflictKind.INVARIANT else ConflictKind.INVALID), entry.key to entry.kind, name)
            assertTrue("Torch" in entry.intent.toString(), name)
            assertEquals(listOf(ConflictAction.DISCARD), a.scene.offered(entry.id).second, name)
            if (!isTaken) {
                b.scene.planner.edit(lamp, "title" to "Head lamp")
                b.sync()
            }
            a.sync()
            assertEquals(!isTaken, a.scene.entries().any { it.id == entry.id }, name)
            assertEquals(isTaken, a.scene.isDeletedOnServer(lamp), name)
        }
    }

    private fun titlesOfCode(code: String, block: suspend Phones.() -> Unit) = phones {
        a.scene.planner.edit(lamp, "title" to "Torch")
        val batch = a.scene.device.freeze()
        a.deleteTask()
        a.scene.server.force = { values("code" to code, "current" to JsonArray(emptyList())) }
        a.answer(batch)
        a.scene.server.force = { null }
        block()
    }

    // The other rows.

    @Test
    fun aTaskAndAListItemAreAskedAboutToo() {
        for (key in listOf(NOTES_TASK, BUY)) for (end in listOf("mine", "other", "deleted")) databases.push {
            val name = "${key.entity}, $end"
            account.edit(key, "title" to "Theirs")
            planner.edit(key, "title" to "Mine")
            val batch = device.freeze()
            planner.delete(key)
            apply(batch, answer(batch))
            assertAsks(key, "title", "Mine", "Theirs", name)
            assertEquals(true to listOf(ConflictAction.DISCARD), offered(fields().single().id), name)
            pushAll()
            assertEquals("Theirs", planner.row(key)?.get("title"), name)
            assertAsks(key, "title", "Mine", "Theirs", name)
            when (end) {
                "mine" -> choose(ConflictAction.KEEP_MINE)
                "other" -> choose(ConflictAction.KEEP_OTHER)
                else -> planner.delete(key)
            }
            pushAll()
            assertEquals(emptyList(), fields(), name)
            assertConverged()
            assertEquals(if (end == "deleted") null else if (end == "mine") "Mine" else "Theirs", planner.row(key)?.get("title"), name)
        }
    }

    /** Both devices generated the occurrence, so the server merges the create (M7). */
    @Test
    fun aRefusedValueOfACreateIsAskedAboutToo() = databases.push {
        val occurrence = generatedKey(TASK, 5)
        planner.write(WriteOrigin.GENERATED) { create(occurrence, *slot("2027-01-05")) }
        account.commit(live(occurrence, 0, *slot("2027-01-05"), "content_mode" to "notes", "title" to "Theirs"))
        planner.edit(occurrence, "title" to "Mine")
        val batch = device.freeze()
        planner.delete(occurrence)
        apply(batch, answer(batch))
        assertAsks(occurrence, "title", "Mine", "Theirs")
        pushAll()
        assertEquals("Theirs", planner.row(occurrence)?.get("title"))
        choose(ConflictAction.KEEP_MINE)
        pushAll()
        assertConverged()
        assertEquals(json("Mine"), onServer(occurrence, "title"))
    }

    /** Only the question about the deleted row closes. */
    @Test
    fun otherQuestionsStay() = databases.push {
        listOf(NOTES_TASK, BUY).forEach { account.edit(it, "title" to "Theirs") }
        listOf(NOTES_TASK, BUY).forEach { planner.edit(it, "title" to "Mine") }
        pushAll()
        assertEquals(2, fields().size)
        planner.delete(BUY)
        pushAll()
        assertTrue(isDeletedOnServer(BUY))
        assertAsks(NOTES_TASK, "title", "Mine", "Theirs")
    }

    // Groups.

    /** A large save is one group. Its refused changes of a subtask that is deleted since have no place in the group's own entry. */
    @Test
    fun aTitleInALargeSaveIsAQuestionToo() = phones {
        b.scene.planner.edit(lamp, "title" to "Head lamp")
        b.sync()
        a.scene.planner.write(intent = intent(GroupKind.EDIT)) {
            edit(lamp, "title" to "Torch")
            edit(map, "title" to "Chart")
        }
        val batch = a.scene.device.freeze()
        a.deleteTask()
        a.answer(batch)
        a.scene.pushAll()
        assertEquals(listOf("Socks", "Head lamp", "Map"), a.titles())
        assertEquals(setOf(lamp to json("Torch"), map to json("Chart")), a.scene.fields().map { it.key to it.local }.toSet())
        a.scene.fields().forEach { assertEquals(ResolveOutcome.Done, a.scene.resolver().resolve(it.id, ConflictAction.KEEP_MINE, null)) }
        converge()
        assertEquals(listOf("Socks", "Torch", "Chart"), b.titles())
    }

    /** The typed notes are not lost. They do not fit next to the subtasks that are back, so the editor opens with them. */
    @Test
    fun theNotesOfARefusedSwitchAreAQuestionToo() = phones {
        b.scene.planner.edit(lamp, "title" to "Head lamp")
        b.sync()
        val editor = a.open()
        val notes = editor.copy(draft = editor.draft.copy(contentMode = TaskContentMode.NOTES, notes = "Pack light", checklist = emptyList()))
        assertIs<TaskUpdated>(a.save(notes))
        val batch = a.scene.device.freeze()
        a.deleteTask()
        a.answer(batch)
        a.scene.pushAll()
        assertEquals(listOf("Socks", "Head lamp", "Map"), a.titles())
        val question = a.scene.fields().single()
        assertEquals(pack to "content", question.key to question.unit)
        val opened = assertIs<ResolveOutcome.OpenEditor>(a.scene.resolver().resolve(question.id, ConflictAction.KEEP_MINE, null))
        assertEquals("Pack light", opened.draft.notes)
        assertEquals(question.id, a.scene.fields().single().id, "until that editor is saved")
        converge()
    }

    // F001-R1 and F001-R2: every way for a typed value to meet the refused delete of its row.

    private enum class Where { SENT_BEFORE, SAME_BATCH, IN_THE_DELETE, TYPED_AFTER_A_REFUSAL }

    private enum class Deleted { ROW, PARENT, BOTH }

    /** [between] is a change of another value that keeps the title and the delete apart, [theirs] one that the other device made. */
    private class Kind(val row: RowKey, val parent: RowKey?, val children: List<RowKey>, val between: Pair<String, Any?>, val theirs: Pair<String, Any?>)

    private val kinds = listOf(
        Kind(SUBTASK, CHECKLIST_TASK, listOf(SUBTASK), "sort_key" to "zz", "checked_at" to "2027-01-04T10:00:00.000Z"),
        Kind(BUY, ERRANDS, listOf(BUY, SEND), "sort_key" to "zz", "checked_at" to "2027-01-04T10:00:00.000Z"),
        Kind(NOTES_TASK, null, emptyList(), "priority" to "high", "goal_id" to GOAL.id),
    )

    private suspend fun PushScene.remove(kind: Kind, deleted: Deleted) {
        if (deleted != Deleted.PARENT) planner.delete(kind.row)
        if (deleted == Deleted.ROW) return
        val children = kind.children.filter { planner.row(it) != null }
        planner.write(intent = deleteGroup()) { (children + checkNotNull(kind.parent)).forEach { delete(it) } }
    }

    private suspend fun PushScene.typeAndRemove(kind: Kind, where: Where, deleted: Deleted) {
        val sent = when (where) {
            Where.SENT_BEFORE -> planner.edit(kind.row, "title" to "Mine").let { device.freeze() }
            Where.TYPED_AFTER_A_REFUSAL -> planner.edit(kind.row, "title" to "First").let { device.freeze() }.also { planner.edit(kind.row, "title" to "Mine") }
            else -> planner.edit(kind.row, "title" to "Mine").let { null }
        }
        if (where == Where.SAME_BATCH) planner.write(intent = intent(GroupKind.EDIT)) { edit(kind.row, kind.between) }
        remove(kind, deleted)
        if (sent != null) apply(sent, answer(sent))
    }

    /** Whether "Mine" is in the account, waits to be sent or can be chosen, or the account took the delete. */
    private suspend fun PushScene.isKept(row: RowKey): Boolean {
        if (isDeletedOnServer(row)) return true
        val isThere = onServer(row, "title") == json("Mine")
        val waits = planner.pending(row).any { it.kind == "update" && it.column == "title" && it.to == "Mine" }
        val question = fields().firstOrNull { it.key == row && it.unit == "title" && it.local == json("Mine") }
        val canBeChosen = question != null && ConflictAction.KEEP_MINE in offered(question.id).second
        return isThere || waits || canBeChosen
    }

    private suspend fun PushScene.assertKept(row: RowKey, name: String) = assertTrue(isKept(row), "$name: the title is lost, there are ${entries()}")

    @Test
    fun noTypedValueIsLostWithARefusedDelete() {
        val lost = ArrayList<String>()
        for (kind in kinds) for (where in Where.entries) for (deleted in Deleted.entries) for (theirs in listOf("title" to "Theirs", kind.theirs)) {
            if (kind.parent == null && deleted != Deleted.ROW) continue
            databases.push {
                val name = "${kind.row.entity}, $where, $deleted, their ${theirs.first}"
                account.edit(kind.row, theirs)
                typeAndRemove(kind, where, deleted)
                pushAll()
                val isKept = isKept(kind.row)
                assertConverged()
                if (!isKept || !isKept(kind.row)) {
                    lost += name
                    return@push
                }
                if (fields().isNotEmpty()) choose(ConflictAction.KEEP_MINE)
                pushAll()
                assertConverged()
                assertEquals(json("Mine"), onServer(kind.row, "title"), name)
            }
        }
        assertEquals(emptyList(), lost)
    }

    /** The same after a reset, which gives every waiting change back to the outbox. */
    @Test
    fun noTypedValueIsLostWithARefusedDeleteAfterAReset() {
        for (kind in kinds) for (deleted in Deleted.entries) {
            if (kind.parent == null && deleted != Deleted.ROW) continue
            databases.push {
                val name = "${kind.row.entity}, $deleted"
                planner.edit(kind.row, "title" to "Mine")
                remove(kind, deleted)
                device.freeze()
                account.edit(kind.row, "title" to "Theirs")
                BootstrapScene(this).replay()
                pushAll()
                assertKept(kind.row, name)
                assertConverged()
            }
        }
    }

    /** The delete is refused for another reason than a change elsewhere. */
    @Test
    fun aTitleInADeleteThatIsNotAcceptedIsAQuestion() {
        for (kind in kinds) for (code in listOf("invalid", "invariant_conflict", "a_later_code")) databases.push {
            val name = "${kind.row.entity}, $code"
            planner.edit(kind.row, "title" to "Mine")
            planner.delete(kind.row)
            server.force = { values("code" to code) }
            push()
            server.force = { null }
            assertTrue(runtime.value.resync, name)
            resynchronize()
            assertKept(kind.row, name)
        }
    }

    /** Both generated it. The merged create is refused, and the row stays in the account. */
    @Test
    fun aRefusedMergeOfACreateIsAskedAbout() = databases.push {
        val occurrence = generatedKey(TASK, 5)
        planner.write(WriteOrigin.GENERATED) { create(occurrence, *slot("2027-01-05")) }
        account.commit(live(occurrence, 0, *slot("2027-01-05"), "content_mode" to "notes", "title" to "Theirs"))
        planner.edit(occurrence, "title" to "Mine")
        val batch = device.freeze()
        planner.delete(occurrence)
        val theirs = account.rows.getValue(occurrence) as ServerRow.Live
        val row = values("entity" to occurrence.entity.wire, "id" to occurrence.id, "revision" to theirs.revision, "values" to theirs.values)
        server.force = { JsonObject(values("code" to "invariant_conflict", "rule" to "T2") + ("current" to JsonArray(listOf(row)))) }
        apply(batch, answer(batch))
        server.force = { null }
        pushAll()
        assertKept(occurrence, "a merged create")
        assertConverged()
    }

    /** As the app does it: the title travels in the delete of the subtask, or was refused and then released into it. */
    @Test
    fun aRenamedAndDeletedSubtaskOfADeletedTaskIsAskedAbout() {
        for (isSentFirst in listOf(false, true)) phones {
            b.scene.planner.edit(lamp, "title" to "Head lamp")
            b.sync()
            a.scene.planner.edit(lamp, "title" to "Torch")
            val batch = if (isSentFirst) a.scene.device.freeze() else null
            a.delete()
            batch?.let { a.answer(it) }
            a.deleteTask()
            a.scene.pushAll()
            val name = "title sent first: $isSentFirst"
            assertEquals(listOf("Socks", "Head lamp", "Map"), a.titles(), name)
            a.scene.assertAsks(lamp, "title", "Torch", "Head lamp", name)
            a.scene.choose(ConflictAction.KEEP_MINE)
            converge()
            assertEquals(listOf("Socks", "Torch", "Map"), b.titles(), name)
        }
    }

    /** A renames the subtask and moves it into a task that is gone, so the server keeps it where it was. */
    @Test
    fun aTitleRefusedWithAMoveIsAskedAbout() = phones {
        account.commit(gone(SUBTASK, 0), gone(CHECKLIST_TASK, 0))
        a.scene.planner.edit(lamp, "title" to "Torch", "task_id" to CHECKLIST_TASK.id)
        val batch = a.scene.device.freeze()
        a.scene.planner.delete(lamp)
        a.answer(batch)
        account.edit(lamp, "title" to "Head lamp")
        a.scene.pushAll()
        converge()
        assertEquals(listOf("Socks", "Head lamp", "Map"), a.titles())
        a.scene.assertAsks(lamp, "title", "Torch", "Head lamp")
    }

    /** The user's own delete was refused, so nothing says that the user is done with the title. */
    @Test
    fun aTaskDeletedElsewhereAfterARefusedDeleteLeavesTheQuestion() = phones {
        b.scene.planner.edit(lamp, "title" to "Head lamp")
        b.sync()
        a.scene.planner.edit(lamp, "title" to "Torch")
        a.delete()
        val batch = a.scene.device.freeze()
        a.deleteTask()
        a.answer(batch)
        b.deleteTask()
        b.sync()
        converge()
        assertEquals(emptyList(), a.titles())
        a.scene.assertAsks(lamp, "title", "Torch", "Head lamp")
        assertEquals(true to listOf(ConflictAction.DISCARD), a.scene.offered(a.scene.fields().single().id))
        a.scene.choose(ConflictAction.DISCARD)
    }

    // F001-R3 and F001-R4: a question that was open before.

    /** Lamp has two titles to choose from on A, and is here. */
    private suspend fun Phones.openQuestion() {
        b.scene.planner.edit(lamp, "title" to "Head lamp")
        b.sync()
        a.scene.planner.edit(lamp, "title" to "Torch")
        a.sync()
        a.scene.assertAsks(lamp, "title", "Torch", "Head lamp")
    }

    @Test
    fun anUndoKeepsTheQuestionReadable() {
        for (end in listOf("answered", "pulled")) phones {
            openQuestion()
            val deleted = a.delete()
            val batch = if (end == "answered") a.scene.device.freeze() else null
            a.undo(deleted)
            if (batch != null) a.answer(batch) else account.commit(gone(lamp, 0)).also { a.scene.pull() }
            converge()
            assertEquals(listOf("Socks", "Head lamp", "Map"), b.titles(), end)
            a.scene.assertAsks(lamp, "title", "Torch", "Head lamp", end)
            a.scene.choose(ConflictAction.DISCARD)
        }
    }

    /** The conversion leaves the row alone, because another device moved it to another task (D-94). */
    @Test
    fun aConversionOfAMovedSubtaskKeepsTheQuestion() = phones {
        openQuestion()
        account.edit(lamp, "task_id" to CHECKLIST_TASK.id)
        assertIs<SubtaskConverted>(a.convert(lamp, "Head lamp"))
        a.scene.pushAll()
        a.scene.resynchronize()
        a.scene.assertAsks(lamp, "title", "Torch", "Head lamp")
        assertEquals(listOf(ConflictAction.KEEP_MINE, ConflictAction.KEEP_OTHER), a.scene.offered(a.scene.fields().single().id).second)
        converge()
    }

    // F001-N5: a change that was set aside.

    @Test
    fun aRetriedTitleDoesNotStaySetAside() = phones {
        b.scene.planner.edit(lamp, "title" to "Head lamp")
        b.sync()
        a.scene.planner.edit(lamp, "title" to "Torch")
        a.scene.device.freeze()
        a.scene.device.builder.parkFrozen(UNSYNCABLE)
        a.delete()
        assertEquals(FreezeOutcome.Nothing, a.scene.device.builder.freezeNext(BatchLimits()))
        a.scene.push(FreezeMode.RETRY_PARKED)
        a.scene.assertAsks(lamp, "title", "Torch", "Head lamp")
        assertEquals(1, a.scene.entries().size)
        a.scene.pushAll()
        assertEquals(listOf("Socks", "Head lamp", "Map"), a.titles())
        a.scene.assertAsks(lamp, "title", "Torch", "Head lamp")
        converge()
    }
}
