package app.dayflow.sync.migration

import app.dayflow.data.CategorySeed
import app.dayflow.data.DayflowDatabase
import app.dayflow.data.WriteOrigin
import app.dayflow.data.WriteScope
import app.dayflow.sync.RowKey
import app.dayflow.sync.SyncEntity
import app.dayflow.sync.WireValues
import app.dayflow.sync.conflict.ConflictEntry
import app.dayflow.sync.conflict.ConflictKind
import app.dayflow.sync.conflict.ConflictStore
import app.dayflow.sync.conflict.RowSnapshot
import app.dayflow.sync.push.COMPLETION_CHANGED
import app.dayflow.sync.push.GENERATED_THROUGH
import app.dayflow.sync.push.KnownRevisions
import app.dayflow.sync.push.OwnRevision
import app.dayflow.sync.push.UnitChange
import app.dayflow.sync.rows.DELETED
import app.dayflow.sync.rows.EntryDraft
import app.dayflow.sync.rows.FIELD_CONFLICT
import app.dayflow.sync.rows.UPDATE
import app.dayflow.sync.rows.findRows
import app.dayflow.sync.rules.MergeUnits
import app.dayflow.sync.rules.UnitOutcome
import app.dayflow.sync.rules.mergeUnit
import app.dayflow.sync.rules.text
import app.dayflow.sync.wire.ResultStatus
import app.dayflow.sync.wire.UploadConflict
import app.dayflow.sync.wire.UploadResult
import app.dayflow.sync.wire.completed
import app.dayflow.task.SortKeys
import kotlin.time.Clock
import kotlin.uuid.Uuid
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive

private const val COPY = "natural_key_conflict"
private const val COMPLETION = "completion"
private const val RECURRENCE = "recurrence"

/**
 * Turns what a merge could not take over into conflict entries, inside the transaction that replaces this device's rows with
 * the account's. What the user has changed since the upload asks for itself when it is sent, and what they have deleted
 * since needs no question.
 */
