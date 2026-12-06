package app.dayflow.planner

import androidx.compose.runtime.Composable

/**
 * Whether the device uses the 24-hour clock, for the reminder's time picker. The only source of this setting in the app
 * (C-11); read each time the picker composes, so a change in the system settings applies the next time it opens.
 */
@Composable
expect fun rememberIs24HourFormat(): Boolean
