package app.dayflow

import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.pm.PackageInfoCompat
import app.dayflow.account.AccountController
import app.dayflow.account.LogoutMarker
import app.dayflow.backup.AndroidBackupFileIo
import app.dayflow.backup.BackupAppVersion
import app.dayflow.backup.BackupController
import app.dayflow.backup.BackupPlatform
import app.dayflow.backup.PostRestoreNotice
import app.dayflow.backup.RestoreCoordinator
import app.dayflow.backup.SharedPreferencesPostRestoreNotice
import app.dayflow.backup.ReminderBackupPlatform
import app.dayflow.backup.Sha256BackupDigest
import androidx.core.net.toUri
import app.dayflow.data.CategoryRepository
import app.dayflow.data.DayflowStorage
import app.dayflow.data.EditorDraftStore
import app.dayflow.data.GoalFormStorage
import app.dayflow.data.GoalRepository
import app.dayflow.data.ListRepository
import app.dayflow.data.PlannerPreferences
import app.dayflow.data.TaskRepository
import app.dayflow.data.createDayflowStorage
import app.dayflow.data.reminderModeOf
import app.dayflow.reminder.ReminderAlarms
import app.dayflow.reminder.ReminderHost
import app.dayflow.reminder.ReminderMode
import app.dayflow.reminder.ReminderNotifications
import app.dayflow.reminder.ReminderReconciler
import app.dayflow.reminder.ScheduledReminderStore
import app.dayflow.reminder.SharedPreferencesRestoreJournal
import app.dayflow.reminder.openTaskUri
import app.dayflow.reminder.reconcileSafely
import app.dayflow.reminder.runReminderChecks
import app.dayflow.sync.SyncConnection
import app.dayflow.sync.conflict.ConflictResolver
import app.dayflow.task.ReconcileReason
import app.dayflow.task.TaskId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Holds the process-wide [TaskRepository], [ListRepository], [EditorDraftStore], [CategoryRepository],
 * [PlannerPreferences] and [GoalRepository] (sharing one database, [createDayflowStorage]) and [ReminderReconciler].
 * `MainActivity` passes the repositories to the shared UI; the reminder receivers reach the reconciler through
 * [ReminderHost].
 *
 * At process start it observes the reminder candidates in the background: the first emission runs the start-up check
 * ([ReconcileReason.AppStart]) and every later one, after a committed change (edits, completion, reopen, delete, moves,
 * splits and generation), a [ReconcileReason.DataChanged] check, debounced so a burst of writes runs one check; a
 * storage error is logged and observed again ([runReminderChecks]). The database opens there, not on the main thread.
 */
class DayflowApplication : Application(), ReminderHost {
    /** This build's channel, accounts flag and backend URL (V3-10). */
    val buildChannelConfig: BuildChannelConfig by lazy { BuildChannelConfig.fromBuildConfig() }

    private val storage: DayflowStorage by lazy { createDayflowStorage(this) }

    val taskRepository: TaskRepository get() = storage.tasks

    val listRepository: ListRepository get() = storage.lists

    /** The process-wide goal repository (V2 section 4), on the same database. */
    val goalRepository: GoalRepository get() = storage.goals

    /** The one kept goal form, for the account this device's planner belongs to (OG11). */
    val goalForms: GoalFormStorage by lazy { GoalFormStorage(storage.goalDrafts) { accounts?.accountId } }

    /** The process-wide task-editor draft store; it shares the repositories' database and lock-serialises writes. */
    val editorDraftStore: EditorDraftStore get() = storage.drafts

    /** The process-wide category catalog (V2 section 3). */
    val categoryRepository: CategoryRepository get() = storage.categories

    /** The process-wide planner preferences: Show completed and category collapse (V2 section 3). */
    val plannerPreferences: PlannerPreferences get() = storage.preferences

    /**
     * The process-wide restore state over the storage's data epoch (v2 section 5, D-147): a restore that outlives its
     * screen keeps its state and outcome here until acknowledged.
     */
    val restoreCoordinator: RestoreCoordinator by lazy { RestoreCoordinator(storage.dataEpoch.value) }

