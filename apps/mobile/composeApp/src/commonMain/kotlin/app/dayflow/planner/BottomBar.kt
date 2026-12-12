package app.dayflow.planner

import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.vector.ImageVector
import app.dayflow.theme.LocalDayflowColors

/**
 * The bottom bar of Weekly, Backlog and the Profile page (AC-TF9): a Material 3 navigation bar on the Iris surface with
 * three enabled items in the order Backlog, Weekly, Profile, each with a Damson selected indicator and no badge. A tap
 * calls [onSelectTab]. With [weeklyReturnsToCurrentWeek] (the active Weekly tab on another week, AC-TF49) the Weekly
 * item is named "Weekly, return to current week"; its visible label stays "Weekly".
 */
@Composable
internal fun PlannerBottomBar(
    selected: PlannerTab,
    onSelectTab: (PlannerTab) -> Unit,
    weeklyReturnsToCurrentWeek: Boolean = false,
) {
    val colors = LocalDayflowColors.current
    val itemColors = NavigationBarItemDefaults.colors(
        selectedIconColor = colors.onHeader,
        selectedTextColor = MaterialTheme.colorScheme.onSurface,
        indicatorColor = colors.header,
        unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
        unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
        PlannerTab.entries.forEach { tab ->
            NavigationBarItem(
                selected = selected == tab,
                onClick = { onSelectTab(tab) },
                icon = { Icon(tab.icon, contentDescription = null) },
                label = { Text(tab.label) },
                colors = itemColors,
                modifier = if (tab == PlannerTab.Week && weeklyReturnsToCurrentWeek) {
                    Modifier.semantics { contentDescription = PlannerText.WEEKLY_RETURN_TO_CURRENT }
                } else {
                    Modifier
                },
            )
        }
    }
}

private val PlannerTab.label: String
    get() = when (this) {
        PlannerTab.Inbox -> PlannerText.INBOX
        PlannerTab.Week -> PlannerText.WEEKLY
        PlannerTab.Profile -> PlannerText.PROFILE
    }

private val PlannerTab.icon: ImageVector
    get() = when (this) {
        PlannerTab.Inbox -> PlannerIcons.Inbox
        PlannerTab.Week -> PlannerIcons.Weekly
        PlannerTab.Profile -> PlannerIcons.Profile
    }
