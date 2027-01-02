package app.dayflow.testing

import app.dayflow.data.GoalFormDraft
import app.dayflow.data.GoalFormDraftStore
import kotlinx.coroutines.CompletableDeferred

/** In-memory [GoalFormDraftStore]. Tests can stall a load or make the next saves throw. */
class FakeGoalFormDraftStore(var stored: GoalFormDraft? = null) : GoalFormDraftStore {
    val saved = mutableListOf<GoalFormDraft>()
    var clearCalls = 0
        private set
    var loadGate: CompletableDeferred<Unit>? = null
    val saveFailures = ArrayDeque<Throwable>()

    override suspend fun load(): GoalFormDraft? {
        loadGate?.await()
        return stored
    }

    override suspend fun save(draft: GoalFormDraft) {
        saveFailures.removeFirstOrNull()?.let { throw it }
        saved += draft
        stored = draft
    }

    override suspend fun clear() {
        clearCalls++
        stored = null
    }
}
