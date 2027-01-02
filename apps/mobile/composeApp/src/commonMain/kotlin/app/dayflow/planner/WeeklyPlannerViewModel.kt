package app.dayflow.planner

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.dayflow.backup.DraftFlush
import app.dayflow.backup.OpenEditor
import app.dayflow.backup.PostRestoreNotice
import app.dayflow.backup.RestoreCoordinator
import app.dayflow.backup.RestoreState
import app.dayflow.data.CategoryOperations
import app.dayflow.data.DataSupersededException
import app.dayflow.data.DraftConflict
import app.dayflow.data.EditorDraft
import app.dayflow.data.EditorDraftStore
import app.dayflow.data.GoalOperations
import app.dayflow.data.refuse
import app.dayflow.goals.GoalChoice
import app.dayflow.goals.GoalId
import app.dayflow.data.EditorDraftTab
import app.dayflow.data.EditorReturn
import app.dayflow.data.PlannerPreferences
import app.dayflow.data.WriteInterruptedException
import app.dayflow.data.TaskOperations
import app.dayflow.data.keepsDataSince
import app.dayflow.data.launchWrite
import app.dayflow.data.repeatingOnReset
import app.dayflow.lists.ChecklistTemplate
import app.dayflow.lists.ListId
import app.dayflow.lists.ListItemId
import app.dayflow.reminder.NotificationAccess
import app.dayflow.sync.conflict.ConflictResolver
import app.dayflow.sync.conflict.ResolveOutcome
import app.dayflow.task.BaselineItem
import app.dayflow.task.CategoryId
import app.dayflow.task.ChangeScope
import app.dayflow.task.ChecklistDraftItem
import app.dayflow.task.ChecklistItem
import app.dayflow.task.ChecklistItemDeleted
import app.dayflow.task.ChecklistItemId
import app.dayflow.task.ChecklistItemNotFound
import app.dayflow.task.ChecklistItemUnchanged
import app.dayflow.task.ChecklistItemUpdated
import app.dayflow.task.ConversionAlreadySaved
import app.dayflow.task.ConversionSource
import app.dayflow.task.DeadlineChoice
import app.dayflow.task.DeadlineConflicts
import app.dayflow.task.DeletedSubtask
import app.dayflow.task.EditContext
import app.dayflow.task.EditUnit
import app.dayflow.task.EditorConflict
import app.dayflow.task.Keep
import app.dayflow.task.Occurrence
import app.dayflow.task.OpenSubtaskChoice
import app.dayflow.task.SubtaskConverted
import app.dayflow.task.TaskBaseline
import app.dayflow.task.TaskBaselineFields
import app.dayflow.task.TaskChecklist
import app.dayflow.task.TaskEditConflicts
import app.dayflow.task.TaskNeedsSubtaskChoice
import app.dayflow.task.RemovedSubtask
import app.dayflow.task.RepeatEnd
import app.dayflow.task.RepeatEndKind
import app.dayflow.task.RepeatRule
import app.dayflow.task.RepeatSchedule
import app.dayflow.task.Task
import app.dayflow.task.TaskDraft
import app.dayflow.task.TaskContentMode
import app.dayflow.task.TaskCreated
import app.dayflow.task.TaskId
import app.dayflow.task.TaskInputError
import app.dayflow.task.TaskInputField
import app.dayflow.task.TaskInputRejected
import app.dayflow.task.TaskNotFound
import app.dayflow.task.TaskPriority
import app.dayflow.task.TaskUnchanged
import app.dayflow.task.TaskUpdated
import app.dayflow.task.TasksMoved
import app.dayflow.task.UnitRef
import app.dayflow.task.WeekStart
import app.dayflow.task.categoryName
import app.dayflow.task.categoryOf
import app.dayflow.task.contains
import app.dayflow.task.draftReminderFitsTemplate
import app.dayflow.task.durationUntilNextLocalMidnight
import app.dayflow.task.generationThrough
import app.dayflow.task.nextConflict
import app.dayflow.task.recordMove
import app.dayflow.task.recordRestore
import app.dayflow.task.reminderFitsSeriesBase
import app.dayflow.task.resolveReminderInstant
import app.dayflow.task.splitsRecurringSeries
import app.dayflow.task.takesReminderTemplateFromDraft
import app.dayflow.task.taskBaseline
import kotlin.concurrent.Volatile
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlinx.datetime.todayIn
import kotlinx.datetime.yearMonth
import kotlin.time.Duration.Companion.milliseconds

/**
 * Screen state and actions of the weekly planner. State is one immutable [WeeklyPlannerUiState] in Compose snapshot
 * state, written synchronously on the ViewModel's (main) dispatcher, so text fields never lag behind it.
 *
 * [timeZone] is read on every navigation action and date check, so a timezone change while the app runs is picked up.
 * Today's date is re-read on navigation, at local midnight (a timer in [viewModelScope]) and whenever the platform calls
 * [onDateMayHaveChanged] (resume, time or time-zone change). Tests pass their own [coroutineScope]; the default is
 * evaluated only in production.
 *
 * Recurring occurrences are generated by [TaskOperations.prepareOccurrences] at start-up, on every week selection, on
 * every date check and after a save whose result repeats (F-3). Generation runs beside the week and due observations
 * and its failures are ignored (F-4): the next trigger retries.
 *
 * Beside the weekly planner (home) the ViewModel holds the other destinations: the Backlog and Profile tabs and, from the
 * Profile page, the review, the history and Lists ([PlannerTab], [WeeklyPlannerUiState.tab]). The Backlog and the review are observed
 * for its lifetime, the history only while it shows. Opening, selecting in and leaving the review writes nothing and
 * generates nothing (AC-40).
 *
 * A row tap opens the task details page ([openTask]); its Edit task opens the editor ([editFromDetail]). The open editor
 * is kept as a recoverable draft in [drafts] (plan revision 003 section D): one debounced write job at a time
 * ([DRAFT_DEBOUNCE], flushed by [flushDraft] when the app stops), cancelled and joined before Save, discard or a clear,
 * so no write lands after them. On start the stored draft is restored with its return context; reminder taps wait for
 * that ([draftReady]).
 *
 * The category catalog ([categories], V2 section 3) is observed for the ViewModel's lifetime into
 * [WeeklyPlannerUiState.categories]; Weekly's groups follow it (catalog order, a trailing "Unknown category" group) and
 * are regrouped when it changes. [preferences] holds the persisted Show completed and collapse state.
 *
 * V2 section 4: [goals], when given, supplies the editor's Goal row choices ([WeeklyPlannerUiState.goalChoices]),
 * observed for the ViewModel's lifetime; without it the row offers no goal. The Goals screen itself has its own
 * ViewModel ([app.dayflow.goals.ui.GoalsViewModel]); the planner only records that it shows ([openGoals]).
 *
 * V3-16: [conflicts], when given, closes the sync conflict whose change the editor was opened with, together with its save
 * ([openConflictEditor]).
 */
