package app.dayflow.sync.conflict

import androidx.room.deferredTransaction
import androidx.room.useReaderConnection
import app.dayflow.data.DataEpochCounter
import app.dayflow.data.DayflowDatabase
import app.dayflow.data.MAX_TRANSACTION_CHANGES
import app.dayflow.data.PlannerWriter
import app.dayflow.data.WriteScope
import app.dayflow.data.toReminderStorage
import app.dayflow.sync.RowKey
import app.dayflow.sync.RoomSyncRuntimeStore
import app.dayflow.sync.SyncEntity
import app.dayflow.sync.SyncRuntimeStore
import app.dayflow.sync.WireValues
import app.dayflow.sync.push.REMINDER
import app.dayflow.sync.push.SCHEDULE
import app.dayflow.sync.push.UnitChange
import app.dayflow.sync.rows.CREATE
import app.dayflow.sync.rows.RoomServerRowWriter
import app.dayflow.sync.rows.UPDATE
import app.dayflow.sync.rules.MergeUnits
import app.dayflow.sync.rules.date
import app.dayflow.sync.rules.text
import app.dayflow.sync.wire.completed
import app.dayflow.task.OpenSubtaskChoice
import app.dayflow.task.shiftedReminder
import kotlin.time.Clock
import kotlinx.coroutines.flow.Flow
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * The [ConflictResolver] on Room. One transaction reads the entry and the current rows, makes the change through a repository
 * or [PlannerRows], and closes the entry; an exception leaves everything as it was. [repositories] share the database
 * and [epoch], so a choice made before a restore or an account change writes nothing. [today] is the device's date.
 */
