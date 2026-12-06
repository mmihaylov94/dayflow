package app.dayflow.planner

import android.text.format.DateFormat
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext

/**
 * The system's 12/24-hour setting ([DateFormat.is24HourFormat]), which follows the locale until the user sets it. It is
 * not part of the configuration, so it is read on every composition; reading [LocalConfiguration] also recomposes this
 * when the locale changes.
 */
@Composable
actual fun rememberIs24HourFormat(): Boolean {
    LocalConfiguration.current
    return DateFormat.is24HourFormat(LocalContext.current)
}
