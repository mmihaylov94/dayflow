package app.dayflow.data

import androidx.room.deferredTransaction
import androidx.room.useReaderConnection
import app.dayflow.goals.Goal
import app.dayflow.goals.GoalAmount
import app.dayflow.goals.GoalDraft
import app.dayflow.goals.GoalId
import app.dayflow.goals.GoalKind
import app.dayflow.goals.GoalLinkChanges
import app.dayflow.goals.GoalStatus
import app.dayflow.task.TaskId
import kotlin.time.Instant
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.LocalDate
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The `app_preferences` key of the unsaved goal form. Not in [BACKED_UP_PREFERENCE_KEYS], so no backup has it, and a restore
 * on this device and a wipe delete it.
 */
internal const val PREFERENCE_GOAL_FORM_DRAFT: String = "goal_form_draft"

/**
 * The unsaved goal form of [accountId]. [goalId] is the edited goal, null for a new one, which is created as [newGoalId].
 * [values] are the fields as typed and [initial] what they were when the form opened; [baseline] is the edited goal as
 * stored then, for the merge. [links] are the tasks linked and unlinked in the form. An answered conflict question is not part
 * of it and is asked again.
 */
data class GoalFormDraft(
    val accountId: String,
    val goalId: GoalId?,
    val newGoalId: GoalId,
    val values: GoalDraft,
    val initial: GoalDraft,
    val baseline: Goal?,
    val links: GoalLinkChanges = GoalLinkChanges.NONE,
) {
    /** Never what the user typed. */
    override fun toString() = "GoalFormDraft(goalId=$goalId, newGoalId=$newGoalId)"
}

/**
 * Local storage for the one recoverable goal form, so it survives the end of the process. It never writes a goal. The caller
 * compares [GoalFormDraft.accountId] with the signed-in account before it shows anything.
 *
 * [save] and [clear] run one after the other in the order they were called, and storage failures are thrown.
 */
interface GoalFormDraftStore {
    /** The stored form, or null when there is none or it can't be read. Reads only. */
    suspend fun load(): GoalFormDraft?

    /** Replaces the stored form with [draft]. */
    suspend fun save(draft: GoalFormDraft)

    /** Removes the stored form; does nothing when there is none. */
    suspend fun clear()
}

/**
 * Where the goal form is kept and for whom: [accountId] is the account whose planner this is, or null while there is none, and
 * then no form is kept or opened.
 */
class GoalFormStorage(val drafts: GoalFormDraftStore, val accountId: suspend () -> String?)

/** The production [GoalFormDraftStore]: one JSON value in `app_preferences`. */
class RoomGoalFormDraftStore internal constructor(
    private val database: DayflowDatabase,
    epoch: DataEpochCounter = DataEpochCounter(),
) : GoalFormDraftStore {
    private val dao = database.preferencesDao()
    private val writer = PlannerWriter(database, epoch)
    private val mutex = Mutex()

    override suspend fun load(): GoalFormDraft? = database.useReaderConnection { connection ->
        connection.deferredTransaction { dao.findValue(PREFERENCE_GOAL_FORM_DRAFT) }
    }?.let(::goalFormDraftOrNull)

    override suspend fun save(draft: GoalFormDraft) = mutex.withLock {
        writer.write { dao.putValue(PREFERENCE_GOAL_FORM_DRAFT, Json.encodeToString(draft.toStored())) }
    }

    override suspend fun clear() = mutex.withLock {
        writer.write { dao.deleteValue(PREFERENCE_GOAL_FORM_DRAFT) }
        Unit
    }
}

/** The form in [text], or null when another version wrote it or it was changed out of band. */
private fun goalFormDraftOrNull(text: String): GoalFormDraft? = try {
    Json.decodeFromString<StoredForm>(text).takeIf { it.version == FORM_VERSION }?.toDraft()
} catch (e: IllegalArgumentException) {
    null // malformed JSON, a missing or unknown key, or a malformed date
} catch (e: IllegalStateException) {
    null // an unknown kind or status
}

/** Raised with every change of the stored form. An older form is dropped: it is one unsaved screen. */
private const val FORM_VERSION = 1

@Serializable
private class StoredForm(
    val version: Int,
    val accountId: String,
    val goalId: String?,
    val newGoalId: String,
    val values: StoredFields,
    val initial: StoredFields,
    val baseline: StoredGoal?,
    val linked: List<String>,
    val unlinked: List<String>,
)

@Serializable
private class StoredFields(
    val name: String,
    val kind: String,
    val target: String,
    val unit: String,
    val current: String,
    val description: String,
    val plan: String,
    val startDate: String?,
    val targetDate: String?,
    val status: String,
)

@Serializable
private class StoredGoal(
    val id: String,
    val name: String,
    val kind: String,
    val targetHundredths: Long,
    val currentHundredths: Long,
    val unit: String?,
    val createdAt: Long,
    val updatedAt: Long,
    val status: String,
    val description: String?,
    val plan: String?,
    val startDate: String?,
    val targetDate: String?,
)

private fun GoalFormDraft.toStored() = StoredForm(
    FORM_VERSION, accountId, goalId?.value, newGoalId.value, values.toStored(), initial.toStored(), baseline?.toStored(),
    links.linked.map { it.value }, links.unlinked.map { it.value },
)

private fun GoalDraft.toStored() = StoredFields(
    name, kind.id, targetText, unit, currentText, description, plan, startDate?.toStorage(), targetDate?.toStorage(), status.id,
)

private fun Goal.toStored() = StoredGoal(
    id.value, name, kind.id, target.hundredths, current.hundredths, unit, createdAt.toStorage(), updatedAt.toStorage(), status.id,
    description, plan, startDate?.toStorage(), targetDate?.toStorage(),
)

private fun StoredForm.toDraft() = GoalFormDraft(
    accountId, goalId?.let(::GoalId), GoalId(newGoalId), values.toDraft(), initial.toDraft(), baseline?.toGoal(),
    GoalLinkChanges(linked.mapTo(linkedSetOf(), ::TaskId), unlinked.mapTo(linkedSetOf(), ::TaskId)),
)

private fun StoredFields.toDraft() = GoalDraft(
    name, kindOf(kind), target, unit, current, description, plan, startDate?.let(LocalDate::parse), targetDate?.let(LocalDate::parse), statusOf(status),
)

private fun StoredGoal.toGoal() = Goal(
    GoalId(id), name, kindOf(kind), GoalAmount(targetHundredths), GoalAmount(currentHundredths), unit,
    Instant.fromEpochMilliseconds(createdAt), Instant.fromEpochMilliseconds(updatedAt), statusOf(status), description, plan,
    startDate?.let(LocalDate::parse), targetDate?.let(LocalDate::parse),
)

private fun kindOf(id: String): GoalKind = checkNotNull(GoalKind.fromId(id)) { "Unknown kind" }

private fun statusOf(id: String): GoalStatus = checkNotNull(GoalStatus.fromId(id)) { "Unknown status" }