internal class RoomConflictResolver(
    private val database: DayflowDatabase,
    epoch: DataEpochCounter,
    repositories: PlannerRepositories,
    private val clock: Clock,
    today: () -> LocalDate,
    private val conflicts: ConflictStore = RoomConflictStore(database),
    runtime: SyncRuntimeStore = RoomSyncRuntimeStore(database, epoch),
    limit: Int = MAX_TRANSACTION_CHANGES,
) : ConflictResolver {
    private val writer = PlannerWriter(database, epoch)
    private val shared = SharedTransaction(database, writer)
    private val rows = PlannerRows(database, writer, shared, clock, limit)
    private val replay = ChangeReplay(database, repositories, rows, today)
    private val reading = ConflictReading(database, conflicts, rows)
    private val waiting = WaitingChanges(database, writer, conflicts, RoomServerRowWriter(database, conflicts, clock), runtime, clock)

    /** Takes back what an unfinished choice wrote, and says why it is unfinished. */
    private class Unfinished(val outcome: ResolveOutcome) : Exception("The choice was not carried out")

    override fun observe(): Flow<List<ConflictDetails>> = reading.observe()

    override suspend fun resolve(id: String, action: ConflictAction, seen: Int?, choice: OpenSubtaskChoice?): ResolveOutcome = try {
        shared.run {
            val entry = conflicts.find(id) ?: return@run ResolveOutcome.Gone
            require(action in entry.kindActions || action == ConflictAction.DISCARD) { "A ${entry.kind} entry has no action $action" }
            if (seen != null && seen != entry.version) return@run ResolveOutcome.ChangedMeanwhile
            val outcome = carryOut(entry, action, choice)
            when (outcome) {
                ResolveOutcome.Done -> conflicts.close(this, id)
                // The entry itself was refreshed, and that stays.
                ResolveOutcome.ChangedMeanwhile -> Unit
                else -> throw Unfinished(outcome)
            }
            outcome
        }
    } catch (e: Unfinished) {
        e.outcome
    }

    override suspend fun alsoDiscarded(id: String): Int = database.useReaderConnection { connection ->
        connection.deferredTransaction { conflicts.find(id)?.let { planOf(it) }?.dependents ?: 0 }
    }

    override suspend fun <R> closeWith(id: String, isSaved: (R) -> Boolean, save: suspend () -> R): R = shared.run {
        save().also { if (isSaved(it)) conflicts.close(this, id) }
    }

    private suspend fun WriteScope.carryOut(entry: ConflictEntry, action: ConflictAction, choice: OpenSubtaskChoice?): ResolveOutcome =
        when (action) {
            ConflictAction.KEEP_MINE -> if (entry.kind == ConflictKind.FIELD) keepUnit(entry) else keepChange(entry, choice)
            // The device shows the other version already.
            ConflictAction.KEEP_OTHER, ConflictAction.KEEP_COPY, ConflictAction.DISMISS -> ResolveOutcome.Done
            ConflictAction.RESTORE, ConflictAction.RESTORE_ONE_OFF -> restore(entry)
            ConflictAction.DISCARD -> discard(entry)
            ConflictAction.APPLY_AGAIN -> repeatable(entry)?.let { replay.replay(entry, it, choice) } ?: ResolveOutcome.Refused(null)
            ConflictAction.DELETE_COPY -> replay.delete(entry.key)
            ConflictAction.KEEP_ONE_OFF -> keepOneOff(entry)
            ConflictAction.DELETE_AGAIN -> {
                val change = IntendedChange.from(entry.intent)
                if (change?.declared == null) replay.delete(entry.key) else replay.replay(entry, change, choice)
            }
            ConflictAction.RECREATE -> insert(entry.snapshot?.let { snapshot -> snapshot.rows.filterKeys { it == entry.key } }.orEmpty(), oneOff = false)
            ConflictAction.DELETE_DUPLICATE -> replay.delete(RowKey(SyncEntity.TASK, entry.local?.text.orEmpty()))
            ConflictAction.COMPLETE_AGAIN -> replay.complete(entry.key.id, choice)
            ConflictAction.REOPEN -> replay.reopen(entry.key.id)
        }

    // Two versions of one value

    private suspend fun WriteScope.keepUnit(entry: ConflictEntry): ResolveOutcome {
        val unit = entry.unit?.let { MergeUnits.find(entry.key.entity, it) } ?: return ResolveOutcome.Refused(null)
        val mine = entry.local ?: return ResolveOutcome.Refused(null)
        val row = rows.values(entry.key) ?: return ResolveOutcome.RowMissing
        val current = unit.valueIn(row)
        if (current != mine && current != entry.server) {
            conflicts.put(this, entry.copy(server = current))
            return ResolveOutcome.ChangedMeanwhile
        }
        val units = LinkedHashMap<String, UnitChange>()
        if (current != mine) units[unit.name] = UnitChange(current, mine)
        if (unit.name == SCHEDULE) reminderOf(entry, row, mine)?.let { units[REMINDER] = it }
        if (units.isEmpty()) return ResolveOutcome.Done
        return replay.write(entry, IntendedChange(null, listOf(IntendedOp(entry.key, UPDATE, units))))
    }

    /** The reminder that had moved with the refused day: it moves again, by as many days as the day does now. */
    private fun reminderOf(entry: ConflictEntry, row: WireValues, schedule: JsonElement): UnitChange? {
        val shift = IntendedChange.from(entry.intent)?.ops?.firstOrNull { it.key == entry.key }?.units?.get(REMINDER) ?: return null
        val current = row[REMINDER] ?: return null
        val due = (schedule as? JsonObject)?.date("due_date")
        val moved = if (current == shift.from) shift.to else {
            val reminder = current.text?.let(LocalDateTime.Formats.ISO::parseOrNull) ?: return null
            shiftedReminder(reminder, row.date("due_date"), due)?.let { JsonPrimitive(it.toReminderStorage()) } ?: return null
        }
        return UnitChange(current, moved).takeIf { current != moved }
    }

    // A whole change

    /** The change of [entry], or null when not all of it could be kept: a part of it is not what the user did. */
    private fun repeatable(entry: ConflictEntry): IntendedChange? = IntendedChange.from(entry.intent)?.takeIf { !it.isReduced }

    private suspend fun WriteScope.keepChange(entry: ConflictEntry, choice: OpenSubtaskChoice?): ResolveOutcome {
        val change = repeatable(entry) ?: return ResolveOutcome.Refused(null)
        val snapshot = entry.snapshot
        if (snapshot != null) {
            val now = snapshot.rows.keys.associateWith { rows.values(it) }
            val changed = change.ops.any { op ->
                val before = snapshot.rows[op.key]?.completed(op.key.entity) ?: return@any false
                val after = now[op.key] ?: return@any op.kind == UPDATE
                val units = if (op.kind == UPDATE) op.units.keys else MergeUnits.of(op.key.entity).map { it.name }
                units.mapNotNull { MergeUnits.find(op.key.entity, it) }.any { unit -> unit.columns.any { before[it] != after[it] } }
            }
            if (changed) {
                if (change.ops.any { it.kind == UPDATE && it.key in now && now[it.key] == null }) return ResolveOutcome.RowMissing
                val current = now.mapNotNull { (key, values) -> values?.let { key to it } }.toMap()
                conflicts.put(this, entry.copy(snapshot = RowSnapshot(snapshot.root, current)))
                return ResolveOutcome.ChangedMeanwhile
            }
        }
        return if (change.declared == null) replay.write(entry, change) else replay.replay(entry, change, choice)
    }

    // Rows that are gone, and rows that must go

    private suspend fun restore(entry: ConflictEntry): ResolveOutcome = insert(entry.snapshot?.let(::restorable).orEmpty(), oneOff = true)

    private suspend fun insert(values: Map<RowKey, WireValues>, oneOff: Boolean): ResolveOutcome = try {
        val new = rows.asNew(values, oneOff)
        if (new.isEmpty()) ResolveOutcome.RowMissing else ResolveOutcome.Done.also { rows.insert(new) }
    } catch (e: UnfitChangeException) {
        ResolveOutcome.Refused(e.rule)
    }

    private suspend fun keepOneOff(entry: ConflictEntry): ResolveOutcome {
        val row = rows.values(entry.key) ?: return ResolveOutcome.RowMissing
        val unit = checkNotNull(MergeUnits.find(SyncEntity.TASK, "series_link"))
        val none = JsonObject(unit.columns.associateWith { JsonNull })
        if (entry.key.entity != SyncEntity.TASK) return ResolveOutcome.Refused(null)
        if (unit.valueIn(row) == none) return ResolveOutcome.Done
        return replay.write(entry, IntendedChange(null, listOf(IntendedOp(entry.key, UPDATE, mapOf(unit.name to UnitChange(unit.valueIn(row), none))))))
    }

    /** The changes that wait because of [entry], or null when none do. */
    private suspend fun planOf(entry: ConflictEntry): WaitingChanges.Plan? {
        val parked = IntendedChange.txSeqsOf(entry.intent)
        return when {
            entry.kind == ConflictKind.INVALID && parked.isNotEmpty() -> waiting.ofTransactions(parked)
            entry.kind == ConflictKind.ENDED -> waiting.ofRow(entry.key)
            else -> null
        }
    }

    private suspend fun discard(entry: ConflictEntry): ResolveOutcome {
        val plan = planOf(entry) ?: return ResolveOutcome.Done
        val isEnded = entry.kind == ConflictKind.ENDED
        // Only a row that the account never had goes with its waiting create.
        val own = if (isEnded && plan.dropped.any { it.kind == CREATE && it.entityId == entry.key.id }) setOf(entry.key) else emptySet()
        return if (waiting.discard(plan, own, resync = !isEnded)) ResolveOutcome.Done else ResolveOutcome.Busy
    }
}
