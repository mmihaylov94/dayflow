package app.dayflow.sync.conflict

import app.dayflow.data.TestDatabases
import app.dayflow.data.exec
import app.dayflow.data.rawRows
import app.dayflow.sync.RowKey
import app.dayflow.sync.SyncEntity
import app.dayflow.sync.WireValues
import app.dayflow.sync.bootstrap.BootstrapScene
import app.dayflow.sync.push.UnitChange
import app.dayflow.sync.rows.CHECKLIST_TASK
import app.dayflow.sync.rows.ERRANDS
import app.dayflow.sync.rows.NOTES_TASK
import app.dayflow.sync.rows.SERIES
import app.dayflow.sync.rows.json
import app.dayflow.sync.rows.live
import app.dayflow.sync.rows.values
import app.dayflow.sync.rules.text
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Android cannot read a row of 2 MB back, so an entry keeps within a limit whatever a change was made of. */
@RunWith(RobolectricTestRunner::class)
class LargeEntryTest {
    private val databases = TestDatabases()

    @AfterTest
    fun tearDown() = databases.closeAndDeleteAll()

    /** Two bytes each. */
    private val long = "ж".repeat(400)

    private fun ResolverScene.row(entity: SyncEntity, number: Int, vararg changes: Pair<String, Any?>) =
        RowKey(entity, "30000000-0000-4000-8000-${number.toString().padStart(12, '0')}").let { it to live(it, 0, *changes).values }

    private suspend fun ResolverScene.assertBounded() {
        val size = database.rawRows("SELECT COALESCE(LENGTH(CAST(snapshot AS BLOB)), 0) + COALESCE(LENGTH(CAST(intent AS BLOB)), 0) FROM sync_conflicts")
        size.forEach { assertTrue(checkNotNull(it.single()).toLong() <= 1024 * 1024, "${it.single()} bytes") }
    }

    /** The whole of a repeat with a checklist: what was asked for says enough to do it again. */
    @Test
    fun aLargeSeriesChangeKeepsWhatItNeedsToBeMadeAgain() = databases.resolving {
        val days = (1..3000).map { row(SyncEntity.TASK, it, "title" to "Day $it", "notes" to long, "series_id" to SERIES.id) }
        val change = IntendedChange(
            values("type" to "series_split", "taskId" to NOTES_TASK.id, "scope" to "THIS_AND_FOLLOWING"),
            days.map { (key, values) -> IntendedOp(key, "create", values = values) } +
                IntendedOp(NOTES_TASK, "update", units = mapOf("title" to UnitChange(json("Old"), json("Mine")))),
        )
        put(ConflictKind.SERIES, "chain_changed", NOTES_TASK, snapshot = RowSnapshot(NOTES_TASK, days.toMap()), intent = change.toJson())

        assertBounded()
        val kept = assertNotNull(IntendedChange.from(entry().intent))
        assertEquals(change.declared, kept.declared)
        assertEquals(json("Mine"), kept.ops.single { it.key == NOTES_TASK }.units.getValue("title").to)
        assertEquals((1..3000).map { "Day $it" }, kept.ops.filter { it.kind == "create" }.map { it.values?.text("title") })
        assertEquals(listOf(ConflictAction.APPLY_AGAIN, ConflictAction.DISCARD), details().actions)
        done(ConflictAction.DISCARD)
    }

    /** Nothing but the operations says what this one was, so half of them cannot be made again. */
    @Test
    fun aLargeChangeWithoutADeclarationCanOnlyBeDiscarded() = databases.resolving {
        val items = (1..4000).map { row(SyncEntity.TASK_ITEM, it, "title" to "Item $it $long", "task_id" to CHECKLIST_TASK.id) }
        val change = IntendedChange(null, items.map { (key, values) -> IntendedOp(key, "create", values = values) })
        put(ConflictKind.INVARIANT, "T5", items.first().first, intent = change.toJson())

        assertBounded()
        val page = details()
        assertEquals(listOf(ConflictAction.DISCARD), page.actions)
        assertTrue(page.itemName.orEmpty().startsWith("Item 1 "))
        assertEquals(ResolveOutcome.Refused(null), choose(ConflictAction.KEEP_MINE))
        done(ConflictAction.DISCARD)
    }

