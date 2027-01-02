package app.dayflow.account.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/** Google's G in Google's own colors, an image of this app. It is never tinted. */
@Composable
internal expect fun googleMark(): Painter

/** The colors that Google allows for its button, in one theme. */
internal class GoogleButtonColors(val fill: Color, val stroke: Color, val text: Color) {
    companion object {
        val Light = GoogleButtonColors(Color(0xFFFFFFFF), Color(0xFF747775), Color(0xFF1F1F1F))
        val Dark = GoogleButtonColors(Color(0xFF131314), Color(0xFF8E918F), Color(0xFFE3E3E3))
    }
}

/** Of a button that cannot be used yet: its fill and content, and its outline. */
private const val FadedAlpha = 0.38f
private const val FadedStrokeAlpha = 0.12f

/**
 * "Continue with Google" (D-230). It is as large as the outlined button beside it and has Google's colors, whatever the app's
 * are. While a request runs ([isBusy]) it cannot be pressed and keeps them, because the page says what is going on; one that
 * cannot be used yet is faded.
 */
@Composable
internal fun GoogleButton(isEnabled: Boolean, isBusy: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = if (MaterialTheme.colorScheme.surface.luminance() < 0.5f) GoogleButtonColors.Dark else GoogleButtonColors.Light
    val isFaded = !isEnabled && !isBusy
    OutlinedButton(
        onClick = onClick,
        enabled = isEnabled && !isBusy,
        modifier = modifier,
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = colors.fill,
            contentColor = colors.text,
            disabledContainerColor = if (isFaded) colors.fill.copy(alpha = FadedAlpha) else colors.fill,
            disabledContentColor = colors.text,
        ),
        border = BorderStroke(1.dp, if (isFaded) colors.stroke.copy(alpha = FadedStrokeAlpha) else colors.stroke),
    ) {
        Row(
            Modifier.alpha(if (isFaded) FadedAlpha else 1f),
            horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // The text says the same, so a screen reader skips it.
            Image(googleMark(), contentDescription = null, modifier = Modifier.size(20.dp))
            Text(AccountText.CONTINUE_WITH_GOOGLE, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center)
        }
    }
}
