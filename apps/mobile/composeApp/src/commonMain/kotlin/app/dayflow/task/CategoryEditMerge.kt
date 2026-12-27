package app.dayflow.task

/**
 * Merges a category editor opened on [edit]'s category with the category as [stored] now: the name, the icon and the
 * color. [mine] holds the editor's values, with the keys it opened with where nothing was picked.
 */
fun mergeCategoryEdit(edit: EditContext<Category>, mine: Category, stored: Category): MergeOutcome<Category> {
    val merger = UnitMerger(edit.resolutions)
    val base = edit.baseline
    val name = merger.pick(UnitRef(EditUnit.NAME), base.name, mine.name, stored.name) { it }
    val icon = merger.pick(UnitRef(EditUnit.ICON), base.iconKey, mine.iconKey, stored.iconKey) { it }
    val color = merger.pick(UnitRef(EditUnit.COLOR), base.colorKey, mine.colorKey, stored.colorKey) { it }
    return if (merger.conflicts.isEmpty()) {
        MergeOutcome.Merged(stored.copy(name = name, icon = CategoryIcon.fromKey(icon), iconKey = icon, colorKey = color))
    } else {
        MergeOutcome.Conflicts(merger.conflicts)
    }
}

/** [base] with what the editor holds; a null [icon] or [color] is one the user did not pick. */
fun categoryFrom(base: Category, name: String, icon: CategoryIcon?, color: CategoryColor?): Category = base.copy(
    name = name,
    icon = icon ?: base.icon,
    iconKey = icon?.key ?: base.iconKey,
    colorKey = color?.key ?: base.colorKey,
)
