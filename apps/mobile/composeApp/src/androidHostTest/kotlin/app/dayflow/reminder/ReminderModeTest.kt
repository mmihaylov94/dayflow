package app.dayflow.reminder

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import app.dayflow.account.CredentialStore
import app.dayflow.account.StoredCredential
import app.dayflow.account.StoredSession
import app.dayflow.data.createDayflowStorage
import app.dayflow.data.exec
import app.dayflow.data.reminderModeOf
import app.dayflow.sync.bootstrap.insertAny
import app.dayflow.task.ReconcileReason
import app.dayflow.testing.ACCOUNT_A
import app.dayflow.testing.ACCOUNT_B
import app.dayflow.testing.FakeCredentialStore
import app.dayflow.testing.INSTALLATION
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** Reminders while the planner is closed (D-225), and what the stored state says about them. */
@RunWith(RobolectricTestRunner::class)
class ReminderModeTest {
    private val h = ReminderHarness(instant("2026-12-07T08:00:00Z"))

    @AfterTest
    fun tearDown() = h.close()

    private fun signIn() = shadowOf(h.notificationManager).getNotification(ReminderNotifications.SIGN_IN_TAG, ReminderNotifications.SIGN_IN_ID)

    @Test
    fun anEndedSessionIsSaidOnceAndTheSignInBringsWhatWasMissed() = runTest {
        val shown = h.create("Shown", reminder = "2026-12-07T08:30")
        val missed = h.create("Missed", reminder = "2026-12-07T09:00")
        h.reconciler.reconcile(ReconcileReason.DataChanged)
        h.clock.now = instant("2026-12-07T08:30:00Z")
        h.fire(assertNotNull(h.alarmFor(shown.id)))
        assertNotNull(h.notificationOf(shown.id))

        h.mode = { ReminderMode.PAUSED_SIGN_IN }
        h.reconciler.reconcile(ReconcileReason.DataChanged)
        assertNull(h.notificationOf(shown.id), "nothing of the tasks shows any more")
        val asking = assertNotNull(signIn())
        assertEquals("Sign in to get reminders", shadowOf(asking).contentTitle.toString())
        assertNull(shadowOf(asking).contentText, "it names no task and no account")
        assertNotNull(h.alarmFor(missed.id), "the alarms stay")

        // The user has swiped it away. Neither the next alarm nor the next check says it again.
        h.notificationManager.cancel(ReminderNotifications.SIGN_IN_TAG, ReminderNotifications.SIGN_IN_ID)
        h.clock.now = instant("2026-12-07T09:00:00Z")
        h.fire(assertNotNull(h.alarmFor(missed.id)))
        h.reconciler.reconcile(ReconcileReason.Boot)
        assertNull(signIn())
        assertEquals(1, h.posts.get())

        h.mode = { ReminderMode.RUN }
        h.clock.now = instant("2026-12-07T09:20:00Z")
        h.reconciler.reconcile(ReconcileReason.SignedIn)
        assertNotNull(h.notificationOf(missed.id))
        assertEquals(2, h.posts.get())

        // Another end is news again, and a sign-in takes the notification away.
        h.create("Later", reminder = "2026-12-08T09:00")
        h.mode = { ReminderMode.PAUSED_SIGN_IN }
        h.reconciler.reconcile(ReconcileReason.DataChanged)
        assertNotNull(signIn())
        h.mode = { ReminderMode.RUN }
        h.reconciler.reconcile(ReconcileReason.SignedIn)
        assertNull(signIn())
    }

    @Test
    fun anotherAccountsTasksArePausedWithoutAWord() = runTest {
        val shown = h.create("Shown", reminder = "2026-12-07T08:30")
        h.create("Later", reminder = "2026-12-08T09:00")
        h.reconciler.reconcile(ReconcileReason.DataChanged)
        h.clock.now = instant("2026-12-07T08:30:00Z")
        h.fire(assertNotNull(h.alarmFor(shown.id)))
        h.mode = { ReminderMode.PAUSED }
        h.reconciler.reconcile(ReconcileReason.DataChanged)
        assertEquals(0, h.notificationManager.activeNotifications.size)
        // From an ended session to a logout: what it said is over.
        h.mode = { ReminderMode.PAUSED_SIGN_IN }
        h.reconciler.reconcile(ReconcileReason.DataChanged)
        assertNotNull(signIn())
        h.mode = { ReminderMode.PAUSED }
        h.reconciler.reconcile(ReconcileReason.DataChanged)
        assertEquals(0, h.notificationManager.activeNotifications.size)
    }

    @Test
    fun whoeverWantsNoReminderIsNotAskedToSignInForThem() = runTest {
        h.create("No reminder", reminder = null)
        h.mode = { ReminderMode.PAUSED_SIGN_IN }
        h.reconciler.reconcile(ReconcileReason.DataChanged)
        assertNull(signIn())
    }

