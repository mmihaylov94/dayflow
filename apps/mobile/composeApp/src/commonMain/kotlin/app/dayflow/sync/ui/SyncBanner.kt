package app.dayflow.sync.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import app.dayflow.account.AccountController
import app.dayflow.account.AccountStatus
import app.dayflow.account.ui.AccountText
import app.dayflow.planner.PlannerIcons
import app.dayflow.planner.PoliteAnnouncement
import kotlinx.coroutines.delay

/** Why nothing syncs, as the banner on Weekly and in the Backlog says it (V3-16). [action]: its button, which leads to Profile. */
internal enum class BannerCause(val text: String, val action: String? = null) {
    DELETED("This account is scheduled for deletion. Nothing syncs.", "See details"),
    ENDED("Your session has ended. Sign in again to sync.", AccountText.SIGN_IN_AGAIN),
    UPGRADE("Update Dayflow to sync. You can keep planning."),
    NEWER("This version can't sync yet. You can keep planning."),
    OFFLINE("Not connected. Your changes stay on this device and sync later."),
}

/**
 * The one banner that shows, the most lasting cause first; null for none. What only waits, a passing error and the conflicts
 * are on Profile alone, and so is everything about an account that this device's tasks do not belong to.
 */
internal val AccountController.bannerCause: BannerCause?
    get() = if (!isBound) null else when (uiState.status) {
        is AccountStatus.Deleted -> BannerCause.DELETED
        is AccountStatus.Ended -> BannerCause.ENDED
        else -> when (syncState) {
            SyncState.UPGRADE -> BannerCause.UPGRADE
            SyncState.NEWER -> BannerCause.NEWER
            SyncState.OFFLINE -> BannerCause.OFFLINE
            else -> null
        }
    }

/**
 * The cause that counts as spoken, after [spoken] and now [cause]. Another try to connect takes the banner away for a moment,
 * which must not make a screen reader say it again.
 */
internal fun spokenAfter(spoken: BannerCause?, cause: BannerCause?, state: SyncState?): BannerCause? =
    cause ?: spoken.takeIf { state == SyncState.SYNCING || state == SyncState.RESETTING }

internal val BannerCause.icon: ImageVector
    get() = when (this) {
        BannerCause.OFFLINE -> PlannerIcons.CloudOff
        BannerCause.ENDED, BannerCause.NEWER -> PlannerIcons.InfoOutline
        BannerCause.DELETED, BannerCause.UPGRADE -> PlannerIcons.ErrorOutline
    }

/** One row in the list, so it scrolls away with it. [BannerAnnouncement] speaks it. */
@Composable
internal fun SyncBanner(cause: BannerCause, onAction: () -> Unit) = Banner(cause.icon, cause.text, cause.action, onAction)

/** As [SyncBanner], for any other cause. */
@Composable
internal fun Banner(icon: ImageVector, text: String, label: String?, onAction: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = scheme.surfaceVariant,
        border = BorderStroke(1.dp, scheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        val style = MaterialTheme.typography.bodyMedium
        BannerRow(style.fontSize) {
            Icon(icon, contentDescription = null, tint = scheme.primary, modifier = Modifier.size(20.dp))
            Text(text, style = style, modifier = Modifier.padding(vertical = 10.dp))
            label?.let { TextButton(onAction, Modifier.heightIn(min = 48.dp), contentPadding = PaddingValues(horizontal = ACTION_INSET)) { Text(it) } }
        }
    }
}

private val ACTION_INSET = 12.dp

/**
 * The width of text that is still easy to read, in em, as in the prototype. It multiplies the scaled font size: large text
 * scales big sp values less than small ones, so 126.sp would stay 126 dp at 200% while the letters nearly double.
 */
private const val MIN_TEXT_EM = 9

/** The icon, the text and the action if there is one: beside the text while that leaves it enough room, else below it. */
@Composable
private fun BannerRow(fontSize: TextUnit, content: @Composable () -> Unit) =
    Layout(content, Modifier.fillMaxWidth().padding(start = 14.dp, end = 6.dp)) { parts, constraints ->
        val gap = 8.dp.roundToPx()
        val width = constraints.maxWidth
        val icon = parts[0].measure(Constraints())
        val start = icon.width + 10.dp.roundToPx()
        val button = parts.getOrNull(2)
        val beside = if (button == null) width - start - gap else width - start - gap - button.maxIntrinsicWidth(Constraints.Infinity)
        val isBelow = button != null && beside < MIN_TEXT_EM * fontSize.toPx()
        val text = parts[1].measure(Constraints(maxWidth = (if (isBelow) width - start - gap else beside).coerceAtLeast(0)))
        // Its label starts where the text does.
        val actionStart = if (isBelow) start - ACTION_INSET.roundToPx() else 0
        val action = button?.measure(Constraints(maxWidth = width - actionStart))
        val row = maxOf(48.dp.roundToPx(), text.height, if (isBelow) 0 else action?.height ?: 0)
        layout(width, if (isBelow) row + (action?.height ?: 0) else row) {
            icon.placeRelative(0, (row - icon.height) / 2)
            text.placeRelative(start, (row - text.height) / 2)
            if (isBelow) action?.placeRelative(actionStart, row) else action?.placeRelative(width - action.width, (row - action.height) / 2)
        }
    }

/** Speaks the banner once for each cause, on the screens that have one ([isShown]), wherever their list is scrolled to. */
@Composable
internal fun BannerAnnouncement(cause: BannerCause?, state: SyncState?, isShown: Boolean) {
    var spoken by rememberSaveable { mutableStateOf<BannerCause?>(null) }
    var text by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(cause, state, isShown) {
        if (cause != null && !isShown) return@LaunchedEffect
        val isNew = cause != null && cause != spoken
        spoken = spokenAfter(spoken, cause, state)
        if (isNew) text = cause?.text
    }
    LaunchedEffect(text) {
        if (text == null) return@LaunchedEffect
        delay(SPOKEN_MILLIS)
        text = null
    }
    if (isShown) PoliteAnnouncement(text)
}
