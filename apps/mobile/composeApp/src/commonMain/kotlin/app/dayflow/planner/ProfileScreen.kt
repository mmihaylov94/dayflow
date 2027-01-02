package app.dayflow.planner

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.dayflow.PlatformBackHandler
import app.dayflow.theme.LocalDayflowColors

private val CardShape = RoundedCornerShape(16.dp)
private val RowShape = RoundedCornerShape(12.dp)

/** Who is signed in, for the header. [name]: null for an account without one. [email]: null until it has loaded. */
class ProfileAccount(val name: String?, val email: String?, val onOpen: () -> Unit, val onLogOut: () -> Unit) {
    /** What stands for the account at the top. */
    val title: String get() = name ?: email ?: PlannerText.YOUR_ACCOUNT

    /** Null while nothing is known to take them from. */
    val initials: String? get() = (name ?: email)?.let(::initialsOf)?.ifEmpty { null }

    val spoken: String get() = listOfNotNull(title, email.takeIf { name != null }, PlannerText.MENU_PROFILE_SETTINGS).joinToString()
}

/** The first character of the first and of the last word of [name], as capitals. */
internal fun initialsOf(name: String): String {
    val words = name.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    return listOfNotNull(words.firstOrNull(), words.lastOrNull().takeIf { words.size > 1 }).joinToString("") { firstCharacterOf(it).uppercase() }
}

private fun firstCharacterOf(word: String): String =
    word.take(if (word.length > 1 && word[0].isHighSurrogate() && word[1].isLowSurrogate()) 2 else 1)

/**
 * The Profile tab (AC8, prototype `profile()`): the compact plum top bar with Back and "Profile", then the header with the
 * initials, the name and the email of [account], which opens Profile settings, then [attention], then compact rounded outlined
 * rows with leading icons, and Log out at the bottom. The bottom bar shows Profile selected; there is no Add button. The toolbar
 * arrow and system Back call [onBack] (to the last of Weekly and Inbox). Stateless. What cannot be used is not there:
 * without [account], as in an app without accounts, neither are the header, Profile settings and Log out, and without
 * [onOpenBackup] there is no Backup and restore.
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
    account: ProfileAccount? = null,
    attention: @Composable ColumnScope.() -> Unit = {},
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
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    account?.let { ProfileHeader(it) }
                    attention()
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        MenuRow(PlannerText.MENU_LISTS, icon = PlannerIcons.Lists, onClick = onOpenLists)
                        MenuRow(PlannerText.MENU_HISTORY, icon = PlannerIcons.History, onClick = onOpenHistory)
                        MenuRow(PlannerText.MENU_REVIEW, icon = PlannerIcons.Review, onClick = onOpenReview)
                        MenuRow(PlannerText.MENU_GOALS, icon = PlannerIcons.Goals, onClick = onOpenGoals)
                        MenuRow(PlannerText.MENU_CATEGORIES, icon = PlannerIcons.Categories, onClick = onOpenCategories)
                        if (onOpenBackup != null) MenuRow(PlannerText.MENU_BACKUP, icon = PlannerIcons.Backup, onClick = onOpenBackup)
                        if (account != null) MenuRow(PlannerText.MENU_PROFILE_SETTINGS, icon = PlannerIcons.Settings, onClick = account.onOpen)
                    }
                }
                if (account != null) {
                    Spacer(Modifier.height(14.dp))
                    Spacer(Modifier.weight(1f))
                    MenuRow(PlannerText.LOG_OUT, icon = PlannerIcons.LogOut, onClick = account.onLogOut)
                }
            }
        }
    }
}

/** The one account card: one button that opens Profile settings. */
@Composable
private fun ProfileHeader(account: ProfileAccount) {
    val colors = LocalDayflowColors.current
    val scheme = MaterialTheme.colorScheme
    Surface(
        onClick = account.onOpen,
        shape = CardShape,
        color = scheme.surfaceVariant,
        border = BorderStroke(1.dp, scheme.outlineVariant),
        modifier = Modifier.fillMaxWidth().testTag(PlannerTestTags.PROFILE_HEADER).clearAndSetSemantics {
            role = Role.Button
            contentDescription = account.spoken
            onClick { account.onOpen(); true }
        },
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier.size(AvatarSize).clip(CircleShape).background(colors.header),
                contentAlignment = Alignment.Center,
            ) {
                val initials = account.initials
                if (initials == null) {
                    Icon(PlannerIcons.Person, contentDescription = null, tint = colors.onHeader, modifier = Modifier.size(29.dp))
                } else {
                    // In dp, so that large text keeps it inside the circle.
                    val size = with(LocalDensity.current) { 20.dp.toSp() }
                    Text(initials, color = colors.onHeader, fontSize = size, lineHeight = size, fontWeight = FontWeight.SemiBold, maxLines = 1)
                }
            }
            Column(Modifier.weight(1f).padding(start = 16.dp, end = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (account.name == null) {
                    Text(account.title, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold), color = scheme.onSurface)
                } else {
                    Text(account.title, style = MaterialTheme.typography.titleLarge.copy(fontSize = 20.sp, fontWeight = FontWeight.Bold), color = scheme.onSurface)
                    account.email?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant) }
                }
            }
            Icon(PlannerIcons.ChevronRight, contentDescription = null, tint = scheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
        }
    }
}

private val AvatarSize = 52.dp

/**
 * One row of Profile and of Profile settings, at least 48 dp high: an optional leading [icon], the [text] with an optional
 * [detail] under it, and an optional [badge]. With [onClick] it is one button with a chevron; without it, it is only to be read.
 */
@Composable
internal fun MenuRow(
    text: String,
    onClick: (() -> Unit)?,
    icon: ImageVector? = null,
    detail: String? = null,
    badge: String? = null,
    isDanger: Boolean = false,
) {
    val scheme = MaterialTheme.colorScheme
    val content = if (isDanger) scheme.error else scheme.onSurface
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(RowShape)
            .background(scheme.surface)
            .border(1.dp, scheme.outline.copy(alpha = 0.45f), RowShape)
            // Either way read as one: the text, then the detail.
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier.semantics(mergeDescendants = true) {})
            .padding(horizontal = 13.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        icon?.let { Icon(it, contentDescription = null, tint = if (isDanger) scheme.error else scheme.primary, modifier = Modifier.size(20.dp)) }
        Column(Modifier.weight(1f).padding(start = if (icon == null) 0.dp else 12.dp, end = 8.dp)) {
            Text(text, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium), color = content)
            detail?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant) }
        }
        badge?.let {
            // The detail says the number with what it counts.
            Surface(shape = CircleShape, color = scheme.primary, contentColor = scheme.onPrimary, modifier = Modifier.clearAndSetSemantics {}) {
                Text(it, style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold), modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp))
            }
        }
        if (onClick != null) Icon(PlannerIcons.ChevronRight, contentDescription = null, tint = scheme.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp).size(20.dp))
    }
}