class WeeklyPlannerViewModel(
    private val tasks: TaskOperations,
    private val clock: Clock,
    private val timeZone: () -> TimeZone,
    private val drafts: EditorDraftStore,
    private val categories: CategoryOperations,
    private val preferences: PlannerPreferences,
    coroutineScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    private val goals: GoalOperations? = null,
    private val restore: RestoreCoordinator? = null,
    private val postRestoreNotice: PostRestoreNotice? = null,
    private val conflicts: ConflictResolver? = null,
) : ViewModel(coroutineScope) {

    var uiState: WeeklyPlannerUiState by mutableStateOf(initialState())
        private set

    /** The sync conflict that the open editor's save closes; gone with that editor. */
    private var conflictEdit: DraftConflict? by mutableStateOf(null)

    /** What to do in the editor [openConflictEditor] opened; null for every other editor. */
    val conflictHint: String? get() = conflictEdit?.hint

    /** Incremented for every published request, so equal weeks never conflate (A → B → A). */
    private var generation = 0L
    private val weekRequests = MutableStateFlow(WeekRequest(uiState.selectedWeek, generation))

    /** The due observation's own request counter, so a date change or retry re-observes even for an equal date. */
    private var dueGeneration = 0L
    private val dueRequests = MutableStateFlow(DueRequest(uiState.today, dueGeneration))

    /** Waits until the next local midnight, then checks the date; restarted by every date check. */
    private var midnightJob: Job? = null
    private var lastMessageId = 0L

    /** Ids of reveal and focus requests, unique per request, so a repeat is never mistaken for a handled one. */
    private var lastRequestId = 0L

    /**
     * Ids in `pendingDeletion` whose storage delete has already returned; each leaves both sets when an applied list
     * emission no longer contains it. Ids still waiting for storage are not in here.
     */
    private var deletedAwaitingListUpdate: Set<TaskId> = emptySet()

    /**
     * Deletion Retries (task id to its message) tapped while that task's completion was pending. Each is offered again
     * as a new message when the completion finishes, unless the task turned out to be gone or is being deleted (see
     * [isBeingDeleted]); then it is dropped.
     */
    private var deferredDeletionRetries: Map<TaskId, PlannerMessage.DeletionFailed> = emptyMap()

    private var inboxJob: Job? = null
    private var reviewJob: Job? = null
    private var historyJob: Job? = null

    /** Observes the open editor's stored checklist (an existing checklist task); replaced by the next editor. */
    private var checklistJob: Job? = null

    /** The last completed list the history received, so a time-zone change can re-express its local times. */
    private var completedTasks: List<Task> = emptyList()

    /** A move waiting for storage (from the chooser or a Retry); further moves are ignored meanwhile. */
    private var isMoveInFlight = false

    /** The platform's notification permission state, reported by [onNotificationAccessChanged]. */
    private var notificationAccess = NotificationAccess.Allowed

    /** Whether this ViewModel already asked for notification permission; it asks at most once (never loops). */
    private var hasRequestedNotifications = false

    /** A task to open from a reminder once the dirty editor's "Discard changes?" is answered with Discard. */
    private var pendingOpenTask: Task? = null

    /** Observes the details page's stored checklist; replaced by the next details page. */
    private var detailChecklistJob: Job? = null

    /** The one pending draft write (debounced, or a flush); every draft write goes through it (section D, point 1). */
    private var draftJob: Job? = null

    /** The last draft clear; a later write waits for it, so a clear never overtakes a newer draft. */
    private var clearJob: Job? = null

    /**
     * The draft last written, without its timestamp; a write of the same content is skipped. A reset or repair of the same
     * account leaves the stored draft alone, so this stays true then. It is null after a start, also when the editor came from
     * the stored draft, so that one is written once more. Written on the main thread and read by [openEditor] from others.
     */
    @Volatile
    private var lastWrittenDraft: EditorDraft? = null

    /** The storage refused the newest text because other data came in, and has reported it. */
    private var isDraftRefused = false

    /** The list Lists shows (its detail or import), reported by the root; part of an editor draft's return context. */
    private var openListId: ListId? = null

    /**
     * Completed once the stored draft has been restored or dropped; reminder taps wait for it (AC-TF23c). Only the
     * current draft read completes it ([startDraftRead], [endDraftRead]): a read that a later one superseded (a start-up
     * read still running when Done reloads) leaves it to that later read, so a queued tap never opens before the
     * restored draft (F002).
     */
    private var draftReady = CompletableDeferred<Unit>()

    /** The current draft read's number; a read ending with another number was superseded. */
    private var draftReadGeneration = 0L

    /** The current draft read has not ended; while it runs it owns [draftReady], which is not complete. */
    private var draftReadInFlight = false

    /**
     * The current draft decision ([draftReady]): completes when the current read (the start-up read, or Done's reload,
     * which supersedes a start-up read still running) has applied, dropped, deferred or abandoned the stored draft. Read
     * on the main thread; for the restore race tests.
     */
    internal val draftDecision: Deferred<Unit> get() = draftReady

    /**
     * The tasks Search shows ([showSearchResults]), or null while Search does not show: they count as shown, so the
     * completion dialog and the pending-delete lock work for a result in any week (M2).
     */
    private var searchShown: List<Task>? = null

    /** The tasks of the goal whose details show ([showGoalTasks]), which count as shown in the same way. */
    private var goalShown: List<Task> = emptyList()

    /**
     * The goal form on the Goals screen holds changes. A task from a reminder then opens over it instead of leaving Goals,
     * because leaving Goals gives the form up. Told by the root.
     */
    internal var hasGoalFormBehind: Boolean = false

    /** The goal that a restored editor was opened from, for the root to open again ([onGoalOpened]). */
    internal var goalToOpen: GoalId? by mutableStateOf(null)
        private set

    /** The last stored Show completed value and collapsed set (V2 section 3); the UI shows them plus pending writes. */
    private var storedShowCompleted = true
    private var storedCollapsed: Set<CategoryId> = emptySet()

    /** Optimistic preference changes whose write has not answered yet; a failed write reverts to the stored value. */
    private var pendingShowCompleted: Boolean? = null
    /** A week emission that arrived before the catalog's first emission (see [observe]). */
    private var heldWeek: Pair<WeekRequest, List<Task>>? = null

    private var pendingCollapse: Map<CategoryId, Boolean> = emptyMap()

    /** Whether the stored goals have been received ([observeGoalChoices]); a failed observation resets it. */
    private var goalChoicesLoaded = false

    /** The goal choices observation ([observeGoalChoices]); replaced after a backup restore. */
    private var goalChoicesJob: Job? = null

    /**
     * The data epoch this ViewModel's state belongs to (v2 section 5, D-147): every planner write is tagged with it at
     * launch ([launchWrite]), and it is replaced only by [adoptEpoch] and [continueInEpoch] after a whole-data replace.
     */
    private var viewEpoch: Long = restore?.dataEpoch?.value ?: 0L

    /** [viewEpoch] as a flow, so a draft load that has to start again waits until the new epoch was adopted. */
    private val adoptedEpoch = MutableStateFlow(viewEpoch)

    /** The start-up draft load was skipped because a restore result was showing; acknowledging it loads the draft. */
    private var startupDraftDeferred = false

    /** The screen that shows behind the Backup page during a restore, for when the restore ends without replacing anything. */
    private var coveredDestination: PlannerDestination? = null

    /** For a restore into the account, or the account's data, that is about to replace the planner's ([RestoreCoordinator]). */
    private val openEditor = object : OpenEditor {
        /** The state is a snapshot value, so another thread reads one that belongs together. */
        override val hasUnstoredText: Boolean get() = viewModelScope.isActive && holdsUnstoredText()

        override suspend fun store(): DraftFlush {
            // A planner that is gone has no text any more. One that goes during the write leaves no answer.
            var flush = if (viewModelScope.isActive) DraftFlush.CANCELLED else DraftFlush.NOTHING
            // In the planner's scope: a caller that gives up waiting does not stop the write.
            viewModelScope.launch { flush = storeOpenEditor() }.join()
            return flush
        }
    }

    init {
        // The catalog first, so the first week emission already groups by it.
        observeCategories()
        observePreferences()
        viewModelScope.launch { weekRequests.collectLatest(::observe) }
        viewModelScope.launch { dueRequests.collectLatest(::observeDue) }
        observeInbox()
        observeReview(uiState.currentWeek)
        observeChecklistTemplates()
        observeGoalChoices()
        prepare()
        restartMidnightTimer()
        restore?.addEditor(openEditor)
        observeRestore()
        restoreDraft()
    }

    // Destinations

    /**
     * The bottom bar's Backlog, Weekly or Profile: shows that tab. The selected week never changes (AC-79, AC-TF9), except
     * that tapping the active Weekly tab on another week shows the current week (AC-TF49); on the current week that tap
     * does nothing. Ignored while an editor, the details page or a dialog is open; while a picker, sheet or chooser is
     * open the tap never changes the week (AC-TF54) and keeps its earlier effect (an open week picker closes).
     */
    fun selectTab(tab: PlannerTab) {
        if (tab == PlannerTab.Week && canChangeWeekFromPlanner()) {
            syncToday()
            if (uiState.selectedWeek != uiState.currentWeek) {
                showCurrentWeek()
                return
            }
        }
        navigate(tab.destination)
    }

    /**
     * A horizontal swipe on the Weekly header or panel (AC-TF45): shows the next week ([next]) or the previous one, one
     * week per gesture. Ignored away from Weekly and while an editor, the details page, the week picker, the delete
     * dialog, the category sheet or the week chooser is open (AC-TF54).
     */
    fun swipeToWeek(next: Boolean) {
        if (!canChangeWeekFromPlanner()) return
        if (next) showNextWeek() else showPreviousWeek()
    }

    /** Whether a gesture or the Weekly tab may change the viewed week: Weekly shows with nothing over it. */
    private fun canChangeWeekFromPlanner(): Boolean {
        val state = uiState
        return state.destination == PlannerDestination.Week && state.editor == null && state.detail == null &&
            state.weekPicker == null && state.deleteConfirmation == null && !state.isCategoryChooserOpen &&
            state.weekChooser == null && state.subtaskChoice == null
    }

    /**
     * The Profile page's "Review unfinished tasks", always enabled: shows the review with nothing selected, its empty
     * state when nothing is unfinished. Writes and generates nothing (AC-40). Back returns to the Profile page.
     */
    fun openReview() = navigate(PlannerDestination.Review)

    /** The Profile page's "Completion history": shows the completed tasks, observed from now until the history is left. */
    fun openHistory() = navigate(PlannerDestination.History)

    /**
     * The Profile page's "Lists": shows Lists (AC-57). What Lists shows is the lists ViewModel's state; the planner only
     * records the destination, so Back returns to the Profile page, on the same week. Ignored while an editor or a dialog
     * is open.
     */
    fun openLists() = navigate(PlannerDestination.Lists)

    /**
     * The Weekly header's and the Backlog bar's Search (V2 section 3, AC-CS18): shows Search over the current list tab,
     * which Back returns to on the same week. Ignored away from Weekly and the Backlog and while an editor, the details
     * page, a dialog, a picker or a sheet is open.
     */
    fun openSearch() {
        val state = uiState
        if (state.destination != PlannerDestination.Week && state.destination != PlannerDestination.Inbox) return
        if (state.weekPicker != null || state.isCategoryChooserOpen || state.weekChooser != null) return
        navigate(PlannerDestination.Search)
    }

    /** The Profile page's "Categories" (AC-CS1): shows category management; Back returns to the Profile page. */
    fun openCategories() {
        if (uiState.destination != PlannerDestination.Profile) return
        navigate(PlannerDestination.Categories)
    }

    /** Clears the "{title} completed" announcement once spoken. */
    fun acknowledgeHiddenCompletion(id: Long) {
        if (uiState.hiddenCompletion?.id == id) uiState = uiState.copy(hiddenCompletion = null)
    }

    /**
     * The shared Show completed toggle on the Weekly header and the Backlog bar (AC-CS35): applies at once and is
     * stored; a failed write reverts to the stored value with "Couldn't save this setting." Writes no task data.
     */
    fun toggleShowCompleted() {
        val show = !uiState.showCompleted
        pendingShowCompleted = show
        uiState = uiState.copy(showCompleted = show)
        launchWrite {
            val failed = try {
                writing { preferences.setShowCompleted(show) }
                storedShowCompleted = show
                false
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                true
            }
            if (pendingShowCompleted == show) pendingShowCompleted = null
            uiState = uiState.copy(
                showCompleted = pendingShowCompleted ?: storedShowCompleted,
                message = if (failed) PlannerMessage.SettingNotSaved(nextMessageId()) else uiState.message,
            )
        }
    }

    /**
     * The Profile page's "Goals" (V2 section 4): shows the Goals screen, drawn from the goals ViewModel's own state. Back
     * returns to the Profile page, on the same week. Ignored while an editor or a dialog is open.
     */
    fun openGoals() = navigate(PlannerDestination.Goals)

    /**
     * The Profile page's "Backup and restore" (v2 section 5): shows the Backup screen. What it shows is the backup
     * ViewModel's state; Back returns to the Profile page.
     */
    fun openBackup() = navigate(PlannerDestination.Backup)

    // Backup and restore (v2 section 5, D-147: the data epoch and the restore coordinator)

    /** Whether a restore runs or its result waits to be acknowledged: navigation is ignored (the Backup screen stays). */
    private fun isRestoreActive(): Boolean = restore != null && restore.state.value != RestoreState.Idle

    /**
     * Launches a planner write tagged with the data epoch this ViewModel shows, captured now ([viewEpoch]). A write that
     * reaches storage after a restore committed writes nothing ([app.dayflow.data.DataSupersededException], a
     * cancellation), so no pre-restore state lands on the restored data. Only leaf writes, never around a collection;
     * occurrence generation ([prepare]) stays untagged. After a reset or repair of the same account, [writing] repeats it.
     */
    private fun launchWrite(block: suspend CoroutineScope.() -> Unit): Job =
        viewModelScope.launchWrite(restore?.dataEpoch, viewEpoch, block)

    /** One storage call of a [launchWrite]. A call the epoch refused while the account's data came again runs once more. */
    private suspend fun <R> writing(write: suspend () -> R): R = restore?.dataEpoch.repeatingOnReset(write)

    /** Adopts each whole-data replace ([adoptEpoch], [continueInEpoch]) and shows the one-time "Backup restored" notice. */
    private fun observeRestore() {
        restore?.let { coordinator ->
            viewModelScope.launch {
                coordinator.dataEpoch.collect {
                    when {
                        it <= viewEpoch -> Unit
                        coordinator.dataEpoch.keepsDataSince(viewEpoch) -> continueInEpoch(it)
                        else -> adoptEpoch(it)
                    }
                }
            }
        }
        restore?.let { coordinator ->
            viewModelScope.launch {
                var before: RestoreState = RestoreState.Idle
                coordinator.state.collect {
                    if (it == RestoreState.Idle) uncover()
                    if (it == RestoreState.Idle && before is RestoreState.Restoring) loadDeferredDraft()
                    before = it
                }
            }
        }
        postRestoreNotice?.let { notice ->
            viewModelScope.launch {
                notice.pending.collect { pending ->
                    if (!pending) return@collect
                    uiState = uiState.copy(message = PlannerMessage.BackupRestored(nextMessageId()))
                    notice.consume()
                }
            }
        }
    }

    /**
     * A reset or repair brought the same account's data again. The user goes on: the editor with its baseline, its conflict and
     * its focus, the pages, sheets, questions and pending writes all stay, and the observations bring the rows. A save then
     * meets changed fields or a missing task by its usual rules. Only what waited for the old rows is settled here: a deleted
     * task that came back is usable again, the details page shows the task as it is now or that it is gone, and occurrences are
     * prepared.
     */
    private fun continueInEpoch(epoch: Long) {
        viewEpoch = epoch
        adoptedEpoch.value = epoch
        uiState = uiState.copy(pendingDeletion = uiState.pendingDeletion - deletedAwaitingListUpdate)
        deletedAwaitingListUpdate = emptySet()
        uiState.detail?.taskId?.let(::rereadDetail)
        prepare()
    }

    private fun rereadDetail(id: TaskId) {
        viewModelScope.launch {
            try {
                val task = tasks.getTask(id)
                updateDetailFor(id) { if (task == null) it.copy(isMissing = true) else it.copy(task = task, isMissing = false) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Ignored: the page keeps what it shows; a write on it answers from storage.
            }
        }
    }

    /**
     * A restore committed (plan revision 002 section 6.6), or an account's first download or removal, in this order: the pending draft write and clear are
     * cancelled and joined; the transient state that pointed at the old data is reset; the last written draft is
     * forgotten; the new epoch is adopted; occurrences are prepared for the restored series. The destination stays on
     * the Backup screen, whose result shows until Done ([onRestoreFinished]). Text that came after the last look at the
     * editor and was not stored is gone, and is reported like every other write that came too late. Account data in place of
     * this device's leaves the stored draft alone and has no result to acknowledge, so the draft opens from here: that of
     * the editor that was open, or one whose start-up load the replacement has overtaken.
     */
    private suspend fun adoptEpoch(epoch: Long) {
        val pendingDraft = draftJob
        draftJob = null
        pendingDraft?.cancelAndJoin()
        val pendingClear = clearJob
        clearJob = null
        pendingClear?.cancelAndJoin()
        // A save that is still on its way is refused by itself.
        if (!isDraftRefused && uiState.editor?.isSaving != true && holdsUnstoredText()) restore?.dataEpoch?.refuse(viewEpoch)
        coveredDestination = null
        resetForReplacedData()
        lastWrittenDraft = null
        isDraftRefused = false
        viewEpoch = epoch
        adoptedEpoch.value = epoch
        prepare()
        if (!isRestoreActive()) restoreDraft()
    }

    /**
     * Resets the transient planner state that pointed at the replaced data: details, editor, dialogs including the
     * category chooser, sheets, selections, pending sets and optimistic settings (a superseded write never answers),
     * the hidden-completion announcement and the expansion choices; the goal choices are observed again. Category
     * collapse and Show completed are stored preferences and come back from storage.
     */
    private fun resetForReplacedData() {
        pendingOpenTask = null
        isMoveInFlight = false
        pendingShowCompleted = null
        pendingCollapse = emptyMap()
        deletedAwaitingListUpdate = emptySet()
        deferredDeletionRetries = emptyMap()
        checklistJob?.cancel()
        checklistJob = null
        detailChecklistJob?.cancel()
        detailChecklistJob = null
        conflictEdit = null
        uiState = uiState.copy(
            editor = null,
            detail = null,
            message = null,
            weekPicker = null,
            weekChooser = null,
            deleteConfirmation = null,
            subtaskChoice = null,
            isCategoryChooserOpen = false,
            listOpenRequest = null,
            pendingReveal = null,
            pendingCompletion = emptySet(),
            pendingDeletion = emptySet(),
            reviewSelection = emptySet(),
            isInboxCompletedExpanded = false,
            isDueTodayExpanded = false,
            isOverdueExpanded = false,
            // V2 sections 3 and 4: the hidden-completion announcement named an old task, and the goal choices are
            // reloaded from the restored data (until then [withKnownGoal] keeps a draft's goal as chosen).
            hiddenCompletion = null,
            goalChoices = emptyList(),
            showCompleted = storedShowCompleted,
        )
        publishCollapsed()
        goalChoicesLoaded = false
        observeGoalChoices()
    }

    /**
     * While a restore runs or its result waits (the root calls this whenever the coordinator is not Idle, also after
     * recreation): the Backup screen is the destination. An open editor stays in front and keeps the screen it belongs to:
     * the draft holds that, and a draft that nobody changed must not look changed to the restore. Once the data was replaced
     * there is no editor, and the root calls this again.
     */
    fun showRestoreInProgress() {
        if (!isRestoreActive() || uiState.editor != null || uiState.destination == PlannerDestination.Backup) return
        coveredDestination = uiState.destination
        setDestination(PlannerDestination.Backup)
    }

    /**
     * A restore ended without a result, so no acknowledgement follows ([onRestoreFinished]): a start-up load that it put off
     * is made up for here. With a result only the planner that receives Done loads.
     */
    private fun loadDeferredDraft() {
        if (!startupDraftDeferred) return
        startupDraftDeferred = false
        if (draftReady.isCompleted) draftReady = CompletableDeferred()
        restoreDraft()
    }

    /** Whether [destination] is only behind the Backup screen for a restore, so what is open there stays ([uncover]). */
    fun isBehindRestore(destination: PlannerDestination): Boolean = coveredDestination == destination

    /** A restore ended and replaced nothing: the user goes on where it came in between. */
    private fun uncover() {
        val destination = coveredDestination ?: return
        coveredDestination = null
        if (uiState.destination == PlannerDestination.Backup) setDestination(destination)
    }

    /**
     * Done or Back on the restore result, or Cancel or Back on a failure (owner answer Q4, D-147): acknowledges restore
     * [id]. After a restore, Weekly shows on the current week and the restored unsaved draft, if any, reopens exactly as
     * at start-up, once; a planner that skipped its start-up load while a result showed loads the stored draft now. A
     * reminder tap waiting meanwhile ([openTaskFromReminder]) opens after that ([draftReady]). The failure's "Try again"
     * acknowledges through here too; acknowledging a failure with no deferred start-up load changes nothing else. In
     * the app a deferred load never meets Try again: a recreated planner comes with a recreated backup screen, which has
     * no checked file, so Try again is not offered there. Called from a click on `Main.immediate`, the launch below runs
     * at once, before any next restore begins. Only when it runs after a next restore began (a queued dispatch, as in
     * the host tests) does it wait for that restore's result, keeping the deferral and [draftReady] for the next
     * acknowledgement.
     */
    fun onRestoreFinished(id: Long) {
        val coordinator = restore ?: return
        // The result was read; what follows it is decided here.
        coveredDestination = null
        // Replaced before the acknowledgement, so a reminder tap released by it waits for this reload.
        val ready = if (draftReady.isCompleted) CompletableDeferred<Unit>() else draftReady
        draftReady = ready
        val restored = coordinator.acknowledge(id)
        if (restored) {
            setDestination(PlannerDestination.Week)
            showCurrentWeek()
        }
        if (!restored && !startupDraftDeferred) {
            // Nothing changed. A start-up read still running owns [ready] and completes it after deciding on the
            // unchanged data, so a tap released by this acknowledgement still waits for that draft.
            if (!draftReadInFlight) ready.complete(Unit)
            return
        }
        startupDraftDeferred = false
        // Supersedes a start-up read still running: only this reload completes [ready].
        val read = startDraftRead()
        viewModelScope.launch {
            var deferredAgain = false
            try {
                // A restore that began before this ran (only with a queued dispatch; see above) owns the reload then.
                if (coordinator.awaitNotRestoring() is RestoreState.Finished) {
                    startupDraftDeferred = true
                    deferredAgain = true
                    return@launch
                }
                adoptedEpoch.first { it >= coordinator.dataEpoch.value }
                loadStoredDraft()
            } finally {
                // Kept open while deferred again: the next acknowledgement reuses and completes it.
                endDraftRead(read, ready, complete = !deferredAgain)
            }
        }
    }

    /** Starts a draft read that owns [draftReady] from now on; an older read still running no longer completes it. */
    private fun startDraftRead(): Long {
        draftReadInFlight = true
        return ++draftReadGeneration
    }

    /**
     * Ends draft read [generation]. Only the current read completes [ready] (unless [complete] is false, a deferral the
     * next acknowledgement takes over); a superseded read leaves it to the read that superseded it, which reuses the
     * same deferred, so no waiter is left without a read that completes it.
     */
    private fun endDraftRead(generation: Long, ready: CompletableDeferred<Unit>, complete: Boolean = true) {
        if (generation != draftReadGeneration) return
        draftReadInFlight = false
        if (complete) ready.complete(Unit)
    }

    /**
     * Back (toolbar or system) outside the editor (AC-TF10): an open week picker closes, keeping the week; the review,
     * the history and Lists' overview return to the Profile page; the Profile page returns to the last of Weekly and
     * Backlog ([WeeklyPlannerUiState.listTab]); the Backlog tab returns to Weekly. On Weekly it does nothing (the platform
     * handles Back there). The details page closes first, back to its origin. The selected week never changes. Ignored
     * while an editor is open.
     */
    fun navigateBack() {
        if (uiState.editor != null) return
        if (uiState.weekPicker != null) {
            dismissWeekPicker()
            return
        }
        if (uiState.detail != null) {
            closeDetail()
            return
        }
        when (uiState.destination) {
            PlannerDestination.Week -> Unit
            PlannerDestination.Inbox -> navigate(PlannerDestination.Week)
            PlannerDestination.Profile -> navigate(uiState.listTab.destination)
            PlannerDestination.Review, PlannerDestination.History, PlannerDestination.Lists,
            PlannerDestination.Categories, PlannerDestination.Goals, PlannerDestination.Backup,
            -> navigate(PlannerDestination.Profile)
            // Search opens only from Weekly or the Backlog, so it returns there (V2 section 3).
            PlannerDestination.Search -> navigate(uiState.listTab.destination)
        }
    }

    // Week picker (the Weekly header's range button)

    /**
     * The Weekly header's range button, on every week (AC-TF1): opens the week picker on the viewed week and its month.
     * Ignored away from Weekly and while an editor, a dialog or a sheet is open.
     */
    fun openWeekPicker() {
        if (uiState.destination != PlannerDestination.Week || uiState.editor != null || uiState.detail != null) return
        if (uiState.deleteConfirmation != null || uiState.isCategoryChooserOpen || uiState.weekPicker != null) return
        syncToday()
        val week = uiState.selectedWeek
        uiState = uiState.copy(weekPicker = WeekPickerState(WeekPickerPurpose.Browse, week, week.date.yearMonth))
    }

    /** The picker's previous-month arrow: shows the month before; the selected week stays. */
    fun showPickerPreviousMonth() = updatePicker { it.copy(month = it.month.minus(1, DateTimeUnit.MONTH)) }

    /** The picker's next-month arrow: shows the month after; the selected week stays. */
    fun showPickerNextMonth() = updatePicker { it.copy(month = it.month.plus(1, DateTimeUnit.MONTH)) }

    /** A picker row (any of its seven days, adjacent-month days included): selects that Monday-to-Sunday week. */
    fun selectPickerWeek(week: WeekStart) = updatePicker { it.copy(selected = week) }

    /** The picker's "This week" (current week) and "Next week": selects that week and shows its Monday's month. */
    fun selectPickerShortcut(next: Boolean) {
        if (uiState.weekPicker == null) return
        syncToday()
        val week = if (next) uiState.currentWeek.next() else uiState.currentWeek
        updatePicker { it.copy(selected = week, month = week.date.yearMonth) }
    }

    /**
     * The editor's Week "Change" (or "Schedule" for a Backlog task): opens the week picker in editor mode on the draft's
     * week, or the current week for a Backlog task (AC-TF6). Ignored while saving or deleting.
     */
    fun openEditorWeekPicker() {
        val editor = uiState.editor ?: return
        if (editor.isBusy || uiState.weekPicker != null) return
        syncToday()
        val week = editor.fields.week ?: uiState.currentWeek
        uiState = uiState.copy(weekPicker = WeekPickerState(WeekPickerPurpose.Editor, week, week.date.yearMonth))
    }

    /**
     * The picker's confirm button: "Show week" closes it and shows the selected week on Weekly; the editor's "Use week"
     * closes it and sets only the draft's week (the due date stays; a deadline now outside it shows its notice).
     */
    fun confirmWeekPicker() {
        val picker = uiState.weekPicker ?: return
        uiState = uiState.copy(weekPicker = null)
        when (picker.purpose) {
            WeekPickerPurpose.Browse -> showWeek(picker.selected)
            WeekPickerPurpose.Editor -> updateFields { it.copy(week = picker.selected) }
        }
    }

    /** Cancel, Back or a tap outside the picker: closes it; the viewed week stays as it was (AC-TF6). */
    fun dismissWeekPicker() {
        if (uiState.weekPicker != null) uiState = uiState.copy(weekPicker = null)
    }

    /**
     * Opens [id]'s details page over the current screen without navigating (a list item's "Open task", or scheduling an
     * item that is already linked, AC-63); Back returns to Lists. Reads the task with [TaskOperations.getTask]: a missing
     * task shows "This task no longer exists."; a failed read offers Retry. The page opens only if, once the read
     * returns, no editor or details page is open and the destination is still the one the request came from; otherwise
     * nothing opens.
     */
    fun openTaskInPlace(id: TaskId) {
        if (uiState.editor != null || uiState.detail != null) return
        val from = uiState.destination
        viewModelScope.launch {
            val task = try {
                tasks.getTask(id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                uiState = uiState.copy(message = PlannerMessage.OpenTaskFailed(nextMessageId(), id, inPlace = true))
                return@launch
            }
            if (task == null) {
                uiState = uiState.copy(message = PlannerMessage.OpenedTaskMissing(nextMessageId()))
                return@launch
            }
            if (uiState.editor != null || uiState.detail != null || uiState.destination != from) return@launch
            openDetail(task)
        }
    }

    /**
     * Shows [week] on the Weekly tab, expands [category] there and reveals [taskId]: the same path as the Show action of
     * "Saved to {week}." (used by Lists' "Scheduled in {range}" Show). A details page closes. Ignored while an editor is
     * open (AC-104).
     */
    fun showTaskInWeek(week: WeekStart, category: CategoryId, taskId: TaskId) {
        if (uiState.editor != null) return
        setDestination(PlannerDestination.Week)
        showWeek(week)
        expandAndReveal(week, category, taskId)
    }

    /** Re-observes the Backlog after a load failure; does nothing otherwise. */
    fun retryInbox() {
        if (uiState.inbox != TaskListState.Failed) return
        uiState = uiState.copy(inbox = TaskListState.Loading)
        observeInbox()
    }

    /** Re-observes the review after a load failure; does nothing otherwise. */
    fun retryReview() {
        if (uiState.review != TaskListState.Failed) return
        uiState = uiState.copy(review = TaskListState.Loading)
        observeReview(uiState.currentWeek)
    }

    /** Re-observes the history after a load failure while it shows; does nothing otherwise. */
    fun retryHistory() {
        if (uiState.history != HistoryState.Failed || uiState.destination != PlannerDestination.History) return
        uiState = uiState.copy(history = HistoryState.Loading)
        observeHistory()
    }

    /** Opens or closes the Backlog's "Completed (N)" section. */
    fun toggleInboxCompletedExpanded() {
        uiState = uiState.copy(isInboxCompletedExpanded = !uiState.isInboxCompletedExpanded)
    }

    // Review selection

    /** Selects or clears [task] in the review (a selection checkbox, never completion). */
    fun toggleReviewSelection(task: Task) {
        if (uiState.destination != PlannerDestination.Review || uiState.weekChooser != null) return
        if (uiState.review.loadedTasks.none { it.id == task.id }) return
        val selection = uiState.reviewSelection
        uiState = uiState.copy(reviewSelection = if (task.id in selection) selection - task.id else selection + task.id)
    }

    /** "Select all": selects every task the review lists. */
    fun selectAllReview() {
        if (uiState.destination != PlannerDestination.Review || uiState.weekChooser != null) return
        uiState = uiState.copy(reviewSelection = uiState.review.loadedTasks.mapTo(mutableSetOf()) { it.id })
    }

    /** "Clear": clears the review's selection. */
    fun clearReviewSelection() {
        if (uiState.weekChooser != null) return
        if (uiState.reviewSelection.isNotEmpty()) uiState = uiState.copy(reviewSelection = emptySet())
    }

    // Week chooser

    /** A Backlog task's "Schedule": opens the week chooser for [task] on the current week. */
    fun openScheduleChooser(task: Task) {
        if (uiState.editor != null || uiState.weekChooser != null) return
        syncToday()
        uiState = uiState.copy(weekChooser = WeekChooserState(setOf(task.id), uiState.currentWeek))
    }

    /** The review's "Move N to…": opens the week chooser for the selection on the current week. */
    fun openMoveChooser() {
        if (uiState.editor != null || uiState.weekChooser != null) return
        val selection = uiState.reviewSelection
        if (selection.isEmpty()) return
        syncToday()
        uiState = uiState.copy(weekChooser = WeekChooserState(selection, uiState.currentWeek))
    }

    /** The chooser's previous-week arrow. */
    fun moveChooserToPreviousWeek() = updateChooser { it.copy(week = it.week.previous()) }

    /** The chooser's next-week arrow. */
    fun moveChooserToNextWeek() = updateChooser { it.copy(week = it.week.next()) }

    /** The chooser's "This week" and "Next week" chips. */
    fun selectChooserWeek(week: WeekStart) = updateChooser { it.copy(week = week) }

    /** Closes the chooser without moving anything (scrim, swipe or Back). Ignored while its move waits for storage. */
    fun dismissWeekChooser() {
        val chooser = uiState.weekChooser ?: return
        if (!chooser.isMoving) uiState = uiState.copy(weekChooser = null)
    }

    /**
     * The chooser's Move: one [TaskOperations.moveTasks] call for its tasks and week. Sets
     * [WeekChooserState.isMoving] synchronously, which is the duplicate-tap guard. Success closes the chooser, drops the
     * moved tasks from the review's selection and offers "Moved N tasks to {range}" with Show; a failure closes it and
     * offers Retry.
     */
    fun confirmMove() {
        val chooser = uiState.weekChooser ?: return
        if (chooser.isMoving || isMoveInFlight) return
        uiState = uiState.copy(weekChooser = chooser.copy(isMoving = true, deadlines = emptyMap()))
        move(chooser.taskIds, chooser.week)
    }

    // Deadline conflicts of a move (section 9)

    /** The single-task conflict dialog's "Choose date": opens the date picker bounded to the chooser's week. */
    fun chooseConflictDate() = updateChooser { chooser ->
        if (chooser.conflict?.isBulk == false) chooser.copy(isPickingDate = true) else chooser
    }

    /** Cancels the conflict's date picker; the dialog shows again. */
    fun dismissConflictDatePicker() = updateChooser { it.copy(isPickingDate = false) }

    /** The picked [date] for the single conflicting task: moves every task with that deadline in one transaction. */
    fun pickConflictDate(date: LocalDate) {
        val chooser = uiState.weekChooser ?: return
        val conflict = chooser.conflict ?: return
        if (conflict.isBulk || !chooser.week.contains(date)) return
        resolveConflicts(conflict.tasks.associate { it.id to DeadlineChoice.SetTo(date) })
    }

    /** The bulk dialog's "Use the same weekday in {range}" (U-3): each deadline moves to its weekday in the week. */
    fun useSameWeekdayForConflicts() {
        val chooser = uiState.weekChooser ?: return
        val conflict = chooser.conflict ?: return
        resolveConflicts(
            conflict.tasks.mapNotNull { task ->
                task.dueDate?.let { task.id to DeadlineChoice.SetTo(sameWeekdayIn(it, chooser.week)) }
            }.toMap(),
        )
    }

    /** "Clear deadline(s)": offered only when no conflicting task belongs to a series; clears each deadline. */
    fun clearConflictDeadlines() {
        val conflict = uiState.weekChooser?.conflict ?: return
        if (!conflict.canClear) return
        resolveConflicts(conflict.tasks.associate { it.id to DeadlineChoice.Clear })
    }

    /** Cancel, Back or a tap outside the conflict dialog: back to the chooser, nothing written. */
    fun cancelConflict() = updateChooser { it.copy(conflict = null, isPickingDate = false, deadlines = emptyMap()) }

    // Reminders and notifications

    /**
     * The platform's notification permission state. Called by the shared root whenever it changes; it decides whether
     * confirming a reminder asks for permission.
     */
    fun onNotificationAccessChanged(access: NotificationAccess) {
        notificationAccess = access
    }

    /** Clears the notification permission request if [id] is still the current one, once the platform has asked. */
    fun acknowledgeNotificationRequest(id: Long) {
        if (uiState.notificationRequest?.id == id) uiState = uiState.copy(notificationRequest = null)
    }

    /**
     * Opens the task a reminder notification was tapped for (AC-47, D-64): first waits until the stored editor draft is
     * restored ([draftReady], AC-TF23c), then reads the task with [TaskOperations.getTask]. A missing task shows "This
     * task no longer exists."; otherwise its week (or the Backlog) shows with its details page open, replacing another
     * task's details. An editor with unsaved changes on another task, or one restored from a draft, first asks "Discard
     * changes?", and the details open only after Discard; a clean editor on another task closes. An editor already open
     * on the task stays as it is, and one that is saving or deleting is left alone (the tap is ignored).
     */
    fun openTaskFromReminder(id: TaskId) {
        viewModelScope.launch {
            // While a restore runs or its result shows, a tap waits (the root also queues it until then); afterwards it
            // waits for the draft decision, so it opens after a restored draft.
            restore?.state?.first { it == RestoreState.Idle }
            draftReady.await()
            val task = try {
                tasks.getTask(id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                uiState = uiState.copy(message = PlannerMessage.OpenTaskFailed(nextMessageId(), id))
                return@launch
            }
            if (task == null) {
                uiState = uiState.copy(message = PlannerMessage.OpenedTaskMissing(nextMessageId()))
                return@launch
            }
            val editor = uiState.editor
            when {
                editor == null -> showInDetail(task)
                editor.target == EditorTarget.Existing(task.id) || editor.isBusy -> Unit
                editor.hasUnsavedChanges || editor.isRestored -> {
                    pendingOpenTask = task
                    updateEditor { it.copy(isConfirmingDiscard = true) }
                }
                else -> {
                    uiState = uiState.withEditorClosed()
                    clearStoredDraft()
                    showInDetail(task)
                }
            }
        }
    }

    fun showPreviousWeek() = selectWeek { uiState.selectedWeek.previous() }

    fun showNextWeek() = selectWeek { uiState.selectedWeek.next() }

    /** Shows Goals for its kept form, once the kept task is open: that one, and a task's details, stay on top of it. */
    internal suspend fun showGoalForm() {
        draftReady.await()
        setDestination(PlannerDestination.Goals, keepsDetail = true)
    }

    /** The root has opened [goalToOpen], or something else is open there already. */
    internal fun onGoalOpened() {
        goalToOpen = null
    }

    internal fun showCurrentWeek() = selectWeek { current -> current }

    fun showWeek(week: WeekStart) = selectWeek { week }

    /**
     * Re-reads today's date (local midnight, resume, time or time-zone change). When it changed: today, the current
     * week, the due overview and its expansion flags are refreshed, and a view on the old current week follows to the new
     * one only while no editor, dialog or category sheet is open. Always prepares occurrences and restarts the midnight
     * timer. No task's week or deadline changes.
     */
    fun onDateMayHaveChanged() {
        val oldCurrent = uiState.currentWeek
        if (syncToday()) {
            val current = uiState.currentWeek
            val nothingOpen = uiState.editor == null && uiState.deleteConfirmation == null && uiState.detail == null &&
                !uiState.isCategoryChooserOpen && uiState.weekChooser == null && uiState.weekPicker == null
            if (uiState.selectedWeek == oldCurrent && current != oldCurrent && nothingOpen) {
                uiState = uiState.copy(
                    selectedWeek = current,
                    content = WeekContent.Loading(current),
                    pendingReveal = null,
                )
                publish(current)
            }
        }
        uiState = uiState.copy(reminderNow = localNow())
        // The time zone may have changed: the history's local completion times follow it.
        if (uiState.history is HistoryState.Loaded) {
            uiState = uiState.copy(history = HistoryState.Loaded(historyEntries(completedTasks)))
        }
        prepare()
        restartMidnightTimer()
    }

    /** Re-observes the due overview after a failure; does nothing otherwise. */
    fun retryDueOverview() {
        if (uiState.dueOverview != DueOverviewState.Failed) return
        uiState = uiState.copy(dueOverview = DueOverviewState.Hidden)
        publishDue()
    }

    /** The "Due today" toggle: "Show all N" lists every task due today inline, "Show fewer" returns to the preview. */
    fun toggleDueTodayExpanded() {
        uiState = uiState.copy(isDueTodayExpanded = !uiState.isDueTodayExpanded)
    }

    /** Opens or closes the "Overdue (N)" section. */
    fun toggleOverdueExpanded() {
        uiState = uiState.copy(isOverdueExpanded = !uiState.isOverdueExpanded)
    }

    /** Re-observes the selected week after a load failure; does nothing otherwise. */
    fun retryLoading() {
        if (uiState.content !is WeekContent.Failed) return
        uiState = uiState.copy(content = WeekContent.Loading(uiState.selectedWeek))
        publish(uiState.selectedWeek)
    }

    /**
     * Asks storage to complete or reopen [task]. The list changes only when storage confirms. A completion of a task with
     * open checklist items opens [WeeklyPlannerUiState.subtaskChoice] instead (D-91, AC-TA37).
     */
    fun setCompleted(task: Task, completed: Boolean) = changeCompletion(task.id, task.title, completed, choice = null)

    /**
     * Swipe left to right: completes or reopens the task with [task]'s id by the opposite of its latest shown state, not
     * [task]'s snapshot, so a stale row follows the list. A task no longer shown is left alone. Goes through the
     * checkbox's path, so storage decides the result, and a completion with open items asks first.
     */
    fun toggleCompletionBySwipe(task: Task) {
        val shown = shownTask(task.id) ?: return
        changeCompletion(shown.id, shown.title, !shown.isCompleted, choice = null)
    }

    /**
     * The "Complete open subtasks too?" answer (AC-TA38, AC-TA39): hides the dialog and completes its task with [choice]
     * through the checkbox's path, so the pending-completion guard keeps a repeated answer to one completion (m4).
     * Ignored while no dialog shows.
     */
    fun chooseOpenSubtasks(choice: OpenSubtaskChoice) {
        val prompt = uiState.subtaskChoice ?: return
        uiState = uiState.copy(subtaskChoice = null)
        changeCompletion(prompt.taskId, prompt.title, completed = true, choice = choice)
    }

    /** The dialog's Cancel, Back or a tap outside (AC-TA40): hides it; nothing is written. */
    fun cancelOpenSubtasks() {
        if (uiState.subtaskChoice != null) uiState = uiState.copy(subtaskChoice = null)
    }

    /**
     * Swipe right to left, or the task menu's Delete: asks to confirm deleting [task]; the task stays listed. Ignored
     * while an editor is open, while a confirmation or the completion dialog is showing or while [task] has a completion
     * or delete pending (AC-TA2).
     */
    fun requestDelete(task: Task) {
        if (uiState.editor != null || uiState.deleteConfirmation != null || uiState.isTaskPending(task.id)) return
        if (uiState.subtaskChoice != null) return
        val isRecurring = deleteScopeChoice(task) == ScopeChoice.BOTH
        uiState = uiState.copy(deleteConfirmation = DeleteConfirmation(task.id, task.title, isRecurring))
    }

    /**
     * The task menu's Clone (AC-TA8 to AC-TA13): reads [task]'s stored checklist once and opens an unsaved new-task editor
     * on [cloneFields] with a new task id; nothing is written until Save. The cloned values are the editor's initial
     * ones, so Cancel closes without asking (AC-TA12). Ignored while an editor or details page is open, while a dialog
     * shows, or while [task] has a completion or delete pending. A failed read posts [PlannerMessage.CloneFailed] and opens
     * nothing; a task gone by then posts [PlannerMessage.TaskMissing].
     */
    fun cloneTask(task: Task) {
        if (!canStartTaskAction(task.id)) return
        viewModelScope.launch {
            val checklist = try {
                tasks.observeTaskChecklist(task.id).first()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                uiState = uiState.copy(message = PlannerMessage.CloneFailed(nextMessageId(), task.id, task.title))
                return@launch
            }
            if (checklist == null) {
                uiState = uiState.copy(message = PlannerMessage.TaskMissing(nextMessageId(), task.title))
                return@launch
            }
            if (!canStartTaskAction(task.id)) return@launch
            val source = shownTask(task.id) ?: task
            openEditor(EditorTarget.New, cloneFields(source, checklist.items), requestsTitleFocus = true)
        }
    }

    /** Whether a row's Clone may start for [id]: nothing is open over the list and [id] has nothing pending. */
    private fun canStartTaskAction(id: TaskId): Boolean = uiState.editor == null && uiState.detail == null &&
        uiState.deleteConfirmation == null && uiState.subtaskChoice == null && !uiState.isTaskPending(id)

    /**
     * The "Planned today" header toggle (AC-TA54): collapses the section to its header or expands it again. Kept for the
     * ViewModel's lifetime; a date change does not reset it (AC-TA56).
     */
    fun toggleDueTodayCollapsed() {
        uiState = uiState.copy(isDueTodayCollapsed = !uiState.isDueTodayCollapsed)
    }

    /** Cancel, Back or tapping outside the list's delete dialog: hides it and keeps the task. */
    fun dismissDelete() {
        if (uiState.deleteConfirmation != null) uiState = uiState.copy(deleteConfirmation = null)
    }

    /**
     * Hides the dialog and deletes the confirmed task with [scope] (only a recurring task's dialog offers
     * [ChangeScope.THIS_AND_FOLLOWING]; otherwise "This occurrence" is used). The row goes when storage confirms and the
     * list updates.
     */
    fun confirmDelete(scope: ChangeScope = ChangeScope.THIS_OCCURRENCE) {
        val confirmation = uiState.deleteConfirmation ?: return
        uiState = uiState.copy(deleteConfirmation = null)
        val effective = if (confirmation.isRecurring) scope else ChangeScope.THIS_OCCURRENCE
        deleteFromList(confirmation.taskId, confirmation.title, effective)
    }

    /**
     * Opens the Add task button's category chooser (the weekly planner's, or the Backlog's "Add to Backlog"). Ignored while
     * an editor is open.
     */
    fun openCategoryChooser() {
        if (uiState.editor != null || uiState.detail != null) return
        uiState = uiState.copy(isCategoryChooserOpen = true)
    }

    /** Closes the category chooser without opening an editor (scrim, swipe or Back). */
    fun dismissCategoryChooser() {
        if (uiState.isCategoryChooserOpen) uiState = uiState.copy(isCategoryChooserOpen = false)
    }

    /** Closes the category chooser and opens a new-task editor for [category]; see [startNewTask]. */
    fun chooseCategory(category: CategoryId) {
        dismissCategoryChooser()
        startNewTask(category)
    }

    /**
     * Collapses or expands [category] on every week (AC-CS40): stored by id, applied at once, reverted with "Couldn't
     * save this setting." when the write fails. Also drops a pending reveal: the user has taken over the list, so it
     * must not jump to the task later.
     */
    fun toggleCategory(category: CategoryId) {
        // The "Unknown category" group (an id not in the catalog) has no stored state and is not a toggle (Minor 6).
        if (uiState.categories.categoryOf(category) == null) return
        setCategoryCollapsed(category, uiState.isExpanded(category))
        if (uiState.pendingReveal != null) uiState = uiState.copy(pendingReveal = null)
    }

    /** Clears the pending reveal if [id] is still the current one; a stale id is ignored. */
    fun acknowledgeReveal(id: Long) {
        if (uiState.pendingReveal?.id == id) uiState = uiState.copy(pendingReveal = null)
    }

    /**
     * Opens a new-task editor for [category] (category-first creation): in the viewed week from the weekly planner
     * (AC-15), with no week ("No week · Backlog") from the Backlog (AC-35). Title gets focus with the keyboard open
     * (AC-TF14a). Ignored while an editor or details page is open. Leaves the category's expansion unchanged.
     */
    fun startNewTask(category: CategoryId) {
        if (uiState.editor != null || uiState.detail != null) return
        val week = if (uiState.destination == PlannerDestination.Inbox) null else uiState.selectedWeek
        openEditor(EditorTarget.New, EditorFields("", category, "", week), requestsTitleFocus = true)
    }

    /**
     * A goal's "Create task" (D-228): the normal editor with [goal] chosen, the current week set and no category. Saving returns
     * to the goal. Ignored while an editor or details page is open.
     */
    fun startTaskForGoal(goal: GoalId) {
        if (uiState.editor != null || uiState.detail != null) return
        openEditor(EditorTarget.New, EditorFields("", null, "", uiState.currentWeek, goalId = goal), requestsTitleFocus = true)
        updateEditor { it.copy(clearedCategory = NO_CATEGORY) }
    }

    /**
     * A row tap (Weekly, the due overview, the Backlog or the history, AC-TF15): opens [task]'s details page over the
     * current screen, which stays as its origin. Ignored while an editor or details page is open or while [task]'s
     * delete is pending.
     */
    fun openTask(task: Task) {
        if (uiState.editor != null || uiState.detail != null || task.id in uiState.pendingDeletion) return
        openDetail(task)
    }

    /** Back on the details page: closes it; the origin shows on the same week. */
    fun closeDetail() {
        if (uiState.detail == null || uiState.editor != null) return
        uiState = uiState.withDetailClosed()
    }

    /**
     * The details page's "Edit task": opens the editor on the task with no focused field and the keyboard closed
     * (AC-TF14). Save returns to the updated details page; Cancel or discard returns to it unchanged. Ignored until the
     * task has loaded and while a tick waits for storage.
     */
    fun editFromDetail() {
        val detail = uiState.detail ?: return
        val task = detail.task ?: return
        if (uiState.editor != null || detail.pendingTicks.isNotEmpty() || detail.pendingSubtaskActions.isNotEmpty()) return
        openEditorFor(task, fromDetail = true)
    }

    /** Re-reads the details page's checklist after a load failure. */
    fun retryDetailChecklist() {
        val detail = uiState.detail ?: return
        if (!detail.checklistLoadFailed) return
        uiState = uiState.copy(detail = detail.copy(checklistLoadFailed = false))
        observeDetailChecklist(detail.taskId)
    }

    /**
     * Opens the editor on [task]'s current values (week or Backlog, reminder included) without the details page, closing
     * as a plain editor does (expand-and-reveal or "Saved to…"). Repeat shows the task's rule only while its series
     * repeats after it (F-5). Ignored while an editor is open or while [task]'s delete is pending.
     */
    internal fun startEditing(task: Task) {
        if (uiState.editor != null || task.id in uiState.pendingDeletion) return
        openEditorFor(task)
    }

    fun updateTitle(value: String) = updateFields { it.copy(title = value) }

    fun selectCategory(category: CategoryId) {
        val editor = uiState.editor ?: return
        // A chosen category replaces the "no longer exists" error (AC-CS14).
        if (editor.rejectedErrors.any { it is TaskInputError.CategoryUnknown }) {
            uiState = uiState.copy(
                editor = editor.copy(rejectedErrors = editor.rejectedErrors.filterNot { it is TaskInputError.CategoryUnknown }),
            )
        }
        updateFields { it.copy(category = category) }
    }

    fun updateNotes(value: String) = updateFields { it.copy(notes = value) }

    /** Clears the one-shot Title focus request once the screen has focused Title and opened the keyboard. */
    fun acknowledgeTitleFocus() {
        val editor = uiState.editor ?: return
        if (editor.requestsTitleFocus) uiState = uiState.copy(editor = editor.copy(requestsTitleFocus = false))
    }

    /** Opens or closes More (Week, Due date, Repeat, Reminder, Delete; AC-TF16). Not an unsaved change. */
    fun toggleMore() {
        val editor = uiState.editor ?: return
        if (editor.isBusy) return
        uiState = uiState.copy(editor = editor.copy(moreExpanded = !editor.moreExpanded))
        scheduleDraftWrite()
    }

    // Notes | Subtasks (section 8)

    /**
     * The Notes | Subtasks choice. Both modes' content stays in the draft; Save stores only [mode] (U-2). Ignored until
     * an existing task's checklist has loaded: while it is unknown the choice cannot be changed (F001 FU2).
     */
    fun selectContentMode(mode: TaskContentMode) {
        if (uiState.editor?.isChecklistLoaded == false) return
        updateFields { it.copy(contentMode = mode) }
    }

    /**
     * A subtask row's text (AC-TF20). For the trailing empty row ([TaskEditorState.trailingSubtaskId]) the first
     * nonblank text turns it into a row with that same id, so its field keeps focus, caret and composition, and a new
     * empty trailing row with a fresh id follows; blank text stays in the trailing row. A cleared row stays until Save,
     * which drops it. Ignored until an existing task's checklist has loaded.
     */
    fun updateSubtask(id: ChecklistItemId, text: String) {
        val editor = uiState.editor ?: return
        if (editor.isBusy || !editor.isChecklistLoaded) return
        if (id == editor.trailingSubtaskId) {
            if (text.isBlank()) {
                uiState = uiState.copy(editor = editor.copy(trailingSubtaskText = text))
                return
            }
            uiState = uiState.copy(
                editor = editor.copy(trailingSubtaskId = ChecklistItemId.random(), trailingSubtaskText = ""),
            )
            updateFields { it.copy(subtasks = it.subtasks + ChecklistDraftItem(id, text)) }
            return
        }
        if (editor.fields.subtasks.none { it.id == id }) return
        updateFields { fields -> fields.copy(subtasks = fields.subtasks.map { if (it.id == id) it.copy(title = text) else it }) }
    }

    /**
     * A subtask row's trash button (AC-TF56, AC-TF57): removes row [id] from the draft only, remembering its index so
     * Undo can put it back. Focus then moves to the next row's trash button, else the previous row's, else Undo.
     * Ignored while saving or deleting, until an existing task's checklist has loaded, and for the trailing row or an
     * unknown id.
     */
    fun removeSubtask(id: ChecklistItemId) {
        val editor = uiState.editor ?: return
        if (editor.isBusy || !editor.isChecklistLoaded || id == editor.trailingSubtaskId) return
        val rows = editor.fields.subtasks
        val index = rows.indexOfFirst { it.id == id }
        if (index < 0) return
        val remaining = rows.filterIndexed { i, _ -> i != index }
        val target = when {
            index < remaining.size -> SubtaskFocusTarget.RemoveButton(remaining[index].id)
            index > 0 -> SubtaskFocusTarget.RemoveButton(remaining[index - 1].id)
            else -> SubtaskFocusTarget.Undo
        }
        uiState = uiState.copy(
            editor = editor.copy(
                removedSubtasks = editor.removedSubtasks + RemovedSubtask(rows[index], index),
                subtaskFocusRequest = SubtaskFocusRequest(nextRequestId(), target),
            ),
        )
        updateFields { it.copy(subtasks = remaining) }
    }

    /**
     * The "Subtask removed" bar's Undo (AC-TF58): puts the latest removal back at its original index (at most the current
     * number of rows) with the same id, title and template source, and moves focus to its trash button with a
     * "restored" announcement. Repeated Undo restores earlier removals in reverse order. A restored stored item shows
     * its tick from the stored checklist; one deleted elsewhere meanwhile comes back as a new item (AC-TF59), so it
     * leaves the baseline and the save adds it. The row counts as moved only when the moves made so far do not explain
     * the order it lands in. Ignored while saving or deleting, until the checklist has loaded, and when nothing was removed.
     */
    fun undoSubtaskRemoval() {
        val editor = uiState.editor ?: return
        if (editor.isBusy || !editor.isChecklistLoaded) return
        val removal = editor.removedSubtasks.lastOrNull() ?: return
        val rows = editor.fields.subtasks
        val index = removal.index.coerceIn(0, rows.size)
        val restored = rows.subList(0, index) + removal.item + rows.subList(index, rows.size)
        val isGone = editor.storedChecklist != null && !editor.isStoredItem(removal.item.id)
        val opened = if (isGone) editor.withoutBaselineItem(removal.item.id) else editor
        uiState = uiState.copy(
            editor = opened.copy(
                removedSubtasks = editor.removedSubtasks.dropLast(1),
                subtaskFocusRequest = SubtaskFocusRequest(
                    nextRequestId(),
                    SubtaskFocusTarget.RemoveButton(removal.item.id),
                    restoredTitle = removal.item.title,
                ),
            ),
        )
        updateFields {
            val moved = recordRestore(opened.openedSubtasks, restored.map { row -> row.id }, it.movedSubtasks, removal.item.id)
            it.copy(subtasks = restored, movedSubtasks = moved)
        }
    }

    /** Clears the subtask focus request if [id] is still the current one; a stale id is ignored. */
    fun acknowledgeSubtaskFocus(id: Long) {
        val editor = uiState.editor ?: return
        if (editor.subtaskFocusRequest?.id == id) {
            uiState = uiState.copy(editor = editor.copy(subtaskFocusRequest = null))
        }
    }

    // A new task's template sheet ("Use a checklist template", AC-TF18)

    /** Opens the template sheet on the first template with all its items selected. Only a new task offers it. */
    fun openTemplatePicker() {
        val editor = uiState.editor ?: return
        if (editor.isBusy || !editor.offersTemplates(uiState.checklistTemplates)) return
        val template = uiState.checklistTemplates.first()
        uiState = uiState.copy(editor = editor.copy(templatePicker = allItemsOf(template)))
    }

    /** The sheet's Template dropdown: shows [listId]'s items, every one selected. */
    fun selectPickerTemplate(listId: ListId) {
        val template = uiState.checklistTemplates.firstOrNull { it.listId == listId } ?: return
        updateTemplatePicker { if (it.listId == listId) it else allItemsOf(template) }
    }

    /** Selects or clears one of the sheet's items. */
    fun toggleTemplatePickerItem(id: ListItemId) = updateTemplatePicker {
        it.copy(selected = if (id in it.selected) it.selected - id else it.selected + id)
    }

    /** The sheet's "Select all". */
    fun selectAllTemplatePickerItems() = updateTemplatePicker { picker ->
        val template = uiState.checklistTemplates.firstOrNull { it.listId == picker.listId }
        picker.copy(selected = template?.items?.mapTo(mutableSetOf()) { it.id }.orEmpty())
    }

    /** The sheet's "Clear". */
    fun clearTemplatePickerItems() = updateTemplatePicker { it.copy(selected = emptySet()) }

    /** Cancel, Back or a tap outside the sheet: closes it and adds nothing. */
    fun dismissTemplatePicker() {
        val editor = uiState.editor ?: return
        if (editor.templatePicker != null) uiState = uiState.copy(editor = editor.copy(templatePicker = null))
    }

    /**
     * "Use N items": copies the selected items, in template order, into rows after the existing ones, each with a new
     * id (later edits to the template never reach this task). The trailing empty row stays last. Nothing is selected:
     * ignored.
     */
    fun confirmTemplatePicker() {
        val editor = uiState.editor ?: return
        val picker = editor.templatePicker ?: return
        if (editor.isBusy || picker.selected.isEmpty()) return
        val template = uiState.checklistTemplates.firstOrNull { it.listId == picker.listId } ?: return
        val copies = template.items.filter { it.id in picker.selected }.map {
            ChecklistDraftItem(ChecklistItemId.random(), it.title, template.listId.value, it.id.value)
        }
        uiState = uiState.copy(editor = editor.copy(templatePicker = null))
        updateFields { it.copy(subtasks = it.subtasks + copies) }
    }

    /**
     * A subtask tick on the details page (AC-TF15, AC-TF24): written at once, with no Save or scope (section 8). Ticking
     * the last unchecked item completes the task and unticking one reopens it (storage decides); the page shows the
     * result. One tick per item at a time. A failure offers "Couldn't update “{title}”." with Retry. A tap and a right
     * swipe (AC-TF55) both come here. A stored tick sets [TaskDetailState.tickAnnouncement], which says whether the
     * parent's completion changed.
     */
    fun setChecklistItemChecked(id: ChecklistItemId, checked: Boolean) = setChecked(id, checked, retriedTitle = null)

    /** [setChecklistItemChecked]; a Retry, which has a [retriedTitle], says so when the item is gone. */
    private fun setChecked(id: ChecklistItemId, checked: Boolean, retriedTitle: String?) {
        val detail = uiState.detail ?: return
        if (uiState.editor != null || id in detail.pendingTicks || id in detail.pendingSubtaskActions) return
        val title = detail.items.firstOrNull { it.id == id }?.title ?: retriedTitle ?: return
        val taskId = detail.taskId
        val wasCompleted = detail.task?.isCompleted
        updateDetailFor(taskId) { it.copy(pendingTicks = it.pendingTicks + id) }
        launchWrite {
            try {
                when (val result = writing { tasks.setChecklistItemChecked(id, checked) }) {
                    is ChecklistItemUpdated -> updateDetailFor(taskId) {
                        val isCompleted = result.task.isCompleted
                        val parentCompleted = isCompleted.takeIf { wasCompleted != null && it != wasCompleted }
                        it.copy(
                            task = result.task,
                            tickAnnouncement = TickAnnouncement(nextRequestId(), title, checked, parentCompleted),
                        )
                    }
                    is ChecklistItemUnchanged -> updateDetailFor(taskId) { it.copy(task = result.task) }
                    is ChecklistItemNotFound -> onSubtaskGone(taskId, retriedTitle) // The observed checklist drops it.
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Its Retry needs this details page, so a failure that lands after it closed is not offered.
                if (uiState.detail?.taskId == taskId) {
                    uiState = uiState.copy(
                        message = PlannerMessage.ChecklistTickFailed(nextMessageId(), id, title, checked),
                    )
                }
            } finally {
                updateDetailFor(taskId) { it.copy(pendingTicks = it.pendingTicks - id) }
            }
        }
    }

    /** What a Retry on the details page of [taskId] says about a subtask that is gone; without [retriedTitle] nothing. */
    private fun onSubtaskGone(taskId: TaskId, retriedTitle: String?) {
        if (retriedTitle == null || uiState.detail?.taskId != taskId) return
        uiState = uiState.copy(message = PlannerMessage.TaskMissing(nextMessageId(), retriedTitle))
    }

    /** The ID under which the details page lists the subtask of a failed action now, or [id] when it lists none. */
    private fun listedSubtask(id: ChecklistItemId): ChecklistItemId {
        val listed = uiState.detail?.items.orEmpty().map { it.id }
        return if (id in listed) id else tasks.findMovedSubtask(id)?.takeIf { it in listed } ?: id
    }

    /** Clears the details page's tick announcement if [id] is still the current one; a stale id is ignored. */
    fun acknowledgeTickAnnouncement(id: Long) {
        val detail = uiState.detail ?: return
        if (detail.tickAnnouncement?.id == id) uiState = uiState.copy(detail = detail.copy(tickAnnouncement = null))
    }

    // Subtask actions on the details page (AC-TA14 to AC-TA29)

    /**
     * The subtask menu's Clone (AC-TA15): storage inserts an unchecked copy with a new id right after item [id]; the
     * page shows it when the checklist emits. Never reopens a completed task (AC-TA19). Ignored while an editor is open
     * and while the item's tick or action waits for storage; a failure offers Retry, which reuses the copy's id (m3).
     */
    fun cloneSubtask(id: ChecklistItemId) = cloneSubtask(id, ChecklistItemId.random(), retriedTitle = null)

    /** [cloneSubtask] with the copy's id [newId]: a fresh one, or the failed attempt's on Retry, which has a [retriedTitle]. */
    private fun cloneSubtask(id: ChecklistItemId, newId: ChecklistItemId, retriedTitle: String?) =
        runSubtaskAction(id, SubtaskAction.CLONE, title = retriedTitle, newItemId = newId) { taskId ->
            when (val result = tasks.cloneChecklistItem(id, newId)) {
                is ChecklistItemUpdated -> updateDetailFor(taskId) { it.copy(task = result.task) }
                is ChecklistItemUnchanged -> Unit
                is ChecklistItemNotFound -> onSubtaskGone(taskId, retriedTitle)
            }
        }

    /**
     * The subtask menu's Delete (AC-TA16): storage deletes item [id] at once and the "Subtask deleted" bar offers Undo
     * for it, replacing an earlier one. Never completes the task (AC-TA18). Ignored like [cloneSubtask].
     */
    fun deleteSubtask(id: ChecklistItemId) = deleteSubtask(id, retriedTitle = null)

    private fun deleteSubtask(id: ChecklistItemId, retriedTitle: String?) = runSubtaskAction(id, SubtaskAction.DELETE, title = retriedTitle) { taskId ->
        when (val result = tasks.deleteChecklistItem(id)) {
            is ChecklistItemDeleted -> updateDetailFor(taskId) {
                it.copy(task = result.task, deletedSubtask = result.deleted)
            }
            is ChecklistItemNotFound -> onSubtaskGone(taskId, retriedTitle)
        }
    }

    /**
     * The "Subtask deleted" bar's Undo (AC-TA17): storage puts the deleted item back with its id, title, tick and
     * template source at its old position; its completion flag only while the task's completion is unchanged (M3). The
     * bar hides once storage answers; a failure keeps it and offers Retry. The subtask that is there afterwards is announced
     * once, whatever ID it has, also when it was not deleted after all.
     */
    fun undoSubtaskDelete() {
        val deleted = uiState.detail?.deletedSubtask ?: return
        runSubtaskAction(deleted.item.id, SubtaskAction.RESTORE, title = deleted.item.title) { taskId ->
            when (val result = tasks.restoreChecklistItem(deleted)) {
                is ChecklistItemUpdated -> showRestored(taskId, deleted, result.task, result.item)
                is ChecklistItemUnchanged -> showRestored(taskId, deleted, result.task, result.item)
                is ChecklistItemNotFound -> updateDetailFor(taskId) {
                    it.copy(deletedSubtask = it.deletedSubtask.takeUnless { d -> d == deleted })
                }
            }
        }
    }

    private fun showRestored(taskId: TaskId, deleted: DeletedSubtask, task: Task, item: ChecklistItem) = updateDetailFor(taskId) {
        it.copy(
            task = task,
            deletedSubtask = it.deletedSubtask.takeUnless { d -> d == deleted },
            restoreAnnouncement = RestoreAnnouncement(nextRequestId(), item.title, item.position + 1),
        )
    }

    /** Clears the details page's restore announcement if [id] is still the current one; a stale id is ignored. */
    fun acknowledgeRestoreAnnouncement(id: Long) {
        val detail = uiState.detail ?: return
        if (detail.restoreAnnouncement?.id == id) uiState = uiState.copy(detail = detail.copy(restoreAnnouncement = null))
    }

    /** Hides the "Subtask deleted" bar without restoring (its timeout or dismissal); the delete stays. */
    fun dismissSubtaskDeleteUndo() {
        val detail = uiState.detail ?: return
        if (detail.deletedSubtask != null) uiState = uiState.copy(detail = detail.copy(deletedSubtask = null))
    }

    /**
     * The subtask menu's "Convert to task" (AC-TA22): opens an unsaved new-task editor titled as item [id], with the
     * parent's category, week (or the Backlog) and priority, no planned day, time, reminder or repeat, and notes mode.
     * Its Save creates the task and deletes the item in one write and returns to this page (AC-TA29); Cancel leaves the
     * item. Offered only on the saved details page; ignored while the item's tick or action is pending.
     */
    fun convertSubtask(id: ChecklistItemId) {
        val detail = uiState.detail ?: return
        val parent = detail.task ?: return
        if (uiState.editor != null || id in detail.pendingTicks || id in detail.pendingSubtaskActions) return
        val item = detail.items.firstOrNull { it.id == id } ?: return
        val fields = EditorFields(
            title = item.title,
            category = parent.categoryId,
            notes = "",
            week = parent.weekStart,
            priority = parent.priority,
        )
        openEditor(
            target = EditorTarget.New,
            fields = fields,
            fromDetail = true,
            requestsTitleFocus = true,
            conversion = ConversionSource(id, parent.id),
        )
    }

    /**
     * Runs a details-page subtask [action] on item [id] of the open page's task: the item joins
     * [TaskDetailState.pendingSubtaskActions] until storage answers (the duplicate-tap guard), and a failure posts
     * [PlannerMessage.SubtaskActionFailed] while the page still shows that task. [title] is the item's title for a
     * restore or a Retry, whose item the page may no longer list; [newItemId] is a Clone's copy id, kept in the failure for its Retry.
     */
    private fun runSubtaskAction(
        id: ChecklistItemId,
        action: SubtaskAction,
        title: String? = null,
        newItemId: ChecklistItemId? = null,
        write: suspend (TaskId) -> Unit,
    ) {
        val detail = uiState.detail ?: return
        if (uiState.editor != null || id in detail.pendingTicks || id in detail.pendingSubtaskActions) return
        val shownTitle = detail.items.firstOrNull { it.id == id }?.title ?: title ?: return
        val taskId = detail.taskId
        updateDetailFor(taskId) { it.copy(pendingSubtaskActions = it.pendingSubtaskActions + id) }
        launchWrite {
            try {
                writing { write(taskId) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (uiState.detail?.taskId == taskId) {
                    uiState = uiState.copy(
                        message = PlannerMessage.SubtaskActionFailed(nextMessageId(), id, shownTitle, action, newItemId),
                    )
                }
            } finally {
                updateDetailFor(taskId) { it.copy(pendingSubtaskActions = it.pendingSubtaskActions - id) }
            }
        }
    }

    // Subtask reordering in the editor (AC-TA30 to AC-TA36)

    /**
     * A drag drop or "Move up" / "Move down" in the editor: moves row [id] to [toIndex] (limited to the rows) in the draft
     * only, keeping its id, title and template source; Save writes the order, Cancel drops it (AC-TA33). A removal's Undo
     * index is not adjusted (m5). The draft remembers which row was moved ([recordMove]). Ignored while saving or
     * deleting, until an existing task's checklist has loaded, and for the trailing row or an unknown id.
     */
    fun moveSubtask(id: ChecklistItemId, toIndex: Int) {
        val editor = uiState.editor ?: return
        if (editor.isBusy || !editor.isChecklistLoaded || id == editor.trailingSubtaskId) return
        val rows = editor.fields.subtasks
        val from = rows.indexOfFirst { it.id == id }
        if (from < 0) return
        val order = app.dayflow.task.moveSubtask(rows, from, toIndex)
        if (order == rows) return
        updateFields {
            it.copy(subtasks = order, movedSubtasks = recordMove(it.movedSubtasks, id))
        }
    }

    /** Re-reads the open task's stored checklist after a load failure. */
    fun retryChecklist() {
        val editor = uiState.editor ?: return
        val target = editor.target as? EditorTarget.Existing ?: return
        if (!editor.checklistLoadFailed) return
        updateEditor { it.copy(checklistLoadFailed = false) }
        observeChecklist(target.id)
    }

    /** The U-2 question's "Remove and save": saves with only the selected mode's content. */
    fun confirmContentRemoval() {
        val editor = uiState.editor ?: return
        if (editor.contentRemovalPrompt == null || editor.isBusy) return
        updateEditor { it.copy(contentRemovalPrompt = null) }
        attemptSave(removalConfirmed = true)
    }

    /** The U-2 question's "Keep editing", Back or a tap outside: nothing is saved and every edit stays. */
    fun dismissContentRemoval() = updateEditor { it.copy(contentRemovalPrompt = null) }

    /**
     * The week picker's "Move to Backlog" (editor mode): removes the week and closes the picker. Offered only while
     * [TaskEditorState.canMoveToInbox] (no repeat, never part of a series, AC-38); ignored otherwise.
     */
    fun moveEditorToInbox() {
        val editor = uiState.editor ?: return
        if (editor.isBusy || !editor.canMoveToInbox) return
        if (uiState.weekPicker?.purpose == WeekPickerPurpose.Editor) uiState = uiState.copy(weekPicker = null)
        updateFields { it.copy(week = null) }
    }

    /**
     * Planned day: today. The week is unchanged; ignored unless Today is a shortcut the editor shows
     * ([plannedDayShortcuts], V2 B8).
     */
    fun setDueToday() = setDueByShortcut(DayShortcut.TODAY)

    /** Planned day: tomorrow; ignored unless Tomorrow is a shortcut the editor shows ([plannedDayShortcuts], V2 B8). */
    fun setDueTomorrow() = setDueByShortcut(DayShortcut.TOMORROW)

    /** "Pick date": opens the date picker for the planned day. Ignored while saving or deleting. */
    fun openDuePicker() = openDatePicker(DatePickerPurpose.Due)

    /**
     * The picker's confirmed [date]: the planned day, the repeat's end date (which selects "On date", V2), or the
     * reminder's date (its time picker opens next).
     */
    fun pickDate(date: LocalDate) {
        val editor = uiState.editor ?: return
        val purpose = editor.datePicker ?: return
        if (editor.isBusy) return
        if (purpose == DatePickerPurpose.Reminder) {
            uiState = uiState.copy(editor = editor.copy(datePicker = null, reminderTimeDate = date))
            return
        }
        updateEditor { it.copy(datePicker = null) }
        if (purpose == DatePickerPurpose.RepeatEnd) {
            updateFields { it.copy(repeatEndKind = RepeatEndKind.UNTIL, repeatUntil = date) }
        } else {
            updateFields { it.copy(dueDate = date) }
        }
    }

    /** Cancels the date picker; an end kind that was waiting for its date stays as it was. */
    fun dismissDatePicker() = updateEditor { it.copy(datePicker = null) }

    /**
     * Removes the planned day, also on a repeating task: a repeat needs a week, not a planned day (D-67). Its time goes
     * with it (V2 B3): a time never exists without a day.
     */
    fun clearDueDate() = updateFields { it.copy(dueDate = null, plannedTime = null) }

    // Goal (V2 section 4)

    /** The Goal row's Choose or Change: opens the goal chooser. Ignored while saving or deleting. */
    fun openGoalChooser() {
        val editor = uiState.editor ?: return
        if (editor.isBusy) return
        uiState = uiState.copy(editor = editor.copy(isChoosingGoal = true))
    }

    /**
     * The chooser's choice: [goal], or no goal when null, for this task only (P-43); the chooser closes. A goal change
     * alone never asks the save scope.
     */
    fun selectGoal(goal: GoalId?) {
        val editor = uiState.editor ?: return
        if (editor.isBusy) return
        uiState = uiState.copy(editor = editor.copy(isChoosingGoal = false))
        updateFields { it.copy(goalId = goal) }
    }

    /** Cancel, Back or tapping outside the goal chooser: closes it and keeps the goal. */
    fun dismissGoalChooser() = updateEditor { it.copy(isChoosingGoal = false) }

    /** Priority: High, Medium or Low (V2 U3). A change on an occurrence asks the save scope, like the title. */
    fun selectPriority(priority: TaskPriority) = updateFields { it.copy(priority = priority) }

    /** "Add time" or "Change": opens the planned time's picker; ignored without a planned day or while busy (V2 B3). */
    fun openPlannedTimePicker() {
        val editor = uiState.editor ?: return
        if (editor.isBusy || editor.fields.dueDate == null) return
        uiState = uiState.copy(editor = editor.copy(isPickingPlannedTime = true))
    }

    /**
     * The planned time's picker confirmed [time], at minute precision. A wall-clock time on the planned day only: it may
     * be in the past and schedules no reminder (V2 B4). Ignored without a planned day.
     */
    fun pickPlannedTime(time: LocalTime) {
        val editor = uiState.editor ?: return
        if (editor.isBusy) return
        updateEditor { it.copy(isPickingPlannedTime = false) }
        if (editor.fields.dueDate == null) return
        updateFields { it.copy(plannedTime = LocalTime(time.hour, time.minute)) }
    }

    /** Cancels the planned time's picker; the time stays as it was. */
    fun dismissPlannedTimePicker() = updateEditor { it.copy(isPickingPlannedTime = false) }

    /** "Remove time": clears the planned time; the planned day stays. */
    fun removePlannedTime() = updateFields { it.copy(plannedTime = null) }

    /**
     * Ends: Never, On date or After (V2 B9), ignored without a repeat. "On date" without a date yet opens the end's
     * calendar first ([openRepeatEndPicker]); the end becomes "On date" only when a date is picked. "After" keeps the
     * number typed before, if any.
     */
    fun selectRepeatEnd(kind: RepeatEndKind) {
        val editor = uiState.editor ?: return
        if (editor.isBusy || editor.fields.repeat == null) return
        if (kind == RepeatEndKind.UNTIL && editor.fields.repeatUntil == null) {
            openDatePicker(DatePickerPurpose.RepeatEnd)
            return
        }
        updateFields { it.copy(repeatEndKind = kind) }
    }

    /**
     * "Change" of the end date, or "On date" without a date: the calendar, which opens on the end date or else the
     * series' first slot ([repeatEndPickerStart]). Ignored without a repeat.
     */
    fun openRepeatEndPicker() {
        if (uiState.editor?.fields?.repeat == null) return
        openDatePicker(DatePickerPurpose.RepeatEnd)
    }

    /**
     * The "After" number as typed or pasted (F001 F1, D028, D031): [acceptedRepeatCountText] keeps every digit, trims
     * surrounding whitespace, drops thousands separators (" 1,000 " is "1000"), and refuses any other edit as a whole
     * (a sign, a decimal, inner spaces that are not thousands, letters, more than [MAX_COUNT_DIGITS] digits), so the
     * field keeps its text and a number never turns into another one. Save refuses an empty field, 0 and anything above 999 ([TaskInputError.RepeatCountOutOfRange]).
     */
    fun updateRepeatCount(text: String) {
        val digits = acceptedRepeatCountText(text) ?: return
        updateFields { it.copy(repeatCountText = digits) }
    }

    /**
     * Repeat: None ([rule] null), Daily or Weekly. Weekly keeps "Choose days" when it was chosen, otherwise it is Once per
     * week ([RepeatRule.WEEKLY]). Nothing else changes: a repeat without a week is refused on Save ([TaskInputError
     * .RepeatNeedsWeek], focusing Week).
     */
    fun selectRepeat(rule: RepeatRule?) = updateFields {
        val next = if (rule == RepeatRule.WEEKLY && it.repeat == RepeatRule.WEEKDAYS) RepeatRule.WEEKDAYS else rule
        it.copy(repeat = next)
    }

    /** The Weekly schedule: Once per week, or Choose days ([chooseDays]); ignored unless Weekly is selected. */
    fun selectWeeklySchedule(chooseDays: Boolean) = updateFields {
        if (it.repeat != RepeatRule.WEEKLY && it.repeat != RepeatRule.WEEKDAYS) return@updateFields it
        it.copy(repeat = if (chooseDays) RepeatRule.WEEKDAYS else RepeatRule.WEEKLY)
    }

    /** A weekday chip of Choose days (AC-TF27a): selects or clears [day]. */
    fun toggleRepeatWeekday(day: DayOfWeek) = updateFields {
        if (it.repeat != RepeatRule.WEEKDAYS) return@updateFields it
        it.copy(weekdays = if (day in it.weekdays) it.weekdays - day else it.weekdays + day)
    }

    /** "Set reminder" or "Change": opens the date picker for the reminder's date. Ignored while saving or deleting. */
    fun openReminderPicker() = openDatePicker(DatePickerPurpose.Reminder)

    /**
     * The time picker's confirmed [time] on the date picked before: sets the reminder at minute precision. A reminder
     * that is new or changed and not in the future shows "Choose a time in the future." at once (it is kept, and Save
     * refuses it). A future reminder asks for notification permission once, when it was never asked (Android 13+).
     */
    fun pickReminderTime(time: LocalTime) {
        val editor = uiState.editor ?: return
        val date = editor.reminderTimeDate ?: return
        if (editor.isBusy) return
        val reminder = LocalDateTime(date, LocalTime(time.hour, time.minute))
        updateEditor { it.copy(reminderTimeDate = null) }
        updateFields { it.copy(reminderAt = reminder) }
        val error = reminderPastError(checkNotNull(uiState.editor))
        updateEditor { it.copy(reminderError = error) }
        if (error == null) requestNotificationsOnce()
    }

    /** Cancels the reminder's time picker; the reminder stays as it was. */
    fun dismissReminderTimePicker() = updateEditor { it.copy(reminderTimeDate = null) }

    /** "Remove": clears the reminder. */
    fun removeReminder() = updateFields { it.copy(reminderAt = null) }

    /**
     * The save-scope answer: saves with [scope]. "This occurrence" is ignored when the prompt does not offer it (a repeat
     * change).
     */
    fun chooseSaveScope(scope: ChangeScope) {
        val editor = uiState.editor ?: return
        val prompt = editor.scopePrompt ?: return
        if (editor.isBusy) return
        if (scope == ChangeScope.THIS_OCCURRENCE && !prompt.allowThisOccurrence) return
        updateEditor { it.copy(scopePrompt = null) }
        startSave(scope)
    }

    /** Cancels the save-scope question; nothing is saved and every edit stays. */
    fun dismissScopePrompt() = updateEditor { it.copy(scopePrompt = null) }

    /** Clears the editor's focus request if [id] is still the current one; a stale id is ignored. */
    fun acknowledgeFocusRequest(id: Long) {
        val editor = uiState.editor ?: return
        if (editor.focusRequest?.id == id) uiState = uiState.copy(editor = editor.copy(focusRequest = null))
    }

    /**
     * Validates the fields and, when valid, stores them. A no-op while a save is in flight, which is the duplicate-tap
     * guard; it runs synchronously before any coroutine starts. Also the Retry action of a failed save. An invalid
     * attempt asks the screen to focus the first invalid field. Ignored while deleting; a save that starts clears a
     * failed delete's banner, so its Retry cannot run alongside the save.
     *
     * For an occurrence of a repeating task, [saveScopeChoice] decides first: no question saves "This occurrence";
     * otherwise [TaskEditorState.scopePrompt] asks, and [chooseSaveScope] saves.
     *
     * A new or changed reminder that is not in the future is refused inline ([ReminderError.PAST]) together with the
     * field errors; everything entered stays (AC-46). The field errors include the checklist item titles and a deadline
     * outside the week ([TaskEditorState.localErrors]; a grandfathered mismatch does not block, C-1), which focuses the
     * Due date row. A failure on a control inside More (Week, the weekdays, Due date, Reminder) opens More before the
     * focus request (AC-TF17). When the mode not being saved holds content, [TaskEditorState.contentRemovalPrompt] asks first (U-2)
     * and [confirmContentRemoval] continues. Save waits until an existing task's checklist has loaded; after a load
     * failure it shows "Try again before saving." and focuses Try again, in either mode.
     */
    fun save() = attemptSave(removalConfirmed = false)

    /** An answer in the conflict question; nothing is written yet. */
    fun answerConflict(ref: UnitRef, keep: Keep) = updateQuestion { it.answer(ref, keep) }

    /** "Keep editing", Back or a tap outside the question: the editor again, nothing written. */
    fun dismissConflict() = updateQuestion { it.copy(isOpen = false) }

    /**
     * The question's Save, once every unit is answered: saves again with the answers, which count only while both values
     * are still the ones shown. Keeping one's own repeat over a task that repeats now can only apply to this and the
     * following ones, so that is confirmed first, as for any repeat change. Until then the answer is kept voided, also in
     * the stored draft: without the confirmation the next Save asks about the repeat again.
     */
    fun saveWithAnswers() {
        val editor = uiState.editor ?: return
        val conflict = editor.conflict ?: return
        if (editor.isBusy || !conflict.question.isOpen || !conflict.question.isComplete) return
        updateQuestion { it.copy(isOpen = false, isConfirmed = true) }
        val repeat = UnitRef(EditUnit.REPEAT)
        val replacesRepeat = conflict.storedRepeats && conflict.question.keepOf(repeat) == Keep.MINE
        if (replacesRepeat && editor.saveScope == ChangeScope.THIS_OCCURRENCE) {
            updateEditor {
                it.copy(
                    scopePrompt = ScopePrompt(allowThisOccurrence = false),
                    repeatAnswer = conflict.question.answers[repeat]?.voided(),
                )
            }
            scheduleDraftWrite()
        } else {
            startSave(editor.saveScope)
        }
    }

    private inline fun updateQuestion(change: (EditorConflict) -> EditorConflict) = updateEditor { editor ->
        if (editor.isBusy) editor else editor.copy(conflict = editor.conflict?.let { it.copy(question = change(it.question)) })
    }

    /** "Keep editing" on the kept draft of a deleted task: the editor stays, and Save asks again. */
    fun dismissDeletedTask() = updateEditor { it.copy(showsDeletedPrompt = false) }

    /**
     * "Save as a new task" for the draft of a task deleted on another device: the editor becomes a new task's, with new
     * ids for the task and its subtasks and no repeat, and saves as one. The draft is stored under the new id first, so a
     * save that committed just before the process died is recognized and never made twice.
     */
    fun saveAsNewTask() {
        val editor = uiState.editor ?: return
        if (editor.isBusy || !editor.showsDeletedPrompt) return
        val fields = editor.fields.copy(
            subtasks = editor.fields.subtasks.map { ChecklistDraftItem(ChecklistItemId.random(), it.title) },
            repeat = null,
            weekdays = emptySet(),
            repeatEndKind = RepeatEndKind.NEVER,
            repeatUntil = null,
            repeatCountText = "",
            movedSubtasks = emptyList(),
        )
        checklistJob?.cancel()
        checklistJob = null
        // The details page under it showed the deleted task.
        uiState = uiState.withDetailClosed().copy(
            editor = editor.copy(
                target = EditorTarget.New,
                newTaskId = TaskId.random(),
                fields = fields,
                initial = EditorFields("", fields.category, "", fields.week),
                task = null,
                occurrence = null,
                isRecurring = false,
                baseline = null,
                conflict = null,
                repeatAnswer = null,
                failure = null,
                showsDeletedPrompt = false,
                storedChecklist = null,
                isChecklistLoaded = true,
                checklistLoadFailed = false,
                subtasksFromDraft = false,
                removedSubtasks = emptyList(),
                initialReminderPassed = false,
                fromDetail = false,
            ),
        )
        val pending = draftJob
        draftJob = launchWrite {
            pending?.cancelAndJoin()
            writeDraft()
            save()
        }
    }

    private fun attemptSave(removalConfirmed: Boolean) {
        // Answers count only from the question's own Save.
        updateQuestion { it.copy(isOpen = false, isConfirmed = false) }
        val editor = uiState.editor ?: return
        if (editor.isBusy) return
        if (!editor.isChecklistLoaded) {
            // Saving without the stored checklist could drop its items, in either mode. After a load failure, Save
            // says why and moves focus to the Try again row shown in both modes; while loading it waits silently.
            if (editor.checklistLoadFailed) {
                updateEditor {
                    it.copy(
                        showValidation = true,
                        focusRequest = FieldFocusRequest(nextRequestId(), TaskInputField.CHECKLIST),
                    )
                }
            }
            return
        }
        val fields = editor.fields
        val inputErrors = editor.localErrors()
        val reminderError = reminderPastError(editor)
        if (inputErrors.isNotEmpty() || reminderError != null) {
            val focus = focusRequestFor(inputErrors)
                ?: FieldFocusRequest(nextRequestId(), TaskInputField.REMINDER)
            updateEditor {
                it.copy(
                    showValidation = true,
                    failure = null,
                    rejectedErrors = emptyList(),
                    focusRequest = focus,
                    // Every refused control inside More is shown, not only the focused one (AC-TF17).
                    moreExpanded = it.moreExpanded || reminderError != null || inputErrors.any { e -> e.field.isInMore },
                    reminderError = reminderError ?: it.reminderError,
                )
            }
            return
        }
        if (!removalConfirmed) {
            val prompt = contentRemovalPrompt(editor)
            if (prompt != null) {
                updateEditor { it.copy(contentRemovalPrompt = prompt) }
                return
            }
        }
        val choice = when (editor.target) {
            EditorTarget.New -> ScopeChoice.NONE
            is EditorTarget.Existing -> saveScopeChoice(editor.occurrence, editor.initial, fields, editor.replacesStoredRepeat)
        }
        when (choice) {
            ScopeChoice.NONE -> startSave(ChangeScope.THIS_OCCURRENCE)
            ScopeChoice.BOTH -> updateEditor { it.copy(scopePrompt = ScopePrompt(allowThisOccurrence = true)) }
            ScopeChoice.FOLLOWING_ONLY -> updateEditor { it.copy(scopePrompt = ScopePrompt(allowThisOccurrence = false)) }
        }
    }

    /**
     * Stores the editor's valid fields with [scope]; see [save]. Today is re-read first and passed to storage (it decides
     * where a new Daily or Choose-days series starts). When the save takes the series reminder template from the draft
     * and the reminder is more than 6 days from its base date (the due date, or without one the day the row is scheduled,
     * [reminderFitsSeriesBase]), nothing is written and the Reminder row shows the error, More open and Reminder focused.
     * A "This and following" split ([splitsRecurringSeries]) is measured only from its placement, the deadline moved k
     * weeks or, undated, the new slot S (F002 G1): refused with [ReminderError.OUTSIDE_WINDOW] when dated and
     * [ReminderError.OUTSIDE_OCCURRENCE_WINDOW] when undated. Every other save checks the draft's own deadline first
     * ([draftReminderFitsTemplate], [ReminderError.OUTSIDE_WINDOW]).
     *
     * The pending draft write is cancelled and joined before the task write, and the draft is cleared only after the
     * save succeeded, so a debounced write never re-creates it (AC-TF23a); a failed save keeps it.
     *
     * Confirmed answers go with this save only, except the one about the repeat ([TaskEditorState.repeatAnswer]), which
     * is stored with the draft before the task is written.
     */
    private fun startSave(scope: ChangeScope) {
        val editor = uiState.editor ?: return
        if (editor.isBusy) return
        val repeat = UnitRef(EditUnit.REPEAT)
        val question = editor.conflict?.question
        val confirmed = question?.resolutions.orEmpty()
        // The question also carries answers to earlier ones; the one about the repeat is already kept.
        val repeatAnswer = confirmed.firstOrNull { it.ref == repeat && question?.keepOf(repeat) != null } ?: editor.repeatAnswer
        val isNewAnswer = repeatAnswer != editor.repeatAnswer
        if (isNewAnswer) updateEditor { it.copy(repeatAnswer = repeatAnswer) }
        syncToday()
        val today = uiState.today
        val draft = editor.toDraft().withKnownGoal()
        if (takesReminderTemplateFromDraft(editor.task, draft, scope)) {
            // A split's window is measured only from its placement, never the unmoved deadline (F002 G1).
            val split = splitsRecurringSeries(editor.task, draft, scope)
            val error = when {
                !split && !draftReminderFitsTemplate(draft) -> ReminderError.OUTSIDE_WINDOW
                reminderFitsSeriesBase(editor.task, draft, scope, today) -> null
                split && draft.dueDate != null -> ReminderError.OUTSIDE_WINDOW
                else -> ReminderError.OUTSIDE_OCCURRENCE_WINDOW
            }
            if (error != null) {
                updateEditor {
                    it.copy(
                        showValidation = true,
                        failure = null,
                        reminderError = error,
                        moreExpanded = true,
                        focusRequest = FieldFocusRequest(nextRequestId(), TaskInputField.REMINDER),
                    )
                }
                if (isNewAnswer) scheduleDraftWrite()
                return
            }
        }
        updateEditor {
            it.copy(
                isSaving = true,
                failure = null,
                rejectedErrors = emptyList(),
                showValidation = true,
                focusRequest = null,
                deleteFailed = false,
                reminderError = null,
                showsDeletedPrompt = false,
                saveScope = scope,
            )
        }
        val target = editor.target
        val edit = editor.baseline?.let { EditContext(it, confirmed.filter { answer -> answer.ref != repeat } + listOfNotNull(repeatAnswer)) }
        val initialWeek = editor.initial.week
        val newTaskId = editor.newTaskId
        val fromDetail = editor.fromDetail
        val conversion = editor.conversion
        val conflict = conflictEdit
        val pendingDraft = draftJob
        draftJob = null
        launchWrite {
            pendingDraft?.cancelAndJoin()
            if (isNewAnswer) writeDraft()
            var sourceGone = false
            val saved = try {
                when {
                    target == EditorTarget.New && conversion != null ->
                        when (
                            val result = writing {
                                closingConflict(conflict, { it !is TaskInputRejected }) {
                                    tasks.convertSubtaskToTask(conversion, draft, today, checkNotNull(newTaskId))
                                }
                            }
                        ) {
                            is SubtaskConverted -> {
                                sourceGone = !result.sourceRemoved
                                result.task to (result.task.weekStart != initialWeek)
                            }
                            // A repeated Save after the task was stored (AC-TA25): it is saved; nothing else is written.
                            is ConversionAlreadySaved -> result.task to (result.task.weekStart != initialWeek)
                            is TaskInputRejected -> null.also { onRejected(result.errors) }
                        }
                    target == EditorTarget.New -> when (
                        val result = writing {
                            closingConflict(conflict, { it is TaskCreated }) { tasks.createTask(draft, today, checkNotNull(newTaskId)) }
                        }
                    ) {
                        is TaskCreated -> result.task to true
                        is TaskInputRejected -> null.also { onRejected(result.errors) }
                    }
                    target is EditorTarget.Existing -> when (
                        val result = writing {
                            closingConflict(conflict, { it is TaskUpdated || it is TaskUnchanged }) {
                                tasks.editTask(target.id, draft, scope, today, edit)
                            }
                        }
                    ) {
                        is TaskUpdated -> result.task to (result.task.weekStart != initialWeek)
                        is TaskUnchanged -> result.task to (result.task.weekStart != initialWeek)
                        is TaskInputRejected -> null.also { onRejected(result.errors) }
                        is TaskNotFound -> null.also {
                            onSaveFailed(SaveFailure.TASK_MISSING)
                            // Its details page, under the editor, says so too and offers no Edit.
                            updateDetailFor(target.id) { detail -> detail.copy(isMissing = true) }
                            updateEditor { it.copy(showsDeletedPrompt = true) }
                        }
                        is TaskEditConflicts -> null.also {
                            updateEditor {
                                val question = nextConflict(it.conflict?.question, result.units, result.rule)
                                it.copy(
                                    isSaving = false,
                                    conflict = TaskConflict(question, result.mine, result.stored, result.storedRepeats),
                                    // Asked again: the old answer no longer counts, and the stored repeat is not taken unseen.
                                    repeatAnswer = it.repeatAnswer?.let { answer ->
                                        if (result.units.any { unit -> unit.ref == repeat }) answer.voided() else answer
                                    },
                                )
                            }
                            scheduleDraftWrite()
                        }
                    }
                    else -> null
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onSaveFailed(SaveFailure.STORAGE_ERROR)
                null
            }
            if (saved != null) {
                if (conversion != null) {
                    onConverted(saved.first, weekChanged = saved.second, conversion, sourceGone)
                } else {
                    onSaved(saved.first, weekChanged = saved.second, fromDetail = fromDetail)
                }
                clearStoredDraft()
            }
        }
    }

    /**
     * Closes a conversion editor after storage stored [saved] (AC-TA29). With its parent's details page open, the page
     * stays on the parent (its checklist emits without the item); otherwise it closes as a new task does ([onSaved]).
     * "The original subtask no longer exists. Saved as a new task." replaces any other message when [sourceGone]
     * (AC-TA27); else "Saved to…" with Show when [weekChanged] (the task is not in the parent's week).
     */
    private fun onConverted(saved: Task, weekChanged: Boolean, conversion: ConversionSource, sourceGone: Boolean) {
        val detail = uiState.detail
        if (detail != null && detail.taskId == conversion.parentTaskId) {
            val week = saved.weekStart
            val message = when {
                sourceGone -> PlannerMessage.ConvertedSourceGone(nextMessageId())
                !weekChanged -> uiState.message
                week == null -> PlannerMessage.SavedToInbox(nextMessageId(), saved.id)
                else -> PlannerMessage.SavedToWeek(nextMessageId(), week, saved.id, saved.categoryId)
            }
            uiState = uiState.withEditorClosed().copy(message = message)
            if (saved.isRecurring) prepare()
        } else {
            // The parent's page is gone (a restored draft whose parent was deleted): the details origin shows (D-66).
            onSaved(saved, weekChanged = true, fromDetail = false)
            if (sourceGone) uiState = uiState.copy(message = PlannerMessage.ConvertedSourceGone(nextMessageId()))
        }
    }

    /**
     * Cancel and system Back: closes at once without changes, otherwise asks first (P-06); either way the stored draft
     * is cleared. An open week picker or template sheet closes first. Ignored while saving or deleting.
     */
    fun requestCloseEditor() {
        val editor = uiState.editor ?: return
        if (editor.isBusy) return
        if (uiState.weekPicker?.purpose == WeekPickerPurpose.Editor) {
            dismissWeekPicker()
            return
        }
        if (editor.templatePicker != null) {
            dismissTemplatePicker()
            return
        }
        if (editor.hasUnsavedChanges || editor.isTaskGone) {
            updateEditor { it.copy(isConfirmingDiscard = true) }
        } else {
            uiState = uiState.withEditorClosed()
            clearStoredDraft()
        }
    }

    /**
     * Closes the editor without saving and clears its stored draft; the saved task is left as it was. Ignored while
     * saving or deleting, so the editor never closes with a pending write. When a reminder's task waits behind this
     * prompt, its details page opens now.
     */
    fun confirmDiscard() {
        val editor = uiState.editor ?: return
        if (editor.isBusy) return
        uiState = uiState.withEditorClosed()
        clearStoredDraft()
        pendingOpenTask?.let {
            pendingOpenTask = null
            showInDetail(it)
        }
    }

    /** "Keep editing": keeps the editor; a reminder's task waiting behind the prompt is not opened. */
    fun dismissDiscardPrompt() {
        pendingOpenTask = null
        updateEditor { it.copy(isConfirmingDiscard = false) }
    }

    /**
     * The platform's stop (Android ON_STOP): writes the open editor's draft now, after cancelling and joining the
     * pending debounced write, so it survives process death (AC-TF23). Does nothing without an editor, and skips a draft
     * already written unchanged.
     */
    fun flushDraft() {
        if (uiState.editor == null) return
        val pending = draftJob
        draftJob = launchWrite {
            pending?.cancelAndJoin()
            writeDraft()
        }
    }

    /** [flushDraft] for [openEditor], which waits for its end and has to know what became of the text. */
    private suspend fun storeOpenEditor(): DraftFlush {
        if (uiState.editor == null) return DraftFlush.NOTHING
        val pending = draftJob
        var flush: DraftFlush? = null
        val write = launchWrite {
            pending?.cancelAndJoin()
            flush = writeDraft()
        }
        draftJob = write
        write.join()
        // Without an answer it was cancelled: by a newer one that has taken its place, or because the data was replaced.
        return flush ?: if (draftJob !== write) DraftFlush.SUPERSEDED else DraftFlush.CANCELLED
    }

    /**
     * Whether the open editor holds something the user typed or chose that the stored draft has not. A task that is being
     * deleted is given up with its text. One that is being saved counts, because the save can fail, and is known as an open
     * write besides. A checklist that is still loading holds nothing of the user's. An editor that cannot be expressed as a
     * draft counts as soon as something was changed in it: only the user can save or discard that.
     */
    private fun holdsUnstoredText(): Boolean {
        val written = lastWrittenDraft
        val editor = uiState.editor ?: return false
        if (editor.isDeleting || !editor.holdsUserInput) return false
        val draft = draftOf(editor) ?: return true
        return draft.typed() != written?.typed()
    }

    override fun onCleared() {
        restore?.removeEditor(openEditor)
    }

    /**
     * The list Lists now shows (its detail or import), or null on its overview; the root reports it so an editor over
     * Lists keeps it as its draft's return context.
     */
    fun onOpenListChanged(listId: ListId?) {
        if (openListId == listId) return
        openListId = listId
        if (uiState.editor != null) scheduleDraftWrite()
    }

    /** Clears the list open request if [id] is still the current one, once the root has handled it. */
    fun acknowledgeListOpenRequest(id: Long) {
        if (uiState.listOpenRequest?.id == id) uiState = uiState.copy(listOpenRequest = null)
    }

    /**
     * The editor's trash button: asks to confirm. Ignored for a new task, while saving or deleting, and while the
     * discard prompt shows.
     */
    fun requestDeleteFromEditor() {
        val editor = uiState.editor ?: return
        if (!editor.canDelete || editor.isBusy || editor.isConfirmingDiscard) return
        updateEditor { it.copy(isConfirmingDelete = true) }
    }

    /** Cancel, Back or tapping outside the editor's delete dialog: keeps the editor and every unsaved edit. */
    fun dismissEditorDelete() = updateEditor { it.copy(isConfirmingDelete = false) }

    /**
     * Deletes the edited task by its original id with [scope], whatever the fields now hold; nothing is saved. Only a
     * task that repeated when the editor opened uses [ChangeScope.THIS_AND_FOLLOWING]. Sets
     * [TaskEditorState.isDeleting] synchronously, which is the duplicate-tap guard. The editor closes only when storage
     * confirms.
     */
    fun confirmEditorDelete(scope: ChangeScope = ChangeScope.THIS_OCCURRENCE) {
        val editor = uiState.editor ?: return
        if (!editor.isConfirmingDelete || editor.isBusy) return
        val target = editor.target as? EditorTarget.Existing ?: return
        val effective = if (editor.isRecurring) scope else ChangeScope.THIS_OCCURRENCE
        updateEditor {
            it.copy(isConfirmingDelete = false, isDeleting = true, deleteFailed = false, deleteScope = effective)
        }
        deleteFromEditor(target.id, effective)
    }

    /** The delete-failure banner's Retry: deletes again with the same scope without asking again. */
    fun retryEditorDelete() {
        val editor = uiState.editor ?: return
        if (!editor.deleteFailed || editor.isBusy) return
        val target = editor.target as? EditorTarget.Existing ?: return
        updateEditor { it.copy(isDeleting = true, deleteFailed = false) }
        deleteFromEditor(target.id, editor.deleteScope)
    }

    /** Clears [message] if it is still the current one, then runs its action. */
    fun onMessageAction(message: PlannerMessage) {
        if (uiState.message?.id != message.id) return
        uiState = uiState.copy(message = null)
        when (message) {
            // M2: the chosen action repeats without asking again; a request made without a choice asks if needed.
            is PlannerMessage.CompletionFailed ->
                changeCompletion(message.taskId, message.title, message.completed, message.choice)
            is PlannerMessage.TaskMissing -> Unit
            is PlannerMessage.TaskCreated -> Unit
            // Skipped while an editor is open (on any task) or while the task's delete is already pending again. While
            // its completion is pending, nothing is deleted now; the Retry is offered again when the completion ends.
            is PlannerMessage.DeletionFailed -> when {
                uiState.editor != null -> Unit
                message.taskId in uiState.pendingDeletion -> Unit
                message.taskId in uiState.pendingCompletion ->
                    deferredDeletionRetries = deferredDeletionRetries + (message.taskId to message)
                else -> deleteFromList(message.taskId, message.title, message.scope)
            }
            // Show is ignored while an editor is open (AC-104): it changes neither the week nor the destination.
            is PlannerMessage.SavedToWeek -> showTaskInWeek(message.week, message.category, message.taskId)
            is PlannerMessage.SavedToCategory -> showTaskInWeek(message.week, message.category, message.taskId)
            is PlannerMessage.SettingNotSaved -> Unit
            is PlannerMessage.BackupRestored -> Unit
            is PlannerMessage.SavedToInbox -> if (uiState.editor == null) setDestination(PlannerDestination.Inbox)
            is PlannerMessage.MovedTasks -> {
                if (message.count == 0 || uiState.editor != null) return
                setDestination(PlannerDestination.Week)
                showWeek(message.week)
            }
            is PlannerMessage.MoveFailed -> if (!isMoveInFlight) move(message.taskIds, message.week, message.deadlines)
            is PlannerMessage.OpenedTaskMissing -> Unit
            is PlannerMessage.OpenTaskFailed ->
                if (message.inPlace) openTaskInPlace(message.taskId) else openTaskFromReminder(message.taskId)
            is PlannerMessage.ChecklistTickFailed -> setChecked(listedSubtask(message.itemId), message.checked, message.title)
            is PlannerMessage.SubtaskActionFailed -> when (message.action) {
                SubtaskAction.CLONE -> cloneSubtask(listedSubtask(message.itemId), message.newItemId ?: ChecklistItemId.random(), message.title)
                SubtaskAction.DELETE -> deleteSubtask(listedSubtask(message.itemId), message.title)
                SubtaskAction.RESTORE -> undoSubtaskDelete()
            }
            is PlannerMessage.ConvertedSourceGone -> Unit
            is PlannerMessage.CloneFailed -> shownTask(message.taskId)?.let(::cloneTask)
        }
    }

    /** Clears [message] if it is still the current one. */
    fun onMessageShown(message: PlannerMessage) {
        if (uiState.message?.id == message.id) uiState = uiState.copy(message = null)
    }

    /** The local wall-clock time now, from the injected clock and time zone; the reminder bells use it. */
    private fun localNow(): LocalDateTime = clock.now().toLocalDateTime(timeZone())

    private fun initialState(): WeeklyPlannerUiState {
        val today = clock.todayIn(timeZone())
        val week = WeekStart.containing(today)
        return WeeklyPlannerUiState(
            selectedWeek = week,
            currentWeek = week,
            content = WeekContent.Loading(week),
            isCatalogLoaded = false,
            pendingCompletion = emptySet(),
            editor = null,
            message = null,
            isCategoryChooserOpen = false,
            pendingReveal = null,
            deleteConfirmation = null,
            pendingDeletion = emptySet(),
            today = today,
            reminderNow = localNow(),
        )
    }

    /**
     * Refreshes today and the current week, then selects [target]'s result unless it is already selected, and prepares
     * occurrences either way. Selecting another week drops a pending reveal; recorded expansion choices stay with their
     * week.
     */
    private inline fun selectWeek(target: (current: WeekStart) -> WeekStart) {
        syncToday()
        val week = target(uiState.currentWeek)
        if (week != uiState.selectedWeek) {
            uiState = uiState.copy(selectedWeek = week, content = WeekContent.Loading(week), pendingReveal = null)
            publish(week)
        }
        prepare()
    }

    /**
     * Re-reads today's date. When it changed, updates today and the current week, resets the overview's expansion flags
     * and re-observes the due overview for the new date (hidden until it loads). Returns whether it changed.
     */
    private fun syncToday(): Boolean {
        val today = clock.todayIn(timeZone())
        if (today == uiState.today) return false
        val oldCurrent = uiState.currentWeek
        uiState = uiState.copy(
            today = today,
            currentWeek = WeekStart.containing(today),
            dueOverview = DueOverviewState.Hidden,
            isDueTodayExpanded = false,
            isOverdueExpanded = false,
        )
        publishDue()
        // The review lists weeks before the current one, so a new current week re-observes it.
        if (uiState.currentWeek != oldCurrent) {
            uiState = uiState.copy(review = TaskListState.Loading)
            observeReview(uiState.currentWeek)
        }
        return true
    }

    private fun publishDue() {
        dueGeneration++
        dueRequests.value = DueRequest(uiState.today, dueGeneration)
    }

    /**
     * Generates occurrences through [generationThrough] for the selected and current weeks in its own coroutine, beside
     * the observations. Failures other than cancellation are ignored; the next trigger retries (F-4).
     */
    private fun prepare() {
        val today = uiState.today
        val through = generationThrough(uiState.selectedWeek, uiState.currentWeek, today)
        viewModelScope.launch {
            try {
                tasks.prepareOccurrences(today, through)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Ignored: the week and due list load regardless, and the next trigger generates again.
            }
        }
    }

    /** Waits until the next local midnight in the current time zone, then checks the date (F-6). */
    private fun restartMidnightTimer() {
        midnightJob?.cancel()
        midnightJob = viewModelScope.launch {
            delay(durationUntilNextLocalMidnight(clock.now(), timeZone()))
            onDateMayHaveChanged()
        }
    }

    private fun publish(week: WeekStart) {
        generation++
        weekRequests.value = WeekRequest(week, generation)
    }

    /**
     * Applies [request]'s emissions only while it is the latest request. Each applied emission releases the deleted
     * tasks it no longer contains; a delete still waiting for storage stays pending whatever the list shows.
     */
    private suspend fun observe(request: WeekRequest) {
        try {
            tasks.observeWeek(request.week).collect { list ->
                if (request.generation == generation && !uiState.isCatalogLoaded) {
                    // Grouping needs the catalog: until its first emission the week stays Loading, so no frame shows
                    // every task under "Unknown category" (repair round 1, Minor 2).
                    heldWeek = request to list
                } else if (request.generation == generation) {
                    uiState = uiState.copy(
                        content = WeekContent.Loaded(request.week, groupByCategory(list, uiState.categories)),
                        reminderNow = localNow(),
                    )
                    releaseDeletedNoLongerShown()
                    refreshDetailFrom(list)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (request.generation == generation) uiState = uiState.copy(content = WeekContent.Failed(request.week))
        }
    }

    /**
     * Applies the due overview's emissions only while [request] is the latest; a failure shows the retry row. A list
     * with [DUE_TODAY_PREVIEW] or fewer tasks due today has no toggle, so it also resets "Due today" to collapsed: the
     * next time more are due, the preview shows first.
     */
    private suspend fun observeDue(request: DueRequest) {
        try {
            tasks.observeUnfinishedDueThrough(request.today).collect { list ->
                if (request.generation == dueGeneration) {
                    val overview = DueOverviewState.Loaded(
                        dueToday = list.filter { it.dueDate == request.today },
                        overdue = list.filter { task -> task.dueDate.let { it != null && it < request.today } },
                    )
                    val keepExpanded = uiState.isDueTodayExpanded && overview.dueToday.size > DUE_TODAY_PREVIEW
                    uiState = uiState.copy(
                        dueOverview = overview,
                        isDueTodayExpanded = keepExpanded,
                        reminderNow = localNow(),
                    )
                    releaseDeletedNoLongerShown()
                    refreshDetailFrom(list)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (request.generation == dueGeneration) uiState = uiState.copy(dueOverview = DueOverviewState.Failed)
        }
    }

    /**
     * Releases deleted tasks that neither the week list nor the due overview shows any more, and hides the completion
     * dialog when its task is no longer shown anywhere (AC-TA44). Every applied list emission calls it.
     */
    private fun releaseDeletedNoLongerShown() {
        uiState.subtaskChoice?.let { prompt ->
            if (shownTask(prompt.taskId) == null) uiState = uiState.copy(subtaskChoice = null)
        }
        val gone = deletedAwaitingListUpdate.filterTo(mutableSetOf()) { shownTask(it) == null }
        if (gone.isEmpty()) return
        deletedAwaitingListUpdate = deletedAwaitingListUpdate - gone
        uiState = uiState.copy(pendingDeletion = uiState.pendingDeletion - gone)
    }

    /**
     * Ignored while [id] has a completion or delete pending and while the completion dialog shows (m4). A completion with
     * [choice] null that storage answers with [TaskNeedsSubtaskChoice] opens the dialog; a failure keeps [choice] for
     * Retry (M2). When it finishes, a deletion Retry deferred meanwhile is offered again, replacing a completion
     * failure's message; it is dropped instead if the task was not found or is being deleted (see [isBeingDeleted]).
     */
    private fun changeCompletion(id: TaskId, title: String, completed: Boolean, choice: OpenSubtaskChoice?) {
        if (id in uiState.pendingCompletion || id in uiState.pendingDeletion) return
        if (uiState.subtaskChoice != null) return
        uiState = uiState.copy(pendingCompletion = uiState.pendingCompletion + id)
        launchWrite {
            var taskMissing = false
            try {
                when (val result = writing { if (completed) tasks.completeTask(id, choice) else tasks.reopenTask(id) }) {
                    is TaskUpdated -> if (
                        completed && !uiState.showCompleted &&
                        (uiState.destination == PlannerDestination.Week || uiState.destination == PlannerDestination.Inbox)
                    ) {
                        // The row leaves the list once storage confirms; say what happened (plan section 9).
                        uiState = uiState.copy(
                            hiddenCompletion = HiddenCompletionAnnouncement(nextMessageId(), PlannerText.completedHidden(title)),
                        )
                    }
                    is TaskUnchanged -> Unit
                    // m1: only Weekly and Backlog draw the dialog; elsewhere the answer is dropped (nothing was written).
                    is TaskNeedsSubtaskChoice -> if (
                        uiState.subtaskChoice == null && shownTask(id) != null && uiState.destination.drawsSubtaskChoice
                    ) {
                        uiState = uiState.copy(
                            subtaskChoice = SubtaskChoicePrompt(id, result.task.title, result.open, result.total),
                        )
                    }
                    is TaskNotFound -> {
                        taskMissing = true
                        uiState = uiState.copy(message = PlannerMessage.TaskMissing(nextMessageId(), title))
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                uiState = uiState.copy(
                    message = PlannerMessage.CompletionFailed(nextMessageId(), id, title, completed, choice),
                )
            } finally {
                uiState = uiState.copy(pendingCompletion = uiState.pendingCompletion - id)
                val deferred = deferredDeletionRetries[id]
                if (deferred != null) {
                    deferredDeletionRetries = deferredDeletionRetries - id
                    // Not offered again if the task is gone or another delete of it started meanwhile (the editor's).
                    if (!taskMissing && !isBeingDeleted(id)) {
                        uiState = uiState.copy(message = deferred.copy(id = nextMessageId()))
                    }
                }
            }
        }
    }

    /**
     * Deletes [id] from the weekly list. Ignored while its delete is pending, which is the duplicate guard. The row
     * goes through the normal list update; [TaskNotFound] means it is already gone. A failure offers Retry.
     */
    private fun deleteFromList(id: TaskId, title: String, scope: ChangeScope) {
        if (id in uiState.pendingDeletion) return
        uiState = uiState.copy(pendingDeletion = uiState.pendingDeletion + id)
        launchWrite {
            try {
                writing { tasks.deleteTask(id, scope) }
                keepPendingUntilListDrops(id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                uiState = uiState.copy(
                    message = PlannerMessage.DeletionFailed(nextMessageId(), id, title, scope),
                    pendingDeletion = uiState.pendingDeletion - id,
                )
            }
        }
    }

    /**
     * Deletes the edited task [id]. Success or [TaskNotFound] closes the editor (and its details page) and clears the
     * draft, leaving the viewed week, reveal and message alone; a failure keeps the editor and its fields and shows the
     * Retry banner.
     */
    private fun deleteFromEditor(id: TaskId, scope: ChangeScope) {
        // No draft write may land after the delete, which clears the draft itself: the next start would take the app's
        // own delete for another device's (C-10). A failed delete writes the draft again.
        val pending = draftJob
        draftJob = null
        launchWrite {
            pending?.cancelAndJoin()
            try {
                writing { tasks.deleteTask(id, scope) }
                if (uiState.editor?.target == EditorTarget.Existing(id)) {
                    uiState = uiState.withEditorClosed()
                    clearStoredDraft()
                }
                // A details page of the deleted task (the editor's origin) closes with it.
                if (uiState.detail?.taskId == id) uiState = uiState.withDetailClosed()
                keepPendingUntilListDrops(id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                updateEditor {
                    if (it.target == EditorTarget.Existing(id)) it.copy(isDeleting = false, deleteFailed = true) else it
                }
                scheduleDraftWrite()
            }
        }
    }

    /**
     * Called once storage has deleted [id] (or found it gone). The shown list may still hold the row until the next
     * emission, so [id] stays in `pendingDeletion` until an applied emission lacks it; that keeps its checkbox, tap and
     * swipes off in the gap. When the shown list already lacks it, it is released at once.
     */
    private fun keepPendingUntilListDrops(id: TaskId) {
        if (shownTask(id) != null) {
            deletedAwaitingListUpdate = deletedAwaitingListUpdate + id
            uiState = uiState.copy(pendingDeletion = uiState.pendingDeletion + id)
        } else {
            deletedAwaitingListUpdate = deletedAwaitingListUpdate - id
            uiState = uiState.copy(pendingDeletion = uiState.pendingDeletion - id)
        }
    }

    /**
     * Whether a delete of [id] is running or awaiting the list update. An editor delete still waiting for storage shows
     * only as the editor's `isDeleting`; [id] joins `pendingDeletion` once storage confirms.
     */
    private fun isBeingDeleted(id: TaskId): Boolean {
        val editor = uiState.editor
        val editorDeleting = editor != null && editor.isDeleting && editor.target == EditorTarget.Existing(id)
        return id in uiState.pendingDeletion || editorDeleting
    }

    /**
     * The task with [id] in the shown week's list or the due overview, or else in the Backlog, the review or the history;
     * null when none shows it.
     */
    private fun shownTask(id: TaskId): Task? {
        val inWeek = (uiState.content as? WeekContent.Loaded)?.groups
            ?.firstNotNullOfOrNull { group -> group.tasks.firstOrNull { it.id == id } }
        val overview = uiState.dueOverview as? DueOverviewState.Loaded
        return inWeek
            ?: overview?.let { (it.dueToday + it.overdue).firstOrNull { task -> task.id == id } }
            ?: uiState.inbox.loadedTasks.firstOrNull { it.id == id }
            ?: uiState.review.loadedTasks.firstOrNull { it.id == id }
            ?: (uiState.history as? HistoryState.Loaded)?.entries?.firstOrNull { it.task.id == id }?.task
            ?: searchShown?.firstOrNull { it.id == id }
            ?: goalShown.firstOrNull { it.id == id }
    }

    /**
     * The tasks Search currently shows, pushed by the root while Search shows, or null when it stops showing (V2
     * section 3, M2). They join [shownTask], so a result in a week that is not selected keeps its completion dialog and
     * its pending delete until the results drop it; each push releases what no list shows any more.
     */
    fun showSearchResults(tasks: List<Task>?) {
        searchShown = tasks
        releaseDeletedNoLongerShown()
    }

    /** The tasks of the goal whose details show, pushed by the root; none when it closes. They join [shownTask]. */
    fun showGoalTasks(tasks: List<Task>) {
        goalShown = tasks
    }

    /**
     * Observes the catalog for the ViewModel's lifetime: each emission updates [WeeklyPlannerUiState.categories] and
     * regroups the loaded week, so a rename, reorder, create or delete shows without a restart. A failure keeps the
     * last catalog (rows render with the "Unknown category" fallback until then).
     */
    private fun observeCategories() {
        viewModelScope.launch {
            try {
                categories.observeCategories().collect { catalog ->
                    val content = uiState.content
                    uiState = uiState.copy(
                        isCatalogLoaded = true,
                        categories = catalog,
                        content = if (content is WeekContent.Loaded) {
                            content.copy(groups = groupByCategory(content.groups.flatMap { it.tasks }, catalog))
                        } else {
                            content
                        },
                    )
                    applyHeldWeek()
                    clearUnknownEditorCategory()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Kept: the last catalog stays; the next start observes again. A week held for the first catalog is
                // shown with the "Unknown category" fallback rather than loading forever.
                uiState = uiState.copy(isCatalogLoaded = true)
                applyHeldWeek()
            }
        }
    }

    /** Shows the week emission held until the catalog's first emission, if it is still the latest request. */
    private fun applyHeldWeek() {
        val (request, list) = heldWeek ?: return
        heldWeek = null
        if (request.generation != generation) return
        uiState = uiState.copy(
            content = WeekContent.Loaded(request.week, groupByCategory(list, uiState.categories)),
            reminderNow = localNow(),
        )
        releaseDeletedNoLongerShown()
        refreshDetailFrom(list)
    }

    /**
     * Shows [destination] under the editor. Its tab ([PlannerDestination.tab]) becomes [WeeklyPlannerUiState.tab]: its
     * own for Weekly, Backlog and Profile, Profile for the review, the history and Lists. Weekly and Backlog also become
     * [WeeklyPlannerUiState.listTab]. The selected week never changes. Leaving the review clears its selection; the
     * history is observed only while it shows. The week picker, the details page, the category chooser and the week
     * chooser close (a running move keeps its chooser).
     */
    private fun setDestination(destination: PlannerDestination, keepsDetail: Boolean = false) {
        val old = uiState.destination
        if (uiState.weekPicker != null) uiState = uiState.copy(weekPicker = null)
        if (uiState.detail != null && !keepsDetail) uiState = uiState.withDetailClosed()
        if (destination == old) return
        // A pending "{title} completed" belongs to the list being left; it is never spoken on return (N2).
        if (uiState.hiddenCompletion != null) uiState = uiState.copy(hiddenCompletion = null)
        val chooser = uiState.weekChooser?.takeIf { it.isMoving }
        val tab = destination.tab(uiState.listTab)
        uiState = uiState.copy(
            destination = destination,
            tab = tab,
            listTab = if (tab == PlannerTab.Profile) uiState.listTab else tab,
            reminderNow = localNow(),
            reviewSelection = emptySet(),
            isCategoryChooserOpen = false,
            weekChooser = chooser,
            // m1: a screen that does not draw the completion dialog drops it; nothing was written yet.
            subtaskChoice = uiState.subtaskChoice.takeIf { destination.drawsSubtaskChoice },
        )
        if (old == PlannerDestination.History) {
            historyJob?.cancel()
            historyJob = null
        }
        if (destination == PlannerDestination.History) {
            uiState = uiState.copy(history = HistoryState.Loading)
            observeHistory()
        }
    }

    /** A user navigation: [setDestination], ignored while an editor, the details page or a dialog is open. */
    private fun navigate(destination: PlannerDestination) {
        if (isRestoreActive()) return
        if (uiState.editor != null || uiState.detail != null || uiState.deleteConfirmation != null) return
        if (uiState.subtaskChoice != null) return
        setDestination(destination)
    }

    private fun observeInbox() {
        inboxJob?.cancel()
        inboxJob = viewModelScope.launch {
            try {
                tasks.observeInbox().collect { list ->
                    uiState = uiState.copy(inbox = TaskListState.Loaded(list), reminderNow = localNow())
                    releaseDeletedNoLongerShown()
                    refreshDetailFrom(list)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                uiState = uiState.copy(inbox = TaskListState.Failed)
            }
        }
    }

    /** Observes the review for the current [week]; each emission keeps only the selected tasks it still lists. */
    private fun observeReview(week: WeekStart) {
        reviewJob?.cancel()
        reviewJob = viewModelScope.launch {
            try {
                tasks.observeUnfinishedBefore(week).collect { list ->
                    val ids = list.mapTo(mutableSetOf()) { it.id }
                    uiState = uiState.copy(
                        review = TaskListState.Loaded(list),
                        reviewSelection = uiState.reviewSelection.intersect(ids),
                    )
                    releaseDeletedNoLongerShown()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                uiState = uiState.copy(review = TaskListState.Failed)
            }
        }
    }

    private fun observeHistory() {
        historyJob?.cancel()
        historyJob = viewModelScope.launch {
            try {
                tasks.observeCompleted().collect { list ->
                    completedTasks = list
                    uiState = uiState.copy(history = HistoryState.Loaded(historyEntries(list)))
                    releaseDeletedNoLongerShown()
                    refreshDetailFrom(list)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                uiState = uiState.copy(history = HistoryState.Failed)
            }
        }
    }

    /** [completed] with each completion time in the current time zone; the stored instant is never changed. */
    private fun historyEntries(completed: List<Task>): List<HistoryEntry> {
        val zone = timeZone()
        return completed.mapNotNull { task ->
            task.completedAt?.let { HistoryEntry(task, it.toLocalDateTime(zone)) }
        }
    }

    private inline fun updatePicker(change: (WeekPickerState) -> WeekPickerState) {
        val picker = uiState.weekPicker ?: return
        uiState = uiState.copy(weekPicker = change(picker))
    }

    private inline fun updateChooser(change: (WeekChooserState) -> WeekChooserState) {
        val chooser = uiState.weekChooser ?: return
        if (chooser.isMoving) return
        uiState = uiState.copy(weekChooser = change(chooser))
    }

    /**
     * Moves [ids] to [week] in one storage call; see [confirmMove]. "Moved N" counts only the tasks whose week changed:
     * [app.dayflow.task.TasksMoved.moved] also holds tasks that were already in [week], so each is compared with
     * the week the planner last showed for it (a task it did not show counts as changed). When every task is gone the
     * message says so; when tasks exist but none changed week, no message is shown. Either way the chooser closes and
     * the requested tasks leave the review's selection.
     */
    private fun move(ids: Set<TaskId>, week: WeekStart, deadlines: Map<TaskId, DeadlineChoice> = emptyMap()) {
        if (isMoveInFlight) return
        isMoveInFlight = true
        val weeksBefore = knownWeeks(ids)
        launchWrite {
            try {
                val moved = when (val result = writing { tasks.moveTasks(ids, week, deadlines) }) {
                    is TasksMoved -> result.moved
                    // Nothing was written: the conflict dialog shows over the chooser with storage's fresh conflicts,
                    // keeping the choices confirmed so far (a Retry without a chooser reopens one).
                    is DeadlineConflicts -> {
                        val chooser = uiState.weekChooser?.takeIf { it.taskIds == ids && it.week == week }
                            ?: WeekChooserState(ids, week)
                        uiState = uiState.copy(
                            weekChooser = chooser.copy(
                                isMoving = false,
                                isPickingDate = false,
                                deadlines = deadlines,
                                conflict = MoveConflict(result.conflicts, isBulk = ids.size > 1),
                            ),
                        )
                        return@launchWrite
                    }
                }
                val changed = moved.count { task ->
                    !weeksBefore.containsKey(task.id) || weeksBefore[task.id] != week
                }
                val message = when {
                    moved.isEmpty() -> PlannerMessage.MovedTasks(nextMessageId(), 0, week)
                    changed == 0 -> uiState.message
                    else -> PlannerMessage.MovedTasks(nextMessageId(), changed, week)
                }
                uiState = uiState.copy(
                    weekChooser = null,
                    reviewSelection = uiState.reviewSelection - ids,
                    message = message,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                uiState = uiState.copy(
                    weekChooser = null,
                    message = PlannerMessage.MoveFailed(nextMessageId(), ids, week, deadlines),
                )
            } finally {
                isMoveInFlight = false
            }
        }
    }

    /** The week (null for the Backlog) the planner's lists last showed for each of [ids] it shows. */
    private fun knownWeeks(ids: Set<TaskId>): Map<TaskId, WeekStart?> {
        val known = mutableMapOf<TaskId, WeekStart?>()
        val shown = uiState.review.loadedTasks + uiState.inbox.loadedTasks +
            (uiState.content as? WeekContent.Loaded)?.groups?.flatMap { it.tasks }.orEmpty()
        shown.filter { it.id in ids }.forEach { known[it.id] = it.weekStart }
        return known
    }

    /** [ReminderError.PAST] when [editor]'s reminder is new or changed and not after now; otherwise null. */
    private fun reminderPastError(editor: TaskEditorState): ReminderError? {
        val reminder = editor.fields.reminderAt ?: return null
        if (reminder == editor.initial.reminderAt) return null
        return if (reminder.resolveReminderInstant(timeZone()) <= clock.now()) ReminderError.PAST else null
    }

    /** Asks the platform for notification permission when it was never asked, at most once per ViewModel. */
    private fun requestNotificationsOnce() {
        if (notificationAccess != NotificationAccess.NotRequested || hasRequestedNotifications) return
        hasRequestedNotifications = true
        uiState = uiState.copy(notificationRequest = NotificationRequest(nextRequestId()))
    }

    /** Opens the editor on [task]'s stored values; see [startEditing] and [editFromDetail]. */
    private fun openEditorFor(task: Task, fromDetail: Boolean = false) {
        val passed = task.reminderAt?.let { it.resolveReminderInstant(timeZone()) <= clock.now() } ?: false
        openEditor(
            target = EditorTarget.Existing(task.id),
            fields = fieldsOf(taskBaseline(task, items = null).fields),
            occurrence = task.occurrence,
            isRecurring = task.isRecurring,
            task = task,
            initialReminderPassed = passed,
            fromDetail = fromDetail,
            baseline = taskBaseline(task, items = null),
        )
        // A checklist task's items load into the draft from the first emission; Save and subtask edits wait for it.
        if (task.contentMode == TaskContentMode.CHECKLIST) {
            updateEditor { it.copy(isChecklistLoaded = false) }
            observeChecklist(task.id)
        }
    }

    /**
     * Opens the editor for a choice about a sync conflict that needs an edit first, with the user's change filled in and
     * [hint] above the form. Its save closes the conflict in the same transaction; leaving the editor keeps the conflict.
     * [task] and [checklist] are the stored values the change was made ready for: the editor starts from them, so a later
     * change of theirs is noticed when it saves. Both are null for a new task. Ignored while another editor is open.
     */
    fun openConflictEditor(editor: ResolveOutcome.OpenEditor, task: Task?, checklist: TaskChecklist?, hint: String) {
        if (uiState.editor != null || isRestoreActive()) return
        val draft = editor.draft
        val fields = fieldsOf(taskBaseline(draft).fields).copy(
            title = draft.title,
            subtasks = draft.checklist,
            movedSubtasks = draft.movedItems,
        )
        if (editor.taskId == null) {
            openEditor(
                target = EditorTarget.New,
                fields = fields,
                initial = EditorFields("", fields.category, "", fields.week),
                moreExpanded = true,
                conversion = editor.source,
            )
        } else {
            if (task?.id?.value != editor.taskId) return
            val items = checklist?.items.orEmpty().sortedBy { it.position }
            val baseline = taskBaseline(task, items)
            openEditor(
                target = EditorTarget.Existing(task.id),
                fields = fields,
                initial = fieldsOf(baseline.fields).copy(
                    subtasks = items.map { ChecklistDraftItem(it.id, it.title, it.sourceListId, it.sourceItemId) },
                ),
                occurrence = task.occurrence,
                isRecurring = task.isRecurring,
                task = task,
                initialReminderPassed = task.reminderAt?.let { it.resolveReminderInstant(timeZone()) <= clock.now() } ?: false,
                moreExpanded = true,
                baseline = baseline,
            )
            // Only the stored ticks are still missing; the rows are the change's own.
            if (task.contentMode == TaskContentMode.CHECKLIST) {
                updateEditor { it.copy(isChecklistLoaded = false, subtasksFromDraft = true) }
                observeChecklist(task.id)
            }
        }
        conflictEdit = DraftConflict(editor.conflictId, hint)
    }

    /** Runs the open editor's [save], and closes the sync conflict [edit] with it if the result [isSaved]. */
    private suspend fun <R> closingConflict(edit: DraftConflict?, isSaved: (R) -> Boolean, save: suspend () -> R): R =
        if (edit == null || conflicts == null) save() else conflicts.closeWith(edit.id, isSaved, save)

    /**
     * The editor values of a task as [stored] when it opened; its subtasks load separately ([observeChecklist]). The
     * repeat end is the occurrence's end as seen from it (V2 B13), shown only while it repeats after itself.
     */
    private fun fieldsOf(stored: TaskBaselineFields): EditorFields {
        val end = stored.repeatEnd
        return EditorFields(
            title = stored.title,
            category = stored.categoryId,
            notes = stored.notes ?: "",
            week = stored.weekStart,
            dueDate = stored.dueDate,
            repeat = stored.repeat?.rule,
            reminderAt = stored.reminderAt,
            contentMode = stored.contentMode,
            weekdays = stored.repeat?.weekdays.orEmpty(),
            priority = stored.priority,
            plannedTime = stored.plannedTime,
            repeatEndKind = end.kind,
            repeatUntil = (end as? RepeatEnd.OnDate)?.date,
            repeatCountText = (end as? RepeatEnd.AfterCount)?.count?.toString() ?: "",
            goalId = stored.goalId,
        )
    }

    /**
     * Shows [task] where it lives, then opens its details page (a reminder tap, D-64): its week on the weekly planner, or
     * the Backlog; that tab is the page's origin. Any editor, details page, sheet or list dialog closes first. Over a goal form
     * with changes it opens in place ([hasGoalFormBehind]).
     */
    private fun showInDetail(task: Task) {
        uiState = uiState.withEditorClosed().withDetailClosed()
            .copy(deleteConfirmation = null, isCategoryChooserOpen = false, subtaskChoice = null)
        val week = task.weekStart
        if (hasGoalFormBehind && uiState.destination == PlannerDestination.Goals) {
            return openDetail(task)
        } else if (week == null) {
            setDestination(PlannerDestination.Inbox)
        } else {
            setDestination(PlannerDestination.Week)
            showWeek(week)
        }
        if (uiState.weekChooser?.isMoving == false) uiState = uiState.copy(weekChooser = null)
        openDetail(task)
    }

    /** Opens [task]'s details page over the current screen and observes its checklist; see [openTask]. */
    private fun openDetail(task: Task) {
        uiState = uiState.copy(
            detail = TaskDetailState(task.id, task),
            weekPicker = null,
            isCategoryChooserOpen = false,
            // A pending "{title} completed" is dropped, so it is not spoken again when the list reappears (N2).
            hiddenCompletion = null,
        )
        observeDetailChecklist(task.id)
    }

    /** Observes the details page's stored checklist (none for a Notes task); a failure offers Try again. */
    private fun observeDetailChecklist(id: TaskId) {
        detailChecklistJob?.cancel()
        detailChecklistJob = viewModelScope.launch {
            try {
                tasks.observeTaskChecklist(id).collect { checklist ->
                    updateDetailFor(id) { it.copy(checklist = checklist, checklistLoadFailed = false) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                updateDetailFor(id) { it.copy(checklistLoadFailed = true) }
            }
        }
    }

    /** Keeps the details page's task current with a list emission that contains it (completion, edits, moves). */
    private fun refreshDetailFrom(list: List<Task>) {
        val detail = uiState.detail ?: return
        val listed = list.firstOrNull { it.id == detail.taskId } ?: return
        if (listed != detail.task) uiState = uiState.copy(detail = detail.copy(task = listed, isMissing = false))
    }

    /** [change] applied to the details page only while it still shows [id]. */
    private inline fun updateDetailFor(id: TaskId, change: (TaskDetailState) -> TaskDetailState) {
        val detail = uiState.detail ?: return
        if (detail.taskId == id) uiState = uiState.copy(detail = change(detail))
    }

    private fun openDatePicker(purpose: DatePickerPurpose) {
        val editor = uiState.editor ?: return
        if (editor.isBusy) return
        uiState = uiState.copy(editor = editor.copy(datePicker = purpose))
    }

    private fun openEditor(
        target: EditorTarget,
        fields: EditorFields,
        occurrence: Occurrence? = null,
        isRecurring: Boolean = false,
        task: Task? = null,
        initialReminderPassed: Boolean = false,
        fromDetail: Boolean = false,
        requestsTitleFocus: Boolean = false,
        initial: EditorFields = fields,
        newTaskId: TaskId? = if (target == EditorTarget.New) TaskId.random() else null,
        moreExpanded: Boolean = false,
        isRestored: Boolean = false,
        removedSubtasks: List<RemovedSubtask> = emptyList(),
        conversion: ConversionSource? = null,
        baseline: TaskBaseline? = null,
    ) {
        checklistJob?.cancel()
        checklistJob = null
        conflictEdit = null
        // Opening any editor dismisses the visible snackbar (AC-104); the root also dismisses a Lists message.
        uiState = uiState.copy(
            isCategoryChooserOpen = false,
            weekPicker = null,
            message = null,
            hiddenCompletion = null, // Not spoken again when the list reappears (N2).
            editor = TaskEditorState(
                target = target,
                initial = initial,
                fields = fields,
                showValidation = false,
                isSaving = false,
                failure = null,
                isConfirmingDiscard = false,
                rejectedErrors = emptyList(),
                focusRequest = null,
                isConfirmingDelete = false,
                isDeleting = false,
                deleteFailed = false,
                occurrence = occurrence,
                isRecurring = isRecurring,
                task = task,
                initialReminderPassed = initialReminderPassed,
                newTaskId = newTaskId,
                moreExpanded = moreExpanded,
                fromDetail = fromDetail,
                requestsTitleFocus = requestsTitleFocus,
                isRestored = isRestored,
                removedSubtasks = removedSubtasks,
                conversion = conversion,
                baseline = baseline,
            ),
        )
        clearUnknownEditorCategory()
        scheduleDraftWrite()
    }

    /** The planned day of [shortcut], only while the editor shows it ([plannedDayShortcuts], V2 B8). */
    private fun setDueByShortcut(shortcut: DayShortcut) {
        val editor = uiState.editor ?: return
        if (shortcut !in plannedDayShortcuts(editor.fields.week, uiState.today)) return
        updateFields { it.copy(dueDate = shortcut.date(uiState.today)) }
    }

    /** The U-2 question for [editor]'s Save: the mode not being saved holds content; null when it holds none. */
    private fun contentRemovalPrompt(editor: TaskEditorState): ContentRemovalPrompt? {
        val fields = editor.fields
        return when (fields.contentMode) {
            TaskContentMode.CHECKLIST -> ContentRemovalPrompt.Notes.takeIf { fields.notes.isNotBlank() }
            TaskContentMode.NOTES -> fields.savedSubtasks.takeIf { it.isNotEmpty() }?.let { items ->
                ContentRemovalPrompt.Checklist(items.count { editor.isItemChecked(it.id) }, items.size)
            }
        }
    }

    /**
     * Observes [id]'s stored checklist while its editor is open. The first emission becomes the draft's rows (and the
     * initial values, so loading is not an unsaved change), with the stored ids, order and ticks, except in an editor
     * restored from a draft that held its own rows ([TaskEditorState.subtasksFromDraft]), which keeps them. A draft
     * restored with its checklist unknown takes the stored rows here, over its restored title, notes and other fields.
     * Later emissions only refresh the ticks. The first load schedules a draft write, which is then complete (no pending
     * checklist). A failure lets the section offer Try again, with Save waiting and the rows still unknown, so a draft
     * without the stored items can never delete them.
     */
    private fun observeChecklist(id: TaskId) {
        checklistJob?.cancel()
        val target = EditorTarget.Existing(id)
        checklistJob = viewModelScope.launch {
            try {
                tasks.observeTaskChecklist(id).collect { checklist ->
                    var firstLoad = false
                    updateEditorFor(target) { editor ->
                        val stored = editor.namedAsHere(checklist, tasks::findMovedSubtask)
                        if (editor.isChecklistLoaded) {
                            editor.copy(storedChecklist = stored)
                        } else {
                            firstLoad = true
                            val drafts = checklist?.items.orEmpty().map {
                                ChecklistDraftItem(it.id, it.title, it.sourceListId, it.sourceItemId)
                            }
                            // Subtasks a restored baseline already knows stay as the editor first saw them; a change made
                            // since is another writer's. A task that is gone has no checklist: its subtasks stay unknown.
                            val known = editor.baseline?.items != null
                            val loaded = checklist?.items?.map { BaselineItem(it.id, it.title) }
                            // Removed rows stay removed: the draft rows exclude them and later emissions never touch the
                            // rows or the removal list.
                            editor.copy(
                                storedChecklist = stored,
                                isChecklistLoaded = true,
                                baseline = if (known) editor.baseline else editor.baseline?.copy(items = loaded),
                                initial = if (known) editor.initial else editor.initial.copy(subtasks = drafts),
                                fields = if (editor.subtasksFromDraft) editor.fields else editor.fields.copy(subtasks = drafts),
                            )
                        }
                    }
                    // The first load writes a complete draft over a pending one (see draftOf). Later updates only
                    // refresh ticks, which the draft does not hold: rescheduling would cancel a pending write or stop
                    // flush and delay it by another debounce (R4).
                    if (firstLoad) scheduleDraftWrite()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                updateEditorFor(target) { it.copy(checklistLoadFailed = true) }
            }
        }
    }

    /** Observes the Checklist templates for a new task's template sheet; a failure offers none. */
    private fun observeChecklistTemplates() {
        viewModelScope.launch {
            try {
                tasks.observeChecklistTemplates().collect { uiState = uiState.copy(checklistTemplates = it) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                uiState = uiState.copy(checklistTemplates = emptyList())
            }
        }
    }

    /**
     * Keeps [WeeklyPlannerUiState.goalChoices] current; a failure leaves the choices empty (the editor shows None). A
     * second call (after a backup restore, [adoptEpoch]) replaces the earlier observation.
     */
    private fun observeGoalChoices() {
        val source = goals ?: return
        goalChoicesJob?.cancel()
        goalChoicesJob = viewModelScope.launch {
            try {
                source.observeGoals().collect { list ->
                    goalChoicesLoaded = true
                    uiState = uiState.copy(goalChoices = list.map { GoalChoice(it.goal.id, it.goal.name) })
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                goalChoicesLoaded = false
                uiState = uiState.copy(goalChoices = emptyList())
            }
        }
    }

    /**
     * [this] draft with no goal when its goal is known to be gone: the stored goals have loaded and do not include it (a
     * goal deleted while the editor or its stored draft referred to it; the row shows "None", V2 section 4). While the
     * goals are not loaded, or failed to load, the goal is sent as chosen; the repository stores none for a missing goal.
     */
    private fun TaskDraft.withKnownGoal(): TaskDraft {
        val goal = goalId ?: return this
        return if (goalChoicesLoaded && uiState.goalChoices.none { it.id == goal }) copy(goalId = null) else this
    }

    /** Resolves the open conflict with [choices] (added to those confirmed before) and moves again. */
    private fun resolveConflicts(choices: Map<TaskId, DeadlineChoice>) {
        val chooser = uiState.weekChooser ?: return
        if (chooser.conflict == null || chooser.isMoving || isMoveInFlight) return
        val deadlines = chooser.deadlines + choices
        uiState = uiState.copy(weekChooser = chooser.copy(isMoving = true, isPickingDate = false, deadlines = deadlines))
        move(chooser.taskIds, chooser.week, deadlines)
    }

    /** [change] applied to the editor only while it is still open on [target]. */
    private inline fun updateEditorFor(target: EditorTarget, change: (TaskEditorState) -> TaskEditorState) {
        val editor = uiState.editor ?: return
        if (editor.target == target) uiState = uiState.copy(editor = change(editor))
    }

    /** [template] with every item selected, as the template sheet shows a newly chosen template. */
    private fun allItemsOf(template: ChecklistTemplate) =
        TemplatePickerState(template.listId, template.items.mapTo(mutableSetOf()) { it.id })

    private inline fun updateTemplatePicker(change: (TemplatePickerState) -> TemplatePickerState) {
        val editor = uiState.editor ?: return
        val picker = editor.templatePicker ?: return
        if (editor.isBusy) return
        uiState = uiState.copy(editor = editor.copy(templatePicker = change(picker)))
    }

    private inline fun updateEditor(change: (TaskEditorState) -> TaskEditorState) {
        val editor = uiState.editor ?: return
        uiState = uiState.copy(editor = change(editor))
    }

    /**
     * Field edits are ignored while saving or deleting and never clear a failure, so the retry banner stays until Save.
     * A reminder error clears once it no longer applies: any reminder change clears it (callers set a new one), and a
     * window error also clears when the due date, week or repeat changes. Every change schedules the draft write.
     */
    private inline fun updateFields(change: (EditorFields) -> EditorFields) {
        val editor = uiState.editor ?: return
        if (editor.isBusy) return
        val old = editor.fields
        val new = change(old)
        if (new == old) return
        val windowInputsChanged = new.dueDate != old.dueDate || new.week != old.week ||
            new.repeat != old.repeat || new.weekdays != old.weekdays
        val error = when {
            editor.reminderError == null -> null
            new.reminderAt != old.reminderAt -> null
            editor.reminderError != ReminderError.PAST && windowInputsChanged -> null
            else -> editor.reminderError
        }
        uiState = uiState.copy(editor = editor.copy(fields = new, reminderError = error))
        scheduleDraftWrite()
    }

    /**
     * Closes the editor after storage confirmed [saved] (F-8). Into the viewed week on the weekly planner: expands its
     * category and reveals it. Into another week (or any week from the Backlog, review or history): offers "Saved to…"
     * with Show only for a new task or when the editor changed the week ([weekChanged]). Into the Backlog from anywhere
     * but the Backlog, under the same condition: offers "Saved to Backlog." with Show (AC-35). Otherwise (for example an edit
     * opened from the due overview) it closes quietly and leaves the viewed week alone. An editor opened from the
     * details page ([fromDetail]) returns to it showing [saved], with "Saved to…" only when the week changed. A saved
     * task that repeats then prepares occurrences (F-3).
     */
    private fun onSaved(saved: Task, weekChanged: Boolean, fromDetail: Boolean) {
        if (fromDetail && uiState.detail != null) {
            // Back to the updated details page (AC-TF15, AC-TF15a); a moved week is offered with Show.
            val week = saved.weekStart
            val message = when {
                !weekChanged -> uiState.message
                week == null -> PlannerMessage.SavedToInbox(nextMessageId(), saved.id)
                else -> PlannerMessage.SavedToWeek(nextMessageId(), week, saved.id, saved.categoryId)
            }
            val detail = checkNotNull(uiState.detail)
            uiState = uiState.withEditorClosed().copy(
                detail = detail.copy(taskId = saved.id, task = saved, isMissing = false),
                message = message,
            )
            if (detail.taskId != saved.id) observeDetailChecklist(saved.id)
            if (saved.isRecurring) prepare()
            return
        }
        val week = saved.weekStart
        val onWeek = uiState.destination == PlannerDestination.Week
        when {
            // A goal's "Create task": back to the goal, which lists it (D-228).
            uiState.destination == PlannerDestination.Goals && uiState.editor?.target == EditorTarget.New ->
                uiState = uiState.withEditorClosed().copy(message = PlannerMessage.TaskCreated(nextMessageId()))
            week == null ->
                if (weekChanged && uiState.destination != PlannerDestination.Inbox) {
                    val message = PlannerMessage.SavedToInbox(nextMessageId(), saved.id)
                    uiState = uiState.withEditorClosed().copy(message = message)
                } else {
                    uiState = uiState.withEditorClosed()
                }
            // AC-CS42: a save never changes expansion. Into a collapsed category it stays collapsed and offers
            // "Saved to {category}" with Show; into an expanded one it reveals as before, writing nothing.
            onWeek && week == uiState.selectedWeek && saved.categoryId in uiState.collapsedCategories -> {
                val message = PlannerMessage.SavedToCategory(
                    nextMessageId(), week, saved.id, saved.categoryId, uiState.categories.categoryName(saved.categoryId),
                )
                uiState = uiState.withEditorClosed().copy(message = message)
            }
            onWeek && week == uiState.selectedWeek -> {
                uiState = uiState.withEditorClosed()
                expandAndReveal(week, saved.categoryId, saved.id)
            }
            weekChanged -> {
                val message = PlannerMessage.SavedToWeek(nextMessageId(), week, saved.id, saved.categoryId)
                uiState = uiState.withEditorClosed().copy(message = message)
            }
            else -> uiState = uiState.withEditorClosed()
        }
        if (saved.isRecurring) prepare()
    }

    /**
     * Asks the list to reveal [taskId]; the reveal waits until a repository emission contains the task. A collapsed
     * [category] is expanded first, as an explicit, stored choice (a Show action, AC-CS42); an expanded one writes
     * nothing. [week] is the week the task is in (already selected by the caller).
     */
    @Suppress("UNUSED_PARAMETER")
    private fun expandAndReveal(week: WeekStart, category: CategoryId, taskId: TaskId) {
        if (category in uiState.collapsedCategories) setCategoryCollapsed(category, collapsed = false)
        uiState = uiState.copy(pendingReveal = RevealRequest(nextRequestId(), taskId))
    }

    /**
     * Collapses or expands [category] on every week: shown at once, then stored ([PlannerPreferences]). A failed write
     * reverts to the stored state and posts "Couldn't save this setting."
     */
    private fun setCategoryCollapsed(category: CategoryId, collapsed: Boolean) {
        pendingCollapse = pendingCollapse + (category to collapsed)
        publishCollapsed()
        launchWrite {
            val failed = try {
                writing { preferences.setCategoryCollapsed(category, collapsed) }
                storedCollapsed = if (collapsed) storedCollapsed + category else storedCollapsed - category
                false
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                true
            }
            if (pendingCollapse[category] == collapsed) pendingCollapse = pendingCollapse - category
            publishCollapsed()
            if (failed) uiState = uiState.copy(message = PlannerMessage.SettingNotSaved(nextMessageId()))
        }
    }

    /** Publishes the stored collapsed set with the pending changes applied over it. */
    private fun publishCollapsed() {
        var shown = storedCollapsed
        pendingCollapse.forEach { (id, collapsed) -> shown = if (collapsed) shown + id else shown - id }
        if (shown != uiState.collapsedCategories) uiState = uiState.copy(collapsedCategories = shown)
    }

    /**
     * Observes the stored Show completed choice and collapsed categories for the ViewModel's lifetime (V2 section 3).
     * A failed read keeps the defaults (shown, all expanded); the next start reads again.
     */
    private fun observePreferences() {
        viewModelScope.launch {
            try {
                preferences.observeShowCompleted().collect { stored ->
                    storedShowCompleted = stored
                    val shown = pendingShowCompleted ?: stored
                    if (shown != uiState.showCompleted) uiState = uiState.copy(showCompleted = shown)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Kept: the defaults stay.
            }
        }
        viewModelScope.launch {
            try {
                preferences.observeCollapsedCategories().collect { stored ->
                    storedCollapsed = stored
                    publishCollapsed()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Kept: everything stays expanded.
            }
        }
    }

    /**
     * AC-CS14: an editor whose category is not in the (loaded) catalog shows no category and "This category no longer
     * exists. Choose another." The initial value is cleared too when it is the same id, so the clearing alone is not
     * an unsaved change; a restored draft keeps everything else.
     */
    private fun clearUnknownEditorCategory() {
        val editor = uiState.editor ?: return
        val id = editor.fields.category ?: return
        val catalog = uiState.categories
        if (catalog.isEmpty() || catalog.categoryOf(id) != null) return
        uiState = uiState.copy(
            editor = editor.copy(
                fields = editor.fields.copy(category = null),
                initial = if (editor.initial.category == id) editor.initial.copy(category = null) else editor.initial,
                // The category was deleted, not chosen by another writer: the user's next choice conflicts with nothing.
                baseline = editor.baseline?.let {
                    if (it.fields.categoryId == id) it.copy(fields = it.fields.copy(categoryId = null)) else it
                },
                showValidation = true,
                rejectedErrors = listOf(TaskInputError.CategoryUnknown(id)),
                clearedCategory = id,
            ),
        )
    }

    private fun onRejected(errors: List<TaskInputError>) {
        updateEditor {
            val focus = focusRequestFor(errors)
            it.copy(
                isSaving = false,
                showValidation = true,
                rejectedErrors = errors,
                focusRequest = focus,
                moreExpanded = it.moreExpanded || errors.any { e -> e.field.isInMore },
            )
        }
        scheduleDraftWrite() // The save cancelled the pending write; the kept draft needs it.
    }

    private fun onSaveFailed(failure: SaveFailure) {
        updateEditor { it.copy(isSaving = false, failure = failure) }
        scheduleDraftWrite() // As in [onRejected].
    }

    /** Targets the first field with an error, in [TaskInputField] order (AC-TF17); null when there is none. */
    private fun focusRequestFor(errors: List<TaskInputError>): FieldFocusRequest? =
        errors.minByOrNull { it.field.ordinal }?.let { FieldFocusRequest(nextRequestId(), it.field) }

    private fun nextMessageId(): Long = ++lastMessageId

    private fun nextRequestId(): Long = ++lastRequestId

    /**
     * This state with the editor closed, on every close path (save, discard, Back, delete and a reminder's task); its
     * week picker closes with it. The details page it was opened from, if any, shows again.
     */
    private fun WeeklyPlannerUiState.withEditorClosed(): WeeklyPlannerUiState {
        checklistJob?.cancel()
        checklistJob = null
        conflictEdit = null
        return copy(editor = null, weekPicker = weekPicker?.takeUnless { it.purpose == WeekPickerPurpose.Editor })
    }

    /**
     * This state with the details page closed. A [PlannerMessage.ChecklistTickFailed] or
     * [PlannerMessage.SubtaskActionFailed] closes with it: its Retry acts on the page and would do nothing. The page's
     * subtask Undo goes with it (AC-TA16).
     */
    private fun WeeklyPlannerUiState.withDetailClosed(): WeeklyPlannerUiState {
        detailChecklistJob?.cancel()
        detailChecklistJob = null
        return copy(
            detail = null,
            message = message.takeUnless { it is PlannerMessage.ChecklistTickFailed || it is PlannerMessage.SubtaskActionFailed },
        )
    }

    // Recoverable editor draft (plan revision 003 section D)

    /** Restarts the debounced draft write: the open editor is written [DRAFT_DEBOUNCE] after its last change. */
    private fun scheduleDraftWrite() {
        if (uiState.editor == null) return
        draftJob?.cancel()
        draftJob = launchWrite {
            delay(DRAFT_DEBOUNCE)
            writeDraft()
        }
    }

    /**
     * Writes the open editor as the stored draft unless the same content was written last. Waits for the last clear, so
     * a clear never overtakes it. A failure is only answered, not shown; the next change or stop writes again.
     */
    private suspend fun writeDraft(): DraftFlush {
        clearJob?.join()
        val editor = uiState.editor ?: return DraftFlush.NOTHING
        if (editor.isDeleting) return DraftFlush.NOTHING // Its task's delete clears the draft; a failure writes it again.
        val draft = draftOf(editor) ?: return if (editor.holdsUserInput) DraftFlush.FAILED else DraftFlush.NOTHING
        val content = draft.copy(updatedAt = Instant.fromEpochMilliseconds(0))
        if (content == lastWrittenDraft) return DraftFlush.UNCHANGED
        return try {
            writing { drafts.save(draft) }
            lastWrittenDraft = content
            DraftFlush.STORED
        } catch (e: DataSupersededException) {
            isDraftRefused = true
            throw e
        } catch (e: CancellationException) {
            throw e
        } catch (e: WriteInterruptedException) {
            // Two resets in a row; nobody has to type again for the draft to be written.
            scheduleDraftWrite()
            DraftFlush.SUPERSEDED
        } catch (e: Exception) {
            if (editor.holdsUserInput) DraftFlush.FAILED else DraftFlush.NOTHING
        }
    }

    /**
     * Clears the stored draft after the pending write has been cancelled and joined, so no write lands after the clear
     * (section D, point 2). The editor has already closed in the UI.
     */
    private fun clearStoredDraft() {
        val pending = draftJob
        draftJob = null
        lastWrittenDraft = null
        clearJob = launchWrite {
            pending?.cancelAndJoin()
            try {
                writing { drafts.clear() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Ignored: a stale draft is dropped on restore when its task is gone, or replaced by the next one.
            }
        }
    }

    /**
     * Removes a stale stored draft at start-up while no editor is open. Unlike [clearStoredDraft] it cancels no pending
     * write and keeps [lastWrittenDraft]; an editor opened afterwards waits for it ([writeDraft] joins [clearJob]). The
     * clear carries [readEpoch], the epoch of the read that found the draft stale, not the current one: if a restore
     * committed since, the stored draft is the restored one and the clear writes nothing
     * ([app.dayflow.data.DataSupersededException]).
     */
    private fun dropStaleDraft(readEpoch: Long) {
        clearJob = viewModelScope.launchWrite(restore?.dataEpoch, readEpoch) {
            try {
                drafts.clear()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Ignored: the next start drops it again.
            }
        }
    }

    /**
     * The open [editor] as a draft with its return context; null while no category is known for it. While a stored task's checklist is
     * loading or failed to load ([TaskEditorState.isChecklistUnknown]), the draft keeps every other field and marks its
     * checklist pending with no items (F001 FU2): the rows are unknown, never empty, so a restore takes them from the
     * stored checklist and a Save cannot delete them. The first successful load writes a complete draft. A pending draft
     * stores no removed subtasks (none can be removed before the load).
     */
    private fun draftOf(editor: TaskEditorState): EditorDraft? {
        val checklistPending = editor.isChecklistUnknown
        val fields = editor.fields
        val origin = returnFor(uiState.destination)
        return EditorDraft(
            targetTaskId = (editor.target as? EditorTarget.Existing)?.id,
            newTaskId = editor.newTaskId,
            editorReturn = if (editor.fromDetail) EditorReturn.DETAIL else origin,
            detailReturn = if (editor.fromDetail) origin else null,
            listId = openListId.takeIf { uiState.destination == PlannerDestination.Lists },
            tab = when (uiState.tab) {
                PlannerTab.Week -> EditorDraftTab.WEEK
                PlannerTab.Inbox -> EditorDraftTab.INBOX
                PlannerTab.Profile -> EditorDraftTab.PROFILE
            },
            viewedWeek = uiState.selectedWeek,
            title = fields.title,
            category = fields.category ?: editor.initial.category ?: editor.clearedCategory ?: return null,
            notes = fields.notes,
            contentMode = fields.contentMode,
            weekStart = fields.week,
            dueDate = fields.dueDate,
            repeatRule = fields.repeat,
            weekdays = fields.weekdays,
            reminderAt = fields.reminderAt,
            moreExpanded = editor.moreExpanded,
            // V2: always non-null, so a null priority or end kind only ever means a v9 draft (B17).
            priority = fields.priority,
            plannedTime = fields.plannedTime.takeIf { fields.dueDate != null },
            repeatEndKind = if (fields.repeat == null) RepeatEndKind.NEVER else fields.repeatEndKind,
            repeatUntil = fields.repeatUntil,
            repeatCount = fields.repeatCount,
            initialCategory = editor.initial.category ?: fields.category ?: editor.clearedCategory ?: return null,
            initialWeekStart = editor.initial.week,
            updatedAt = clock.now(),
            items = if (checklistPending) emptyList() else fields.subtasks,
            checklistPending = checklistPending,
            removedItems = if (checklistPending) emptyList() else editor.removedSubtasks,
            conversion = editor.conversion,
            goalId = fields.goalId,
            baseline = editor.baseline,
            movedItems = if (checklistPending) emptyList() else fields.movedSubtasks,
            repeatAnswer = editor.repeatAnswer,
            conflict = conflictEdit,
        )
    }

    /** The draft return value of the screen [destination] (Lists with an open list is its detail). */
    private fun returnFor(destination: PlannerDestination): EditorReturn = when (destination) {
        PlannerDestination.Week -> EditorReturn.WEEK
        PlannerDestination.Inbox -> EditorReturn.INBOX
        PlannerDestination.Profile -> EditorReturn.PROFILE
        PlannerDestination.Review -> EditorReturn.REVIEW
        PlannerDestination.History -> EditorReturn.HISTORY
        PlannerDestination.Lists -> if (openListId != null) EditorReturn.LIST_DETAIL else EditorReturn.LISTS
        // Search opens from Weekly or the Backlog; a restored draft returns there, not to Search (agent default).
        PlannerDestination.Search -> if (uiState.listTab == PlannerTab.Inbox) EditorReturn.INBOX else EditorReturn.WEEK
        PlannerDestination.Categories -> EditorReturn.PROFILE
        PlannerDestination.Goals -> EditorReturn.GOALS
        // No stored id of its own (minor 3): a draft can never be written on the Backup screen anyway.
        PlannerDestination.Backup -> EditorReturn.PROFILE
    }

    /**
     * Restores the stored draft at start-up (section D, point 4), then completes [draftReady]. A draft whose edited task
     * is gone is offered as a new task ([applyGoneDraft]; the app's own delete clears its draft with the task, C-10). One
     * whose new task already exists (Save stored it but the process died before the clear) is dropped; a
     * conversion draft too, so a conversion that committed is never saved twice (AC-TA26). A failed read leaves it stored
     * for the next start. Nothing is restored or dropped while an editor the user opened meanwhile is open; that editor
     * writes its own draft.
     */
    private fun restoreDraft() {
        val ready = draftReady
        val read = startDraftRead()
        viewModelScope.launch {
            // A planner created while a restore runs waits for it; while its result shows, the acknowledgement loads
            // the draft ([onRestoreFinished]).
            if (restore != null && restore.awaitNotRestoring() is RestoreState.Finished) {
                startupDraftDeferred = true
                endDraftRead(read, ready, complete = false)
                return@launch
            }
            try {
                loadStoredDraft()
            } finally {
                // Unless Done's reload superseded it; that reload completes [ready] then.
                endDraftRead(read, ready)
            }
        }
    }

    /**
     * [restoreDraft]'s work, also run after a backup restore ([onRestoreFinished]). The read belongs to the data epoch it
     * started under (F001-1): after each suspension it is abandoned when a restore committed meanwhile (the planner's or
     * the storage's epoch moved), so a draft or task read from the replaced data is never applied and never drops the
     * restored draft; Done reloads the restored draft ([onRestoreFinished]). When it is ready to act while a restore
     * runs or its result shows, it acts on nothing and is deferred to the acknowledgement ([startupDraftDeferred]), or to the
     * end of a restore without a result ([loadDeferredDraft]), which loads again from the data then current. A reset or
     * repair of the same account keeps the stored draft, and no acknowledgement follows it, so the read starts again here.
     */
    private suspend fun loadStoredDraft() {
        while (true) {
            val readEpoch = viewEpoch
            if (loadStoredDraft(readEpoch)) return
            val epochs = restore?.dataEpoch ?: return
            if (epochs.keepsDataSince(readEpoch)) adoptedEpoch.first { it >= epochs.value }
            // Asked again: other data can have come in while this waited.
            if (!epochs.keepsDataSince(readEpoch)) return
        }
    }

    /** One read of the stored draft under [readEpoch]. False when the data was replaced meanwhile; nothing was done then. */
    private suspend fun loadStoredDraft(readEpoch: Long): Boolean {
        val superseded = { restore != null && (viewEpoch != readEpoch || restore.dataEpoch.value != readEpoch) }
        try {
            val draft = drafts.load() ?: return true
            if (superseded()) return false
            val target = draft.targetTaskId
            val newId = draft.newTaskId
            val task = if (target != null) tasks.getTask(target) else null
            if (superseded()) return false
            val alreadySaved = target == null && (newId == null || tasks.getTask(newId) != null)
            if (superseded()) return false
            // A conversion returns to its parent's details page while the parent exists (AC-TA29).
            val parent = draft.conversion?.takeUnless { alreadySaved }?.let { tasks.getTask(it.parentTaskId) }
            if (superseded()) return false
            if (isRestoreActive()) {
                // Neither applied over the Backup screen nor dropped mid-restore: the acknowledgement loads again.
                startupDraftDeferred = true
                return true
            }
            // No suspension from the checks above to the side effects below.
            when {
                // An editor opened meanwhile writes its own draft over this one: leave its pending write alone (m4).
                uiState.editor != null -> Unit
                alreadySaved -> dropStaleDraft(readEpoch)
                target != null && task == null -> applyGoneDraft(draft, target)
                else -> applyDraft(draft, task, parent)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Unreadable now: kept for the next start.
        }
        return true
    }

    /**
     * Reopens [draft]'s editor with its return context: the viewed week and tab, then the screen it returns to (a list's
     * detail asks Lists to open the list, which shows its overview when the list is gone; unknown values are Weekly),
     * the details page when the editor came from it, then the editor. An edit takes its initial values from [task] and
     * opens with no focus; a new task takes the draft's baseline and focuses Title (AC-TF14a). An edit whose draft
     * marked its checklist pending ([EditorDraft.checklistPending]) restores its fields at once and its subtask rows
     * from the stored checklist when that loads ([observeChecklist]). The draft's removed subtasks come back, so Undo still
     * restores them; a restored stored item's tick is read from the stored checklist, so it comes back checked only while
     * that item still exists. A conversion draft reopens its [parent]'s details page under the editor when the parent
     * still exists and the editor came from it; otherwise the details origin shows (D-66). Its conversion is restored,
     * so Save converts. A sync conflict the editor was opened for comes back with its hint, so Save still closes it; one
     * that was closed meanwhile does not stop the save ([ConflictResolver.closeWith]).
     */
    private fun applyDraft(draft: EditorDraft, task: Task?, parent: Task? = null) {
        showDraftOrigin(draft)
        val fromDetail = draft.editorReturn == EditorReturn.DETAIL && task != null
        val fields = draftFields(draft, task)
        if (task == null) {
            val toParent = draft.editorReturn == EditorReturn.DETAIL && parent != null
            if (toParent) openDetail(checkNotNull(parent))
            openEditor(
                target = EditorTarget.New,
                fields = fields,
                initial = EditorFields("", draft.initialCategory.chosenOrNull(), "", draft.initialWeekStart),
                newTaskId = draft.newTaskId,
                moreExpanded = draft.moreExpanded,
                fromDetail = toParent,
                requestsTitleFocus = true,
                isRestored = true,
                removedSubtasks = draft.removedItems,
                conversion = draft.conversion,
            )
            if (draft.category == NO_CATEGORY) updateEditor { it.copy(clearedCategory = NO_CATEGORY) }
            conflictEdit = draft.conflict
            return
        }
        if (fromDetail) openDetail(task)
        // A draft from before baselines were kept starts from the task as it is now.
        val baseline = draft.baseline ?: taskBaseline(task, items = null)
        val opened = task.withFieldsOf(baseline.fields)
        val passed = opened.reminderAt?.let { it.resolveReminderInstant(timeZone()) <= clock.now() } ?: false
        openEditor(
            target = EditorTarget.Existing(task.id),
            fields = fields,
            initial = initialFields(baseline, draft),
            occurrence = task.occurrence,
            isRecurring = task.isRecurring,
            task = opened,
            initialReminderPassed = passed,
            fromDetail = fromDetail,
            moreExpanded = draft.moreExpanded,
            isRestored = true,
            removedSubtasks = draft.removedItems,
            baseline = baseline,
        )
        conflictEdit = draft.conflict
        updateEditor { it.copy(repeatAnswer = draft.repeatAnswer) }
        // A draft written while the checklist was unknown has no rows of its own: they come from the stored checklist
        // when it loads, and stay unknown (not empty) until then (F001 FU2). A draft that held rows keeps them.
        if (task.contentMode == TaskContentMode.CHECKLIST || draft.checklistPending) {
            updateEditor { it.copy(isChecklistLoaded = false, subtasksFromDraft = !draft.checklistPending) }
            observeChecklist(task.id)
        }
    }

    /**
     * Reopens the [draft] of task [id], which another writer deleted: the kept draft with "Save as a new task", "Discard"
     * and "Keep editing". Subtasks that never loaded are lost with the task.
     */
    private fun applyGoneDraft(draft: EditorDraft, id: TaskId) {
        showDraftOrigin(draft)
        val fields = draftFields(draft, task = null)
        openEditor(
            target = EditorTarget.Existing(id),
            fields = fields,
            initial = draft.baseline?.let { initialFields(it, draft) } ?: fields,
            moreExpanded = draft.moreExpanded,
            isRestored = true,
            removedSubtasks = draft.removedItems,
            baseline = draft.baseline,
        )
        conflictEdit = draft.conflict
        updateEditor {
            it.copy(
                failure = SaveFailure.TASK_MISSING,
                showsDeletedPrompt = true,
                subtasksFromDraft = true,
                repeatAnswer = draft.repeatAnswer,
            )
        }
    }

    /** The values the editor opened with: [baseline]'s, its subtasks with the sources the draft's rows still know. */
    private fun initialFields(baseline: TaskBaseline, draft: EditorDraft): EditorFields {
        val rows = (draft.items + draft.removedItems.map { it.item }).associateBy { it.id }
        val items = baseline.items.orEmpty().map { rows[it.id]?.copy(title = it.title) ?: ChecklistDraftItem(it.id, it.title) }
        return fieldsOf(baseline.fields).copy(subtasks = items)
    }

    /** Shows the screen [draft]'s editor was opened from. */
    private fun showDraftOrigin(draft: EditorDraft) {
        showWeek(draft.viewedWeek)
        val tabDestination = when (draft.tab) {
            EditorDraftTab.WEEK -> PlannerDestination.Week
            EditorDraftTab.INBOX -> PlannerDestination.Inbox
            EditorDraftTab.PROFILE -> PlannerDestination.Profile
        }
        // The tab first, so Back from the review, the history or Lists keeps its usual order.
        setDestination(tabDestination)
        val origin = if (draft.editorReturn == EditorReturn.DETAIL) draft.detailReturn else draft.editorReturn
        val destination = when (origin) {
            EditorReturn.WEEK -> PlannerDestination.Week
            EditorReturn.INBOX -> PlannerDestination.Inbox
            EditorReturn.PROFILE -> PlannerDestination.Profile
            EditorReturn.REVIEW -> PlannerDestination.Review
            EditorReturn.HISTORY -> PlannerDestination.History
            EditorReturn.LISTS, EditorReturn.LIST_DETAIL -> PlannerDestination.Lists
            EditorReturn.GOALS -> PlannerDestination.Goals
            EditorReturn.DETAIL, null -> tabDestination
        }
        setDestination(destination)
        if (origin == EditorReturn.GOALS) goalToOpen = draft.goalId
        val listId = draft.listId
        if (origin == EditorReturn.LIST_DETAIL && listId != null) {
            uiState = uiState.copy(listOpenRequest = ListOpenRequest(nextRequestId(), listId))
        }
    }

    private fun draftFields(draft: EditorDraft, task: Task?): EditorFields =
        EditorFields(
            title = draft.title,
            category = draft.category.chosenOrNull(),
            notes = draft.notes,
            week = draft.weekStart,
            dueDate = draft.dueDate,
            repeat = draft.repeatRule,
            reminderAt = draft.reminderAt,
            contentMode = draft.contentMode,
            subtasks = draft.items,
            weekdays = draft.weekdays,
            goalId = draft.goalId,
            movedSubtasks = draft.movedItems,
        ).withV2From(draft, task)
}

/**
 * [this] restored draft's fields with the V2 values of [draft] (B17). A v10 draft carries them all. A v9 draft (null
 * priority and end kind) inherits them so an unchanged legacy edit is no change: the stored [task]'s priority, or Medium
 * for a new task; its time; and its occurrence's end, or Never. The draft's own until date and count are kept beside an
 * inherited end only when the draft has them.
 */
internal fun EditorFields.withV2From(draft: EditorDraft, task: Task?): EditorFields {
    // Every v10 write stores a priority and an end kind, so either being null marks a v9 draft.
    val legacy = draft.priority == null || draft.repeatEndKind == null
    val storedEnd = task?.let(::initialRepeatEnd) ?: RepeatEnd.Never
    return copy(
        priority = draft.priority ?: task?.priority ?: TaskPriority.MEDIUM,
        plannedTime = (if (legacy) draft.plannedTime ?: task?.plannedTime else draft.plannedTime)
            .takeIf { dueDate != null },
        repeatEndKind = draft.repeatEndKind ?: storedEnd.kind,
        repeatUntil = draft.repeatUntil ?: (storedEnd as? RepeatEnd.OnDate)?.date?.takeIf { legacy },
        repeatCountText = (draft.repeatCount ?: (storedEnd as? RepeatEnd.AfterCount)?.count?.takeIf { legacy }?.toLong())
            ?.toString()
            ?: "",
    )
}

/** [this] editor as if it had opened without subtask [id], which then counts as added here. */
private fun TaskEditorState.withoutBaselineItem(id: ChecklistItemId): TaskEditorState = copy(
    baseline = baseline?.let { known -> known.copy(items = known.items?.filterNot { it.id == id }) },
    initial = initial.copy(subtasks = initial.subtasks.filterNot { it.id == id }),
)

/** [this] with the values its editor opened with, so the local checks judge the user's own changes; the series is current. */
private fun Task.withFieldsOf(baseline: TaskBaselineFields): Task = copy(
    title = baseline.title,
    categoryId = baseline.categoryId ?: categoryId,
    priority = baseline.priority,
    goalId = baseline.goalId,
    weekStart = baseline.weekStart,
    dueDate = baseline.dueDate,
    plannedTime = baseline.plannedTime,
    reminderAt = baseline.reminderAt,
    contentMode = baseline.contentMode,
    notes = baseline.notes,
)

/** How long the editor waits after its last change before writing its draft (section D, point 1). */
internal val DRAFT_DEBOUNCE = 400.milliseconds

/** Whether [this] field's control is inside the editor's More section, which a failed save opens first (AC-TF17). */
private val TaskInputField.isInMore: Boolean
    get() = this == TaskInputField.WEEK || this == TaskInputField.WEEKDAYS || this == TaskInputField.DUE_DATE ||
        this == TaskInputField.TIME || this == TaskInputField.REPEAT_END || this == TaskInputField.REMINDER

private data class WeekRequest(val week: WeekStart, val generation: Long)

private data class DueRequest(val today: LocalDate, val generation: Long)

/** Something in it is the user's: changed, or left of a task that is gone, whose only copy it is. */
private val TaskEditorState.holdsUserInput: Boolean get() = hasUnsavedChanges || isTaskGone

/**
 * [this] with only what the user typed or chose: where the editor returns, what is open in it, what the task was before and
 * when the draft was written are no input.
 */
private fun EditorDraft.typed(): EditorDraft = copy(
    editorReturn = EditorReturn.WEEK, detailReturn = null, listId = null, tab = EditorDraftTab.WEEK, viewedWeek = WeekStart.containing(LocalDate.fromEpochDays(0)),
    moreExpanded = false, initialCategory = category, initialWeekStart = null, baseline = null, updatedAt = Instant.fromEpochMilliseconds(0),
)

/** A save or delete is waiting for storage; the editor ignores edits, closing and further writes meanwhile. */
private val TaskEditorState.isBusy: Boolean get() = isSaving || isDeleting

/** What the draft of a task without a category holds in its place: a goal's new task starts without one (D-228). Never stored with a task. */
internal val NO_CATEGORY = CategoryId("none")

private fun CategoryId.chosenOrNull(): CategoryId? = takeUnless { it == NO_CATEGORY }

/**
 * Whether [this] destination draws the open-subtasks dialog ([WeeklyPlannerUiState.subtaskChoice]): Weekly, Backlog,
 * Search (V2 section 3) and Goals.
 */
private val PlannerDestination.drawsSubtaskChoice: Boolean
    get() = this == PlannerDestination.Week || this == PlannerDestination.Inbox || this == PlannerDestination.Search ||
        this == PlannerDestination.Goals
