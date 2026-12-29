package app.dayflow.sync.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.dayflow.data.DataEpoch
import app.dayflow.data.TaskOperations
import app.dayflow.data.keepsDataSince
import app.dayflow.data.repeatingOnReset
import app.dayflow.sync.conflict.ConflictAction
import app.dayflow.sync.conflict.ConflictDetails
import app.dayflow.sync.conflict.ConflictKind
import app.dayflow.sync.conflict.ConflictResolver
import app.dayflow.sync.conflict.ResolveOutcome
import app.dayflow.task.OpenSubtaskChoice
import app.dayflow.task.Task
import app.dayflow.task.TaskChecklist
import app.dayflow.task.TaskId
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** What the Profile row counts. Only [conflicts] belong in its badge. */
data class ConflictCounts(val conflicts: Int, val notices: Int)

/** The open entries, counted; again whenever that changes. */
fun ConflictResolver.counts(): Flow<ConflictCounts> = observe()
    .map { entries -> entries.count { it.kind == ConflictKind.NOTICE }.let { ConflictCounts(entries.size - it, it) } }
    .distinctUntilChanged()

/** [alert] about the entry [entryId]; [id] tells a repeated one from the first. */
data class ConflictsNote(val id: Long, val entryId: String, val alert: ConflictsAlert)

data class ConflictsMessage(val id: Long, val text: String)

/** What has to be answered before a choice is carried out. [seen] is the version the user was looking at. */
sealed interface ConflictsQuestion {
    val entryId: String
    val seen: Int

    /** [also] is the number of other items whose later changes would go too. */
    data class Discard(override val entryId: String, override val seen: Int, val also: Int) : ConflictsQuestion
    data class DeleteCopy(override val entryId: String, override val seen: Int) : ConflictsQuestion
    data class OpenSubtasks(
        override val entryId: String,
        override val seen: Int,
        val action: ConflictAction,
        val open: Int,
        val total: Int,
    ) : ConflictsQuestion
}

/** The task editor to open. [task] and [checklist] are the stored values the draft in [outcome] was made for; null for a new task. */
class ConflictEditorRequest(val id: Long, val outcome: ResolveOutcome.OpenEditor, val task: Task?, val checklist: TaskChecklist?)

/**
 * [entries] is null until they are loaded. [openEntryId] is the entry whose page shows, on top of the list. [closed] counts
 * the choices that closed an entry: after each one the list starts at its top.
 */
data class ConflictsUiState(
    val entries: List<ConflictDetails>? = null,
    val hasFailed: Boolean = false,
    val isOpen: Boolean = false,
    val openEntryId: String? = null,
    val note: ConflictsNote? = null,
    val question: ConflictsQuestion? = null,
    val isWorking: Boolean = false,
    val message: ConflictsMessage? = null,
    val editorRequest: ConflictEditorRequest? = null,
    val closed: Int = 0,
) {
    val openEntry: ConflictDetails? get() = entries?.firstOrNull { it.id == openEntryId }
    val conflicts: List<ConflictDetails> get() = entries.orEmpty().filter { it.kind != ConflictKind.NOTICE }
    val notices: List<ConflictDetails> get() = entries.orEmpty().filter { it.kind == ConflictKind.NOTICE }
    val counts: ConflictCounts get() = ConflictCounts(conflicts.size, notices.size)
}

/**
 * The pages of the sync conflicts and notices (V3-16). It passes the user's choices to [resolver] and shows what came of
 * them; it decides nothing about data. An entry leaves only because [resolver] closed it, so whatever stops a choice leaves
 * it in place with the reason.
 *
 * When a reset or repair brought the same account's data again, the pages stay and a refused choice runs once more, still with
 * the version the user saw. After other data came in, they close.
 */
