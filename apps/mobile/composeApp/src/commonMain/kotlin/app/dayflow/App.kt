package app.dayflow

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import app.dayflow.account.AccountController
import app.dayflow.account.AccountPage
import app.dayflow.account.AccountStatus
import app.dayflow.account.LogoutState
import app.dayflow.account.plannerGateOf
import app.dayflow.account.ui.AccountEffects
import app.dayflow.account.ui.AccountPages
import app.dayflow.account.ui.AccountText
import app.dayflow.account.ui.GateScreen
import app.dayflow.account.ui.exportOf
import app.dayflow.backup.ui.DiscardedFileEffect
import app.dayflow.backup.ui.gateExport
import app.dayflow.data.CategoryOperations
import app.dayflow.data.GoalFormStorage
import app.dayflow.data.GoalOperations
import app.dayflow.data.ListOperations
import app.dayflow.data.PlannerPreferences
import app.dayflow.data.TaskSearchOperations
import app.dayflow.goals.ui.GoalLinkSearchActions
import app.dayflow.goals.ui.GoalsDestination
import app.dayflow.goals.ui.GoalsEffects
import app.dayflow.goals.ui.GoalsMessage
import app.dayflow.goals.ui.GoalsText
import app.dayflow.goals.ui.GoalsViewModel
import app.dayflow.data.TaskOperations
import app.dayflow.lists.ui.ListsDestination
import app.dayflow.lists.ui.ListsMessage
import app.dayflow.lists.ui.ListsText
import app.dayflow.lists.ui.ListsViewModel
import app.dayflow.planner.CategoriesScreen
import app.dayflow.planner.CategoriesViewModel
import app.dayflow.planner.CategoryEditorEffect
import app.dayflow.planner.EditorTarget
import app.dayflow.planner.HistoryScreen
import app.dayflow.planner.ProfileAccount
import app.dayflow.planner.SearchScreen
import app.dayflow.planner.TaskSearchViewModel
import app.dayflow.planner.InboxScreen
import app.dayflow.planner.LocalShortcutGestureGuard
import app.dayflow.planner.LocalTaskDateFormat
import app.dayflow.planner.PlannerMessage
import app.dayflow.planner.OpenSubtasksDialog
import app.dayflow.planner.rememberShortcutGestureGuard
import app.dayflow.planner.shortcutGestureGuard
import app.dayflow.planner.LocalWeekRangeFormat
import app.dayflow.planner.PlannerDestination
import app.dayflow.planner.PlannerTab
import app.dayflow.planner.PlannerText
import app.dayflow.planner.ProfileScreen
import app.dayflow.planner.ReviewScreen
import app.dayflow.planner.TaskEditorScreen
import app.dayflow.planner.WeeklyPlannerScreen
import app.dayflow.planner.WeeklyPlannerViewModel
import app.dayflow.planner.reminderNotices
import app.dayflow.planner.rememberTaskDateFormat
import app.dayflow.planner.rememberWeekRangeFormat
import app.dayflow.reminder.NoReminderAccess
import app.dayflow.reminder.PlatformReminderAccess
import app.dayflow.sync.SyncConnection
import app.dayflow.sync.SyncStatus
import app.dayflow.sync.SyncTrigger
import app.dayflow.sync.bootstrap.PlannerGate
import app.dayflow.sync.conflict.ConflictResolver
import app.dayflow.sync.restore.ui.RestoreStatus
import app.dayflow.sync.ui.AccountDataViewModel
import app.dayflow.sync.ui.Attention
import app.dayflow.sync.ui.AttentionAnnouncement
import app.dayflow.sync.ui.AttentionBanner
import app.dayflow.sync.ui.ConflictsEffects
import app.dayflow.sync.ui.ConflictsPages
import app.dayflow.sync.ui.ConflictCounts
import app.dayflow.sync.ui.ConflictsRow
import app.dayflow.sync.ui.ConflictsViewModel
import app.dayflow.sync.ui.FailureCard
import app.dayflow.sync.ui.LogoutSheet
import app.dayflow.sync.ui.NoticeCard
import app.dayflow.sync.ui.attentionOf
import app.dayflow.sync.ui.savingProblem
import app.dayflow.task.TaskId
import app.dayflow.theme.DayflowTheme
import kotlin.time.Clock
import kotlinx.datetime.TimeZone
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.filter
import app.dayflow.planner.TaskEditorActions
import app.dayflow.planner.TaskDetailScreen
import app.dayflow.lists.ui.ListsOverviewState
import app.dayflow.data.EditorDraftStore
import androidx.compose.runtime.snapshotFlow
import app.dayflow.backup.BackupActions
import app.dayflow.backup.BackupFilePicker
import app.dayflow.backup.BackupFileResult
import app.dayflow.backup.DraftFlush
import app.dayflow.backup.PostRestoreNotice
import app.dayflow.backup.RestoreCoordinator
import app.dayflow.backup.RestoreState
import app.dayflow.backup.ui.BackupPhase
import app.dayflow.backup.ui.BackupPickerKind
import app.dayflow.backup.ui.BackupScreen
import app.dayflow.backup.ui.BackupScreenActions
import app.dayflow.backup.ui.BackupViewModel
import app.dayflow.backup.ui.EXPORT_LIMIT

/** Delivers system Back to shared code; each platform host supplies its own (Android: `BackHandler`). */
typealias PlatformBackHandler = @Composable (enabled: Boolean, onBack: () -> Unit) -> Unit

/**
 * Lets the platform tell shared code that the local date may have changed: it calls `onChange` when the app resumes and
 * when the system time, date or time zone changes (Android: lifecycle ON_RESUME and a not-exported receiver). Local
 * midnight itself is handled by the planner's own timer.
 */
typealias PlatformDateChangeEffect = @Composable (onChange: () -> Unit) -> Unit

/**
 * Lets the platform tell shared code that the app went to the background (Android: lifecycle ON_STOP), so the planner
 * writes a pending editor draft at once ([WeeklyPlannerViewModel.flushDraft]) instead of after its debounce.
 */
typealias PlatformStopEffect = @Composable (onStop: () -> Unit) -> Unit

