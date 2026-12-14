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
import app.dayflow.goals.GoalSummary
import kotlin.time.Instant

/**
 * Schema v13 (V2 section 4, P-44) row of the `goals` table. Primitives only.
 *
 * - [kind] is the stable `GoalKind.id` (`numeric`, `linked_tasks`), never the enum name or ordinal.
 * - [targetHundredths] and [currentHundredths] are amounts in hundredths ([GoalAmount]): 4.5 km is 450. The target is
 *   positive; the current value is the manual value of a numeric goal and is kept, unused, by a linked-tasks goal.
 * - [unit] is the optional unit of a numeric goal, null when blank.
 * - Instants are epoch milliseconds UTC.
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
            unit = :unit, updated_at = :updatedAt
        WHERE id = :id AND (name IS NOT :name OR kind IS NOT :kind OR target_hundredths IS NOT :target
            OR current_hundredths IS NOT :current OR unit IS NOT :unit)
        """,
    )
    suspend fun update(id: String, name: String, kind: String, target: Long, current: Long, unit: String?, updatedAt: Long): Int

    @Query("DELETE FROM goals WHERE id = :id")
    suspend fun deleteById(id: String): Int
}

/** The stored goal; an unknown kind can only come from an out-of-band edit and fails loudly. */
internal fun GoalEntity.toGoal(): Goal = Goal(
    id = GoalId(id),
    name = name,
    kind = GoalKind.fromId(kind) ?: throw IllegalStateException("Goal $id has unknown kind '$kind'"),
    target = GoalAmount(targetHundredths),
    current = GoalAmount(currentHundredths),
    unit = unit,
    createdAt = Instant.fromEpochMilliseconds(createdAt),
    updatedAt = Instant.fromEpochMilliseconds(updatedAt),
)

internal fun GoalWithCounts.toSummary(): GoalSummary = GoalSummary(goal.toGoal(), linkedCount, completedCount)
