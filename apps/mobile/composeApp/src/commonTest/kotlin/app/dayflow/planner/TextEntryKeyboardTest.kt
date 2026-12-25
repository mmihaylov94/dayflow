package app.dayflow.planner

import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The natural-language keyboard (V2.1 keyboard capitalization, AC3.1): sentence capitalization, the field's own IME
 * action and the text keyboard, nothing else changed (no auto-correct or other option overridden).
 */
class TextEntryKeyboardTest {

    @Test
    fun theDefaultIsSentencesWithTheUnspecifiedImeAction() {
        val options = sentenceKeyboard()
        assertEquals(KeyboardCapitalization.Sentences, options.capitalization)
        // As the multiline title and notes had (KeyboardOptions.Default): the platform picks the action.
        assertEquals(ImeAction.Unspecified, options.imeAction)
        // The fields' existing keyboard type (they set none).
        assertEquals(KeyboardType.Unspecified, options.keyboardType)
    }

    @Test
    fun theFieldsOptionsDifferFromTheOldOnesOnlyInCapitalization() {
        // The list item, list name and subtask fields had KeyboardOptions(imeAction = ...); the title and notes none.
        for (action in listOf(ImeAction.Done, ImeAction.Next)) {
            val before = androidx.compose.foundation.text.KeyboardOptions(imeAction = action)
            assertEquals(before.copy(capitalization = KeyboardCapitalization.Sentences), sentenceKeyboard(action))
        }
        assertEquals(
            androidx.compose.foundation.text.KeyboardOptions.Default.copy(capitalization = KeyboardCapitalization.Sentences),
            sentenceKeyboard(),
        )
    }

    @Test
    fun theImeActionIsKept() {
        for (action in listOf(ImeAction.Next, ImeAction.Done, ImeAction.Default)) {
            val options = sentenceKeyboard(action)
            assertEquals(action, options.imeAction)
            assertEquals(KeyboardCapitalization.Sentences, options.capitalization)
        }
    }

    @Test
    fun otherOptionsKeepTheComposeDefaults() {
        val defaults = androidx.compose.foundation.text.KeyboardOptions.Default
        val options = sentenceKeyboard(ImeAction.Done)
        assertEquals(defaults.autoCorrectEnabled, options.autoCorrectEnabled)
        assertEquals(defaults.copy(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done), options)
    }
}
