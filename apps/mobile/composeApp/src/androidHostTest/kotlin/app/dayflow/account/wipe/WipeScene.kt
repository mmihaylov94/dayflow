package app.dayflow.account.wipe

import android.app.AlarmManager
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import app.dayflow.account.AndroidAccountWipe
import app.dayflow.account.AndroidCredentialStore
import app.dayflow.account.LogoutMarker
import app.dayflow.account.MemoryCipher
import app.dayflow.account.PlannerWipe
import app.dayflow.account.StoredCredential
import app.dayflow.account.StoredSession
import app.dayflow.account.WipeStep
import app.dayflow.backup.RestoreCoordinator
import app.dayflow.backup.SharedPreferencesPostRestoreNotice
import app.dayflow.backup.populatedSnapshot
import app.dayflow.data.CategoryRepository
import app.dayflow.data.DataEpochCounter
import app.dayflow.data.DayflowDatabase
import app.dayflow.data.PREFERENCE_ACCOUNT_SETUP
import app.dayflow.data.PREFERENCE_DATA_OWNER
import app.dayflow.data.PREFERENCE_SYNC_RUNTIME
import app.dayflow.data.RoomBackupStore
import app.dayflow.data.TaskRepository
import app.dayflow.data.TestDatabases
import app.dayflow.data.exec
import app.dayflow.data.hasUserData
import app.dayflow.data.rawRows
import app.dayflow.reminder.ReminderAlarms
import app.dayflow.reminder.ReminderNotifications
import app.dayflow.reminder.ReminderReconciler
import app.dayflow.reminder.ScheduledReminderStore
import app.dayflow.reminder.SharedPreferencesRestoreJournal
import app.dayflow.reminder.handleAlarm
import app.dayflow.reminder.openTaskUri
import app.dayflow.sync.engine.RecordingScheduler
import app.dayflow.sync.pull.OTHER_ACCOUNT
import app.dayflow.task.CategoryId
import app.dayflow.task.ReconcileReason
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskId
import app.dayflow.task.WeekStart
import app.dayflow.testing.TestClock
import app.dayflow.testing.today
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import org.robolectric.Shadows.shadowOf

internal const val FIRST_EMAIL = "sam@example.invalid"

/** What an account A leaves everywhere; nothing of it may be found afterwards. */
internal const val SENTINEL = "sentinel"

/** What the wipe does with each table: every one but these three is empty afterwards, or as in a new file. */
internal val KEPT_TABLES = mapOf(
    "room_master_table" to "Room's own identity of the schema",
    "android_metadata" to "the locale of the file",
    "sqlite_sequence" to "only the counter of the outbox, which must go on in the running app",
)

/** Files as in the app, in the directories of the app. What is stored outlives [restart], which is a process death. */
internal class WipeScene(private val databases: TestDatabases) {
    val context: Application = ApplicationProvider.getApplicationContext()
    val clock = TestClock(Instant.parse("2026-12-07T08:00:00Z"))
    val marker = LogoutMarker(context)
    val alarmManager: AlarmManager = context.getSystemService(AlarmManager::class.java)
    val notificationManager: NotificationManager = context.getSystemService(NotificationManager::class.java)
    private val name = databases.newName()
    private val cipher = MemoryCipher()
    var process = Process()
        private set

    /** The objects of one process, wired as `DayflowApplication` and dev's `createAccounts` wire them. */
    inner class Process {
        val database = databases.open(name)
        val epoch = DataEpochCounter()
        val tasks = TaskRepository(database, clock, epoch)
        val backup = RoomBackupStore(database, epoch)
        val store = ScheduledReminderStore(context)
        val journal = SharedPreferencesRestoreJournal(context)
        val notice = SharedPreferencesPostRestoreNotice(context)
        var posts = 0
        private val notifications = ReminderNotifications(
            context, android.R.drawable.ic_dialog_info, "Reminders", "Reminders",
            openTaskIntent = { id ->
                posts++
                Intent(Intent.ACTION_VIEW, Uri.parse(openTaskUri(id)))
            },
            signInTitle = "Sign in to get reminders",
            openAppIntent = { Intent(Intent.ACTION_MAIN) },
        )
        private val categories = CategoryRepository(database, clock, epoch)
        val reminders = ReminderReconciler(
            tasks, { categories.getCategory(it)?.name }, store, ReminderAlarms(context), notifications, clock, { TimeZone.UTC },
            pending = backup, journal = journal, notice = notice, isPaused = { marker.isSet },
        )
        val credentials = AndroidCredentialStore(File(context.noBackupFilesDir, "account"), cipher, isRemoving = { marker.isSet })
        val scheduler = RecordingScheduler()
        val restores = RestoreCoordinator(epoch.value, clock)

        fun wipe(reached: suspend (WipeStep) -> Unit = {}) = AndroidAccountWipe(
            context, PlannerWipe(database, epoch, clock, restores), reminders, credentials, scheduler, Dispatchers.IO, reached,
        )
    }

