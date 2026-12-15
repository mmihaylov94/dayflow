package app.dayflow.backup

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The one-time "Backup restored" notice survives a process restart until consumed (owner answer Q3). */
@RunWith(RobolectricTestRunner::class)
class PostRestoreNoticeTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @AfterTest
    fun tearDown() = SharedPreferencesPostRestoreNotice(context).consume()

    @Test
    fun aRaisedNoticeIsPendingInANewInstanceUntilConsumed() {
        assertFalse(SharedPreferencesPostRestoreNotice(context).pending.value)

        SharedPreferencesPostRestoreNotice(context).raise()
        val afterRestart = SharedPreferencesPostRestoreNotice(context)
        assertTrue(afterRestart.pending.value, "a raised notice survives the process")

        afterRestart.consume()
        assertFalse(afterRestart.pending.value)
        assertFalse(SharedPreferencesPostRestoreNotice(context).pending.value, "consumed once, for good")
    }
}