    @Test
    fun aLargeRemovedListComesBackAsFarAsItWasKept() = databases.resolving {
        val list = row(SyncEntity.LIST, 1, "name" to "Packing")
        val items = (1..5000).map { row(SyncEntity.LIST_ITEM, it, "list_id" to list.first.id, "title" to "Item $it $long", "sort_key" to "a$it", "linked_task_id" to null) }
        val other = row(SyncEntity.TASK, 2, "notes" to long)
        put(ConflictKind.DELETED, "deleted", list.first, snapshot = RowSnapshot(list.first, (items + other + list).toMap()))

        assertBounded()
        val kept = assertNotNull(entry().snapshot).rows
        assertEquals(list.second, kept[list.first])
        assertTrue(kept.size > 100 && other.first !in kept)
        assertEquals(kept.size, details().mine.size)
        assertTrue(details().isShortened)
        done(ConflictAction.RESTORE)
        assertEquals("Packing", planner.value(list.first, "name"))
        assertEquals("${kept.size - 1}", database.rawRows("SELECT COUNT(*) FROM list_items WHERE list_id = '${list.first.id}'").single().single())
    }

    /** Each entry fits. Together they would not. */
    @Test
    fun mergedEntriesKeepWithinTheLimitToo() = databases.resolving {
        val list = row(SyncEntity.LIST, 1, "name" to "Packing")
        (0 until 4).forEach { part ->
            val items = (1..600).map { row(SyncEntity.LIST_ITEM, part * 1000 + it, "list_id" to list.first.id, "title" to "Item $long") }
            put(ConflictKind.DELETED, "deleted", list.first, snapshot = RowSnapshot(list.first, mapOf(list) + items), id = "$part")
        }
        assertBounded()
        assertEquals(list.second, entry().snapshot?.rows?.get(list.first))
        assertTrue(details().isShortened)
    }

    // What Restore cannot bring back.

    private suspend fun ResolverScene.remove(root: RowKey, rows: Map<RowKey, WireValues>, id: String = "entry") = put(
        ConflictKind.DELETED, "deleted", root, snapshot = RowSnapshot(root, rows), intent = values("reason" to "deleted", "oneOff" to false), id = id,
    )

    private fun ResolverScene.removedSeries(notes: String = long): Map<RowKey, WireValues> = mapOf(row(SyncEntity.TASK_SERIES, 9, "title" to "Stretch")) +
        (1..700).map { row(SyncEntity.TASK, it, "title" to "Day $it", "notes" to notes, "series_id" to row(SyncEntity.TASK_SERIES, 9).first.id) }

    /** Every day is still there, and only their notes are not. */
    @Test
    fun aRemovedRepeatWithoutItsNotesSaysSo() = databases.resolving {
        val rows = removedSeries()
        remove(rows.keys.first(), rows)
        assertBounded()
        assertEquals(rows.keys, entry().snapshot?.rows?.keys)
        assertTrue(details().isShortened)
        assertEquals(listOf(ConflictAction.RESTORE_ONE_OFF, ConflictAction.DISCARD), details().actions, "a part is still worth having")
    }

    @Test
    fun aRemovedItemThatIsKeptWholeSaysNothing() = databases.resolving {
        val list = row(SyncEntity.LIST, 1, "name" to "Packing")
        val item = row(SyncEntity.LIST_ITEM, 1, "list_id" to list.first.id, "title" to "Socks")
        // Restore would not bring these back in any case.
        val others = (1..1500).map { row(SyncEntity.TASK, it, "notes" to long) }
        remove(list.first, mapOf(list, item) + others)
        assertEquals(setOf(list.first, item.first), entry().snapshot?.rows?.keys)
        assertFalse(details().isShortened)
        assertEquals(values("reason" to "deleted", "oneOff" to false), entry().intent)
    }

