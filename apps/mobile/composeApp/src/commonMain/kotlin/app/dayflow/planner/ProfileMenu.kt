package app.dayflow.planner

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * The Profile button at the top left of the Weekly and Inbox headers (outlined `account_circle`, named "Profile") with
 * its anchored menu (P-33). The menu lists exactly Lists, Completion history, Review unfinished tasks, Categories and
 * Profile settings, in that order and without counts. Categories and Profile settings are disabled entries with no
 * action; Review is always enabled (AC-80). Back or a tap outside calls [onDismiss].
 */
@Composable
internal fun ProfileMenuButton(
    isOpen: Boolean,
    onOpen: () -> Unit,
    onDismiss: () -> Unit,
    onOpenLists: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenReview: () -> Unit,
) {
    Box {
        IconButton(onClick = onOpen) {
            Icon(PlannerIcons.Profile, contentDescription = PlannerText.PROFILE)
        }
        DropdownMenu(expanded = isOpen, onDismissRequest = onDismiss) {
            ProfileMenuItem(PlannerText.MENU_LISTS, onClick = onOpenLists)
            ProfileMenuItem(PlannerText.MENU_HISTORY, onClick = onOpenHistory)
            ProfileMenuItem(PlannerText.MENU_REVIEW, onClick = onOpenReview)
            ProfileMenuItem(PlannerText.MENU_CATEGORIES, onClick = {}, enabled = false)
            ProfileMenuItem(PlannerText.MENU_PROFILE_SETTINGS, onClick = {}, enabled = false)
        }
    }
}

/** One menu entry, at least 48 dp high. */
@Composable
private fun ProfileMenuItem(text: String, onClick: () -> Unit, enabled: Boolean = true) {
    DropdownMenuItem(
        text = { Text(text) },
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.heightIn(min = 48.dp),
    )
}