internal class MergeEntries(
    private val database: DayflowDatabase,
    private val conflicts: ConflictStore,
    private val clock: Clock,
    private val newId: () -> String = { Uuid.random().toString() },
) {
    private val rows = database.serverRowDao()
    private val revisions = KnownRevisions(database)

    /** Runs [replace] between the entries about rows that stay and those about rows that go. Returns how many it added. */
    suspend fun around(scope: WriteScope, result: UploadResult, replace: suspend () -> Unit): Int {
        val asked = result.conflicts.mapTo(HashSet()) { it.key }
        revisions.advance(result.revisions.filter { it.key !in asked }.map { OwnRevision(it.key, it.revision, previous = null) })
        val here = result.conflicts.map { it.key }.groupBy { it.entity }
            .flatMapTo(HashSet()) { (entity, keys) -> rows.findRows(entity, keys.map { it.id }).keys.map { RowKey(entity, it) } }
        val open = result.conflicts.filter { it.key in here }

        val drafts = open.filter { it.result.status != ResultStatus.REJECTED }.flatMap { draftsOf(it) }
        drafts.forEach { put(scope, it) }
        replace()
        open.forEach { keepLaterMark(scope, it) }
        // The replacement has already made the entry where a later change of such a row waited, and it has the newer values.
        val covered = database.conflictDao().findEntryRows(ConflictKind.DELETED.name.lowercase()).mapTo(HashSet()) { it.entity to it.entityId }
        val lost = open.filter { it.result.status == ResultStatus.REJECTED && (it.key.entity.wire to it.key.id) !in covered && !isUnchangedDefault(it) }
        lost.forEach { conflict ->
            val snapshot = RowSnapshot(conflict.key, conflict.uploaded.associate { it.key to it.values })
            put(scope, EntryDraft(ConflictKind.DELETED, conflict.result.code ?: DELETED, conflict.key, snapshot = snapshot))
        }
        return drafts.size + lost.size
    }

    private suspend fun draftsOf(conflict: UploadConflict): List<EntryDraft> {
        val key = conflict.key
        val uploaded = conflict.uploaded.associate { it.key to it.values }
        val changed = rows.findPendingEntries(key.entity.wire, listOf(key.id)).filter { it.kind == UPDATE }.mapTo(HashSet()) { it.columnName }
        val drafts = ArrayList<EntryDraft>()
        conflict.result.conflicts.forEach { (name, server) ->
            val unit = MergeUnits.find(key.entity, name) ?: return@forEach
            val local = uploaded[key]?.completed(key.entity)?.let(unit::valueIn) ?: return@forEach
            // The server names every difference (M24). What an ordinary synchronization would not ask about needs no question here.
            if (mergeUnit(key.entity, name, unit.columnsOf(server), UnitChange(local, local)).outcome != UnitOutcome.CONFLICT) return@forEach
            if (unit.columns.any { it in changed } || local == seedOf(key)?.takeIf { it.keys.containsAll(unit.columns) }?.let(unit::valueIn)) return@forEach
            drafts += if (key.entity == SyncEntity.TASK && name == COMPLETION) {
                EntryDraft(ConflictKind.NOTICE, COMPLETION_CHANGED, key, name, local, server)
            } else {
                EntryDraft(ConflictKind.FIELD, FIELD_CONFLICT, key, name, local, server)
            }
        }
        if (conflict.result.code == COPY) drafts += EntryDraft(ConflictKind.COPY, COPY, key)
        conflict.result.adjustments.filter { it.code != COPY }.forEach {
            drafts += EntryDraft(ConflictKind.NOTICE, it.code, it.key, it.field, uploaded[it.key]?.get(it.field), it.value)
        }
        return drafts
    }

    /**
     * M31: of two marks of how far a series was generated the later one counts, so what was deleted here before it does not come
     * back. It goes to the account like any other advance. With another schedule there, its own mark stays: days that only that
     * schedule has would be missing otherwise, and an occurrence that was deleted here can come back instead.
     */
    private suspend fun keepLaterMark(scope: WriteScope, conflict: UploadConflict) {
        val key = conflict.key
        if (key.entity != SyncEntity.TASK_SERIES || conflict.result.conflicts.none { it.unit == GENERATED_THROUGH }) return
        if (conflict.result.conflicts.any { it.unit == RECURRENCE }) return
        val mark = conflict.uploaded.firstOrNull { it.key == key }?.values?.text(GENERATED_THROUGH) ?: return
        // Only forward. Without the row, or with an own advance since the upload, nothing changes.
        scope.asOrigin(WriteOrigin.GENERATED) { database.taskDao().updateGeneratedThrough(key.id, mark) }
    }

    private suspend fun put(scope: WriteScope, draft: EntryDraft) = conflicts.put(
        scope,
        ConflictEntry(
            newId(), draft.kind, draft.code, draft.key, draft.unit, draft.local, draft.server, draft.snapshot, draft.groupId, draft.intent, clock.now(),
        ),
    )

    private fun isUnchangedDefault(conflict: UploadConflict): Boolean {
        val seed = seedOf(conflict.key) ?: return false
        val values = conflict.uploaded.firstOrNull { it.key == conflict.key }?.values ?: return false
        return seed.all { (column, value) -> values[column] == value }
    }

    /** A default category as every installation starts with it. The device never chose these values, so it asks nothing about them. */
    private fun seedOf(key: RowKey): WireValues? {
        if (key.entity != SyncEntity.CATEGORY) return null
        val position = CategorySeed.defaults.indexOfFirst { (id) -> id == key.id }.takeIf { it >= 0 } ?: return null
        val (_, name, icon) = CategorySeed.defaults[position]
        return WireValues(
            mapOf<String, JsonElement>(
                "name" to JsonPrimitive(name),
                "icon" to JsonPrimitive(icon.key),
                "color" to JsonPrimitive(CategorySeed.defaultColor.key),
                "sort_key" to JsonPrimitive(SortKeys.initial(CategorySeed.defaults.size)[position]),
            ),
        )
    }
}
