package app.dayflow.data

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import app.dayflow.goals.Goal
import app.dayflow.goals.GoalAmount
import app.dayflow.goals.GoalId
import app.dayflow.goals.GoalKind
import app.dayflow.goals.GoalStatus
import app.dayflow.goals.GoalSummary
import kotlin.time.Instant
import kotlinx.datetime.LocalDate

/**
 * Schema v13 (V2 section 4, P-44) row of the `goals` table. Primitives only.
 *
 * - [kind] is the stable `GoalKind.id` (`numeric`, `linked_tasks`, `outcome`), never the enum name or ordinal.
 * - [targetHundredths] and [currentHundredths] are amounts in hundredths ([GoalAmount]): 4.5 km is 450. The target is
 *   positive; the current value is the manual value of a numeric goal and is kept, unused, by a linked-tasks goal. An
 *   outcome has 0 for both.
 * - [unit] is the optional unit of a numeric goal, null when blank.
 * - Instants are epoch milliseconds UTC.
 * - Schema v17: [status] is a `GoalStatus.id`, [description] and [plan] are null rather than blank, and [startDate] and
 *   [targetDate] are `yyyy-MM-dd` or null. They belong to an outcome; any other goal keeps their defaults.
 *
 * Tasks link to a goal through `tasks.goal_id`; there is no foreign key (P-17), and [GoalDao] never deletes tasks.
 */
@Entity(tableName = "goals")
data class GoalEntity(
    @PrimaryKey val id: String,
    val name: String,
    val kind: String,
    @ColumnInfo(name = "target_hundredths") val targetHundredths: Long,
    @ColumnInfo(name = "current_hundredths") val currentHundredths: Long,
    val unit: String?,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
    @ColumnInfo(defaultValue = "active") val status: String = GoalStatus.ACTIVE.id,
    val description: String? = null,
    val plan: String? = null,
    @ColumnInfo(name = "start_date") val startDate: String? = null,
    @ColumnInfo(name = "target_date") val targetDate: String? = null,
)

/** A goal row with its link counts: tasks linked to it and how many of them are completed. */
data class GoalWithCounts(
    @Embedded val goal: GoalEntity,
    @ColumnInfo(name = "linked_count") val linkedCount: Int,
    @ColumnInfo(name = "completed_count") val completedCount: Int,
)

/**
 * The goal row with its counts. Every task row is distinct (its primary key) and links to at most one goal, so the
 * completed count is the number of distinct completed linked tasks; each stored occurrence of a repeat is its own row.
 */
private const val GOAL_WITH_COUNTS =
    """
    SELECT goals.*,
        (SELECT COUNT(*) FROM tasks WHERE tasks.goal_id = goals.id) AS linked_count,
        (SELECT COUNT(*) FROM tasks WHERE tasks.goal_id = goals.id AND tasks.completed_at IS NOT NULL) AS completed_count
    FROM goals
    """

/** Focused statements on `goals`. Updates write only when something changes and return the rows changed (0 or 1). */
@Dao
interface GoalDao {
    /** Never replaces: a duplicate id throws. */
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(goal: GoalEntity)

    @Query("SELECT * FROM goals WHERE id = :id")
    suspend fun findById(id: String): GoalEntity?

    @Query("SELECT EXISTS (SELECT 1 FROM goals WHERE id = :id)")
    suspend fun exists(id: String): Boolean

    /** Every goal, oldest first (then by id), with its counts. */
    @Query("$GOAL_WITH_COUNTS ORDER BY goals.created_at, goals.id")
    suspend fun findAllWithCounts(): List<GoalWithCounts>

    @Query("$GOAL_WITH_COUNTS WHERE goals.id = :id")
    suspend fun findWithCounts(id: String): GoalWithCounts?

    @Query(
        """
        UPDATE goals SET name = :name, kind = :kind, target_hundredths = :target, current_hundredths = :current,
            unit = :unit, status = :status, description = :description, plan = :plan, start_date = :startDate,
            target_date = :targetDate, updated_at = :updatedAt
        WHERE id = :id AND (name IS NOT :name OR kind IS NOT :kind OR target_hundredths IS NOT :target
            OR current_hundredths IS NOT :current OR unit IS NOT :unit OR status IS NOT :status
            OR description IS NOT :description OR plan IS NOT :plan OR start_date IS NOT :startDate
            OR target_date IS NOT :targetDate)
        """,
    )
    suspend fun update(
        id: String, name: String, kind: String, target: Long, current: Long, unit: String?, status: String, description: String?,
        plan: String?, startDate: String?, targetDate: String?, updatedAt: Long,
    ): Int

    /** Sets the status of an outcome; a goal of another kind has none to set. */
    @Query("UPDATE goals SET status = :status, updated_at = :updatedAt WHERE id = :id AND kind = 'outcome' AND status IS NOT :status")
    suspend fun updateStatus(id: String, status: String, updatedAt: Long): Int

    @Query("DELETE FROM goals WHERE id = :id")
    suspend fun deleteById(id: String): Int
}

/** The stored goal; an unknown kind, status or date can only come from an out-of-band edit and fails loudly. */
internal fun GoalEntity.toGoal(): Goal = Goal(
    id = GoalId(id),
    name = name,
    kind = GoalKind.fromId(kind) ?: throw IllegalStateException("Goal $id has unknown kind '$kind'"),
    target = GoalAmount(targetHundredths),
    current = GoalAmount(currentHundredths),
    unit = unit,
    createdAt = Instant.fromEpochMilliseconds(createdAt),
    updatedAt = Instant.fromEpochMilliseconds(updatedAt),
    status = GoalStatus.fromId(status) ?: throw IllegalStateException("Goal $id has unknown status '$status'"),
    description = description,
    plan = plan,
    startDate = startDate?.let(LocalDate::parse),
    targetDate = targetDate?.let(LocalDate::parse),
)

internal fun GoalWithCounts.toSummary(): GoalSummary = GoalSummary(goal.toGoal(), linkedCount, completedCount)
