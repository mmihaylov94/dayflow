package app.dayflow.planner

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// The editor's recurrence controls in the prototype's shape (task-flow-prototype.html `.choice` and `.days`, F001 FU4):
// equal-width, fully rounded pills with a 1 dp outline; the selected one is filled with the primary colour and has
// on-primary text and no check icon. Colours are theme roles, so light and dark both follow the scheme.

/** The visible pill height of a single-choice option (prototype `min-height: 38px`); the touch target stays 48 dp. */
private val ChoicePillHeight = 38.dp

/** The visible pill height of a weekday (prototype `min-height: 40px`); the touch target stays 48 dp. */
private val DayPillHeight = 40.dp

private val TouchHeight = 48.dp

/** Gaps between pills: 5 dp between options, 3 dp between weekdays (prototype `.choice` and `.days`). */
private val ChoiceGap = 5.dp
private val DayGap = 3.dp

/** Horizontal room a weekday label needs inside its pill, each side. */
private val DayLabelPadding = 4.dp

/** Horizontal room an option label needs inside its pill, each side (the [Pill] default). */
private val ChoiceLabelPadding = 8.dp

private val ChoiceLabel = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Medium)
private val DayLabel = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium)

/**
 * Equal-width single-choice pills (Repeat: None, Daily, Weekly; Weekly schedule: Once per week, Choose days), one
 * selectable group: each pill is a radio-style selectable item with its label as its name and its selected state, and a
 * 48 dp touch target. They share one row when every label's longest word fits its pill at the current font scale (R5);
 * otherwise they take fewer columns, down to one per row, keeping equal widths ([choiceColumns]). A label may still
 * wrap between words inside its pill, but a word is never broken.
 */
@Composable
internal fun <T> ChoicePillRow(
    options: List<T>,
    label: (T) -> String,
    isSelected: (T) -> Boolean,
    enabled: Boolean,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val longestWord = options
        .flatMap { label(it).split(' ').filter(String::isNotEmpty) }
        .maxOfOrNull { measurer.measure(it, ChoiceLabel).size.width } ?: 0
    BoxWithConstraints(modifier.fillMaxWidth().selectableGroup()) {
        val needed = with(density) { longestWord.toDp() } + ChoiceLabelPadding * 2
        val columns = choiceColumns(options.size, maxWidth, needed)
        Column(verticalArrangement = Arrangement.spacedBy(ChoiceGap)) {
            options.chunked(columns).forEach { rowOptions ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(ChoiceGap),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    rowOptions.forEach { option ->
                        val selected = isSelected(option)
                        Pill(
                            text = label(option),
                            selected = selected,
                            enabled = enabled,
                            pillHeight = ChoicePillHeight,
                            style = ChoiceLabel,
                            horizontalPadding = ChoiceLabelPadding,
                            interaction = { source ->
                                selectable(
                                    selected = selected,
                                    enabled = enabled,
                                    role = Role.RadioButton,
                                    interactionSource = source,
                                    indication = null,
                                    onClick = { onSelect(option) },
                                )
                            },
                        )
                    }
                    // Keeps a shorter last row's pills as wide as the full rows above.
                    repeat(columns - rowOptions.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

/**
 * How many equal-width option pills fit in a row of [width] with 5 dp gaps when each needs [needed] (its longest word and
 * padding): all [count] if they fit, else the most that do, down to one per row (also when even one does not fit).
 */
internal fun choiceColumns(count: Int, width: Dp, needed: Dp): Int =
    (count downTo 2).firstOrNull { columns -> (width - ChoiceGap * (columns - 1)) / columns >= needed } ?: 1

/**
 * The seven weekday pills, Monday first: each a toggleable item (role Checkbox) named by its full weekday name from
 * [names], with its on/off state, a 48 dp touch target and its short name as the label. All seven share one row with
 * 3 dp gaps when every label fits its equal-width pill (411 dp at the default font); otherwise, for example at 360 dp
 * and 200% text, they wrap into rows of four (then three, two or one), keeping equal widths, so no label is cut.
 * [firstModifier] goes on Monday (the WEEKDAYS focus target).
 */
@Composable
internal fun WeekdayPillRows(
    days: List<kotlinx.datetime.DayOfWeek>,
    names: WeekdayNames,
    isSelected: (kotlinx.datetime.DayOfWeek) -> Boolean,
    enabled: Boolean,
    onToggle: (kotlinx.datetime.DayOfWeek) -> Unit,
    modifier: Modifier = Modifier,
    firstModifier: Modifier = Modifier,
) {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val widest = days.maxOf { measurer.measure(names.short(it), DayLabel).size.width }
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val columns = weekdayColumns(days.size, maxWidth, with(density) { widest.toDp() } + DayLabelPadding * 2)
        Column(verticalArrangement = Arrangement.spacedBy(DayGap)) {
            days.chunked(columns).forEach { rowDays ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(DayGap)) {
                    rowDays.forEach { day ->
                        val selected = isSelected(day)
                        Pill(
                            text = names.short(day),
                            selected = selected,
                            enabled = enabled,
                            pillHeight = DayPillHeight,
                            style = DayLabel,
                            horizontalPadding = DayLabelPadding,
                            modifier = (if (day == days.first()) firstModifier else Modifier)
                                .semantics { contentDescription = names.full(day) },
                            interaction = { source ->
                                toggleable(
                                    value = selected,
                                    enabled = enabled,
                                    role = Role.Checkbox,
                                    interactionSource = source,
                                    indication = null,
                                    onValueChange = { onToggle(day) },
                                )
                            },
                        )
                    }
                    // Keeps a shorter last row's pills as wide as the full rows above.
                    repeat(columns - rowDays.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

/**
 * How many equal-width weekday pills fit in a row of [width] with 3 dp gaps when each needs [needed]: all [count] if they
 * fit, else four, three, two or one, the first that fits (one when even that does not, and the label then wraps).
 */
internal fun weekdayColumns(count: Int, width: Dp, needed: Dp): Int =
    listOf(count, 4, 3, 2).firstOrNull { columns -> (width - DayGap * (columns - 1)) / columns >= needed } ?: 1

/**
 * A pill in a [RowScope]: weight 1, a [TouchHeight] touch target from [interaction] (which also carries the semantics),
 * and inside it the visible fully rounded pill at least [pillHeight] high. The ripple is drawn on the visible pill.
 */
@Composable
private fun RowScope.Pill(
    text: String,
    selected: Boolean,
    enabled: Boolean,
    pillHeight: Dp,
    style: TextStyle,
    interaction: Modifier.(MutableInteractionSource) -> Modifier,
    modifier: Modifier = Modifier,
    horizontalPadding: Dp = ChoiceLabelPadding,
) {
    val scheme = MaterialTheme.colorScheme
    val source = remember { MutableInteractionSource() }
    val alpha = if (enabled) 1f else 0.38f
    val container = if (selected) scheme.primary else scheme.surface
    val content = if (selected) scheme.onPrimary else scheme.onSurface
    val border = if (selected) scheme.primary else scheme.outline
    Box(
        modifier = modifier
            .weight(1f)
            .heightIn(min = TouchHeight)
            .interaction(source),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = pillHeight)
                .clip(CircleShape)
                .background(container.copy(alpha = if (selected) alpha else container.alpha))
                .border(1.dp, border.copy(alpha = alpha), CircleShape)
                .indication(source, ripple())
                .padding(horizontal = horizontalPadding, vertical = 4.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = text,
                style = style,
                color = content.copy(alpha = alpha),
                textAlign = TextAlign.Center,
            )
        }
    }
}
