package app.dayflow.planner

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.dayflow.task.CategoryColor
import app.dayflow.task.CategoryIcon
import app.dayflow.task.CategoryPaint
import app.dayflow.task.Hsv
import app.dayflow.task.hsvToRgb
import app.dayflow.task.paint
import app.dayflow.task.rgbToHsv
import app.dayflow.theme.CategoryGlyph
import app.dayflow.theme.categorySwatch
import app.dayflow.theme.isDayflowDark
import app.dayflow.theme.swatchCheckColor
import kotlin.math.roundToInt

private const val PRESETS_PER_ROW = 5
private const val MAX_HUE = 359f
private val AreaCorner = 12.dp

/** The share of [length] before [position], from 0 to 1, also for a finger that left the control. */
private fun shareOf(position: Float, length: Int): Double = if (length <= 0) 0.0 else (position.toDouble() / length).coerceIn(0.0, 1.0)

/** The color at [position] of the color area of [size]: stronger to the right, brighter to the top, the hue of [place]. */
internal fun colorInArea(place: Hsv, position: Offset, size: IntSize): Hsv =
    place.copy(saturation = shareOf(position.x, size.width), value = 1 - shareOf(position.y, size.height))

/** The hue at [x] of a hue bar of [width]. */
internal fun hueInBar(x: Float, width: Int): Double = shareOf(x, width) * MAX_HUE

/**
 * "Choose a color" (D-220): the selected color with its name and [icon] in it, the ten colors of [CategoryPaint.PRESETS], and a
 * color area with a hue bar and an optional code for any other color. Everything works on the [picker] in the ViewModel, which
 * only Apply takes over into the editor. A color outside the ten, or an unknown one, marks none of them.
 *
 * The dialog has one scrolling column. Cancel and Apply stay in place under it, and in a low window scroll with it. A drag that
 * starts on the area or the bar belongs to them from its first touch, so it never scrolls the dialog.
 */
@Composable
internal fun CategoryColorDialog(picker: CategoryPicker.Colors, icon: CategoryIcon, actions: CategoryPickerActions) {
    val dark = isDayflowDark()
    val paint = picker.chosen ?: CategoryPaint.DEFAULT
    val swatch = categorySwatch(paint, dark)
    val place = picker.mixed ?: remember(swatch) { rgbToHsv(swatch.toArgb() and 0xFFFFFF) }
    CategoryPickerDialog(
        title = CategoryText.CHOOSE_COLOR,
        onDismiss = actions::dismissPicker,
        modifier = Modifier.widthIn(max = 420.dp).testTag(PlannerTestTags.CATEGORY_COLOR_DIALOG),
    ) {
        val holdsButtons = maxHeight >= 240.dp + 40.dp * LocalDensity.current.fontScale
        Column {
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .weight(1f, fill = false)
                    .testTag(PlannerTestTags.CATEGORY_COLOR_SCROLL)
                    .verticalScroll(rememberScrollState())
                    .padding(start = 24.dp, end = 24.dp, top = 20.dp, bottom = 8.dp),
            ) {
                PickerTitle(CategoryText.CHOOSE_COLOR)
                SelectedColor(picker.chosen, paint, swatch, icon)
                Presets(picker.chosen, dark, actions::chooseColor)
                Text(
                    CategoryText.MIX_COLOR,
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.semantics { heading() },
                )
                ColorArea(place, swatch, actions::mixColor)
                HueBar(place, actions::mixColor)
                CodeField(picker, CategoryPaint.Custom(swatch.toArgb() and 0xFFFFFF).key) { actions.typeColorCode(it, place.hue) }
                if (!holdsButtons) PickerButtons(actions, Modifier.fillMaxWidth())
            }
            if (holdsButtons) PickerButtons(actions, Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 4.dp, bottom = 16.dp))
        }
    }
}

/** The color Apply would store: a large swatch, its name, and the category's icon as it will look. */
@Composable
private fun SelectedColor(chosen: CategoryPaint?, paint: CategoryPaint, swatch: Color, icon: CategoryIcon) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag(PlannerTestTags.CATEGORY_COLOR_PREVIEW)
            .semantics(mergeDescendants = true) { categoryColorKey = paint.key },
    ) {
        Box(Modifier.size(44.dp).background(swatch, CircleShape).border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape))
        Column(Modifier.weight(1f)) {
            Text(
                CategoryText.SELECTED_COLOR,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(CategoryText.shownColorName(chosen), style = MaterialTheme.typography.titleMedium)
        }
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.size(44.dp).background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(12.dp)),
        ) { CategoryGlyph(icon, paint) }
    }
}

