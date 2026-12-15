package app.dayflow.backup

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The Android [PostRestoreNotice] (owner answer Q3): a flag in the SharedPreferences file `app.dayflow.backup.notice`,
 * written with `commit()`, so a notice raised by a reminder check in a receiver survives until the planner shows it.
 * Device-local, never exported.
 */
class SharedPreferencesPostRestoreNotice(context: Context) : PostRestoreNotice {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    private val state = MutableStateFlow(prefs.getBoolean(KEY_PENDING, false))

    override val pending: StateFlow<Boolean> = state.asStateFlow()

    override fun raise() {
        prefs.edit(commit = true) { putBoolean(KEY_PENDING, true) }
        state.value = true
    }

    override fun consume() {
        prefs.edit(commit = true) { remove(KEY_PENDING) }
        state.value = false
    }

    private companion object {
        const val FILE = "app.dayflow.backup.notice"
        const val KEY_PENDING = "pending"
    }
}
