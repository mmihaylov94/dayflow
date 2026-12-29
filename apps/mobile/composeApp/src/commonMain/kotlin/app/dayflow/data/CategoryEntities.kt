package app.dayflow.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Schema v15 row of the `categories` table (v12, plus [color] in v14 and [sortKey] in v15): one user-managed category (V2 section 3).
 *
 * - [id] is the stable `CategoryId`: the six seeded categories keep their v1 ids, a created one gets a UUID.
 * - [name] is stored trimmed; [nameKey] is its `categoryNameKey` (trimmed, Unicode lowercase). The unique index
 *   `index_categories_name_key` backs the repository's case-insensitive duplicate check.
 * - [icon] is a `CategoryIcon.key` (96 since V2.1, among them the seeded `work`, `eco`, `fitness_center`, `event`,
 *   `shopping_cart`, `auto_awesome` and the default `label`). A restored unknown key is stored as is and renders as Label.
 * - [color] is a `CategoryColor.key` (32 since V2.1, among them the original `plum`, `blue`, `teal`, `green`, `amber`,
 *   `coral`, `violet`, `slate`), TEXT NOT NULL DEFAULT 'plum' so the 13 -> 14 auto-migration gives every existing category Plum. A restored unknown key is
 *   stored as is and renders as Plum. Every insert passes it explicitly (no Kotlin default).
 * - [sortKey] is the catalog order ([app.dayflow.task.SortKeys], ordered by key then id). A create or a move writes the
 *   one row it is about and a delete renumbers nothing; the visible position is the row's rank in that order.
 * - Instants are epoch milliseconds UTC.
 *
 * Tasks, series and drafts refer to [id] without a foreign key (P-17): the repository checks existence on every write
 * and a delete reassigns every reference in one transaction.
 */
@Entity(
    tableName = "categories",
    indices = [Index(value = ["name_key"], unique = true), Index("sort_key")],
)
data class CategoryEntity(
    @PrimaryKey val id: String,
    val name: String,
    @ColumnInfo(name = "name_key") val nameKey: String,
    val icon: String,
    @ColumnInfo(name = "sort_key") val sortKey: String,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
    @ColumnInfo(defaultValue = "'plum'") val color: String,
)

/**
 * Schema v12 row of the `collapsed_categories` table: the category [categoryId] is collapsed in Weekly, on every week
 * (V2 section 3). No row means expanded, so a new category and every upgraded install start expanded. Rows are inserted
 * only for an existing category and removed in the transaction that deletes it.
 */
@Entity(tableName = "collapsed_categories")
data class CollapsedCategoryEntity(
    @PrimaryKey @ColumnInfo(name = "category_id") val categoryId: String,
)

/**
 * Schema v12 row of the `app_preferences` table: one value stored as text by [key]. The only planner preference is
 * [PREFERENCE_SHOW_COMPLETED] (`true` or `false`); no row means its default. The table also holds device-local bookkeeping
 * under other keys, such as the restore marker and the synchronization runtime state.
 */
@Entity(tableName = "app_preferences")
data class AppPreferenceEntity(
    @PrimaryKey val key: String,
    val value: String,
)

/** The `app_preferences` key of the Show completed preference; no row means shown. */
internal const val PREFERENCE_SHOW_COMPLETED = "show_completed"