class ConflictsViewModel(
    private val resolver: ConflictResolver,
    private val tasks: TaskOperations,
    private val dataEpoch: StateFlow<Long>? = null,
    coroutineScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
) : ViewModel(coroutineScope) {
    var uiState: ConflictsUiState by mutableStateOf(ConflictsUiState())
        private set

    private var entriesJob: Job? = null
    private var work: Job? = null
    private var settling: Job? = null
    private var lastId = 0L
    private var viewEpoch: Long = dataEpoch?.value ?: 0L

    init {
        observeEntries()
        dataEpoch?.let { epochs ->
            viewModelScope.launch {
                epochs.collect {
                    if (it > viewEpoch) {
                        if (!epochs.keepsDataSince(viewEpoch)) {
                            // Everything open here was about data that is gone.
                            work?.cancel()
                            uiState = ConflictsUiState(entries = uiState.entries, hasFailed = uiState.hasFailed)
                        }
                        viewEpoch = it
                    }
                }
            }
        }
    }

    fun retry() {
        if (uiState.hasFailed) observeEntries()
    }

    fun open() {
        uiState = uiState.copy(isOpen = true, openEntryId = null, note = null, question = null)
    }

    /** Opens the page of [id]. An entry that is closed by now shows the list instead. */
    fun openEntry(id: String) {
        val isKnown = uiState.entries?.any { it.id == id && it.kind != ConflictKind.NOTICE } ?: true
        uiState = uiState.copy(isOpen = true, openEntryId = id.takeIf { isKnown }, note = null, question = null)
    }

    /** Back: the question, then the entry, then the list. Nothing closes while a choice is being saved. */
    fun back() {
        val state = uiState
        uiState = when {
            state.isWorking -> state
            state.question != null -> state.copy(question = null)
            state.openEntryId != null -> state.copy(openEntryId = null, note = null)
            else -> state.copy(isOpen = false, note = null)
        }
    }

    /** Closes the pages. A choice that is being saved is still saved. */
    fun leave() {
        uiState = uiState.copy(isOpen = false, openEntryId = null, note = null, question = null)
    }

    /**
     * The user chose [action] on the page that shows [details], or on the notice itself. Right after the notices moved, a tap
     * was meant for the one that was in this place, so it does nothing.
     */
    fun choose(details: ConflictDetails, action: ConflictAction) {
        if (details.kind == ConflictKind.NOTICE && settling?.isActive == true) return settle()
        if (uiState.isWorking || uiState.question != null || action !in details.actions) return
        when (action) {
            ConflictAction.DISCARD -> launchWork(details.id) {
                val also = resolver.alsoDiscarded(details.id)
                val isShown = uiState.openEntryId == details.id
                uiState = uiState.copy(
                    isWorking = false,
                    question = if (isShown) ConflictsQuestion.Discard(details.id, details.version, also) else null,
                )
            }
            ConflictAction.DELETE_COPY -> uiState = uiState.copy(question = ConflictsQuestion.DeleteCopy(details.id, details.version))
            else -> resolve(details.id, action, details.version)
        }
    }

    /** The question's confirming button. */
    fun confirm() {
        val question = uiState.question ?: return
        val action = when (question) {
            is ConflictsQuestion.Discard -> ConflictAction.DISCARD
            is ConflictsQuestion.DeleteCopy -> ConflictAction.DELETE_COPY
            is ConflictsQuestion.OpenSubtasks -> return
        }
        uiState = uiState.copy(question = null)
        resolve(question.entryId, action, question.seen)
    }

    fun answerOpenSubtasks(choice: OpenSubtaskChoice) {
        val question = uiState.question as? ConflictsQuestion.OpenSubtasks ?: return
        uiState = uiState.copy(question = null)
        resolve(question.entryId, question.action, question.seen, choice)
    }

    fun dismissQuestion() {
        uiState = uiState.copy(question = null)
    }

    fun onMessageShown(message: ConflictsMessage) {
        if (uiState.message?.id == message.id) uiState = uiState.copy(message = null)
    }

    fun onEditorOpened(request: ConflictEditorRequest) {
        if (uiState.editorRequest?.id == request.id) uiState = uiState.copy(editorRequest = null)
    }

    private fun resolve(id: String, action: ConflictAction, seen: Int, choice: OpenSubtaskChoice? = null) {
        val details = uiState.entries?.firstOrNull { it.id == id } ?: return
        launchWork(id) {
            val decision = decide(id, action, seen, choice)
            val after = uiState.copy(isWorking = false, note = null)
            uiState = when (val outcome = decision.outcome) {
                ResolveOutcome.Done -> {
                    val text = ConflictsText.done(action, details)
                    after.without(id).copy(message = text?.let { ConflictsMessage(++lastId, it) } ?: after.message)
                }
                ResolveOutcome.Gone -> after.without(id)
                // Only where the user still is; leaving the pages took the choice back.
                is ResolveOutcome.OpenEditor ->
                    if (after.isOpen) after.copy(editorRequest = ConflictEditorRequest(++lastId, outcome, decision.task, decision.checklist)) else after
                is ResolveOutcome.NeedsSubtaskChoice ->
                    if (after.isOpen) after.copy(question = ConflictsQuestion.OpenSubtasks(id, seen, action, outcome.open, outcome.total)) else after
                ResolveOutcome.ChangedMeanwhile -> after.withNote(id, ConflictsAlert.ChangedAgain)
                ResolveOutcome.RowMissing -> after.withNote(id, ConflictsAlert.RowMissing)
                is ResolveOutcome.Refused -> after.withNote(id, ConflictsAlert.Refused(outcome.rule))
                ResolveOutcome.Busy -> after.withNote(id, ConflictsAlert.Busy)
            }
        }
    }

    private class Decision(val outcome: ResolveOutcome, val task: Task? = null, val checklist: TaskChecklist? = null)

    /**
     * An editor for a stored task needs the values its draft was made for, or a change that arrives in between would look
     * like the user's own edit and be overwritten unseen. So they are read between two answers that have to be the same.
     */
    private suspend fun decide(id: String, action: ConflictAction, seen: Int, choice: OpenSubtaskChoice?): Decision {
        var outcome = dataEpoch.repeatingOnReset { resolver.resolve(id, action, seen, choice) }
        repeat(EDITOR_ATTEMPTS) {
            val taskId = (outcome as? ResolveOutcome.OpenEditor)?.taskId?.let(::TaskId) ?: return Decision(outcome)
            val task = tasks.getTask(taskId)
            val checklist = tasks.observeTaskChecklist(taskId).first()
            val again = dataEpoch.repeatingOnReset { resolver.resolve(id, action, seen, choice) }
            if (again == outcome && task != null) return Decision(outcome, task, checklist)
            outcome = again
        }
        return if (outcome is ResolveOutcome.OpenEditor) Decision(ResolveOutcome.ChangedMeanwhile) else Decision(outcome)
    }

    /** Runs a choice about [id] once at a time, for the data this page shows. A failure changed nothing and says so. */
    private fun launchWork(id: String, block: suspend () -> Unit) {
        if (uiState.isWorking) return
        uiState = uiState.copy(isWorking = true)
        work = viewModelScope.launch(if (dataEpoch != null) DataEpoch(viewEpoch) else EmptyCoroutineContext) {
            try {
                block()
                uiState = uiState.withoutClosed()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                uiState = uiState.copy(isWorking = false).withNote(id, ConflictsAlert.Failed)
            }
        }
    }

    private fun observeEntries() {
        entriesJob?.cancel()
        uiState = uiState.copy(hasFailed = false)
        entriesJob = viewModelScope.launch {
            try {
                resolver.observe().collect(::show)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                uiState = uiState.copy(hasFailed = true)
            }
        }
    }

    /** New entries. What the user was about to choose for older values has to be chosen again. */
    private fun show(entries: List<ConflictDetails>) {
        val before = uiState
        val state = before.copy(entries = entries)
        if (before.entries != null && before.entries.map { it.id } != entries.map { it.id }) settle()
        // The answer of a running choice says what became of its entry.
        if (before.isWorking) {
            uiState = state
            return
        }
        val question = before.question
        val seen = question?.seen ?: before.openEntry?.version
        val now = entries.firstOrNull { it.id == (question?.entryId ?: before.openEntryId) }
        uiState = when {
            now == null -> state.withoutClosed()
            seen == null || now.version == seen -> state
            else -> state.copy(question = null).withNote(now.id, ConflictsAlert.ChangedAgain)
        }
    }

    /** Without the page, question and note of an entry that is closed by now. */
    private fun ConflictsUiState.withoutClosed(): ConflictsUiState {
        val all = entries ?: return this
        fun isClosed(id: String?) = id != null && all.none { it.id == id }
        return copy(
            openEntryId = openEntryId.takeUnless(::isClosed),
            question = question.takeUnless { isClosed(it?.entryId) },
            note = note.takeUnless { isClosed(it?.entryId) },
        )
    }

    private fun ConflictsUiState.withNote(id: String, alert: ConflictsAlert): ConflictsUiState =
        if (isOpen) copy(note = ConflictsNote(++lastId, id, alert)) else this

    /** Without [id] at once, so that a closed entry can't be chosen again before the list is read again. */
    private fun ConflictsUiState.without(id: String): ConflictsUiState {
        settle()
        return copy(entries = entries?.filterNot { it.id == id }, openEntryId = openEntryId.takeUnless { it == id }, closed = closed + 1)
    }

    /** Another notice may be under the finger now. Every tap until it rests belongs to the one before, and waits anew. */
    private fun settle() {
        settling?.cancel()
        settling = viewModelScope.launch { delay(SETTLE) }
    }

    private companion object {
        const val EDITOR_ATTEMPTS = 3
        /** Longer than the pause within a double tap, and shorter than it takes to read the next notice. */
        val SETTLE = 500.milliseconds
    }
}
