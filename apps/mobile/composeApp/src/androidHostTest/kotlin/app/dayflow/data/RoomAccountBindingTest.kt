package app.dayflow.data

import app.dayflow.account.BindingState
import app.dayflow.account.restoredByOperatingSystem
import app.dayflow.testing.ACCOUNT_A
import app.dayflow.testing.INSTALLATION
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** [RoomAccountBinding] on a real file: signing in records the installation and changes nothing else. */
@RunWith(RobolectricTestRunner::class)
class RoomAccountBindingTest {
    private val harness = RepositoryHarness()
    private val bindings = RoomAccountBinding(harness.database)

    @AfterTest
    fun tearDown() {
        harness.close()
    }

    @Test
    fun recordingTheInstallationBindsNothingAndCapturesNothing() = runTest {
        val columns = "binding_state, account_id, email, cursor, data_generation, last_tx_seq, upload_id"
        val before = harness.database.rawRows("SELECT $columns, capture_enabled FROM sync_state")
        bindings.recordInstallation(INSTALLATION)

        val binding = bindings.read()
        assertEquals(BindingState.NONE, binding.state)
        assertEquals(INSTALLATION, binding.installationId)
        assertNull(binding.accountId)
        assertEquals(before, harness.database.rawRows("SELECT $columns, capture_enabled FROM sync_state"))
        assertEquals(0, harness.database.count("sync_outbox"))
    }

    @Test
    fun aBoundDatabaseKeepsTheIdThatDetectsAnOperatingSystemRestore() = runTest {
        harness.database.exec(
            "UPDATE sync_state SET binding_state = 'bound', account_id = '$ACCOUNT_A', installation_id = '$INSTALLATION' WHERE id = 1",
        )
        bindings.recordInstallation("another")

        val binding = bindings.read()
        assertEquals(ACCOUNT_A, binding.accountId)
        assertEquals(INSTALLATION, binding.installationId)
        assertTrue(restoredByOperatingSystem(binding.state, binding.installationId, "another"))
    }
}
