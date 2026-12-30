package app.dayflow.planner

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.dayflow.PlatformBackHandler
import app.dayflow.theme.LocalDayflowColors

private val CardShape = RoundedCornerShape(16.dp)
private val RowShape = RoundedCornerShape(12.dp)

/**
 * The Profile tab (AC-TF11, prototype `profile()`): the compact plum top bar with Back and "Profile", then a card with
 * the generic avatar and the local name "Dayflow user" (owner decision Q1; no account exists), then compact rounded
 * outlined rows with leading icons: Lists, Completion history, Review unfinished tasks, Goals (V2 section 4),
 * Categories (V2 section 3) and, when [onOpenBackup] is given, Backup and restore (v2 section 5) (enabled, with a
 * chevron), Profile settings (disabled visually and semantically, with no click action), and Log out at the bottom
 * (disabled). The bottom bar shows Profile selected; there is no Add button. The toolbar arrow and system Back call
 * [onBack] (to the last of Weekly and Inbox). Stateless; the app stays offline.
 * [accountCard] is the Dayflow account of V3-14, shown under the profile card; null in the everyday app. [onLogOut] enables
 * Log out while this device knows an account (V3-16); null, as always in the everyday app, leaves it disabled.
 */
@Composable
fun ProfileScreen(
    snackbarHostState: SnackbarHostState,
    backHandler: PlatformBackHandler,
    onBack: () -> Unit,
    onSelectTab: (PlannerTab) -> Unit,
    onOpenLists: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenReview: () -> Unit,
    onOpenGoals: () -> Unit,
    onOpenCategories: () -> Unit = {},
    onOpenBackup: (() -> Unit)? = null,
    accountCard: (@Composable () -> Unit)? = null,
    onLogOut: (() -> Unit)? = null,
) {
    ListScreen(
        title = PlannerText.PROFILE,
        snackbarHostState = snackbarHostState,
        backHandler = backHandler,
        onBack = onBack,
        bottomBar = { PlannerBottomBar(selected = PlannerTab.Profile, onSelectTab = onSelectTab) },
        panelShape = RectangleShape,
    ) {
        BoxWithConstraints {
            // At least the viewport's height, so Log out sits at the bottom; at large text the whole page scrolls.
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .heightIn(min = maxHeight)
                    .fillMaxWidth()
                    .wrapContentWidth()
                    .widthIn(max = ListMaxContentWidth)
                    .padding(horizontal = 16.dp, vertical = 16.dp),
            ) {
                ProfileCard(PlannerText.PROFILE_NAME_FALLBACK)
                // V3-14: only where the host supplies accounts (the dev channel).
                if (accountCard != null) {
                    Spacer(Modifier.height(14.dp))
                    accountCard()
                }
                Column(
                    modifier = Modifier.padding(top = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    ProfileRow(PlannerText.MENU_LISTS, PlannerIcons.Lists, onClick = onOpenLists)
                    ProfileRow(PlannerText.MENU_HISTORY, PlannerIcons.History, onClick = onOpenHistory)
                    ProfileRow(PlannerText.MENU_REVIEW, PlannerIcons.Review, onClick = onOpenReview)
                    ProfileRow(PlannerText.MENU_GOALS, PlannerIcons.Goals, onClick = onOpenGoals)
                    ProfileRow(PlannerText.MENU_CATEGORIES, PlannerIcons.Categories, onClick = onOpenCategories)
                    // v2 section 5: only when the host supplies backup support (the app does; tests may not).
                    if (onOpenBackup != null) {
                        ProfileRow(PlannerText.MENU_BACKUP, PlannerIcons.Backup, onClick = onOpenBackup)
                    }
                    ProfileRow(PlannerText.MENU_PROFILE_SETTINGS, PlannerIcons.Settings, onClick = null)
                }
                Spacer(Modifier.height(14.dp))
                Spacer(Modifier.weight(1f))
                ProfileRow(PlannerText.LOG_OUT, PlannerIcons.LogOut, onClick = onLogOut)
            }
        }
    }
}

/** The tinted top card: the generic avatar (decorative) and the display name, read as one node. */
@Composable
private fun ProfileCard(name: String) {
    val colors = LocalDayflowColors.current
    Surface(
        shape = CardShape,
        color = MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier.size(52.dp).clip(CircleShape).background(colors.header),
                contentAlignment = Alignment.Center,
            ) {
                Icon(PlannerIcons.Person, contentDescription = null, tint = colors.onHeader, modifier = Modifier.size(29.dp))
            }
            Text(
                text = name,
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                modifier = Modifier.weight(1f).padding(start = 16.dp),
            )
        }
    }
}

/**
 * One Profile row, at least 48 dp high: the leading [icon], the [text] and, when enabled, a trailing chevron. With
 * [onClick] it is one button; without it the row is dimmed and announced as disabled, and has no click action.
 */
@Composable
private fun ProfileRow(text: String, icon: ImageVector, onClick: (() -> Unit)?) {
    val enabled = onClick != null
    val scheme = MaterialTheme.colorScheme
    val content = if (enabled) scheme.onSurface else scheme.onSurface.copy(alpha = 0.5f)
    val iconTint = if (enabled) scheme.primary else content
    val target = if (onClick != null) {
        Modifier.clickable(role = Role.Button, onClick = onClick)
    } else {
        Modifier.semantics(mergeDescendants = true) {
            role = Role.Button
            disabled()
        }
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(RowShape)
            .background(if (enabled) scheme.surface else scheme.onSurface.copy(alpha = 0.04f))
            .border(1.dp, if (enabled) scheme.outline.copy(alpha = 0.45f) else scheme.outlineVariant, RowShape)
            .then(target)
            .padding(horizontal = 13.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(20.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
            color = content,
            modifier = Modifier.weight(1f).padding(start = 12.dp),
        )
        if (enabled) {
            Icon(
                PlannerIcons.ChevronRight,
                contentDescription = null,
                tint = scheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}