    /** What could not show is not counted as said. */
    @Test
    fun blockedNotificationsAreTriedAgain() = runTest {
        h.create("Later", reminder = "2026-12-08T09:00")
        h.mode = { ReminderMode.PAUSED_SIGN_IN }
        shadowOf(h.notificationManager).setNotificationsEnabled(false)
        h.reconciler.reconcile(ReconcileReason.DataChanged)
        assertNull(signIn())
        shadowOf(h.notificationManager).setNotificationsEnabled(true)
        h.reconciler.reconcile(ReconcileReason.DataChanged)
        assertNotNull(signIn())
    }

    // ---- What is stored ----

    private val signedIn = StoredCredential.Active(StoredSession("token", ACCOUNT_A, "sam@example.invalid"))

    private fun ended(deleted: Boolean = false) = StoredCredential.Ended(ACCOUNT_A, "sam@example.invalid", deleted)

    @Test
    fun remindersFollowTheGate() = runBlocking<Unit> {
        val storage = createDayflowStorage(ApplicationProvider.getApplicationContext<Application>())
        val database = storage.database
        suspend fun assertModes(what: String, expected: Map<StoredCredential, ReminderMode>) = expected.forEach { (credential, mode) ->
            assertEquals(mode, reminderModeOf(storage, FakeCredentialStore(credential)), "$what, ${credential::class.simpleName}")
        }
        val unreadable = StoredCredential.Unreadable(ACCOUNT_A, null)
        try {
            assertModes("no tasks", mapOf(StoredCredential.None to ReminderMode.RUN, signedIn to ReminderMode.RUN, unreadable to ReminderMode.RUN))
            database.insertAny("goals")
            assertModes("rows 7, 11", mapOf(StoredCredential.None to ReminderMode.RUN, signedIn to ReminderMode.RUN, unreadable to ReminderMode.RUN))

            database.exec("INSERT INTO app_preferences (`key`, value) VALUES ('account.data_owner', '$ACCOUNT_B')")
            assertModes(
                "rows 8, 10, and an ended session over another account's tasks",
                mapOf(
                    StoredCredential.None to ReminderMode.PAUSED, signedIn to ReminderMode.PAUSED, ended() to ReminderMode.PAUSED,
                    unreadable to ReminderMode.RUN,
                ),
            )
            database.exec("UPDATE app_preferences SET value = '$ACCOUNT_A' WHERE `key` = 'account.data_owner'")
            assertModes("row 15, and its end", mapOf(signedIn to ReminderMode.RUN, ended() to ReminderMode.PAUSED_SIGN_IN))

            database.exec("UPDATE sync_state SET binding_state = 'bound', account_id = '$ACCOUNT_A', installation_id = '$INSTALLATION', capture_enabled = 1")
            assertModes(
                "rows 3, 5, 6, 16, and a bound device whose credentials are gone",
                mapOf(
                    signedIn to ReminderMode.RUN, ended() to ReminderMode.PAUSED_SIGN_IN, ended(deleted = true) to ReminderMode.PAUSED_SIGN_IN,
                    StoredCredential.None to ReminderMode.PAUSED_SIGN_IN, unreadable to ReminderMode.RUN,
                ),
            )

            // AC12: a look that fails proves nothing.
            val failing = object : CredentialStore by FakeCredentialStore() {
                override suspend fun load(): StoredCredential = throw IllegalStateException("disk")
            }
            assertEquals(ReminderMode.RUN, reminderModeOf(storage, failing))
        } finally {
            database.close()
        }
        assertEquals(ReminderMode.RUN, reminderModeOf(storage, FakeCredentialStore(ended())), "the database cannot be read")
    }

    /** AC12: a check while nothing can be read delivers as ever, and the one after it knows better. */
    @Test
    fun aFailedReadPausesNothingAndTheNextCheckRecovers() = runTest {
        val storage = createDayflowStorage(ApplicationProvider.getApplicationContext<Application>())
        try {
            storage.database.exec("UPDATE sync_state SET binding_state = 'bound', account_id = '$ACCOUNT_A', installation_id = '$INSTALLATION'")
            val credentials = FakeCredentialStore(ended())
            credentials.unreadable = StoredCredential.Unreadable(ACCOUNT_A, null)
            h.mode = { reminderModeOf(storage, credentials) }
            val task = h.create("Due", reminder = "2026-12-07T08:30")
            h.create("Later", reminder = "2026-12-08T09:00")
            h.reconciler.reconcile(ReconcileReason.DataChanged)
            h.clock.now = instant("2026-12-07T08:30:00Z")
            h.fire(assertNotNull(h.alarmFor(task.id)))
            assertNotNull(h.notificationOf(task.id))
            assertNull(signIn())

            credentials.unreadable = null
            h.reconciler.reconcile(ReconcileReason.Resume)
            assertNull(h.notificationOf(task.id))
            assertNotNull(signIn())

            credentials.credential = signedIn
            h.reconciler.reconcile(ReconcileReason.SignedIn)
            assertNull(signIn())
        } finally {
            storage.database.close()
        }
    }
}
