package app.dayflow.data

import androidx.room.deferredTransaction
import androidx.room.useReaderConnection
import androidx.sqlite.SQLiteException
import app.dayflow.sync.SyncEntity
import app.dayflow.task.Category
import app.dayflow.task.CategoryColor
import app.dayflow.task.CategoryIcon
import app.dayflow.task.CategoryId
import app.dayflow.task.CategoryNameValidation
import app.dayflow.task.CategoryUsage
import app.dayflow.task.CategoryWriteResult
import app.dayflow.task.DeleteCategoryResult
import app.dayflow.task.EditContext
import app.dayflow.task.Keyed
import app.dayflow.task.MergeOutcome
import app.dayflow.task.SortKeys
import app.dayflow.task.categoryFrom
import app.dayflow.task.categoryNameKey
import app.dayflow.task.mergeCategoryEdit
import app.dayflow.task.validateCategoryName
import kotlin.time.Clock
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/**
 * The production [CategoryOperations] on the `categories` table (V2 section 3). Every write runs in one immediate write
 * transaction that reads what it checks first, so a duplicate name or a stale position cannot slip in between. The
 * unique index on `name_key` is the backstop: a violation that still reaches it (another connection) is reported as
 * [CategoryWriteResult.NameDuplicate].
 *
 * There are no foreign keys (P-17): [deleteCategory] reassigns every reference in the same transaction (the open draft
 * and its baseline included), and task
 * writes check that their category exists ([TaskRepository], [ListRepository]).
 *
 * A move between equal sort keys that changes more rows than [TransactionBudget] allows is one `edit` group.
 */
