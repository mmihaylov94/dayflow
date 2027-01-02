package app.dayflow.planner

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridLayoutInfo
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.dayflow.task.CategoryIcon
import app.dayflow.task.CategoryIconGroup
import app.dayflow.task.CategoryPaint
import app.dayflow.theme.CategoryGlyph
import kotlinx.coroutines.delay

private val IconCell = 48.dp
private val IconGap = 4.dp

/** So many icons before the chosen one in its group leave the group's heading in view beside it. */
private const val ICONS_UNDER_HEADING = 5

/** How long typing rests before the number of results is read out. */
private const val ANNOUNCE_AFTER_MILLIS = 500L

private val iconGroups: Map<CategoryIconGroup, List<CategoryIcon>> = CategoryIcon.entries.groupBy { it.group }

/**
 * "Choose an icon" (D-220): the selected icon in [paint], a search field, and the 96 icons under their twelve headings, or the
 * results while the field has words ([searchCategoryIcons]). Everything works on the [picker] in the ViewModel, which only Apply
 * takes over into the editor.
 *
 * Only the grid scrolls. The search field and the buttons stay in place; in a low window, as above the keyboard, the title and
 * the selected icon scroll with the grid, and in a very low one the buttons move beside the field.
 */
@Composable
internal fun CategoryIconDialog(picker: CategoryPicker.Icons, paint: CategoryPaint, actions: CategoryPickerActions) {
    val results = remember(picker.query) { searchCategoryIcons(picker.query) }
    CategoryPickerDialog(
        title = CategoryText.CHOOSE_ICON,
        onDismiss = actions::dismissPicker,
        modifier = Modifier.widthIn(max = 560.dp).testTag(PlannerTestTags.CATEGORY_ICON_DIALOG),
    ) {
        val fontScale = LocalDensity.current.fontScale
        val holdsHeading = maxHeight >= 300.dp + 120.dp * fontScale
        val hasButtonsBeside = maxHeight < 160.dp + 60.dp * fontScale && maxWidth >= 200.dp + 140.dp * fontScale
        val heading: @Composable () -> Unit = { IconHeading(picker.chosen, paint) }
        Column(Modifier.heightIn(max = 640.dp).fillMaxHeight().padding(vertical = if (holdsHeading) 16.dp else 8.dp)) {
            if (holdsHeading) Box(Modifier.padding(horizontal = 20.dp)) { heading() }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = if (holdsHeading) 12.dp else 0.dp, bottom = 4.dp),
            ) {
                IconSearchField(picker.query, actions::searchIcons, Modifier.weight(1f))
                if (hasButtonsBeside) PickerButtons(actions)
            }
            IconGrid(picker, results, paint, heading.takeUnless { holdsHeading }, actions::chooseIcon, Modifier.weight(1f))
            if (!hasButtonsBeside) PickerButtons(actions, Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 8.dp))
            ResultAnnouncement(picker.query, results)
        }
    }
}

@Composable
private fun IconHeading(chosen: CategoryIcon?, paint: CategoryPaint) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        PickerTitle(CategoryText.CHOOSE_ICON)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxWidth().testTag(PlannerTestTags.CATEGORY_ICON_PREVIEW).semantics(mergeDescendants = true) {
                categoryIconKey = (chosen ?: CategoryIcon.DEFAULT).key
                categoryColorKey = paint.key
            },
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.size(44.dp).background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(12.dp)),
            ) { CategoryGlyph(chosen ?: CategoryIcon.DEFAULT, paint, size = 28.dp) }
            Column(Modifier.weight(1f)) {
                Text(
                    CategoryText.SELECTED_ICON,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(CategoryText.shownIconName(chosen), style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}

/** The keyboard opens when the field is tapped, not with the dialog. */
@Composable
private fun IconSearchField(query: String, onQueryChange: (String) -> Unit, modifier: Modifier) {
    val keyboard = LocalSoftwareKeyboardController.current
    val colors = MaterialTheme.colorScheme
    val style = MaterialTheme.typography.bodyLarge
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier.heightIn(min = 48.dp).clip(CircleShape).background(colors.surfaceVariant).padding(start = 14.dp),
    ) {
        Icon(PlannerIcons.Search, contentDescription = null, tint = colors.onSurfaceVariant)
        @Suppress("DEPRECATION") // The String overload, as the planner's search bar uses.
        BasicTextField(
            value = query,
            onValueChange = onQueryChange,
            singleLine = true,
            textStyle = style.copy(color = colors.onSurface),
            cursorBrush = SolidColor(colors.primary),
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 48.dp)
                .testTag(PlannerTestTags.CATEGORY_ICON_SEARCH)
                .semantics { contentDescription = CategoryText.SEARCH_ICONS },
            decorationBox = { field ->
                Box(Modifier.heightIn(min = 48.dp).padding(horizontal = 10.dp), contentAlignment = Alignment.CenterStart) {
                    if (query.isEmpty()) {
                        Text(
                            CategoryText.SEARCH_ICONS,
                            style = style,
                            color = colors.onSurfaceVariant,
                            maxLines = 1,
                            modifier = Modifier.clearAndSetSemantics { },
                        )
                    }
                    field()
                }
            },
        )
        if (query.isNotEmpty()) {
            IconButton(onClick = { onQueryChange("") }, modifier = Modifier.size(48.dp)) {
                Icon(PlannerIcons.Close, contentDescription = PlannerText.CLEAR_SEARCH_TEXT)
            }
        }
    }
}

