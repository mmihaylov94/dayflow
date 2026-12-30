package app.dayflow.account.wipe

import app.dayflow.data.TestDatabases
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Whether a logout clears a table or a private store is decided here, before the store can be added. [AccountWipeTest] then
 * shows that it happens: it fills everything that is named here as cleared.
 */
@RunWith(RobolectricTestRunner::class)
class WipeInventoryTest {
    private val databases = TestDatabases()

    @AfterTest
    fun tearDown() = databases.closeAndDeleteAll()

    /** Empty afterwards, except for the default categories and the one row of `sync_state`. */
    private val clearedTables = setOf(
        "tasks", "task_series", "task_checklist_items", "series_checklist_items", "lists", "list_items", "goals",
        "checklist_trips", "checklist_trip_items", "editor_draft", "editor_draft_items", "editor_draft_removed_items",
        "editor_draft_baseline", "collapsed_categories", "app_preferences", "sync_row_state", "sync_outbox", "sync_row_images",
        "sync_tx_context", "sync_tombstones", "sync_conflicts", "sync_stage_rows", "sync_stage_meta", "sync_replace_journal",
        "categories", "sync_state",
    )

    @Test
    fun everyTableIsDecided() = runBlocking {
        assertEquals((clearedTables + KEPT_TABLES.keys).sorted(), databases.open(databases.newName()).tables())
    }

    /** Where the app opens something private, by source file: the calls, and what a logout does with it. */
    private val stores = mapOf(
        "AndroidTaskStorage.kt" to ("getDatabasePath" to "the database: every table is decided above"),
        "ScheduledReminderStore.kt" to ("getSharedPreferences getSharedPreferences" to "cleared: ReminderReconciler.clearAll"),
        "RestoreJournal.kt" to ("getSharedPreferences" to "cleared: ReminderReconciler.clearAll"),
        "SharedPreferencesPostRestoreNotice.kt" to ("getSharedPreferences" to "cleared: ReminderReconciler.clearAll"),
        "AndroidCredentialStore.kt" to ("noBackupFilesDir" to "account/: cleared, except the installation ID"),
        "Accounts.kt" to ("noBackupFilesDir" to "account/sign-in-method: cleared with that directory"),
        "AndroidAccountWipe.kt" to ("noBackupFilesDir filesDir" to "restore/ and sync/ of a migration: cleared"),
        "LogoutMarker.kt" to ("noBackupFilesDir" to "the mark itself: removed last"),
        "KeystoreTokenCipher.kt" to ("AndroidKeyStore" to "kept: a key without anything that it encrypted"),
        "MainActivity.kt" to ("getSharedPreferences" to "kept: that this app asked for the notification permission, which Android remembers too"),
        "GoogleIdentity.kt" to ("filesDir" to "kept: devDebug's test switch, which only adb writes"),
    )

    private val access = Regex(
        "\\b(?:get(?:Default)?SharedPreferences|preferencesDataStore|dataStoreFile|noBackupFilesDir|filesDir|cacheDir|codeCacheDir|dataDir|" +
            "externalCacheDirs?|getExternalFilesDirs?|externalMediaDirs|getDir|openFileOutput|getDatabasePath|openOrCreateDatabase|" +
            "createTempFile|AndroidKeyStore)\\b",
    )

    private fun code(file: File): String = file.readText().replace(Regex("/\\*[\\s\\S]*?\\*/"), "").replace(Regex("(?m)//.*$"), "")

    private fun sources(vararg roots: String): List<File> =
        roots.flatMap { root -> File(root).also { assertTrue(it.isDirectory, root) }.walk().filter { it.extension == "kt" }.toList() }

    @Test
    fun everyPrivateStoreIsDecided() {
        // Two channels can have a file of the same name.
        val found = sources("src/commonMain/kotlin", "src/androidMain/kotlin", "../androidApp/src").groupBy { it.name }
            .mapValues { (_, files) -> files.flatMap { file -> access.findAll(code(file)).map { it.value } }.joinToString(" ") }
            .filterValues { it.isNotEmpty() }
        assertEquals(stores.mapValues { it.value.first }.toSortedMap(), found.toSortedMap())
    }

    /** D-166: the everyday app builds nothing that brings its data into an account, and nothing that restores one. */
    @Test
    fun everydayNeverMeetsTheMigration() {
        val names = Regex("\\b(?:createSyncConnection|createAccountSync|createConflictResolver)\\b\\(|\\b(?:AndroidPrivateDirectory|RoomMigrations|MigrationRunner|KtorMigrationApi|RoomAccountRestores|RestoreRunner|RestorePayload|ReplaceJournal|LocalPhase)\\b")
        val uses = sources("../androidApp/src").flatMap { file -> names.findAll(code(file)).map { file.invariantSeparatorsPath.substringAfter("/src/") to it.value } }
        assertEquals(
            setOf(
                "dev/kotlin/app/dayflow/Sync.kt" to "createSyncConnection(",
                "dev/kotlin/app/dayflow/Sync.kt" to "createConflictResolver(",
                "dev/kotlin/app/dayflow/Accounts.kt" to "createAccountSync(",
            ),
            uses.toSet(),
        )
        assertEquals(3, uses.size)
    }

    /** D-166: the everyday app has no logout, looks for none and starts as before. */
    @Test
    fun everydayNeverMeetsTheWipe() {
        val names = Regex("\\b(?:createAccountWipe|AndroidAccountWipe|PlannerWipe|LogoutMarker|clearAll)\\b\\(")
        val uses = sources("../androidApp/src").flatMap { file -> names.findAll(code(file)).map { file.name to it.value } }
        assertEquals(setOf("Accounts.kt" to "createAccountWipe(", "DayflowApplication.kt" to "LogoutMarker("), uses.toSet())
        assertEquals(2, uses.size)
        val wipe = sources("../androidApp/src").single { "createAccountWipe(" in code(it) }.invariantSeparatorsPath
        assertTrue("/src/dev/" in wipe, wipe)

        val application = code(File("../androidApp/src/main/kotlin/app/dayflow/DayflowApplication.kt")).replace(Regex("\\s+"), " ")
        assertTrue("if (buildChannelConfig.accountsEnabled && buildChannelConfig.backendBaseUrl != null) LogoutMarker(this) else null" in application)
        assertTrue("isPaused = { logoutMarker?.isSet == true }" in application)
        assertTrue(application.indexOf("sync = createSync(") < application.indexOf("if (logoutMarker?.isSet == true) accounts"))
    }
}