/**
 * Shared root composable. Platform hosts call this with the task and list stores, the editor draft store, a back
 * handler and optionally a date-change effect and a stop effect (the defaults do nothing, so hosts without them still
 * compile); no platform APIs here.
 *
 * - [reminderAccess] supplies the platform's notification and exact-alarm state and actions; the default reports full
 *   access with no-op actions. The planner decides when to ask for notification permission (once, when a reminder time
 *   is confirmed and permission was never asked) and which notices the editor shows.
 * - [categories] is the single category catalog, [preferences] the persisted planner preferences and [search] the
 *   offline task search (V2 section 3).
 * - [openTaskRequest] is a task to open from a reminder notification, or null. Each new value is handed to the planner
 *   once ([WeeklyPlannerViewModel.openTaskFromReminder]), then [onOpenTaskRequestHandled] is called and the host clears
 *   it. While a backup restore runs or its result shows ([restoreCoordinator] not Idle) the request is not handed over
 *   (the host keeps it, also across recreation); after Done it opens after Weekly and the restored draft.
 * - [backup], [backupFilePicker] and [restoreCoordinator] enable Profile → Backup and restore (v2 section 5); without
 *   them the row is not shown. The pickers' answers arrive as [backupFileResult], handed to the backup ViewModel once,
 *   then [onBackupFileResultHandled] is called and the host clears it. While the coordinator is not Idle the Backup
 *   screen is forced in front and other navigation is ignored (D-147). Every ViewModel adopts a committed restore from
 *   the coordinator's data epoch. [postRestoreNotice] carries the one-time "Backup restored" to the planner.
 *
 * The screen under the editor follows the planner's destination: the Weekly tab (home), the Inbox tab or the Profile
 * tab, each with the bottom bar, or the review, the history or Lists opened from the Profile page. Lists has its own
 * [ListsViewModel]; it is reset whenever the destination leaves Lists, and its request to open an already scheduled
 * item's task opens the task's details page over Lists. A task's details page ([TaskDetailScreen]) shows above the
 * destination and below the editor. All ViewModels' messages show through the one snackbar host;
 * opening an editor dismisses the visible one (AC-104).
 *
 * Goals (V2 section 4): [goals] stores goals and links. Goals has its own [GoalsViewModel], reset whenever the
 * destination leaves Goals; a linked task opens its details page over Goals, and the editor's Goal row offers the stored
 * goals through the planner. The link sheet searches with a second [TaskSearchViewModel] (key "goal-link-search", D-113),
 * independent of Search's and never shown to the planner; it is reset whenever the sheet closes or Goals is left, and
 * keeps its state while the sheet shows (rotation, the filter sheet). Nothing of it is restored after process death.
 *
 * [accounts] adds the account's header, Profile settings and Log out to Profile (V3-14, AC8); null, as in tests without accounts,
 * leaves them out and opens the planner at once. With them, only the account that the tasks here belong to opens the planner
 * ([plannerGateOf]); everybody else sees [GateScreen] in its place. The planner's ViewModels are in a store of their own
 * ([PlannerStore]), which goes while the gate is closed, and nothing of the planner is composed then. A reminder tap waits in
 * the host meanwhile, or is dropped ([mayOpenLater]).
 *
 * [conflicts] adds the pages of the conflicting changes to Profile (V3-16), and the editor that some of them open; null as above.
 *
 * [goalForms] keeps an unsaved goal form for its account (OG11); null: the form ends with the process.
 *
 * [sync] keeps the account and this device the same. What of it needs the user shows on Profile, on the Backup page and above the
 * tasks ([attentionOf]); null as above.
 *
 * Week ranges everywhere come from the platform's locale formatter ([rememberWeekRangeFormat]), provided once here as
 * [LocalWeekRangeFormat]; snackbar text uses the same instance. Task dates and reminder times come from
 * [rememberTaskDateFormat], provided as [LocalTaskDateFormat] (F001 FU3).
 */
@Composable
fun App(
    tasks: TaskOperations,
    lists: ListOperations,
    drafts: EditorDraftStore,
    categories: CategoryOperations,
    preferences: PlannerPreferences,
    search: TaskSearchOperations,
    goals: GoalOperations,
    backHandler: PlatformBackHandler,
    dateChangeEffect: PlatformDateChangeEffect = {},
    stopEffect: PlatformStopEffect = {},
    reminderAccess: PlatformReminderAccess = { NoReminderAccess },
    openTaskRequest: TaskId? = null,
    onOpenTaskRequestHandled: () -> Unit = {},
    backup: BackupActions? = null,
    backupFilePicker: BackupFilePicker? = null,
    backupFileResult: BackupFileResult? = null,
    onBackupFileResultHandled: () -> Unit = {},
    restoreCoordinator: RestoreCoordinator? = null,
    postRestoreNotice: PostRestoreNotice? = null,
    accounts: AccountController? = null,
    conflicts: ConflictResolver? = null,
    sync: SyncConnection? = null,
    goalForms: GoalFormStorage? = null,
) {
    DayflowTheme {
        // The window's second-pointer guard for the planner shortcuts (F001 G2); dialogs and sheets install their own.
        val gestureGuard = rememberShortcutGestureGuard()
        CompositionLocalProvider(
            LocalWeekRangeFormat provides rememberWeekRangeFormat(),
            LocalTaskDateFormat provides rememberTaskDateFormat(),
            LocalShortcutGestureGuard provides gestureGuard,
        ) {
            Box(Modifier.fillMaxSize().shortcutGestureGuard(gestureGuard)) {
                val gate = plannerGateOf(accounts)
                val backupHost = BackupHost(
                    backup, backupFilePicker, backupFileResult, onBackupFileResultHandled, restoreCoordinator, postRestoreNotice,
                )
                val planner = viewModel { PlannerStore() }
                AccountPlanner(accounts, gate, closed = { controller ->
                    val snackbarHostState = remember { SnackbarHostState() }
                    GateScreen(controller, gate, sync?.migration, backHandler, snackbarHostState)
                    LogoutSheet(controller, gateExport(backupHost, controller, gate, snackbarHostState))
                    TakeDownEffect(planner, controller, sync?.let { it::settleForGate }, restoreCoordinator, snackbarHostState)
                    val keepsRequest = mayOpenLater(controller, gate)
                    val onDropped by rememberUpdatedState(onOpenTaskRequestHandled)
                    LaunchedEffect(openTaskRequest, keepsRequest) { if (openTaskRequest != null && !keepsRequest) onDropped() }
                }) {
                    planner.Content {
                        PlannerRoot(
                            tasks, lists, drafts, categories, preferences, search, goals, backHandler, dateChangeEffect,
                            stopEffect, reminderAccess, openTaskRequest,
                            onOpenTaskRequestHandled,
                            backupHost,
                            accounts,
                            conflicts,
                            sync,
                            goalForms,
                            planner,
                        )
                    }
                }
            }
        }
    }
}

/**
 * Shows [planner] while [gate] is open, and [closed] otherwise, which is only possible with [accounts].
 *
 * Everything the planner saves, such as an open form or page, belongs to the account that opened it: after process death the same
 * account finds it again, and it stays unread for every other one. After a log-out nobody finds it, not even the same account.
 */
@Composable
internal fun AccountPlanner(
    accounts: AccountController?,
    gate: PlannerGate,
    closed: @Composable (AccountController) -> Unit,
    planner: @Composable () -> Unit,
) {
    // How often this screen has been without an account.
    var departures by rememberSaveable { mutableIntStateOf(0) }
    val isLeft = accounts?.isLeftBehindGate == true
    LaunchedEffect(isLeft) { if (isLeft) departures++ }
    if (accounts != null && gate != PlannerGate.OPEN) {
        closed(accounts)
    } else {
        // Once for as long as the gate is open: a removal takes the account away before the gate closes.
        val account = remember { accounts?.plannerAccount }
        key(account, departures) { planner() }
    }
}

/** The planner is closed and nobody is signed in, which is known: a sign-in that is still loading, unreadable or ended has an owner. */
private val AccountController.isLeftBehindGate: Boolean get() = gate != PlannerGate.OPEN && uiState.status == AccountStatus.NotSignedIn

/** Nothing of [planner] is left behind the closed gate, except what could not be stored for an account that can still come back. */
@Composable
internal fun TakeDownEffect(
    planner: PlannerStore,
    accounts: AccountController,
    settle: (suspend () -> DraftFlush)?,
    restore: RestoreCoordinator?,
    snackbarHostState: SnackbarHostState,
) {
    LaunchedEffect(planner, accounts) { planner.takeDown(settle, restore, snackbarHostState) { accounts.isLeftBehindGate } }
}

