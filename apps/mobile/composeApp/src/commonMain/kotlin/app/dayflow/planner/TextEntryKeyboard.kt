package app.dayflow.planner

import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType

/**
 * The keyboard options of a natural-language text field (V2.1 keyboard capitalization, AC3.1): the platform keyboard's
 * own sentence capitalization ([KeyboardCapitalization.Sentences]), so it starts each sentence with a capital letter in
 * the active input language and the user can still type lowercase. Nothing transforms the entered or stored text.
 *
 * [imeAction] and [keyboardType] keep the field's existing configuration (unspecified, Next or Done; the unspecified, that
 * is text, keyboard the fields had). Every other option keeps its Compose default. Search, numeric, date, unit and
 * read-only fields do not use it.
 */
internal fun sentenceKeyboard(
    imeAction: ImeAction = ImeAction.Unspecified,
    keyboardType: KeyboardType = KeyboardType.Unspecified,
): KeyboardOptions = KeyboardOptions(
    capitalization = KeyboardCapitalization.Sentences,
    keyboardType = keyboardType,
    imeAction = imeAction,
)
