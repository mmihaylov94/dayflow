package app.dayflow.planner

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.dayflow.task.Category
import app.dayflow.task.CategoryId
import app.dayflow.theme.CategoryGlyph

/**
 * The Add task button's category chooser: one button per catalog category in [categories] (position order), each with
 * its icon and name; [onChoose] gets the chosen id. Dismissing it by scrim, swipe or Back calls [onDismiss]; the list
 * scrolls so every category stays reachable in landscape at large text sizes. [title] heads the sheet ("Choose a category"; Lists' "Schedule as task" passes its own). Stateless;
 * whether it shows is part of the screen state.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CategoryChooserSheet(
    categories: List<Category>,
    onChoose: (CategoryId) -> Unit,
    onDismiss: () -> Unit,
    title: String = PlannerText.CHOOSE_CATEGORY,
    message: String? = null,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        // Opens fully, with no half-open stop, so every category shows at once where it fits.
        sheetState = rememberBottomSheetState(
            initialValue = SheetValue.Hidden,
            enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
        ),
    ) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp).semantics { heading() },
            )
            // Why the sheet asks again (Lists: "This category no longer exists.", plan section 6), spoken politely.
            if (message != null) {
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                        .semantics { liveRegion = androidx.compose.ui.semantics.LiveRegionMode.Polite },
                )
            }
            categories.sortedBy { it.position }.forEach { category ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .clickable(role = Role.Button) { onChoose(category.id) }
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // The category icon in its colour (AC3.4); decorative, the name is read.
                    CategoryGlyph(
                        icon = category.icon,
                        color = category.color,
                        modifier = Modifier.semantics { categoryColorKey = category.color.key },
                    )
                    Text(
                        text = category.name,
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.padding(start = 8.dp),
                    )
                }
            }
        }
    }
}
