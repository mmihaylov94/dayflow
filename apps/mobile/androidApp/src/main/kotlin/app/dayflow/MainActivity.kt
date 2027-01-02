package app.dayflow

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.core.net.toUri
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import app.dayflow.backup.BackupFileHandle
import app.dayflow.backup.BackupFilePicker
import app.dayflow.backup.BackupFileResult
import app.dayflow.backup.BackupFormat
import app.dayflow.backup.OpenSavePickers
import app.dayflow.reminder.NotificationAccess
import app.dayflow.reminder.PlatformReminderAccess
import app.dayflow.reminder.ReminderAccessController
import app.dayflow.reminder.openTaskIdFrom
import app.dayflow.task.ReconcileReason
import app.dayflow.task.TaskId

class MainActivity : ComponentActivity() {
    /** The shared planner's date check while its content is composed; null otherwise. */
    private var onDateMayHaveChanged: (() -> Unit)? = null

    /** Time, date and time-zone changes from the system, registered not exported while the activity is started. */
    private val dateChangeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            onDateMayHaveChanged?.invoke()
        }
    }

    /** Hands the planner's date check to this activity for resume and system date, time and time-zone changes. */
    private val dateChangeEffect: PlatformDateChangeEffect = { onChange ->
        DisposableEffect(onChange) {
            onDateMayHaveChanged = onChange
            onDispose { if (onDateMayHaveChanged === onChange) onDateMayHaveChanged = null }
        }
    }

    /** The shared planner's draft flush while its content is composed; null otherwise. */
    private var onAppStopped: (() -> Unit)? = null

    /** Hands the planner's draft flush to this activity, called on every stop (AC-TF23). */
    private val stopEffect: PlatformStopEffect = { onStop ->
        DisposableEffect(onStop) {
            onAppStopped = onStop
            onDispose { if (onAppStopped === onStop) onAppStopped = null }
        }
    }

    /** A task to open from a reminder notification until the shared UI reports it handled (C-6). */
    private var openTaskRequest by mutableStateOf<TaskId?>(null)

    /** Notification and exact-alarm access, read again on every resume and after the permission request. */
    private var reminderAccessState by mutableStateOf(
        ReminderAccessController(NotificationAccess.Allowed, exactTiming = true, {}, {}, {}),
    )

    private val reminderAccess: PlatformReminderAccess = { reminderAccessState }

    /** Android 13+ notification permission request; the system decides whether it shows. */
    private val notificationPermissionRequest =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { refreshReminderAccess() }

    /**
     * The backup pickers' latest answer until the shared UI reports it handled (v2 section 5). A null handle means the
     * picker was cancelled. An answer delivered after process death reaches a fresh backup screen that awaits nothing,
     * which ignores it (a known limitation: the empty file the save picker created stays).
     */
    private var backupFileResult by mutableStateOf<BackupFileResult?>(null)

    /** Distinguishes picker answers; kept across recreation so a new answer never repeats a handled id. */
    private var lastBackupResultId = 0L

    /** The save pickers that have not answered; kept across recreation, because an answer belongs to its request. */
    private var savePickers = OpenSavePickers()

    /** The save picker ("Save to"), creating a `application/json` document with the suggested name. */
    private val exportDocument = registerForActivityResult(ActivityResultContracts.CreateDocument(BackupFormat.MIME_TYPE)) {
        onSavePickerAnswered(it?.let { uri -> BackupFileHandle(uri.toString()) }, savePickers.onAnswered())
    }

    private fun onSavePickerAnswered(handle: BackupFileHandle?, requestId: Long?) {
        backupFileResult = BackupFileResult.ExportTarget(++lastBackupResultId, handle, requestId)
    }

    /** The open picker, accepting the MIME types providers use for `.json` files. */
    private val importDocument = registerForActivityResult(ActivityResultContracts.OpenDocument()) {
        backupFileResult = BackupFileResult.ImportSource(++lastBackupResultId, it?.let { uri -> BackupFileHandle(uri.toString()) })
    }

    /** Starts the pickers; a device without a document picker answers as if cancelled. */
    private val backupFilePicker = BackupFilePicker(
        requestExport = { name, requestId ->
            savePickers.onOpened(requestId)
            try {
                exportDocument.launch(name)
            } catch (_: ActivityNotFoundException) {
                onSavePickerAnswered(handle = null, savePickers.onAnswered())
            }
        },
        requestImport = {
            try {
                importDocument.launch(BackupFormat.OPEN_MIME_TYPES.toTypedArray())
            } catch (_: ActivityNotFoundException) {
                backupFileResult = BackupFileResult.ImportSource(++lastBackupResultId, null)
            }
        },
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        // The native splash: shown by the platform on API 31+ and emulated on API 26-30, then Theme.Dayflow. No
        // keep-on-screen condition, so the planner appears as soon as it draws.
        installSplashScreen()
        // Both screens draw the plum Damson header behind the status bar, so its icons are light in both themes; the
        // navigation bar follows the system theme over the content surface.
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT))
        // Before this activity starts, so the account client can follow it.
        val accounts = (application as DayflowApplication).accounts
        super.onCreate(savedInstanceState)
        lastBackupResultId = savedInstanceState?.getLong(STATE_BACKUP_RESULT_ID) ?: 0L
        savePickers = OpenSavePickers(savedInstanceState?.getLongArray(STATE_SAVE_PICKERS)?.toList().orEmpty())
        openTaskRequest = savedInstanceState?.getString(STATE_OPEN_TASK)?.let(::TaskId)
            ?: openTaskIdFrom(
                data = intent?.dataString,
                savedStateIsNull = savedInstanceState == null,
                launchedFromHistory = ((intent?.flags ?: 0) and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0,
            )
        refreshReminderAccess()
        val tasks = (application as DayflowApplication).taskRepository
        val lists = (application as DayflowApplication).listRepository
        val drafts = (application as DayflowApplication).editorDraftStore
        val categories = (application as DayflowApplication).categoryRepository
        val preferences = (application as DayflowApplication).plannerPreferences
        val goals = (application as DayflowApplication).goalRepository
        val backup = (application as DayflowApplication).backupController
        setContent {
            App(
                tasks = tasks,
                lists = lists,
                drafts = drafts,
                categories = categories,
                preferences = preferences,
                search = tasks,
                goals = goals,
                backHandler = { enabled, onBack -> BackHandler(enabled, onBack) },
                dateChangeEffect = dateChangeEffect,
                stopEffect = stopEffect,
                reminderAccess = reminderAccess,
                openTaskRequest = openTaskRequest,
                onOpenTaskRequestHandled = { openTaskRequest = null },
                backup = backup,
                backupFilePicker = backupFilePicker,
                backupFileResult = backupFileResult,
                onBackupFileResultHandled = { backupFileResult = null },
                restoreCoordinator = (application as DayflowApplication).restoreCoordinator,
                postRestoreNotice = (application as DayflowApplication).postRestoreNotice,
                accounts = accounts,
                conflicts = (application as DayflowApplication).conflicts,
                sync = (application as DayflowApplication).sync,
                goalForms = (application as DayflowApplication).goalForms,
            )
        }
    }

    /** A notification tap while the activity exists (singleTop). */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        openTaskIdFrom(intent.dataString, savedStateIsNull = true, launchedFromHistory = false)?.let {
            openTaskRequest = it
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        // An open request not yet handled survives recreation; a handled one is never replayed from the intent.
        openTaskRequest?.let { outState.putString(STATE_OPEN_TASK, it.value) }
        outState.putLong(STATE_BACKUP_RESULT_ID, lastBackupResultId)
        outState.putLongArray(STATE_SAVE_PICKERS, savePickers.requests.toLongArray())
    }

    override fun onStart() {
        super.onStart()
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_DATE_CHANGED)
        }
        ContextCompat.registerReceiver(this, dateChangeReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    /**
     * The date may have changed while the app was in the background (AC-25). Reminder access may have changed in the
     * system settings (revoking exact timing sends no broadcast), so it is read again and reminders are rechecked (C-9).
     */
    override fun onResume() {
        super.onResume()
        // A picker that answers does so before this. One that is gone without an answer must not hold back a logout.
        if ((application as DayflowApplication).accounts != null) {
            savePickers.giveUp()?.let { onSavePickerAnswered(handle = null, it) }
        }
        onDateMayHaveChanged?.invoke()
        refreshReminderAccess()
        (application as DayflowApplication).requestReminderCheck(ReconcileReason.Resume)
    }

    /** Writes a pending editor draft at once, so a process kill in the background keeps the latest edit (AC-TF23). */
    override fun onStop() {
        onAppStopped?.invoke()
        unregisterReceiver(dateChangeReceiver)
        super.onStop()
    }

    private fun refreshReminderAccess() {
        reminderAccessState = ReminderAccessController(
            notifications = notificationAccess(),
            exactTiming = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
                getSystemService(AlarmManager::class.java).canScheduleExactAlarms(),
            requestNotifications = ::requestNotificationPermission,
            openNotificationSettings = ::openNotificationSettings,
            openExactAlarmSettings = ::openExactAlarmSettings,
        )
    }

    /**
     * Allowed when notifications can show. Below Android 13 there is no runtime permission, so turned-off notifications
     * are Denied. On Android 13+ a missing permission is NotRequested until this app has asked once, then Denied.
     */
    private fun notificationAccess(): NotificationAccess {
        val enabled = getSystemService(NotificationManager::class.java).areNotificationsEnabled()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            return if (enabled) NotificationAccess.Allowed else NotificationAccess.Denied
        }
        val granted = checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        return when {
            granted && enabled -> NotificationAccess.Allowed
            granted || preferences().getBoolean(PREF_NOTIFICATIONS_REQUESTED, false) -> NotificationAccess.Denied
            else -> NotificationAccess.NotRequested
        }
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        preferences().edit { putBoolean(PREF_NOTIFICATIONS_REQUESTED, true) }
        notificationPermissionRequest.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun openNotificationSettings() {
        startSettings(
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName),
        )
    }

    /** Android 12+: the system "Alarms & reminders" page for this app. Earlier versions always allow exact timing. */
    private fun openExactAlarmSettings() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        startSettings(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, "package:$packageName".toUri()))
    }

    /** Opens a settings page; a device without it falls back to the app's details page. */
    private fun startSettings(intent: Intent) {
        try {
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:$packageName".toUri()))
        }
    }

    private fun preferences() = getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)

    private companion object {
        const val STATE_OPEN_TASK = "app.dayflow.state.OPEN_TASK"
        const val STATE_BACKUP_RESULT_ID = "app.dayflow.state.BACKUP_RESULT_ID"
        const val STATE_SAVE_PICKERS = "app.dayflow.state.SAVE_PICKERS"
        const val PREFERENCES = "app.dayflow.permissions"
        const val PREF_NOTIFICATIONS_REQUESTED = "notifications_requested"
    }
}
