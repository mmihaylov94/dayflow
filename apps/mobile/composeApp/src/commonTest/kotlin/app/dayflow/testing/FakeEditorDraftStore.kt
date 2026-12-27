package app.dayflow.testing

import app.dayflow.data.EditorDraft
import app.dayflow.data.EditorDraftStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * In-memory [EditorDraftStore] that honours the interface contract: [save] and [clear] are serialised by one lock, so
 * a call that returns first is never overwritten by an earlier one. Tests can stall calls with gates, make them throw
 * and inspect what was called.
 */
class FakeEditorDraftStore(initial: EditorDraft? = null) : EditorDraftStore {
    private val storedState = MutableStateFlow(initial)

    /** The stored draft, or null. */
    var stored: EditorDraft?
        get() = storedState.value
        private set(value) {
            storedState.value = value
        }

    /** [stored] as a flow; [FakeCategoryOperations.observeCategoryUsage] counts drafts from it. */
    val storedFlow: StateFlow<EditorDraft?> get() = storedState

    private val lock = Mutex()

    var loadCalls = 0
        private set
    var saveCalls = 0
        private set
    var clearCalls = 0
        private set

    /** Every draft passed to [save], in call order. */
    val savedDrafts = mutableListOf<EditorDraft>()

    /** When set, [load] waits for it before reading. */
    var loadGate: CompletableDeferred<Unit>? = null

    /** When set, [save] waits for it while holding the lock, before writing. */
    var saveGate: CompletableDeferred<Unit>? = null

    /** When set, [clear] waits for it while holding the lock, before writing. */
    var clearGate: CompletableDeferred<Unit>? = null

    /** Thrown, one per call, by [load] after its gate. */
    val loadFailures = ArrayDeque<Throwable>()

    /** Thrown, one per call, by [save] after its gate; nothing is written. */
    val saveFailures = ArrayDeque<Throwable>()

    /** Thrown, one per call, by [clear] after its gate; nothing is written. */
    val clearFailures = ArrayDeque<Throwable>()

    /**
     * Moves the stored draft's current and initial category from [from] to [to], as the repository's category delete
     * does (AC-CS9); used by [FakeCategoryOperations.deleteCategory]. Not counted as a [save].
     */
    fun reassignCategory(from: app.dayflow.task.CategoryId, to: app.dayflow.task.CategoryId) {
        val draft = stored ?: return
        stored = draft.copy(
            category = if (draft.category == from) to else draft.category,
            initialCategory = if (draft.initialCategory == from) to else draft.initialCategory,
            baseline = draft.baseline?.let {
                if (it.fields.categoryId == from) it.copy(fields = it.fields.copy(categoryId = to)) else it
            },
        )
    }

    override suspend fun load(): EditorDraft? {
        loadCalls++
        loadGate?.await()
        loadFailures.removeFirstOrNull()?.let { throw it }
        return stored
    }

    override suspend fun save(draft: EditorDraft) {
        saveCalls++
        savedDrafts += draft
        lock.withLock {
            saveGate?.await()
            saveFailures.removeFirstOrNull()?.let { throw it }
            stored = draft
        }
    }

    override suspend fun clear() {
        clearCalls++
        lock.withLock {
            clearGate?.await()
            clearFailures.removeFirstOrNull()?.let { throw it }
            stored = null
        }
    }
}
