package app.dayflow.planner

import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import app.dayflow.theme.LocalDayflowColors

/**
 * The bottom bar of Weekly and Inbox only (plan 003 section 4, AC-78): a Material 3 navigation bar on the Iris surface
 * with three fixed items. Inbox on the left (no badge), Weekly in the middle, both with a Damson selected indicator, and
 * on the right an item that is disabled visually and semantically, named "Unavailable", with no action.
 */
@Composable
internal fun PlannerBottomBar(selected: PlannerTab, onSelectTab: (PlannerTab) -> Unit) {
    val colors = LocalDayflowColors.current
    val itemColors = NavigationBarItemDefaults.colors(
        selectedIconColor = colors.onHeader,
        selectedTextColor = MaterialTheme.colorScheme.onSurface,
        indicatorColor = colors.header,
        unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
        unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
        NavigationBarItem(
            selected = selected == PlannerTab.Inbox,
            onClick = { onSelectTab(PlannerTab.Inbox) },
            icon = { Icon(PlannerIcons.Inbox, contentDescription = null) },
            label = { Text(PlannerText.INBOX) },
            colors = itemColors,
        )
        NavigationBarItem(
            selected = selected == PlannerTab.Week,
            onClick = { onSelectTab(PlannerTab.Week) },
            icon = { Icon(PlannerIcons.Weekly, contentDescription = null) },
            label = { Text(PlannerText.WEEKLY) },
            colors = itemColors,
        )
        // No destination: disabled, so a click does nothing and it is announced as unavailable.
        NavigationBarItem(
            selected = false,
            onClick = {},
            enabled = false,
            icon = { Icon(PlannerIcons.Unavailable, contentDescription = PlannerText.UNAVAILABLE) },
            colors = itemColors,
        )
    }
}