/** The ten colors as one radio group in two rows: each a 48 dp cell with its name, a check and a ring when selected. */
@Composable
private fun Presets(chosen: CategoryPaint?, dark: Boolean, onChoose: (CategoryColor) -> Unit) {
    Column(Modifier.fillMaxWidth().selectableGroup(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        CategoryPaint.PRESETS.chunked(PRESETS_PER_ROW).forEach { row ->
            Row(Modifier.fillMaxWidth()) {
                row.forEach { color ->
                    Preset(color, categorySwatch(color.paint, dark), isSelected = chosen == color.paint, Modifier.weight(1f)) { onChoose(color) }
                }
            }
        }
    }
}

@Composable
private fun Preset(color: CategoryColor, swatch: Color, isSelected: Boolean, modifier: Modifier, onChoose: () -> Unit) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .testTag(PlannerTestTags.categoryColorSwatch(color.key))
            .selectable(selected = isSelected, role = Role.RadioButton, onClick = onChoose)
            .semantics { contentDescription = CategoryText.colorName(color) },
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(40.dp)
                .then(if (isSelected) Modifier.border(2.dp, MaterialTheme.colorScheme.onSurface, CircleShape) else Modifier),
        ) {
            Box(Modifier.size(32.dp).background(swatch, CircleShape), contentAlignment = Alignment.Center) {
                if (isSelected) Icon(PlannerIcons.Check, contentDescription = null, tint = swatchCheckColor(swatch), modifier = Modifier.size(20.dp))
            }
        }
    }
}

/**
 * Saturation from left to right and brightness from bottom to top, for the hue of [place]. To TalkBack and the keyboard it is two
 * sliders, side by side on the area.
 */
@Composable
private fun ColorArea(place: Hsv, swatch: Color, onMix: (Hsv) -> Unit) {
    val outline = MaterialTheme.colorScheme.outlineVariant
    val current by rememberUpdatedState(place)
    val mix by rememberUpdatedState(onMix)
    val hue = Color(0xFF000000.toInt() or hsvToRgb(Hsv(place.hue, 1.0, 1.0)))
    Row(
        Modifier
            .fillMaxWidth()
            .height(132.dp)
            .testTag(PlannerTestTags.CATEGORY_COLOR_AREA)
            .drawBehind {
                val corner = CornerRadius(AreaCorner.toPx())
                drawRoundRect(hue, cornerRadius = corner)
                drawRoundRect(Brush.horizontalGradient(listOf(Color.White, Color.White.copy(alpha = 0f))), cornerRadius = corner)
                drawRoundRect(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0f), Color.Black)), cornerRadius = corner)
                drawRoundRect(outline, cornerRadius = corner, style = Stroke(1.dp.toPx()))
                drawThumb(Offset(size.width * place.saturation.toFloat(), size.height * (1 - place.value.toFloat())), swatch)
            }
            .onEachTouch { position, size -> mix(colorInArea(current, position, size)) },
    ) {
        val half = Modifier.weight(1f).fillMaxHeight()
        ColorSlider(CategoryText.COLOR_STRENGTH, place.saturation.toFloat() * 100, 0f..100f, 10f, percent(place.saturation), half) {
            onMix(place.copy(saturation = it / 100.0))
        }
        ColorSlider(CategoryText.BRIGHTNESS, place.value.toFloat() * 100, 0f..100f, 10f, percent(place.value), half) {
            onMix(place.copy(value = it / 100.0))
        }
    }
}

private fun percent(share: Double) = "${(share * 100).roundToInt()}%"

/** Every hue from red around to red. */
private val Rainbow = (0..360 step 60).map { Color(0xFF000000.toInt() or hsvToRgb(Hsv(it.toDouble(), 1.0, 1.0))) }

@Composable
private fun HueBar(place: Hsv, onMix: (Hsv) -> Unit) {
    val current by rememberUpdatedState(place)
    val mix by rememberUpdatedState(onMix)
    val hue = Color(0xFF000000.toInt() or hsvToRgb(Hsv(place.hue, 1.0, 1.0)))
    ColorSlider(
        label = CategoryText.HUE,
        value = place.hue.toFloat(),
        range = 0f..MAX_HUE,
        largeStep = 15f,
        spoken = CategoryText.hue(place.hue),
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp)
            .drawBehind {
                val track = Size(size.width, 18.dp.toPx())
                drawRoundRect(
                    Brush.horizontalGradient(Rainbow),
                    topLeft = Offset(0f, (size.height - track.height) / 2),
                    size = track,
                    cornerRadius = CornerRadius(track.height / 2),
                )
                drawThumb(Offset(size.width * (place.hue.toFloat() / MAX_HUE).coerceAtMost(1f), size.height / 2), hue)
            }
            .onEachTouch { position, size -> mix(current.copy(hue = hueInBar(position.x, size.width))) },
    ) { onMix(place.copy(hue = it.toDouble())) }
}