    @Test
    fun theMarkStaysWhenEntriesAreMergedAndAfterAReset() = databases.resolving {
        val rows = removedSeries()
        val (series, first) = rows.keys.toList()
        remove(series, rows)
        // The same repeat again, now with little in it, and then only one of its days.
        remove(series, rows.filterKeys { it == series || it == first }, id = "again")
        remove(first, rows.filterKeys { it == first }, id = "day")
        assertTrue(details().isShortened)
        account.generation++
        BootstrapScene(scene).replay()
        assertTrue(details().isShortened)
        assertEquals(json("deleted"), entry().intent?.get("reason"))
    }

    /** The entry then is about the task, whose own part was never shortened. */
    @Test
    fun theMarkStaysWhenAParentTakesTheEntryOver() = databases.resolving {
        val rows = removedSeries()
        val (series, first) = rows.keys.toList()
        val task = first to rows.getValue(first)
        val items = (1..5000).map { row(SyncEntity.TASK_ITEM, it, "task_id" to first.id, "title" to "Step $it $long") }
        remove(first, mapOf(task) + items)
        assertTrue(details().isShortened)
        remove(series, rows.filterKeys { it == series }, id = "series")
        assertEquals(series, entry().key)
        assertTrue(details().isShortened)
    }

    /** Written before there was a mark, or without an intent. */
    @Test
    fun anOldEntryHasNoMark() = databases.resolving {
        val list = row(SyncEntity.LIST, 1, "name" to "Packing")
        put(ConflictKind.DELETED, "deleted", list.first, snapshot = RowSnapshot(list.first, mapOf(list)))
        assertFalse(details().isShortened)
        done(ConflictAction.RESTORE)
    }

    @Test
    fun oneRowThatIsTooLargeAloneCanStillBeDiscarded() = databases.resolving {
        val huge = "ж".repeat(1_500_000)
        val task = row(SyncEntity.TASK, 1, "title" to "Mine", "notes" to huge)
        put(ConflictKind.DELETED, "deleted", task.first, snapshot = RowSnapshot(task.first, mapOf(task)))
        assertBounded()
        assertEquals("Mine", details().itemName)
        done(ConflictAction.DISCARD)

        val title = row(SyncEntity.TASK, 2, "title" to huge)
        put(
            ConflictKind.INVARIANT, "T5", title.first,
            snapshot = RowSnapshot(title.first, mapOf(title)),
            intent = IntendedChange(values("type" to "task_create", "taskId" to title.first.id, "title" to huge), listOf(IntendedOp(title.first, "create", values = title.second))).toJson(),
        )
        assertBounded()
        assertEquals(listOf(ConflictAction.DISCARD), details().actions)
        done(ConflictAction.DISCARD)
    }

    @Test
    fun aParkedChangeNeverLosesItsTransactions() = databases.resolving {
        val items = (1..4000).map { row(SyncEntity.LIST_ITEM, it, "title" to long, "list_id" to ERRANDS.id) }
        val seqs = (1L..500L).toSet()
        put(ConflictKind.INVALID, "unsyncable", ERRANDS, intent = IntendedChange(null, items.map { (key, values) -> IntendedOp(key, "create", values = values) }, seqs).toJson())
        assertBounded()
        assertEquals(mapOf("entry" to seqs), scene.device.conflicts.parkedTxSeqs())
    }

    /** Every freeze asks this. A snapshot that cannot be read at all shows that it is not read. */
    @Test
    fun theParkedTransactionsAreReadWithoutTheSnapshots() = databases.resolving {
        database.exec(
            "INSERT INTO sync_conflicts (id, kind, entity, entity_id, created_at, snapshot, intent) " +
                "VALUES ('entry', 'invalid', 'task', 'task', 1, hex(zeroblob(2000000)), '{\"v\":1,\"ops\":[],\"txSeqs\":[7]}')",
        )
        assertEquals(mapOf("entry" to setOf(7L)), scene.device.conflicts.parkedTxSeqs())
    }
}
