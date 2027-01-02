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
import app.dayflow.account.SetupFailure
import app.dayflow.planner.PlannerIcons
import app.dayflow.planner.PoliteAnnouncement
import app.dayflow.sync.SyncStatus
import app.dayflow.sync.migration.SyncNotice
import app.dayflow.sync.restore.ui.RestoreText
import kotlinx.coroutines.delay

/**
 * The one thing about the account's data that Weekly and the Backlog show above their tasks, the most urgent first. [key] tells
 * one cause from another, and [text] is what a screen reader says of it. A connection that is missing is none of them.
 */
internal sealed class Attention(val key: String, val text: String) {
    /** This device's data is not in the account yet, which has a card instead of a banner. */
    class Failed(val failure: SetupFailure) : Attention("failed:$failure", "${FailureText.TITLE}. ${FailureText.reason(failure)}")
    data object Restoring : Attention("restoring", RestoreText.BANNER)
    data object Upgrade : Attention("upgrade", "Update Dayflow to keep your tasks up to date on all your devices. Your changes are saved on this device until then.")
    class Problem(notice: SyncNotice) : Attention("problem:${notice.id}", "${NoticeText.notice(notice).first}.")
    class Conflicts(count: Int) : Attention("conflicts:$count", if (count == 1) "One change needs your decision." else "$count changes need your decision.")
}

/** Null while there is nothing to do or to know. [conflicts] are the changes that wait for a decision. [data]: null in an app without it. */
internal fun attentionOf(accounts: AccountController, data: AccountDataViewModel?, conflicts: Int): Attention? {
    val status = accounts.overview?.status.takeIf { accounts.isBound }
    val failure = accounts.setupFailure
    val isBehind = status is SyncStatus.UpgradeRequired && !status.isNewer
    return when {
        // The Backup page says what the restore needs, an update too.
        data?.restoreState?.isActive == true -> Attention.Restoring
        isBehind -> Attention.Upgrade
        failure != null -> Attention.Failed(failure)
        else -> data?.openNotices?.firstOrNull { it.kind.isProblem }?.let(Attention::Problem) ?: if (conflicts > 0) Attention.Conflicts(conflicts) else null
    }
}

/** What counts as spoken, after [spoken] and now [attention]. Another try takes the update away for a moment, which makes it no news. */
internal fun spokenAfter(spoken: String?, attention: Attention?, isTrying: Boolean): String? =
    attention?.key ?: spoken.takeIf { isTrying && it == Attention.Upgrade.key }

/** One row in the list, so it scrolls away with it. [AttentionAnnouncement] speaks it. */
@Composable
internal fun AttentionBanner(attention: Attention, onOpenBackup: () -> Unit, onOpenConflicts: () -> Unit, onTryAgain: () -> Unit, canExport: Boolean) = when (attention) {
    is Attention.Failed -> FailureCard(attention.failure, onTryAgain, onOpenBackup.takeIf { canExport })
    Attention.Restoring -> Banner(PlannerIcons.Pending, attention.text, SEE_DETAILS, onOpenBackup)
    Attention.Upgrade -> Banner(PlannerIcons.ErrorOutline, attention.text, label = null) {}
    is Attention.Problem -> Banner(PlannerIcons.ErrorOutline, attention.text, SEE_DETAILS, onOpenBackup)
    is Attention.Conflicts -> Banner(PlannerIcons.ErrorOutline, attention.text, REVIEW, onOpenConflicts)
}

private const val SEE_DETAILS = "See details"
private const val REVIEW = "Review"

@Composable
private fun Banner(icon: ImageVector, text: String, label: String?, onAction: () -> Unit) {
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

/** Speaks [attention] once for each cause, on the screens that show it ([isShown]), wherever their list is scrolled to. */
@Composable
internal fun AttentionAnnouncement(attention: Attention?, isTrying: Boolean, isShown: Boolean) {
    var spoken by rememberSaveable { mutableStateOf<String?>(null) }
    var text by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(attention?.key, isTrying, isShown) {
        if (attention != null && !isShown) return@LaunchedEffect
        val isNew = attention != null && attention.key != spoken
        spoken = spokenAfter(spoken, attention, isTrying)
        if (isNew) text = attention?.text
    }
    LaunchedEffect(text) {
        if (text == null) return@LaunchedEffect
        delay(SPOKEN_MILLIS)
        text = null
    }
    if (isShown) PoliteAnnouncement(text)
}

/** Long enough for a screen reader to notice what is spoken. */
private const val SPOKEN_MILLIS = 1_500L