/** The place of the color: a white ring with a dark edge, which shows on every color. */
private fun DrawScope.drawThumb(center: Offset, fill: Color) {
    drawCircle(Color.Black.copy(alpha = 0.55f), radius = 14.dp.toPx(), center = center)
    drawCircle(Color.White, radius = 13.dp.toPx(), center = center)
    drawCircle(fill, radius = 10.dp.toPx(), center = center)
}

/** Reports every place of the finger from its first touch on, and takes the whole gesture, so nothing around it scrolls. */
@Composable
private fun Modifier.onEachTouch(onTouch: (Offset, IntSize) -> Unit): Modifier {
    val report by rememberUpdatedState(onTouch)
    return pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown()
            down.consume()
            report(down.position, size)
            drag(down.id) { change ->
                change.consume()
                report(change.position, size)
            }
        }
    }
}

/**
 * One adjustable value for TalkBack, a switch and the keyboard, without a look of its own but the focus ring. The ring shows only
 * while keys are in use: a dialog opened with a finger gives its first slider the focus too. TalkBack moves it by a twentieth of
 * [range]; the arrow keys by one, Page up and Page down by [largeStep], Home and End to its ends. [spoken] is what is read out.
 * The value it already has is no change, so a named color keeps its name.
 */
@Composable
private fun ColorSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    largeStep: Float,
    spoken: String,
    modifier: Modifier,
    onChange: (Float) -> Unit,
) {
    val interactions = remember { MutableInteractionSource() }
    val isFocused by interactions.collectIsFocusedAsState()
    val hasRing = isFocused && LocalInputModeManager.current.inputMode == InputMode.Keyboard
    fun changeTo(target: Float): Boolean {
        val next = target.coerceIn(range)
        if (next == value) return false
        onChange(next)
        return true
    }
    val ring = RoundedCornerShape(AreaCorner)
    Box(
        modifier
            .then(if (hasRing) Modifier.border(2.dp, Color.Black, ring).border(4.dp, Color.White, ring) else Modifier)
            .semantics {
                contentDescription = label
                stateDescription = spoken
                progressBarRangeInfo = ProgressBarRangeInfo(value.coerceIn(range), range)
                setProgress { changeTo(it) }
            }
            .onKeyEvent { event ->
                val target = event.sliderTarget(value, range, largeStep)
                if (target != null) changeTo(target)
                target != null
            }
            .focusable(interactionSource = interactions),
    )
}

private fun KeyEvent.sliderTarget(value: Float, range: ClosedFloatingPointRange<Float>, largeStep: Float): Float? {
    if (type != KeyEventType.KeyDown) return null
    return when (key) {
        Key.DirectionRight, Key.DirectionUp -> value + 1
        Key.DirectionLeft, Key.DirectionDown -> value - 1
        Key.PageUp -> value + largeStep
        Key.PageDown -> value - largeStep
        Key.MoveHome -> range.start
        Key.MoveEnd -> range.endInclusive
        else -> null
    }
}

/** "Color code (optional)", empty while a named color is selected; [shownCode] then is only a hint. */
@Composable
private fun CodeField(picker: CategoryPicker.Colors, shownCode: String, onType: (String) -> Unit) {
    val focusManager = LocalFocusManager.current
    val focus = remember { FocusRequester() }
    LaunchedEffect(picker.isCodeInvalid) { if (picker.isCodeInvalid) focus.requestFocus() }
    OutlinedTextField(
        value = picker.code,
        onValueChange = onType,
        label = { Text(CategoryText.COLOR_CODE) },
        placeholder = { Text(shownCode) },
        singleLine = true,
        isError = picker.isCodeInvalid,
        supportingText = if (picker.isCodeInvalid) {
            { Text(CategoryText.COLOR_CODE_ERROR, Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
        } else {
            null
        },
        keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.Characters,
            autoCorrectEnabled = false,
            keyboardType = KeyboardType.Ascii,
            imeAction = ImeAction.Done,
        ),
        keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
        modifier = Modifier.fillMaxWidth().focusRequester(focus).testTag(PlannerTestTags.CATEGORY_COLOR_CODE),
    )
}