/**
 * The ViewModels of one opened planner, apart from the activity's own. They go when the gate has closed, so the next one to open
 * the planner starts anew and nothing of it is in memory for whoever may not open it. Only what could not be stored stays, for the
 * same account and no longer than until it has logged out.
 */
internal class PlannerStore : ViewModel(), ViewModelStoreOwner {
    override val viewModelStore = ViewModelStore()

    /** Its account has logged out, so nobody may find what is still here. */
    private var isLeft = false

    /** The planner's Backup page, whose export goes on behind a closed gate. */
    var backup: BackupViewModel? = null

    /**
     * After the gate has closed: lets an export and a restore end, keeps what was typed with [settle], then clears the planner. What
     * cannot be stored, such as a changed form, stays in memory for the same account, until [hasLeft]: from then on nobody gets it
     * back, so it is not stored any more either, and the planner goes with it. Cancelled when the gate opens before that.
     */
    suspend fun takeDown(
        settle: (suspend () -> DraftFlush)?,
        restore: RestoreCoordinator?,
        snackbarHostState: SnackbarHostState,
        hasLeft: () -> Boolean,
    ): Unit = coroutineScope {
        // At once, so that what follows knows it.
        val leaving = launch(start = CoroutineStart.UNDISPATCHED) {
            snapshotFlow(hasLeft).first { it }
            isLeft = true
        }
        val export = backup?.takeIf { it.isExportRunning }?.let { running ->
            snapshotFlow { running.exportRun.phase }.first { it != BackupPhase.Exporting }.also { running.forgetExport() }
        }
        restore?.awaitNotRestoring()
        val settling = launch { if (!isLeft && (settle == null || settle().isStored)) leaving.cancel() }
        launch {
            // Everything is stored, or nobody comes back for it.
            leaving.join()
            settling.cancel()
            clear()
        }
        export?.let(AccountText::export)?.let { snackbarHostState.showSnackbar(it) }
    }

    /** Composes the planner with these ViewModels. */
    @Composable
    fun Content(planner: @Composable () -> Unit) {
        // Before the first ViewModel is looked up.
        val owner = remember(this) { opened() }
        CompositionLocalProvider(LocalViewModelStoreOwner provides owner, content = planner)
    }

    /** The gate has opened, perhaps for somebody else before [takeDown] was done. */
    fun opened(): PlannerStore {
        if (isLeft) clear()
        return this
    }

    private fun clear() {
        isLeft = false
        backup = null
        viewModelStore.clear()
    }

    override fun onCleared() = clear()
}

/**
 * Whether a tapped reminder waits while the gate is closed. It is dropped where the tasks are not, or not yet, those of whoever
 * comes next.
 */
internal fun mayOpenLater(accounts: AccountController, gate: PlannerGate): Boolean = when (gate) {
    PlannerGate.FOREIGN -> false
    PlannerGate.SIGN_IN -> accounts.joinsDeviceData || accounts.holdsData && accounts.uiState.status != AccountStatus.NotSignedIn
    PlannerGate.LOADING, PlannerGate.OPEN, PlannerGate.PREPARING, PlannerGate.QUESTION -> true
}

/** [App]'s backup parameters, passed through together. */
internal class BackupHost(
    val actions: BackupActions?,
    val picker: BackupFilePicker?,
    val result: BackupFileResult?,
    val onResultHandled: () -> Unit,
    val coordinator: RestoreCoordinator?,
    val notice: PostRestoreNotice?,
)

/**
 * Whether the Backup screen has to come in front for a restore. A logout that the user has begun ends first, or is cancelled.
 * A form with changes ([hasChangedForm]) stays in front like an open task: nothing is replaced while it is there, and
 * leaving its screen would close it.
 */
internal fun mustShowRestore(restore: RestoreState, logout: LogoutState?, hasChangedForm: Boolean = false): Boolean =
    restore != RestoreState.Idle && logout == null && !hasChangedForm

/**
 * Whether a tapped reminder may open its task. Not while a restore runs or its result shows, and not while a confirmed one is
 * about to begin on the Backup screen, now at [backup]: what is done until then would count as before the confirmation.
 */
internal fun mayOpenReminder(restore: RestoreState, backup: BackupPhase?): Boolean =
    restore == RestoreState.Idle && (backup as? BackupPhase.AccountPreview)?.isStarting != true

/** Where outside the Backup page a backup can be exported right now; null: nowhere. Always null without accounts. */
private fun exportPlaceOf(accounts: AccountController?): String? = when {
    accounts?.uiState?.logout != null -> "logout"
    accounts?.uiState?.form?.page == AccountPage.DELETE -> "delete"
    else -> null
}

/** Each [place] starts without the result of the one before. A rotation keeps the export and what came of it. */
@Composable
internal fun ExportPlaceEffect(place: String?, backup: BackupViewModel?) {
    var shown by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(place) {
        if (shown != place) {
            backup?.reset()
            if (shown != null) backup?.forgetExport()
        }
        shown = place
    }
}

/** What is said about an [export] that ended without a question of its own, or null when the Backup page, now at [page], says it itself. */
internal fun leftExportText(page: BackupPhase, export: BackupPhase): String? =
    AccountText.export(export)?.takeIf { page != export && (page as? BackupPhase.AccountPreview)?.export != export }

/** An export that ends after its question was left still says how it went. */
@Composable
internal fun LeftExportEffect(place: String?, backup: BackupViewModel, snackbarHostState: SnackbarHostState) {
    LaunchedEffect(place == null, backup.exportRun.phase) {
        val phase = backup.exportRun.phase
        if (place != null || phase == BackupPhase.Exporting) return@LaunchedEffect
        val text = leftExportText(backup.uiState.phase, phase)
        if (text != null) snackbarHostState.showSnackbar(text)
        backup.forgetExport()
    }
}

/** The page's picker requests open the system pickers once. */
@Composable
internal fun BackupPickerEffect(backup: BackupViewModel, picker: BackupFilePicker?) {
    val request = backup.uiState.pickerRequest
    LaunchedEffect(request?.id) {
        if (request == null || picker == null) return@LaunchedEffect
        backup.onPickerLaunched(request.id)
        when (request.kind) {
            BackupPickerKind.Export -> picker.requestExport(request.suggestedName, request.id)
            BackupPickerKind.Import -> picker.requestImport()
        }
    }
}