    fun restart() {
        databases.close(process.database)
        process = Process()
    }

    fun alarms(): List<Intent> = shadowOf(alarmManager).scheduledAlarms.map { shadowOf(checkNotNull(it.operation)).savedIntent }

    /** A device of account [OTHER_ACCOUNT] with something in every table and every store, one alarm to come and one shown reminder. */
    suspend fun fill() = with(process) {
        backup.replaceAll(populatedSnapshot(), 1L)
        val due = LocalDateTime.parse("2026-12-07T08:30")
        tasks.createTask(
            TaskDraft(SENTINEL, CategoryId("work_tasks"), notes = null, weekStart = WeekStart.containing(due.date), reminderAt = due),
            clock.today(), TaskId("shown"),
        )
        reminders.reconcile(ReconcileReason.DataChanged)
        // An alarm that fires is no longer set.
        val alarm = shadowOf(alarmManager).scheduledAlarms.single { shadowOf(checkNotNull(it.operation)).savedIntent.dataString.orEmpty().endsWith("/shown") }
        val first = shadowOf(checkNotNull(alarm.operation)).savedIntent
        alarmManager.cancel(checkNotNull(alarm.operation))
        clock.advanceBy(31.minutes)
        handleAlarm(reminders, first)
        assertEquals(1, posts)
        assertTrue(alarms().isNotEmpty() && store.scheduled().isNotEmpty() && store.delivered().isNotEmpty())
        assertTrue(notice.pending.value, "the restore of an earlier process was finished")
        journal.write(9L, mapOf(TaskId(SENTINEL) to due))

        FILL.forEach { database.exec(it) }
        // Last, because from here on every write to the planner needs a context.
        database.exec(
            "UPDATE sync_state SET binding_state = 'bound', account_id = '$OTHER_ACCOUNT', email = '$FIRST_EMAIL', installation_id = '${credentials.installationId()}', " +
                "capture_enabled = 1, cursor = 5, data_generation = 2, last_tx_seq = 7, upload_id = '$SENTINEL', upload_mode = 'merge', last_synced_at = 9",
        )
        val empty = database.everything().filterValues { it.isEmpty() }.keys
        assertEquals(setOf("sync_tx_context"), empty, "it holds a row only during a write; every other table must be filled here")

        credentials.save(StoredSession("token-of-$SENTINEL", OTHER_ACCOUNT, FIRST_EMAIL))
        val noBackup = context.noBackupFilesDir
        File(noBackup, "account/sign-in-method").writeText("password")
        File(noBackup, "account/session.bin.tmp").writeText(SENTINEL)
        for (path in listOf("restore/r1/payload", "restore/r1/upload", "restore/r2.tmp/payload")) {
            File(noBackup, path).apply { checkNotNull(parentFile).mkdirs() }.writeText(SENTINEL)
        }
        File(context.filesDir, "sync/upload.json").apply { checkNotNull(parentFile).mkdirs() }.writeText(SENTINEL)
        // What belongs to the device and not to an account.
        File(noBackup, "androidx.work.workdb").writeText("work")
        context.getSharedPreferences("app.dayflow.permissions", Context.MODE_PRIVATE).edit().putBoolean("notifications_requested", true).commit()
        Unit
    }

