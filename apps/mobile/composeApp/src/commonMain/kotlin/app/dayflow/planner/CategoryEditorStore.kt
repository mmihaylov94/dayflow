package app.dayflow.planner

import app.dayflow.task.Category
import app.dayflow.task.CategoryIcon
import app.dayflow.task.CategoryId
import app.dayflow.task.CategoryPaint
import app.dayflow.task.Hsv
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The open category editor as text for the saved state of the screen, so what was typed and picked outlives the process. Open
 * questions and a running save are not part of it: Save asks and writes again.
 */
internal fun storeCategoryEditor(editor: CategoryEditorState): String = Json.encodeToString(
    StoredCategoryEditor(
        id = editor.id?.value,
        name = editor.name,
        icon = editor.icon?.key,
        color = editor.color?.key,
        initialName = editor.initialName,
        initialIcon = editor.initialIconKey,
        initialColor = editor.initialColorKey,
        baseline = editor.baseline?.let { StoredCategory(it.id.value, it.name, it.iconKey, it.position, it.colorKey) },
        icons = (editor.picker as? CategoryPicker.Icons)?.let { StoredIconPicker(it.chosen?.key, it.query) },
        colors = (editor.picker as? CategoryPicker.Colors)?.let {
            StoredColorPicker(it.chosen?.key, it.mixed?.hue, it.mixed?.saturation, it.mixed?.value, it.code, it.isCodeInvalid)
        },
    ),
)

/** The editor [storeCategoryEditor] stored as [text], or null when it cannot be read. */
internal fun readCategoryEditor(text: String): CategoryEditorState? {
    val stored = try {
        Json.decodeFromString<StoredCategoryEditor>(text)
    } catch (e: IllegalArgumentException) {
        return null
    }
    return CategoryEditorState(
        id = stored.id?.let(::CategoryId),
        name = stored.name,
        icon = stored.icon?.let(CategoryIcon::knownOrNull),
        color = stored.color?.let(CategoryPaint::knownOrNull),
        initialName = stored.initialName,
        initialIconKey = stored.initialIcon,
        initialColorKey = stored.initialColor,
        baseline = stored.baseline?.let {
            Category(CategoryId(it.id), it.name, CategoryIcon.knownOrNull(it.icon) ?: CategoryIcon.DEFAULT, it.position, it.color, it.icon)
        },
        picker = stored.icons?.let { CategoryPicker.Icons(it.chosen?.let(CategoryIcon::knownOrNull), it.query) }
            ?: stored.colors?.let {
                CategoryPicker.Colors(
                    chosen = it.chosen?.let(CategoryPaint::knownOrNull),
                    mixed = if (it.hue != null && it.saturation != null && it.value != null) Hsv(it.hue, it.saturation, it.value) else null,
                    code = it.code,
                    isCodeInvalid = it.isCodeInvalid,
                )
            },
    )
}

@Serializable
private class StoredCategoryEditor(
    val id: String?,
    val name: String,
    val icon: String?,
    val color: String?,
    val initialName: String,
    val initialIcon: String,
    val initialColor: String,
    val baseline: StoredCategory?,
    val icons: StoredIconPicker?,
    val colors: StoredColorPicker?,
)

@Serializable
private class StoredCategory(val id: String, val name: String, val icon: String, val position: Int, val color: String)

@Serializable
private class StoredIconPicker(val chosen: String?, val query: String)

@Serializable
private class StoredColorPicker(
    val chosen: String?,
    val hue: Double?,
    val saturation: Double?,
    val value: Double?,
    val code: String,
    val isCodeInvalid: Boolean,
)
