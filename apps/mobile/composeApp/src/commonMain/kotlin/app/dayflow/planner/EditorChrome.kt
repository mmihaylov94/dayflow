package app.dayflow.planner

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.dayflow.theme.LocalDayflowColors

/** The editors' and the compact screens' content width (the form, the top bar and the action row share it). */
private val MaxContentWidth = 640.dp

/**
 * Below this height between the status bar and the keyboard (or navigation bar), a form is short (T-09): its top bar
 * scrolls with it and its action row loses its vertical padding. It is the pinned layout's budget at default text size:
 * top bar 48 dp + action row 72 dp (12 + 48 + 12) + the task editor's Title group 100 dp (label 20, gap 4, field 56,
 * supporting text 4 + 16). It scales with larger text (R2-1), so 200% text turns short below 440 dp.
 */
private val ShortFormHeight = 220.dp

/**
 * Whether a form in a window of [windowHeight] is short now: the task editor and the account pages. Read through
 * derivedStateOf so the keyboard animation recomposes only when this flips.
 */
@Composable
internal fun rememberIsShort(windowHeight: Dp): State<Boolean> {
    val density = LocalDensity.current
    val safeInsets = WindowInsets.safeDrawing
    return remember(windowHeight, density, safeInsets) {
        derivedStateOf {
            val insetsPx = safeInsets.getTop(density) + safeInsets.getBottom(density)
            val threshold = ShortFormHeight * density.fontScale.coerceAtLeast(1f)
            windowHeight - with(density) { insetsPx.toDp() } < threshold
        }
    }
}

/** Keeps a header-coloured strip behind the status bar while a short form's top bar scrolls away. */
@Composable
internal fun StatusBarStrip() = Box(
    Modifier
        .fillMaxWidth()
        .background(LocalDayflowColors.current.header)
        .windowInsetsTopHeight(WindowInsets.safeDrawing),
)

/** The alpha of a disabled header action, as Material's disabled content. */
private const val DisabledActionAlpha = 0.38f

/**
 * The compact top bar of the editors and the Backlog, review, history and backup screens: a full-width plum header with
 * Back and the screen title (a heading) on one line at the start of the content width, and an optional [trailing]
 * action at its end (the editors' [TopBarDeleteAction]; post-v2 smoke fixes AC6.1). Without [trailing] it looks exactly
 * as before. At least 48 dp high below [insets], growing with large text. Pinned, it draws behind the status bar; in a
 * short editor it scrolls with the form below a separate status-bar strip. Back is disabled while a save or delete runs.
 */
@Composable
internal fun CompactTopBar(
    title: String,
    enabled: Boolean,
    onBack: () -> Unit,
    insets: WindowInsets,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    val colors = LocalDayflowColors.current
    Surface(color = colors.header, contentColor = colors.onHeader) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(insets)
                .wrapContentWidth()
                .widthIn(max = MaxContentWidth)
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack, enabled = enabled) {
                Icon(PlannerIcons.ArrowBack, contentDescription = PlannerText.BACK)
            }
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 4.dp, end = if (trailing == null) 12.dp else 4.dp)
                    .semantics { heading() },
            )
            trailing?.invoke(this)
        }
    }
}

/**
 * The editors' header delete (post-v2 smoke fixes AC6.2, prototype "Editor delete"): a 48 dp trash at the top right of
 * [CompactTopBar], drawn in the header's light red ([app.dayflow.theme.DayflowColors.headerDelete], at least 6:1 on the
 * plum header in light and dark) and dimmed while [enabled] is false (a save or delete runs). Spoken as
 * [contentDescription] ("Delete task", "Delete goal"); tagged [PlannerTestTags.EDITOR_DELETE].
 */
@Composable
internal fun TopBarDeleteAction(contentDescription: String, enabled: Boolean, onClick: () -> Unit) {
    val tint = LocalDayflowColors.current.headerDelete
    IconButton(
        onClick = onClick,
        enabled = enabled,
        colors = IconButtonDefaults.iconButtonColors(
            contentColor = tint,
            disabledContentColor = tint.copy(alpha = DisabledActionAlpha),
        ),
        modifier = Modifier.size(48.dp).testTag(PlannerTestTags.EDITOR_DELETE),
    ) {
        Icon(PlannerIcons.Delete, contentDescription = contentDescription)
    }
}

/**
 * The pinned action row of the full-screen editors: an outlined [cancelLabel] and a primary-filled [saveLabel] sharing
 * the content width after 16 dp gutters and an 8 dp gap, above the navigation bar or the open keyboard (whichever is
 * taller). Its vertical padding drops from 12 to 0 dp in a short editor ([isCompact]), keeping the 48 dp buttons. Both
 * are disabled while [enabled] is false (a save or delete runs); the caller passes its busy label then (the task
 * editor's "Saving…"). [saveModifier] is added to Save (the goal editor moves focus there after a failed save).
 */
@Composable
internal fun EditorActions(
    saveLabel: String,
    enabled: Boolean,
    isCompact: Boolean,
    onCancel: () -> Unit,
    onSave: () -> Unit,
    cancelLabel: String = PlannerText.CANCEL,
    saveModifier: Modifier = Modifier,
) {
    val insets = WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)
    Surface(color = MaterialTheme.colorScheme.surface) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(insets)
                .wrapContentWidth()
                .widthIn(max = MaxContentWidth)
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = if (isCompact) 0.dp else 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // The default outlined border uses the divider role; the control outline keeps the boundary visible.
            OutlinedButton(
                onClick = onCancel,
                enabled = enabled,
                border = BorderStroke(
                    width = 1.dp,
                    color = if (enabled) {
                        MaterialTheme.colorScheme.outline
                    } else {
                        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)
                    },
                ),
                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
            ) { Text(cancelLabel, textAlign = TextAlign.Center) }
            Button(
                onClick = onSave,
                enabled = enabled,
                modifier = Modifier.weight(1f).heightIn(min = 48.dp).then(saveModifier),
            ) { Text(saveLabel, textAlign = TextAlign.Center) }
        }
    }
}