    /** The one-time "Backup restored" notice, raised by the reminder recovery after a relaunch (owner answer Q3). */
    val postRestoreNotice: PostRestoreNotice by lazy { SharedPreferencesPostRestoreNotice(this) }

    /** What backups and restores need of this app, for [backupController] and the channel's synchronization. */
    val backupPlatform: BackupPlatform by lazy { ReminderBackupPlatform(reminderReconciler, appVersion()) }

    /** Backup and restore (v2 section 5). A restore commits under [reminderReconciler]'s lock. */
    val backupController: BackupController by lazy {
        BackupController(
            store = storage.backup,
            io = AndroidBackupFileIo(this),
            digest = Sha256BackupDigest,
            platform = backupPlatform,
            coordinator = restoreCoordinator,
        )
    }

    /** The channel's accounts (V3-14): shared by both channels. First used after [onCreate]. */
    val accounts: AccountController? by lazy {
        createAccounts(AccountsHost(this, buildChannelConfig, storage, sync))
    }

    /**
     * Set while a confirmed logout has not finished ([app.dayflow.account.AccountWipe]). Null in a channel without accounts,
     * which has no logout and never looks for one.
     */
    private val logoutMarker: LogoutMarker? by lazy {
        if (buildChannelConfig.accountsEnabled && buildChannelConfig.backendBaseUrl != null) LogoutMarker(this) else null
    }

    /** The channel's synchronization, set in [onCreate]: shared by both channels. */
    var sync: SyncConnection? = null
        private set

    /** The choices about sync conflicts (V3-16): null where [sync] is. First used after [onCreate]. */
    val conflicts: ConflictResolver? by lazy { createConflicts(this) { storage } }

    override val reminderReconciler: ReminderReconciler by lazy {
        ReminderReconciler(
            repository = taskRepository,
            // An undated reminder shows its category's current name (AC-CS51); unknown: title only.
            categoryName = { storage.categories.getCategory(it)?.name },
            store = ScheduledReminderStore(this),
            alarms = ReminderAlarms(this),
            notifications = reminderNotifications,
            pending = storage.pendingRestore,
            journal = SharedPreferencesRestoreJournal(this),
            notice = postRestoreNotice,
            isPaused = { logoutMarker?.isSet == true },
            mode = { if (logoutMarker == null) ReminderMode.RUN else reminderModeOf(storage, credentialStore(this)) },
        )
    }

    private val reminderNotifications: ReminderNotifications by lazy {
        ReminderNotifications(
            context = this,
            smallIcon = R.drawable.ic_stat_dayflow,
            channelName = getString(R.string.reminder_channel_name),
            channelDescription = getString(R.string.reminder_channel_description),
            openTaskIntent = ::openTaskIntent,
            signInTitle = getString(R.string.reminder_sign_in),
            openAppIntent = {
                Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            },
        )
    }

    /** Background work that outlives activities: reminder checks. */
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        appScope.launch {
            reminderNotifications.ensureChannel()
            runReminderChecks(taskRepository.observeReminderCandidates(), reminderReconciler::reconcileSafely)
        }
        // Initialize synchronization before the first activity starts in either channel.
        sync = createSync(this) { storage }
        // The accounts finish a logout that an earlier process confirmed, also when no screen opens. Until then reminders
        // pause and the credential store names no account, so nothing above can use the old data.
        if (logoutMarker?.isSet == true) accounts.let { }
    }

    /** Starts a reminder check for [reason] in the background (for example on activity resume). */
    fun requestReminderCheck(reason: ReconcileReason) {
        appScope.launch { reminderReconciler.reconcileSafely(reason) }
    }

    /** This build's version name and code, written into backups. */
    private fun appVersion(): BackupAppVersion {
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            packageManager.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            packageManager.getPackageInfo(packageName, 0)
        }
        return BackupAppVersion(info.versionName.orEmpty(), PackageInfoCompat.getLongVersionCode(info))
    }

    /** Opens [taskId] in `MainActivity` (singleTop): the reminder notification's content intent. */
    private fun openTaskIntent(taskId: TaskId): Intent =
        Intent(this, MainActivity::class.java)
            .setAction(Intent.ACTION_VIEW)
            .setData(openTaskUri(taskId).toUri())
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
}