/**
 * The groups, opened at the chosen icon, or [results]. The keyboard never hides a chosen icon that was in view. Each keeps its
 * own place, so clearing the search returns to where the groups were; a new search starts at its best match. [heading] comes
 * first when the window has no room to hold it, and out of the way of the results.
 */
@Composable
private fun IconGrid(
    picker: CategoryPicker.Icons,
    results: List<CategoryIcon>?,
    paint: CategoryPaint,
    heading: (@Composable () -> Unit)?,
    onChoose: (CategoryIcon) -> Unit,
    modifier: Modifier,
) {
    val start = placeInGroups(picker.chosen) + if (heading == null) 0 else 1
    val groups = rememberLazyGridState(remember { start })
    KeepInView(groups, picker.chosen, start)
    val found = rememberSaveable(picker.query, saver = LazyGridState.Saver) { LazyGridState(if (heading == null) 0 else 1) }
    LazyVerticalGrid(
        columns = GridCells.Adaptive(IconCell),
        state = if (results == null) groups else found,
        horizontalArrangement = Arrangement.spacedBy(IconGap),
        verticalArrangement = Arrangement.spacedBy(IconGap),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 4.dp),
        modifier = modifier.fillMaxWidth().selectableGroup().testTag(PlannerTestTags.CATEGORY_ICON_GRID),
    ) {
        if (heading != null) wholeRow("heading") { heading() }
        fun cells(icons: List<CategoryIcon>) = items(icons, key = { it.key }, contentType = { "icon" }) { icon ->
            IconCell(icon, paint, isSelected = icon == picker.chosen) { onChoose(icon) }
        }
        when {
            results == null -> iconGroups.forEach { (group, icons) ->
                wholeRow(group.name) {
                    Text(
                        text = CategoryText.groupName(group),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp).semantics { heading() },
                    )
                }
                cells(icons)
            }
            results.isEmpty() -> wholeRow("none") { NoIcons() }
            else -> cells(results)
        }
    }
}

/** Scrolls [state] to [start] when the grid gets lower, as by the keyboard, and that cuts off [chosen], which was in view. */
@Composable
private fun KeepInView(state: LazyGridState, chosen: CategoryIcon?, start: Int) {
    val key by rememberUpdatedState(chosen?.key)
    val place by rememberUpdatedState(start)
    LaunchedEffect(state) {
        var before = state.layoutInfo
        snapshotFlow { state.layoutInfo }.collect { now ->
            val isLower = now.viewportSize.height < before.viewportSize.height
            if (isLower && before.shows(key) && !now.shows(key)) state.requestScrollToItem(place)
            before = now
        }
    }
}

/** Whether the whole item with [key] is in view. */
private fun LazyGridLayoutInfo.shows(key: String?): Boolean = visibleItemsInfo.any {
    it.key == key && it.offset.y >= viewportStartOffset && it.offset.y + it.size.height <= viewportEndOffset
}

private fun LazyGridScope.wholeRow(key: String, content: @Composable () -> Unit) =
    item(key = key, span = { GridItemSpan(maxLineSpan) }, contentType = "row") { content() }

/** The item to start at so that [chosen] shows: the heading of its group, or the icon itself further down a group. */
internal fun placeInGroups(chosen: CategoryIcon?): Int {
    if (chosen == null) return 0
    var index = 0
    for ((group, icons) in iconGroups) {
        if (group == chosen.group) {
            val place = icons.indexOf(chosen)
            return if (place < ICONS_UNDER_HEADING) index else index + 1 + place
        }
        index += 1 + icons.size
    }
    return 0
}

@Composable
private fun IconCell(icon: CategoryIcon, paint: CategoryPaint, isSelected: Boolean, onChoose: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(12.dp)
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .heightIn(min = IconCell)
            .clip(shape)
            .then(if (isSelected) Modifier.background(colors.surfaceVariant).border(2.dp, colors.onSurface, shape) else Modifier)
            .testTag(PlannerTestTags.categoryIconOption(icon.key))
            .selectable(selected = isSelected, role = Role.RadioButton, onClick = onChoose)
            .semantics { contentDescription = CategoryText.iconName(icon) },
    ) {
        CategoryGlyph(icon, paint)
        if (isSelected) {
            Icon(
                PlannerIcons.Check,
                contentDescription = null,
                tint = colors.surface,
                modifier = Modifier.align(Alignment.TopEnd).padding(4.dp).size(14.dp).background(colors.onSurface, CircleShape).padding(2.dp),
            )
        }
    }
}

@Composable
private fun NoIcons() {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
    ) {
        Text(CategoryText.NO_ICONS, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        Text(
            CategoryText.NO_ICONS_HELP,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

/** Reads the number of [results] out once typing rests, also when it is the number of the search before. */
@Composable
private fun ResultAnnouncement(query: String, results: List<CategoryIcon>?) {
    var announced by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(query) {
        announced = null
        if (results == null) return@LaunchedEffect
        delay(ANNOUNCE_AFTER_MILLIS)
        announced = CategoryText.iconCount(results.size)
    }
    PoliteAnnouncement(announced)
}
