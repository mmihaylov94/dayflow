package app.dayflow.backup

import app.dayflow.account.WRITES_LIMIT
import app.dayflow.data.DataEpochCounter
import kotlin.time.Duration
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield

/** What became of the text in the open editor when its draft was asked for. The later ones need more care. */
enum class DraftFlush {
    /** There is no editor, or nothing in it that the user typed or chose. */
    NOTHING,

    /** The stored draft was the same already. */
    UNCHANGED,

    STORED,

    /** The user went on typing, and the newer text is still on its way. */
    SUPERSEDED,

    /** The write ended without an answer, for example because other data has come in. */
    CANCELLED,

    /** The storage refused it, or there is no draft for it: a form, or an editor that cannot be expressed as one. */
    FAILED,

    /** Nobody knows yet: the write goes on, and the next try finds what became of it. */
    TIMED_OUT,
    ;

    /** Whether the stored draft has everything the user typed. That the write has ended says nothing about it. */
    val isStored: Boolean get() = this == NOTHING || this == UNCHANGED || this == STORED
}

/** The task editor of one planner, or a form ([OpenForm]), for whoever is about to replace the planner's data. */
interface OpenEditor {
    /**
     * Whether it holds something the user typed or chose that the stored draft has not. Read from any thread, also while the
     * database's writer is held, so it waits for nothing.
     */
    val hasUnstoredText: Boolean

    /** Writes the draft now and waits for that write. A caller that stops waiting does not stop it. */
    suspend fun store(): DraftFlush

    /**
     * Keeps what was typed for the time in which nobody may open the planner. Then the planner goes, so this may store more than
     * [store], which holds a replacement back until the user has decided about the text.
     */
    suspend fun keep(): DraftFlush = store()
}

/**
 * A goal, list or category form for whoever is about to replace the planner's data. It has no stored draft, so what was
 * changed in it holds the replacement back until the user saves or discards it. One that is being saved is waited for.
 *
 * [keepForm] stores the form for a planner that is taken down, where there is a place for it ([OpenEditor.keep]).
 */
internal class OpenForm(
    private val isChanged: () -> Boolean,
    private val isSaving: () -> Boolean,
    private val keepForm: (suspend () -> DraftFlush)? = null,
) : OpenEditor {
    override val hasUnstoredText: Boolean get() = isChanged()

    /** Its text would go without a word: a save that is on its way is refused by itself. */
    val isLostOnReset: Boolean get() = isChanged() && !isSaving()

    override suspend fun store(): DraftFlush = when {
        !isChanged() -> DraftFlush.NOTHING
        isSaving() -> DraftFlush.SUPERSEDED
        else -> DraftFlush.FAILED
    }

    override suspend fun keep(): DraftFlush = keepForm?.invoke() ?: store()
}

/** Rolls back a replacement that would take with it what the user has just typed or changed. */
internal class UnsavedWorkException : Exception("A change of this device is not stored yet")

/**
 * What is not stored yet when this device's data is about to be replaced: the writes of the screens that are on their way and
 * the text in an open editor. Whoever replaces the data calls [settle] first, then replaces only if [DraftFlush.isStored],
 * and calls [requireSettled] as the last thing in the transaction, when everything is written.
 */
internal class UnsavedWork(
    private val epoch: DataEpochCounter,
    private val editors: RestoreCoordinator,
    private val limit: () -> Duration = { WRITES_LIMIT },
) {
    /**
     * Stores the open editor's text and lets the writes end, for a limited time. When something was typed meanwhile, that is
     * stored too. A write that failed is not repeated here. Never from inside a transaction, which the writes need.
     */
    suspend fun settle(): DraftFlush = withTimeoutOrNull(limit()) { storeAll() } ?: DraftFlush.TIMED_OUT

    /**
     * Before the planner is taken down because nobody may open it now: as [settle], with what [OpenEditor.keep] keeps. Only when
     * [DraftFlush.isStored] nothing typed is lost with the planner. It is covered by then, so nothing more is typed.
     */
    suspend fun settleForGate(): DraftFlush = withTimeoutOrNull(limit()) { keepAll() } ?: DraftFlush.TIMED_OUT

    private suspend fun keepAll(): DraftFlush {
        while (true) {
            val kept = editors.keepDrafts()
            if (kept == DraftFlush.FAILED || kept == DraftFlush.CANCELLED) return kept
            epoch.awaitWrites()
            if (kept.isStored) return kept
            yield()
        }
    }

    private suspend fun storeAll(): DraftFlush {
        while (true) {
            val flush = editors.flushDraft()
            if (flush == DraftFlush.FAILED || flush == DraftFlush.CANCELLED) return flush
            epoch.awaitWrites()
            // A write that was newer than ours has stored the text then.
            if (isSettled) return if (flush.isStored) flush else DraftFlush.STORED
            yield()
        }
    }

    /**
     * Inside the transaction that replaces the data. The writer is held, so whatever is not stored now would not be stored
     * afterwards either. What begins after this look is refused by the epoch and reported.
     */
    fun requireSettled() {
        if (!isSettled) throw UnsavedWorkException()
    }

    /** The writes first: one that has just ended has also said what it stored. */
    private val isSettled: Boolean get() = !epoch.hasOpenWrites && !editors.hasUnstoredText
}