class CategoryRepository internal constructor(
    private val database: DayflowDatabase,
    private val clock: Clock,
    epoch: DataEpochCounter = DataEpochCounter(),
    private val budget: TransactionBudget = TransactionBudget(),
) : CategoryOperations {
    private val writer = PlannerWriter(database, epoch)
    private val dao = database.categoryDao()
    private val syncDao = database.syncDao()

    override fun observeCategories(): Flow<List<Category>> =
        database.invalidationTracker.createFlow("categories")
            .map { read { dao.findAll().mapIndexed { position, row -> row.toCategory(position) } } }
            .distinctUntilChanged()

    override suspend fun getCategory(id: CategoryId): Category? = read { readCategory(id.value) }

    override suspend fun createCategory(
        id: CategoryId,
        name: String,
        icon: CategoryIcon,
        color: CategoryColor,
    ): CategoryWriteResult {
        val valid = when (val result = validateCategoryName(name)) {
            CategoryNameValidation.Blank -> return CategoryWriteResult.NameBlank
            is CategoryNameValidation.TooLong -> return CategoryWriteResult.NameTooLong(result.codePoints, result.maxCodePoints)
            is CategoryNameValidation.Valid -> result
        }
        return writeCatchingDuplicate(valid.name) {
            readCategory(id.value)?.let { return@writeCatchingDuplicate CategoryWriteResult.Unchanged(it) }
            dao.findByNameKey(valid.key)?.let { return@writeCatchingDuplicate CategoryWriteResult.NameDuplicate(it.name) }
            val now = clock.nowForStorage().toStorage()
            val all = dao.findAll()
            val row = CategoryEntity(
                id = id.value,
                name = valid.name,
                nameKey = valid.key,
                icon = icon.key,
                sortKey = SortKeys.between(all.lastOrNull()?.sortKey, null),
                createdAt = now,
                updatedAt = now,
                color = color.key,
            )
            dao.insert(row)
            CategoryWriteResult.Saved(row.toCategory(position = all.size))
        }
    }

    /**
     * One immediate transaction (AC3.2): the epoch check, the existence and duplicate checks (excluding itself), then one
     * guarded statement for name, icon and color. A null [color] keeps the stored key, an unknown one included (AC3.10);
     * a null [icon] keeps the stored icon key the same way (repair R1 M1).
     */
    override suspend fun updateCategory(
        id: CategoryId,
        name: String,
        icon: CategoryIcon?,
        color: CategoryColor?,
        edit: EditContext<Category>?,
    ): CategoryWriteResult {
        val valid = when (val result = validateCategoryName(name)) {
            CategoryNameValidation.Blank -> return CategoryWriteResult.NameBlank
            is CategoryNameValidation.TooLong -> return CategoryWriteResult.NameTooLong(result.codePoints, result.maxCodePoints)
            is CategoryNameValidation.Valid -> result
        }
        return writeCatchingDuplicate(valid.name) {
            val stored = readCategory(id.value) ?: return@writeCatchingDuplicate CategoryWriteResult.NotFound
            val edited = if (edit == null) {
                categoryFrom(stored, valid.name, icon, color)
            } else {
                val mine = categoryFrom(edit.baseline, valid.name, icon, color)
                when (val merge = mergeCategoryEdit(edit, mine, stored)) {
                    is MergeOutcome.Merged -> merge.value
                    is MergeOutcome.Conflicts ->
                        return@writeCatchingDuplicate CategoryWriteResult.Conflicts(merge.units, mine, stored)
                }
            }
            val nameKey = categoryNameKey(edited.name)
            val other = dao.findByNameKey(nameKey)
            if (other != null && other.id != id.value) {
                return@writeCatchingDuplicate CategoryWriteResult.NameDuplicate(other.name)
            }
            val changed = dao.updateCategory(
                id = id.value,
                name = edited.name,
                nameKey = nameKey,
                icon = edited.iconKey,
                color = edited.colorKey,
                updatedAt = clock.nowForStorage().toStorage(),
            )
            val after = checkNotNull(readCategory(id.value))
            if (changed > 0) CategoryWriteResult.Saved(after) else CategoryWriteResult.Unchanged(after)
        }
    }

    /** The name-only write (no icon or color statement), so an unknown stored icon or color key stays as stored. */
    override suspend fun renameCategory(id: CategoryId, name: String): CategoryWriteResult {
        val valid = when (val result = validateCategoryName(name)) {
            CategoryNameValidation.Blank -> return CategoryWriteResult.NameBlank
            is CategoryNameValidation.TooLong -> return CategoryWriteResult.NameTooLong(result.codePoints, result.maxCodePoints)
            is CategoryNameValidation.Valid -> result
        }
        return writeCatchingDuplicate(valid.name) {
            val stored = dao.find(id.value) ?: return@writeCatchingDuplicate CategoryWriteResult.NotFound
            val other = dao.findByNameKey(valid.key)
            if (other != null && other.id != stored.id) {
                return@writeCatchingDuplicate CategoryWriteResult.NameDuplicate(other.name)
            }
            val changed = dao.updateName(id.value, valid.name, valid.key, clock.nowForStorage().toStorage())
            val after = checkNotNull(readCategory(id.value))
            if (changed > 0) CategoryWriteResult.Saved(after) else CategoryWriteResult.Unchanged(after)
        }
    }

    override suspend fun moveCategory(id: CategoryId, toIndex: Int): CategoryWriteResult = write {
        val all = dao.findAll()
        require(toIndex in all.indices) { "Category index $toIndex is outside 0 until ${all.size}" }
        val from = all.indexOfFirst { it.id == id.value }
        if (from < 0) return@write CategoryWriteResult.NotFound
        if (from == toIndex) return@write CategoryWriteResult.Unchanged(all[from].toCategory(from))
        val now = clock.nowForStorage().toStorage()
        val keys = SortKeys.move(all.map { Keyed(it.id, it.sortKey) }, from, toIndex)
        budget.groupIfOver(this, WireChanges().add(SyncEntity.CATEGORY, keys.keys), "reorder") {
            put("categoryId", id.value)
            put("toIndex", toIndex)
        }
        keys.forEach { (row, key) -> dao.updateSortKey(row, key, now) }
        CategoryWriteResult.Saved(checkNotNull(readCategory(id.value)))
    }

    override suspend fun categoryUsage(id: CategoryId): CategoryUsage? = read {
        if (dao.exists(id.value)) usage(id.value) else null
    }

    override fun observeCategoryUsage(id: CategoryId): Flow<CategoryUsage?> =
        database.invalidationTracker.createFlow(*USAGE_TABLES)
            .map { categoryUsage(id) }
            .distinctUntilChanged()

    override suspend fun deleteCategory(
        id: CategoryId,
        confirmed: CategoryUsage,
        replacement: CategoryId?,
    ): DeleteCategoryResult = write {
        val all = dao.findAll()
        if (all.none { it.id == id.value }) return@write DeleteCategoryResult.NotFound
        if (all.size == 1) return@write DeleteCategoryResult.LastCategory
        val usage = usage(id.value)
        // F001: the user confirmed [confirmed]; anything else moving with the delete needs a new confirmation.
        if (usage != confirmed) return@write DeleteCategoryResult.ImpactChanged(usage)
        if (usage.isUsed && replacement == null) return@write DeleteCategoryResult.ReplacementRequired(usage)
        if (replacement != null && (replacement == id || all.none { it.id == replacement.value })) {
            return@write DeleteCategoryResult.ReplacementInvalid
        }
        group(
            WriteIntent(GroupKind.DELETE, "category_delete") {
                put("categoryId", id.value)
                put("replacementId", replacement?.value)
                // The server accepts no category delete without a live replacement (C6). The user did not choose this one,
                // so it has its own name: tasks another device still adds to the deleted category go there.
                if (replacement == null) put("fallbackId", all.first { it.id != id.value }.id)
            },
        )
        if (replacement != null) {
            dao.reassignTasks(id.value, replacement.value)
            dao.reassignSeries(id.value, replacement.value)
            dao.reassignDraftCategory(id.value, replacement.value)
            dao.reassignDraftInitialCategory(id.value, replacement.value)
            reassignBaselineCategory(id.value, replacement.value)
        }
        dao.deleteCollapsed(id.value)
        dao.delete(id.value)
        DeleteCategoryResult.CategoryDeleted(if (replacement != null) usage else CategoryUsage.NONE, replacement)
    }

    /**
     * Moves the category an open editor started from, like the task's own, so the delete never looks like someone else's
     * edit of the task (P-79). SQL cannot parse the JSON (no JSON1 on API 26); text that is not an object stays as it is.
     */
    private suspend fun reassignBaselineCategory(from: String, to: String) {
        val stored = syncDao.findBaselineFields() ?: return
        val fields = try {
            Json.parseToJsonElement(stored) as? JsonObject ?: return
        } catch (e: SerializationException) {
            return
        }
        if ((fields[BASELINE_CATEGORY] as? JsonPrimitive)?.contentOrNull != from) return
        syncDao.updateBaselineFields(JsonObject(fields + (BASELINE_CATEGORY to JsonPrimitive(to))).toString())
    }

    /** What refers to [id], read inside the caller's transaction; [USAGE_TABLES] lists the tables it reads. */
    private suspend fun usage(id: String): CategoryUsage = CategoryUsage(
        tasks = dao.countTasks(id),
        completedTasks = dao.countCompletedTasks(id),
        series = dao.countSeries(id),
        drafts = dao.countDrafts(id),
    )

    /** The stored category with its visible position, read inside the caller's transaction; null when it is gone. */
    private suspend fun readCategory(id: String): Category? = dao.find(id)?.toCategory(dao.rank(id))

    /** [write], mapping a unique-index violation on the name to [CategoryWriteResult.NameDuplicate] of [name]. */
    private suspend fun writeCatchingDuplicate(
        name: String,
        block: suspend WriteScope.() -> CategoryWriteResult,
    ): CategoryWriteResult = try {
        write(block)
    } catch (e: SQLiteException) {
        if (e.message?.contains("categories.name_key") == true) CategoryWriteResult.NameDuplicate(name) else throw e
    }

    private suspend fun <R> read(block: suspend () -> R): R =
        database.useReaderConnection { connection -> connection.deferredTransaction { block() } }

    private suspend fun <R> write(block: suspend WriteScope.() -> R): R = writer.write(block = block)
}

/** The tables [CategoryRepository.observeCategoryUsage] watches: every table usage counts, plus the catalog. */
private val USAGE_TABLES = arrayOf("tasks", "task_series", "editor_draft", "categories")

/**
 * The stored row as the catalog lists it at [position] (its rank); an unknown icon key renders as the default icon, and
 * both keys are kept as stored ([Category.iconKey], [Category.colorKey]; [Category.color] renders an unknown color as Plum).
 */
internal fun CategoryEntity.toCategory(position: Int): Category = Category(
    id = CategoryId(id),
    name = name,
    icon = CategoryIcon.fromKey(icon),
    position = position,
    colorKey = color,
    iconKey = icon,
)