    /** The device is as a new installation with the installation ID [installationId]. */
    suspend fun assertNew(installationId: String) = with(process) {
        assertFalse(marker.isSet)
        val new = databases.open(databases.newName())
        assertEquals(new.everything(), database.everything())
        assertEquals(new.rawRows("SELECT name, sql FROM sqlite_master ORDER BY name"), database.rawRows("SELECT name, sql FROM sqlite_master ORDER BY name"))
        databases.close(new)
        assertFalse(database.hasUserData())

        assertEquals(emptyList(), alarms().map { it.dataString })
        assertEquals(0, notificationManager.activeNotifications.size)
        assertEquals(emptyMap(), store.scheduled())
        assertEquals(emptyMap(), store.delivered())
        assertEquals(emptyList(), journal.allMarks())
        assertFalse(notice.pending.value)
        assertFalse(SharedPreferencesPostRestoreNotice(context).pending.value)

        assertIs<StoredCredential.None>(credentials.load())
        assertEquals(installationId, credentials.installationId(), "the installation stays the same one")
        assertEquals("cancel", scheduler.calls.last())
        val noBackup = context.noBackupFilesDir
        assertEquals(setOf("account/installation-id", "androidx.work.workdb"), noBackup.filePaths())
        assertFalse(File(context.filesDir, "sync").exists())
        assertTrue(context.getSharedPreferences("app.dayflow.permissions", Context.MODE_PRIVATE).getBoolean("notifications_requested", false))

        // The database file itself can keep deleted rows in unused pages, which nothing here claims to overwrite. The index of
        // the log holds no content, and Windows does not let anyone read it.
        val databaseFile = context.getDatabasePath(name).name
        val traces = checkNotNull(noBackup.parentFile).walk().filter { it.isFile && it.name != databaseFile && !it.name.endsWith("-shm") }
            .filter { SENTINEL in it.readBytes().toString(Charsets.ISO_8859_1) }.map { it.name }.toList()
        assertEquals(emptyList(), traces)
    }

    private fun File.filePaths(): Set<String> = walk().filter { it.isFile }.map { it.relativeTo(this).invariantSeparatorsPath }.toSet()

    fun futureAlarm(): Intent = assertNotNull(alarms().firstOrNull { it.dataString.orEmpty().endsWith("/t2") })

    private companion object {
        val FILL = listOf(
            "INSERT OR REPLACE INTO app_preferences (`key`, value) VALUES ('$PREFERENCE_SYNC_RUNTIME', '{\"attempt\":3}'), " +
                "('$PREFERENCE_DATA_OWNER', '$SENTINEL'), ('$PREFERENCE_ACCOUNT_SETUP', '{\"account\":\"$SENTINEL\",\"ask\":true}')",
            "INSERT INTO sync_row_state (entity, id, known_revision) VALUES ('task', '$SENTINEL', 1)",
            "INSERT INTO sync_outbox (tx_seq, entity, entity_id, kind, origin) VALUES (7, 'task', '$SENTINEL', 'create', 'user')",
            "INSERT INTO sync_row_images (seq, column_name, value) VALUES (1, 'title', '$SENTINEL')",
            "INSERT INTO sync_tombstones (entity, id, revision, reason, stored_at) VALUES ('task', '$SENTINEL', 1, 'deleted', 1)",
            "INSERT INTO sync_conflicts (id, kind, entity, entity_id, created_at) VALUES ('$SENTINEL', 'field', 'task', '$SENTINEL', 1)",
            "INSERT INTO sync_stage_rows (entity, id, revision, deleted) VALUES ('task', '$SENTINEL', 1, 0)",
            "INSERT INTO sync_stage_meta (id, kind) VALUES (1, 'pull')",
            "INSERT INTO sync_replace_journal (restore_id, phase, cutoff_tx_seq, payload_sha256, payload_size, upload_sha256, upload_size, " +
                "draft_fingerprint, collapsed_fingerprint, preferences_fingerprint, created_at) VALUES ('$SENTINEL', 'uploading', 1, '', 0, '', 0, '', '', '', 1)",
            "INSERT INTO editor_draft_baseline (id, target_task_id, field_values, items) VALUES (1, '$SENTINEL', '{}', '[]')",
        )
    }
}

internal suspend fun DayflowDatabase.tables(): List<String> = rawRows("SELECT name FROM sqlite_master WHERE type = 'table' ORDER BY name").map { it.single()!! }

/** Every row of every table except [KEPT_TABLES]. The time a category was seeded says nothing about an account. */
internal suspend fun DayflowDatabase.everything(): Map<String, List<List<String?>>> = (tables() - KEPT_TABLES.keys).associateWith { table ->
    val columns = if (table == "categories") "id, name, name_key, icon, sort_key, color" else "*"
    rawRows("SELECT $columns FROM $table").sortedBy { it.toString() }
}