/** [App]'s content inside the theme and the week range formatter; see [App]. */
@Composable
private fun PlannerRoot(
    tasks: TaskOperations,
    lists: ListOperations,
    drafts: EditorDraftStore,
    categories: CategoryOperations,
    preferences: PlannerPreferences,
    search: TaskSearchOperations,
    goals: GoalOperations,
    backHandler: PlatformBackHandler,
    dateChangeEffect: PlatformDateChangeEffect,
    stopEffect: PlatformStopEffect,
    reminderAccess: PlatformReminderAccess,
    openTaskRequest: TaskId?,
    onOpenTaskRequestHandled: () -> Unit,
    backupHost: BackupHost,
    accounts: AccountController?,
    conflicts: ConflictResolver?,
    sync: SyncConnection?,
    goalForms: GoalFormStorage?,
    planner: PlannerStore,
) {
    val ranges = LocalWeekRangeFormat.current
    val viewModel = viewModel {
        WeeklyPlannerViewModel(
            tasks, Clock.System, TimeZone::currentSystemDefault, drafts, categories, preferences, goals = goals,
            restore = backupHost.coordinator, postRestoreNotice = backupHost.notice, conflicts = conflicts,
        )
    }
    // Each ViewModel that writes tags its writes with the data epoch and resets its transient state on a restore (D-147).
    val dataEpoch = backupHost.coordinator?.dataEpoch
    val listsViewModel = viewModel {
        ListsViewModel(lists, Clock.System, TimeZone::currentSystemDefault, categories, dataEpoch = dataEpoch, restore = backupHost.coordinator)
    }
    val searchViewModel = viewModel { TaskSearchViewModel(search, categories, preferences) }
    val categoriesViewModel = viewModel { CategoriesViewModel(categories, dataEpoch = dataEpoch, restore = backupHost.coordinator) }
    val goalsViewModel = viewModel {
        GoalsViewModel(
            goals, dataEpoch = dataEpoch, restore = backupHost.coordinator,
            formDrafts = goalForms?.drafts, formAccount = { goalForms?.accountId?.invoke() }, findTask = tasks::getTask,
        )
    }
    val goalLinkSearchViewModel = viewModel(key = "goal-link-search") { TaskSearchViewModel(search, categories, preferences) }
    val goalLinkSearchActions = remember(goalLinkSearchViewModel) { GoalLinkSearchActions.of(goalLinkSearchViewModel) }
    val conflictsViewModel = conflicts?.let { resolver -> viewModel { ConflictsViewModel(resolver, tasks, dataEpoch) } }
    val accountDataViewModel = sync?.takeIf { accounts != null }?.let { connection ->
        viewModel { AccountDataViewModel(connection.migration, connection.notices, { connection.engine.run(SyncTrigger.MANUAL) }, connection.restore) }
    }
    val searchState = searchViewModel.uiState
    // Backup and restore (v2 section 5): its own ViewModel on the process-wide restore coordinator (D-147). Done, Back
    // on the result and Cancel on a failure acknowledge through the planner, which then shows Weekly and the draft.
    val coordinator = backupHost.coordinator
    val backupViewModel = backupHost.actions?.takeIf { backupHost.picker != null && coordinator != null }?.let { actions ->
        viewModel {
            BackupViewModel(
                actions = actions,
                clock = Clock.System,
                timeZone = TimeZone::currentSystemDefault,
                coordinator = coordinator!!,
                acknowledgeRestore = viewModel::onRestoreFinished,
                exportLimit = if (accounts != null) EXPORT_LIMIT else null,
                accountRestore = sync?.restore,
                isBound = { accounts?.isBound == true },
            )
        }
    }
    SideEffect { planner.backup = backupViewModel }
    val restoreState = coordinator?.state?.collectAsState()?.value ?: RestoreState.Idle
    val restoreIdle = restoreState == RestoreState.Idle
    val state = viewModel.uiState
    // While a restore runs or its result waits, the Backup screen stays in front, also after recreation.
    val hasChangedForm by remember(listsViewModel, goalsViewModel, categoriesViewModel) {
        derivedStateOf { listsViewModel.hasChangedForm || goalsViewModel.hasChangedForm || categoriesViewModel.hasChangedForm }
    }
    val isRestoreInFront = mustShowRestore(restoreState, accounts?.uiState?.logout, hasChangedForm)
    LaunchedEffect(isRestoreInFront, state.destination, state.editor == null) {
        if (isRestoreInFront && backupViewModel != null) viewModel.showRestoreInProgress()
    }
    val listsState = listsViewModel.uiState
    dateChangeEffect(viewModel::onDateMayHaveChanged)
    stopEffect {
        viewModel.flushDraft()
        goalsViewModel.flushForm()
    }
    // Hoisted so the scroll positions and messages survive opening and closing the editor.
    val listState = rememberLazyListState()
    val inboxListState = rememberLazyListState()
    val reviewListState = rememberLazyListState()
    val historyListState = rememberLazyListState()
    val listsOverviewListState = rememberLazyListState()
    val goalsListState = rememberLazyListState()
    // Keyed by the open list: another list starts at its top, while the same list keeps its place under the editor.
    val listDetailListState = rememberSaveable(listsState.openListId?.value, saver = LazyListState.Saver) {
        LazyListState()
    }
    val importListState = rememberSaveable(listsState.openListId?.value, saver = LazyListState.Saver) {
        LazyListState()
    }
    // Search's results position survives details and editors drawn over it (AC-CS23) and configuration changes, like
    // listDetailListState; a fresh state each time Search is left for its tab (repair rounds 1 and 2, M2 and N1).
    var searchSession by rememberSaveable { mutableIntStateOf(0) }
    val searchListState = rememberSaveable(searchSession, saver = LazyListState.Saver) { LazyListState() }
    // The Goals link sheet's results position, the same way: kept while the sheet shows, fresh each time it opens.
    var goalLinkSession by rememberSaveable { mutableIntStateOf(0) }
    val goalLinkListState = rememberSaveable(goalLinkSession, saver = LazyListState.Saver) { LazyListState() }
    val snackbarHostState = remember { SnackbarHostState() }

    val access = reminderAccess()
    val currentAccess by rememberUpdatedState(access)
    SideEffect { viewModel.onNotificationAccessChanged(access.notifications) }
    val notificationRequest = state.notificationRequest
    LaunchedEffect(notificationRequest?.id) {
        if (notificationRequest == null) return@LaunchedEffect
        currentAccess.requestNotifications()
        viewModel.acknowledgeNotificationRequest(notificationRequest.id)
    }

    val currentOnOpenTaskRequestHandled by rememberUpdatedState(onOpenTaskRequestHandled)
    // A reminder tap waits, unconsumed, for a restore; the host keeps it across recreation.
    val mayOpenReminder = mayOpenReminder(restoreState, backupViewModel?.uiState?.phase)
    LaunchedEffect(openTaskRequest, mayOpenReminder) {
        if (openTaskRequest == null || !mayOpenReminder) return@LaunchedEffect
        viewModel.openTaskFromReminder(openTaskRequest)
        currentOnOpenTaskRequestHandled()
    }

    val exportPlace = exportPlaceOf(accounts)
    ExportPlaceEffect(exportPlace, backupViewModel)
    if (accounts != null && backupViewModel != null) LeftExportEffect(exportPlace, backupViewModel, snackbarHostState)

    // Leaving Lists (Back to its tab, a reminder tap, Show on a message) clears its transient state.
    LaunchedEffect(state.destination) {
        // Behind the Backup screen for a restore, what is open stays: when nothing is replaced, the user goes on with it, and
        // new data closes it anyway.
        if (state.destination != PlannerDestination.Lists && !viewModel.isBehindRestore(PlannerDestination.Lists)) listsViewModel.reset()
        // Leaving Search for its tab (Back, a tab, Show on a message) resets its text, filters and results (AC-CS23).
        if (state.destination != PlannerDestination.Search) {
            searchViewModel.reset()
            viewModel.showSearchResults(null)
            searchSession++
        }
        if (state.destination != PlannerDestination.Goals && !viewModel.isBehindRestore(PlannerDestination.Goals)) goalsViewModel.reset()
        // Also runs after a rotation, which must not drop an export that waits for the system's save screen.
        if (state.destination != PlannerDestination.Backup && exportPlace == null) backupViewModel?.reset()
        if (state.destination != PlannerDestination.Backup) accountDataViewModel?.forgetSavedCopy()
    }

    // The backup screen's picker requests open the system pickers once; their answers are handed over once.
    if (backupViewModel != null) {
        BackupPickerEffect(backupViewModel, backupHost.picker)
        DiscardedFileEffect(backupViewModel, snackbarHostState)
    }
    val savedCopyRequest = accountDataViewModel?.uiState?.pickerRequest
    LaunchedEffect(savedCopyRequest?.id) {
        val request = savedCopyRequest ?: return@LaunchedEffect
        val picker = backupHost.picker ?: return@LaunchedEffect
        accountDataViewModel.onPickerLaunched(request.id)
        picker.requestExport(request.suggestedName, request.id)
    }
    val currentOnBackupFileResultHandled by rememberUpdatedState(backupHost.onResultHandled)
    LaunchedEffect(backupHost.result?.id) {
        val result = backupHost.result ?: return@LaunchedEffect
        val isSavedCopy = accountDataViewModel?.onFileResult(result) == true
        backupViewModel?.onFileResult(result, isTaken = isSavedCopy)
        currentOnBackupFileResultHandled()
    }

    // The link sheet closed (Done, Back, a scrim tap, its goal deleted, or Goals left): its search starts over, on the
    // hint with the field focused, next time (D-113).
    val goalLinkSheetOpen = goalsViewModel.uiState.picker != null
    LaunchedEffect(goalLinkSheetOpen) {
        if (!goalLinkSheetOpen) {
            goalLinkSearchViewModel.reset()
            goalLinkSession++
        }
    }

    // The planner sees the rows Search lists, so its row actions, details and pending state work there (plan §8).
    val searchedTasks = searchState.loadedTasks
    LaunchedEffect(searchedTasks, state.destination) {
        if (state.destination == PlannerDestination.Search) viewModel.showSearchResults(searchedTasks)
    }

    GoalsEffects(goalsViewModel, viewModel)
    val goalsMessage = goalsViewModel.uiState.message
    LaunchedEffect(goalsMessage?.id) {
        if (goalsMessage == null) return@LaunchedEffect
        val action = GoalsText.messageAction(goalsMessage)
        val result = snackbarHostState.showSnackbar(
            message = GoalsText.messageText(goalsMessage),
            actionLabel = action,
            withDismissAction = action != null,
            duration = if (action != null) SnackbarDuration.Long else SnackbarDuration.Short,
        )
        if (result == SnackbarResult.ActionPerformed && goalsMessage is GoalsMessage.WriteFailed) {
            goalsViewModel.onMessageAction(goalsMessage)
        } else {
            goalsViewModel.onMessageShown(goalsMessage)
        }
    }

    // Scheduling an item that is already linked opens the existing task over Lists, only while Lists shows.
    val openRequest = listsState.openTaskRequest
    LaunchedEffect(openRequest?.id) {
        if (openRequest == null) return@LaunchedEffect
        if (viewModel.uiState.destination == PlannerDestination.Lists) {
            viewModel.openTaskInPlace(openRequest.taskId)
        }
        listsViewModel.acknowledgeOpenTaskRequest(openRequest.id)
    }

    val listsMessage = listsState.message
    LaunchedEffect(listsMessage?.id) {
        if (listsMessage == null) return@LaunchedEffect
        val action = ListsText.messageAction(listsMessage)
        val result = snackbarHostState.showSnackbar(
            message = ListsText.messageText(listsMessage, ranges),
            actionLabel = action,
            withDismissAction = action != null,
            duration = if (action != null) SnackbarDuration.Long else SnackbarDuration.Short,
        )
        when {
            result != SnackbarResult.ActionPerformed -> listsViewModel.onMessageShown(listsMessage)
            listsMessage is ListsMessage.Scheduled -> {
                listsViewModel.onMessageShown(listsMessage)
                viewModel.showTaskInWeek(listsMessage.week, listsMessage.category, listsMessage.taskId)
            }
            else -> listsViewModel.onMessageAction(listsMessage)
        }
    }

    val message = state.message
    LaunchedEffect(message?.id) {
        if (message == null) return@LaunchedEffect
        val action = PlannerText.messageAction(message)
        val result = snackbarHostState.showSnackbar(
            message = PlannerText.messageText(message, ranges),
            actionLabel = action,
            // "Backup restored" (after a relaunch finished a restore) has no action but offers Dismiss (DESIGN).
            withDismissAction = action != null || message is PlannerMessage.BackupRestored,
            duration = if (action != null) SnackbarDuration.Long else SnackbarDuration.Short,
        )
        if (result == SnackbarResult.ActionPerformed) {
            viewModel.onMessageAction(message)
        } else {
            viewModel.onMessageShown(message)
        }
    }

    // The list Lists shows, kept in the editor draft's return context (lists or list_detail).
    LaunchedEffect(listsState.openListId) { viewModel.onOpenListChanged(listsState.openListId) }

    // A restored draft that returns to a list detail asks to open that list once Lists has loaded; a list that no
    // longer exists leaves Lists on its overview (the return-context fallback).
    val listOpenRequest = state.listOpenRequest
    LaunchedEffect(listOpenRequest?.id) {
        if (listOpenRequest == null) return@LaunchedEffect
        val loaded = snapshotFlow { listsViewModel.uiState.lists }
            .filter { it !is ListsOverviewState.Loading }
            .first()
        if (loaded is ListsOverviewState.Loaded && loaded.lists.any { it.list.id == listOpenRequest.listId }) {
            listsViewModel.openList(listOpenRequest.listId)
        }
        viewModel.acknowledgeListOpenRequest(listOpenRequest.id)
    }

    // Opening any editor dismisses the visible snackbar, including a Lists message (the planner clears its own).
    val isEditorOpen = state.editor != null
    LaunchedEffect(isEditorOpen) {
        if (isEditorOpen) snackbarHostState.currentSnackbarData?.dismiss()
    }

    CategoryEditorEffect(categoriesViewModel) {
        viewModel.selectTab(PlannerTab.Profile)
        viewModel.openCategories()
    }

    if (accounts != null) {
        // A reminder that opens another page takes the question back. What it has begun to remove goes on.
        val isOnProfilePage = state.destination == PlannerDestination.Profile && state.detail == null && state.editor == null
        LaunchedEffect(isOnProfilePage) { if (!isOnProfilePage) accounts.leaveLogout() }
        // The name and the email may have changed on another device.
        val showsProfile = isOnProfilePage && accounts.uiState.form == null
        LaunchedEffect(showsProfile) { if (showsProfile) accounts.refresh() }
        AccountEffects(
            accounts = accounts,
            isOnProfile = state.destination == PlannerDestination.Profile,
            onOpenProfile = { viewModel.selectTab(PlannerTab.Profile) },
            snackbarHostState = snackbarHostState,
        )
    }

    if (accountDataViewModel != null) {
        val news = accountDataViewModel.uiState.message
        LaunchedEffect(news) {
            if (news == null) return@LaunchedEffect
            snackbarHostState.showSnackbar(news)
            accountDataViewModel.onMessageShown()
        }
    }

    if (conflictsViewModel != null) {
        ConflictsEffects(
            viewModel = conflictsViewModel,
            isOnProfile = state.destination == PlannerDestination.Profile,
            today = state.today,
            snackbarHostState = snackbarHostState,
            onOpenProfile = { viewModel.selectTab(PlannerTab.Profile) },
            onOpenEditor = { request, hint -> viewModel.openConflictEditor(request.outcome, request.task, request.checklist, hint) },
        )
    }

    val conflictCounts = conflictsViewModel?.uiState?.counts ?: ConflictCounts(0, 0)
    val attention = accounts?.let { attentionOf(it, accountDataViewModel, conflictCounts.conflicts) }
    val banner: (@Composable () -> Unit)? = attention?.let {
        {
            AttentionBanner(
                attention = it,
                onOpenBackup = viewModel::openBackup,
                onOpenConflicts = {
                    viewModel.selectTab(PlannerTab.Profile)
                    conflictsViewModel?.open()
                },
                onTryAgain = { accountDataViewModel?.tryAgain() },
                canExport = backupViewModel != null,
            )
        }
    }
    val export = backupViewModel?.let(::exportOf)
    val editor = state.editor
    val detail = state.detail
    if (editor != null) {
        TaskEditorScreen(
            editor = editor,
            today = state.today,
            weekPicker = state.weekPicker,
            snackbarHostState = snackbarHostState,
            backHandler = backHandler,
            reminderNotices = reminderNotices(editor.fields.reminderAt, access.notifications, access.exactTiming),
            templates = state.checklistTemplates,
            categories = state.categories,
            goals = state.goalChoices,
            hint = viewModel.conflictHint,
            forGoal = state.goalChoices.firstOrNull { it.id == editor.fields.goalId }?.name
                ?.takeIf { editor.target == EditorTarget.New && state.destination == PlannerDestination.Goals },
            actions = TaskEditorActions(
                onTitleChange = viewModel::updateTitle,
                onCategorySelect = viewModel::selectCategory,
                onNotesChange = viewModel::updateNotes,
                onTitleFocusHandled = viewModel::acknowledgeTitleFocus,
                onToggleMore = viewModel::toggleMore,
                onOpenWeekPicker = viewModel::openEditorWeekPicker,
                onPickerPreviousMonth = viewModel::showPickerPreviousMonth,
                onPickerNextMonth = viewModel::showPickerNextMonth,
                onPickerSelectWeek = viewModel::selectPickerWeek,
                onPickerThisWeek = { viewModel.selectPickerShortcut(next = false) },
                onPickerNextWeek = { viewModel.selectPickerShortcut(next = true) },
                onConfirmWeekPicker = viewModel::confirmWeekPicker,
                onDismissWeekPicker = viewModel::dismissWeekPicker,
                onMoveToInbox = viewModel::moveEditorToInbox,
                onSave = viewModel::save,
                onFocusRequestHandled = viewModel::acknowledgeFocusRequest,
                onRequestClose = viewModel::requestCloseEditor,
                onConfirmDiscard = viewModel::confirmDiscard,
                onDismissDiscard = viewModel::dismissDiscardPrompt,
                onRequestDelete = viewModel::requestDeleteFromEditor,
                onDismissDelete = viewModel::dismissEditorDelete,
                onConfirmDelete = viewModel::confirmEditorDelete,
                onRetryDelete = viewModel::retryEditorDelete,
                onSetDueToday = viewModel::setDueToday,
                onSetDueTomorrow = viewModel::setDueTomorrow,
                onOpenDuePicker = viewModel::openDuePicker,
                onPickDate = viewModel::pickDate,
                onDismissDatePicker = viewModel::dismissDatePicker,
                onClearDueDate = viewModel::clearDueDate,
                onSelectRepeat = viewModel::selectRepeat,
                onSelectWeeklySchedule = viewModel::selectWeeklySchedule,
                onToggleWeekday = viewModel::toggleRepeatWeekday,
                onChooseSaveScope = viewModel::chooseSaveScope,
                onDismissScopePrompt = viewModel::dismissScopePrompt,
                onOpenReminderPicker = viewModel::openReminderPicker,
                onPickReminderTime = viewModel::pickReminderTime,
                onDismissReminderTimePicker = viewModel::dismissReminderTimePicker,
                onRemoveReminder = viewModel::removeReminder,
                onOpenNotificationSettings = { currentAccess.openNotificationSettings() },
                onAllowExactTiming = { currentAccess.openExactAlarmSettings() },
                onSelectContentMode = viewModel::selectContentMode,
                onSubtaskChange = viewModel::updateSubtask,
                onRemoveSubtask = viewModel::removeSubtask,
                onUndoSubtaskRemoval = viewModel::undoSubtaskRemoval,
                onSubtaskFocusHandled = viewModel::acknowledgeSubtaskFocus,
                onOpenTemplatePicker = viewModel::openTemplatePicker,
                onSelectPickerTemplate = viewModel::selectPickerTemplate,
                onToggleTemplatePickerItem = viewModel::toggleTemplatePickerItem,
                onSelectAllTemplatePickerItems = viewModel::selectAllTemplatePickerItems,
                onClearTemplatePickerItems = viewModel::clearTemplatePickerItems,
                onConfirmTemplatePicker = viewModel::confirmTemplatePicker,
                onDismissTemplatePicker = viewModel::dismissTemplatePicker,
                onRetryChecklist = viewModel::retryChecklist,
                onConfirmContentRemoval = viewModel::confirmContentRemoval,
                onDismissContentRemoval = viewModel::dismissContentRemoval,
                onSelectPriority = viewModel::selectPriority,
                onOpenPlannedTimePicker = viewModel::openPlannedTimePicker,
                onPickPlannedTime = viewModel::pickPlannedTime,
                onDismissPlannedTimePicker = viewModel::dismissPlannedTimePicker,
                onRemovePlannedTime = viewModel::removePlannedTime,
                onSelectRepeatEnd = viewModel::selectRepeatEnd,
                onOpenRepeatEndPicker = viewModel::openRepeatEndPicker,
                onRepeatCountChange = viewModel::updateRepeatCount,
                onMoveSubtask = viewModel::moveSubtask,
                onOpenGoalChooser = viewModel::openGoalChooser,
                onSelectGoal = viewModel::selectGoal,
                onDismissGoalChooser = viewModel::dismissGoalChooser,
                onAnswerConflict = viewModel::answerConflict,
                onSaveWithAnswers = viewModel::saveWithAnswers,
                onDismissConflict = viewModel::dismissConflict,
                onSaveAsNewTask = viewModel::saveAsNewTask,
                onDismissDeletedTask = viewModel::dismissDeletedTask,
            ),
        )
    } else if (detail != null) {
        TaskDetailScreen(
            detail = detail,
            today = state.today,
            categories = state.categories,
            snackbarHostState = snackbarHostState,
            backHandler = backHandler,
            onBack = viewModel::closeDetail,
            onEdit = viewModel::editFromDetail,
            onTick = viewModel::setChecklistItemChecked,
            onTickAnnounced = viewModel::acknowledgeTickAnnouncement,
            onRetryChecklist = viewModel::retryDetailChecklist,
            onCloneSubtask = viewModel::cloneSubtask,
            onConvertSubtask = viewModel::convertSubtask,
            onDeleteSubtask = viewModel::deleteSubtask,
            onUndoSubtaskDelete = viewModel::undoSubtaskDelete,
            onRestoreAnnounced = viewModel::acknowledgeRestoreAnnouncement,
        )
    } else if (accounts?.uiState?.form != null && restoreIdle && state.destination == PlannerDestination.Profile) {
        AccountPages(
            accounts,
            snackbarHostState,
            backHandler,
            export = export,
            savingProblem = accounts.savingProblem,
        )
    } else if (conflictsViewModel?.uiState?.isOpen == true && restoreIdle && state.destination == PlannerDestination.Profile) {
        ConflictsPages(
            conflictsViewModel,
            today = state.today,
            snackbarHostState = snackbarHostState,
            backHandler = backHandler,
            onExportBackup = if (backupViewModel != null) viewModel::openBackup else null,
        )
    } else {
        when (state.destination) {
            PlannerDestination.Week -> WeeklyPlannerScreen(
                state = state,
                listState = listState,
                snackbarHostState = snackbarHostState,
                onOpenWeekPicker = viewModel::openWeekPicker,
                onPickerPreviousMonth = viewModel::showPickerPreviousMonth,
                onPickerNextMonth = viewModel::showPickerNextMonth,
                onPickerSelectWeek = viewModel::selectPickerWeek,
                onPickerThisWeek = { viewModel.selectPickerShortcut(next = false) },
                onPickerNextWeek = { viewModel.selectPickerShortcut(next = true) },
                onConfirmWeekPicker = viewModel::confirmWeekPicker,
                onDismissWeekPicker = viewModel::dismissWeekPicker,
                onRetryLoading = viewModel::retryLoading,
                onOpenCategoryChooser = viewModel::openCategoryChooser,
                onChooseCategory = viewModel::chooseCategory,
                onDismissCategoryChooser = viewModel::dismissCategoryChooser,
                onAddTaskToCategory = viewModel::startNewTask,
                onToggleCategory = viewModel::toggleCategory,
                onRevealHandled = viewModel::acknowledgeReveal,
                onOpenTask = viewModel::openTask,
                onSetCompleted = viewModel::setCompleted,
                onRequestDelete = viewModel::requestDelete,
                onDismissDelete = viewModel::dismissDelete,
                onConfirmDelete = viewModel::confirmDelete,
                onToggleCompletionBySwipe = viewModel::toggleCompletionBySwipe,
                onShowAllDue = viewModel::toggleDueTodayExpanded,
                onToggleOverdue = viewModel::toggleOverdueExpanded,
                onRetryDueOverview = viewModel::retryDueOverview,
                onSelectTab = viewModel::selectTab,
                onSwipeWeek = viewModel::swipeToWeek,
                onCloneTask = viewModel::cloneTask,
                onToggleDueTodayCollapsed = viewModel::toggleDueTodayCollapsed,
                onChooseOpenSubtasks = viewModel::chooseOpenSubtasks,
                onCancelOpenSubtasks = viewModel::cancelOpenSubtasks,
                onOpenSearch = viewModel::openSearch,
                onToggleShowCompleted = viewModel::toggleShowCompleted,
                onHiddenCompletionAnnounced = viewModel::acknowledgeHiddenCompletion,
                banner = banner,
            )
            PlannerDestination.Inbox -> InboxScreen(
                state = state,
                listState = inboxListState,
                snackbarHostState = snackbarHostState,
                backHandler = backHandler,
                onBack = viewModel::navigateBack,
                onRetry = viewModel::retryInbox,
                onOpenTask = viewModel::openTask,
                onSetCompleted = viewModel::setCompleted,
                onSchedule = viewModel::openScheduleChooser,
                onToggleCompleted = viewModel::toggleInboxCompletedExpanded,
                onOpenCategoryChooser = viewModel::openCategoryChooser,
                onChooseCategory = viewModel::chooseCategory,
                onDismissCategoryChooser = viewModel::dismissCategoryChooser,
                onChooserPreviousWeek = viewModel::moveChooserToPreviousWeek,
                onChooserNextWeek = viewModel::moveChooserToNextWeek,
                onChooserSelectWeek = viewModel::selectChooserWeek,
                onConfirmMove = viewModel::confirmMove,
                onDismissChooser = viewModel::dismissWeekChooser,
                onChooseConflictDate = viewModel::chooseConflictDate,
                onPickConflictDate = viewModel::pickConflictDate,
                onDismissConflictDatePicker = viewModel::dismissConflictDatePicker,
                onUseSameWeekday = viewModel::useSameWeekdayForConflicts,
                onClearConflictDeadlines = viewModel::clearConflictDeadlines,
                onCancelConflict = viewModel::cancelConflict,
                onSelectTab = viewModel::selectTab,
                onCloneTask = viewModel::cloneTask,
                onRequestDelete = viewModel::requestDelete,
                onDismissDelete = viewModel::dismissDelete,
                onConfirmDelete = viewModel::confirmDelete,
                onChooseOpenSubtasks = viewModel::chooseOpenSubtasks,
                onCancelOpenSubtasks = viewModel::cancelOpenSubtasks,
                onOpenSearch = viewModel::openSearch,
                onToggleShowCompleted = viewModel::toggleShowCompleted,
                onHiddenCompletionAnnounced = viewModel::acknowledgeHiddenCompletion,
                banner = banner,
            )
            PlannerDestination.Profile -> ProfileScreen(
                snackbarHostState = snackbarHostState,
                backHandler = backHandler,
                onBack = viewModel::navigateBack,
                onSelectTab = viewModel::selectTab,
                onOpenLists = viewModel::openLists,
                onOpenHistory = viewModel::openHistory,
                onOpenReview = viewModel::openReview,
                onOpenCategories = viewModel::openCategories,
                onOpenGoals = viewModel::openGoals,
                onOpenBackup = if (backupViewModel != null) viewModel::openBackup else null,
                account = accounts?.let {
                    val signedIn = it.uiState.status as? AccountStatus.SignedIn
                    ProfileAccount(signedIn?.name, signedIn?.email, onOpen = it::openAccount, onLogOut = it::logOut)
                },
                attention = {
                    if (attention is Attention.Failed) {
                        FailureCard(attention.failure, { accountDataViewModel?.tryAgain() }, viewModel::openBackup.takeIf { backupViewModel != null })
                    }
                    ConflictsRow(conflictCounts) { conflictsViewModel?.open() }
                },
            )
            PlannerDestination.Review -> ReviewScreen(
                state = state,
                listState = reviewListState,
                snackbarHostState = snackbarHostState,
                backHandler = backHandler,
                onBack = viewModel::navigateBack,
                onRetry = viewModel::retryReview,
                onToggleSelection = viewModel::toggleReviewSelection,
                onSelectAll = viewModel::selectAllReview,
                onClearSelection = viewModel::clearReviewSelection,
                onOpenMoveChooser = viewModel::openMoveChooser,
                onChooserPreviousWeek = viewModel::moveChooserToPreviousWeek,
                onChooserNextWeek = viewModel::moveChooserToNextWeek,
                onChooserSelectWeek = viewModel::selectChooserWeek,
                onConfirmMove = viewModel::confirmMove,
                onDismissChooser = viewModel::dismissWeekChooser,
                onChooseConflictDate = viewModel::chooseConflictDate,
                onPickConflictDate = viewModel::pickConflictDate,
                onDismissConflictDatePicker = viewModel::dismissConflictDatePicker,
                onUseSameWeekday = viewModel::useSameWeekdayForConflicts,
                onClearConflictDeadlines = viewModel::clearConflictDeadlines,
                onCancelConflict = viewModel::cancelConflict,
            )
            PlannerDestination.History -> HistoryScreen(
                state = state,
                listState = historyListState,
                snackbarHostState = snackbarHostState,
                backHandler = backHandler,
                onBack = viewModel::navigateBack,
                onRetry = viewModel::retryHistory,
                onOpenTask = viewModel::openTask,
            )
            PlannerDestination.Goals -> GoalsDestination(
                viewModel = goalsViewModel,
                snackbarHostState = snackbarHostState,
                backHandler = backHandler,
                listState = goalsListState,
                linkSearch = goalLinkSearchViewModel.uiState,
                linkSearchActions = goalLinkSearchActions,
                linkListState = goalLinkListState,
                currentWeek = state.currentWeek,
                today = state.today,
                onExit = viewModel::navigateBack,
                onOpenTask = viewModel::openTaskInPlace,
                onCreateTask = viewModel::startTaskForGoal,
                onSetCompleted = viewModel::setCompleted,
                pendingCompletion = state.pendingCompletion + state.pendingDeletion,
                subtaskChoice = state.subtaskChoice,
                onChooseOpenSubtasks = viewModel::chooseOpenSubtasks,
                onCancelOpenSubtasks = viewModel::cancelOpenSubtasks,
            )
            PlannerDestination.Lists -> {
                ListsDestination(
                    viewModel = listsViewModel,
                    snackbarHostState = snackbarHostState,
                    backHandler = backHandler,
                    overviewListState = listsOverviewListState,
                    detailListState = listDetailListState,
                    importListState = importListState,
                    onExit = viewModel::navigateBack,
                    onOpenTask = viewModel::openTaskInPlace,
                )
                // Checking off a list item whose linked task has open subtasks asks first (D-91, AC-TA37). Drawn here
                // because ListsDestination passes the list detail screen a fixed set of actions.
                listsState.subtaskChoice?.let { prompt ->
                    OpenSubtasksDialog(
                        open = prompt.open,
                        total = prompt.total,
                        onChoose = listsViewModel::chooseOpenSubtasks,
                        onCancel = listsViewModel::cancelOpenSubtasks,
                    )
                }
            }
            PlannerDestination.Search -> SearchScreen(
                search = searchState,
                planner = state,
                snackbarHostState = snackbarHostState,
                backHandler = backHandler,
                onBack = viewModel::navigateBack,
                onTextChange = searchViewModel::updateText,
                onClearText = searchViewModel::clearText,
                onFieldFocused = searchViewModel::acknowledgeFieldFocus,
                onRetry = searchViewModel::retry,
                onToggleFilterCategory = searchViewModel::toggleCategory,
                onToggleFilterPriority = searchViewModel::togglePriority,
                onSelectStatus = searchViewModel::selectStatus,
                onSelectScheduling = searchViewModel::selectScheduling,
                onSetRangeStart = searchViewModel::setRangeStart,
                onSetRangeEnd = searchViewModel::setRangeEnd,
                onToggleUndated = searchViewModel::toggleUndated,
                onClearFilters = searchViewModel::clearFilters,
                onOpenTask = viewModel::openTask,
                onSetCompleted = viewModel::setCompleted,
                onToggleCompletionBySwipe = viewModel::toggleCompletionBySwipe,
                onCloneTask = viewModel::cloneTask,
                onRequestDelete = viewModel::requestDelete,
                onDismissDelete = viewModel::dismissDelete,
                onConfirmDelete = viewModel::confirmDelete,
                onChooseOpenSubtasks = viewModel::chooseOpenSubtasks,
                onCancelOpenSubtasks = viewModel::cancelOpenSubtasks,
                listState = searchListState,
                onOpenFilters = searchViewModel::openFilterSheet,
                onCloseFilters = searchViewModel::closeFilterSheet,
            )
            PlannerDestination.Categories -> CategoriesScreen(
                state = categoriesViewModel.uiState,
                snackbarHostState = snackbarHostState,
                backHandler = backHandler,
                onBack = viewModel::navigateBack,
                onRetry = categoriesViewModel::retry,
                onAdd = categoriesViewModel::startCreate,
                onEdit = categoriesViewModel::startRename,
                onMove = categoriesViewModel::move,
                onDelete = categoriesViewModel::requestDelete,
                onNameChange = categoriesViewModel::updateName,
                pickers = categoriesViewModel,
                onSave = categoriesViewModel::save,
                onAnswerConflict = categoriesViewModel::answerConflict,
                onSaveWithAnswers = categoriesViewModel::saveWithAnswers,
                onDismissConflict = categoriesViewModel::dismissConflict,
                onSelectReplacement = categoriesViewModel::selectReplacement,
                onConfirmDelete = categoriesViewModel::confirmDelete,
                onDismissDialog = categoriesViewModel::dismissDialog,
                onMessageShown = categoriesViewModel::messageShown,
                onAnnouncementMade = categoriesViewModel::announcementMade,
                onRequestClose = categoriesViewModel::requestCloseEditor,
                onConfirmDiscard = categoriesViewModel::confirmDiscard,
                onKeepEditing = categoriesViewModel::keepEditing,
                onDeleteEdited = categoriesViewModel::requestDeleteEdited,
                onEditorBack = { categoriesViewModel.back() },
            )
            PlannerDestination.Backup -> if (backupViewModel != null) {
                val restoreCard = accountDataViewModel?.restoreCard(accounts?.overview?.status)
                BackupScreen(
                    state = backupViewModel.uiState,
                    snackbarHostState = snackbarHostState,
                    backHandler = backHandler,
                    access = access,
                    timeZone = TimeZone.currentSystemDefault(),
                    actions = BackupScreenActions(
                        onShown = backupViewModel::onShown,
                        onBack = { if (backupViewModel.back()) viewModel.navigateBack() },
                        onExport = backupViewModel::export,
                        onChooseFile = backupViewModel::chooseBackupFile,
                        onRequestReplace = backupViewModel::requestReplace,
                        onDismissConfirmation = backupViewModel::dismissConfirmation,
                        onConfirmReplace = {
                            backupViewModel.confirmReplace({ currentAccess.notifications }, { currentAccess.exactTiming })
                        },
                        onRetryRestore = {
                            backupViewModel.retryRestore({ currentAccess.notifications }, { currentAccess.exactTiming })
                        },
                        onCancel = backupViewModel::cancel,
                        onDone = backupViewModel::done,
                        onExportSavedCopy = { accountDataViewModel?.exportSavedCopy() },
                        onConfirmAccountRestore = backupViewModel::confirmAccountRestore,
                    ),
                    savedCopy = accountDataViewModel?.takeIf { it.hasSavedCopy }?.uiState?.savedCopy,
                    status = {
                        restoreCard?.let { RestoreStatus(it) }
                        accountDataViewModel?.openNotices.orEmpty().forEach { notice ->
                            key(notice.id) { NoticeCard(notice) { accountDataViewModel?.dismissNotice(notice.id) } }
                        }
                    },
                    isRestoring = restoreCard != null,
                    isBound = accounts?.isBound == true,
                    isExportRunning = backupViewModel.isExportRunning,
                )
            } else {
                // A host without backup support never shows the row; leave if the destination survived somehow.
                LaunchedEffect(Unit) { viewModel.navigateBack() }
            }
        }
    }
    if (accounts != null) {
        val isPlain = editor == null && detail == null
        val showsAttention = isPlain && when (state.destination) {
            PlannerDestination.Week, PlannerDestination.Inbox -> true
            PlannerDestination.Profile -> attention is Attention.Failed && accounts.uiState.form == null && conflictsViewModel?.uiState?.isOpen != true
            else -> false
        }
        AttentionAnnouncement(attention, isTrying = accounts.overview?.status == SyncStatus.Syncing, isShown = showsAttention)
        LogoutSheet(accounts, export)
    }
}
