package app.dayflow.sync

import app.dayflow.sync.pull.RESET_REQUIRED
import app.dayflow.sync.wire.SyncReply

/** Why runs stop until something changes. [id] is [SyncRuntime.blocked]. */
internal enum class SyncBlock(val id: String) {
    /** The server does not speak this version's protocol. [SyncRuntime.newer] says which of the two is behind. */
    UPGRADE("upgrade"),

    /** The session ended. Everything stays for a sign-in to the same account. */
    AUTH("auth"),

    /** The server said the account is being deleted. */
    DELETED("deleted"),

    /** The server refuses a whole request, which is a fault of this version. */
    INVALID("error"),

    /** An answer was for another account. Only a sign-out, which clears the value, ends it. */
    ACCOUNT("account"),
    ;

    companion object {
        /** A reason this version does not know blocks as [INVALID] does. */
        fun of(id: String?): SyncBlock? = if (id == null) null else entries.firstOrNull { it.id == id } ?: INVALID
    }
}

/** What went wrong in a failure that is worth another try. */
internal enum class SyncFailure {
    /** No connection or no answer in time. It says nothing about the server, so it changes no count of answers. */
    NO_ANSWER,

    /** The server asked to come back later. */
    BUSY,

    /** The server gave up on this batch and confirmed that it stored nothing. */
    TIMEOUT,

    /** A server error, or an answer this version cannot use. */
    SERVER,

    /** This device failed, for example its storage. */
    LOCAL,
}

/** What an answer other than a good one asks the engine to do. */
internal sealed interface Verdict {
    data object Reset : Verdict

    /** [isNewer]: for [SyncBlock.UPGRADE], this version is ahead of the server. */
    data class Stop(val block: SyncBlock, val isNewer: Boolean = false) : Verdict

    /** The batch was refused for its size and not committed. [limit] is how many changes the server takes, if it said so. */
    data class Smaller(val limit: Int?) : Verdict

    data class Retry(val failure: SyncFailure, val retryAfterSeconds: Long? = null) : Verdict
}

/**
 * The retry policy and push recovery of `docs/SYNC_PROTOCOL.md` section 8. Only an answer that proves the request can never
 * succeed stops the engine; anything unknown, such as a proxy's page, is tried again with the same batch.
 */
internal fun verdictOf(reply: SyncReply<*>, isPush: Boolean): Verdict = when (reply) {
    is SyncReply.Ok -> error("A good answer needs no verdict")
    SyncReply.NoAnswer -> Verdict.Retry(SyncFailure.NO_ANSWER)
    SyncReply.Unreadable -> Verdict.Retry(SyncFailure.SERVER)
    is SyncReply.Problem -> when {
        reply.status == 401 -> Verdict.Stop(if (reply.code == "account_deleted") SyncBlock.DELETED else SyncBlock.AUTH)
        reply.status == 426 || reply.code == "unsupported_protocol" ->
            Verdict.Stop(SyncBlock.UPGRADE, isNewer = reply.status != 426)
        reply.status == 409 && reply.code == RESET_REQUIRED -> Verdict.Reset
        isPush && reply.status == 413 && reply.code == "payload_too_large" -> Verdict.Smaller(null)
        isPush && reply.status == 413 && reply.code == "batch_too_large" -> Verdict.Smaller(reply.maxChanges)
        isPush && reply.status == 413 && reply.code == "batch_too_complex" -> Verdict.Smaller(reply.processedChanges)
        reply.status == 400 && reply.code == "invalid" || reply.status == 422 -> Verdict.Stop(SyncBlock.INVALID)
        reply.status == 503 && reply.code == "sync_busy" ->
            Verdict.Retry(if (isPush && reply.reason == "timeout") SyncFailure.TIMEOUT else SyncFailure.BUSY, reply.retryAfterSeconds)
        reply.status == 429 || reply.status == 408 -> Verdict.Retry(SyncFailure.BUSY, reply.retryAfterSeconds)
        else -> Verdict.Retry(SyncFailure.SERVER, reply.retryAfterSeconds)
    }
}

private const val SECOND = 1_000L
private const val HOUR = 3_600 * SECOND
private const val FIRST_WAIT = 30 * SECOND

/** The longest wait between two tries of the engine's own. */
internal const val LONGEST_WAIT = HOUR

/** A longer `Retry-After` counts as this long. */
internal const val LONGEST_RETRY_AFTER = 24 * HOUR

/** How long a blocked protocol or a parked change waits for its next try (D-172). */
internal const val PROBE_INTERVAL = 6 * HOUR

/** So many timeouts in a row for one batch make it smaller. */
internal const val TIMEOUTS_BEFORE_CUT = 3

/** So many server errors in a row show as an error. */
internal const val SERVER_ERRORS_BEFORE_ERROR = 5

/** 30 seconds doubled with every failed [attempt] up to an hour, and up to a fifth shorter by [random] (0 until 1). */
internal fun backoffMillis(attempt: Int, random: Double): Long {
    val full = (FIRST_WAIT shl (attempt - 1).coerceIn(0, 7)).coerceAtMost(LONGEST_WAIT)
    return full - (full / 5 * random).toLong()
}

/**
 * The state after a failure at [now]. The server's own wish is the least it waits. [isOffline]: the device had no network, which
 * says nothing about the server. Such failures count only until the next one, so they never lengthen a wait (AS2).
 */
internal fun SyncRuntime.afterFailure(verdict: Verdict.Retry, now: Long, random: Double, isOffline: Boolean = false): SyncRuntime {
    val counted = if (offline) (attempt - 1).coerceAtLeast(0) else attempt
    val attempts = counted.coerceAtMost(1_000) + 1
    val asked = verdict.retryAfterSeconds?.let { now + it.coerceIn(0, LONGEST_RETRY_AFTER / SECOND) * SECOND } ?: 0
    return copy(
        attempt = attempts,
        offline = isOffline,
        notBefore = maxOf(now + backoffMillis(attempts, random), asked),
        retryAfter = asked,
        timeouts = when (verdict.failure) {
            SyncFailure.TIMEOUT -> timeouts + 1
            SyncFailure.NO_ANSWER, SyncFailure.LOCAL -> timeouts
            SyncFailure.BUSY, SyncFailure.SERVER -> 0
        },
        serverErrors = when (verdict.failure) {
            SyncFailure.SERVER -> serverErrors + 1
            SyncFailure.NO_ANSWER -> serverErrors
            // An unexpected failure here is shown at once; the server had no part in it.
            SyncFailure.LOCAL -> serverErrors.coerceAtLeast(SERVER_ERRORS_BEFORE_ERROR)
            SyncFailure.BUSY, SyncFailure.TIMEOUT -> 0
        },
    )
}

/** The state after an answer at [now] that stops the engine. [appVersion] had its try, so it is no update any more. */
internal fun SyncRuntime.afterStop(block: SyncBlock, now: Long, appVersion: Long, isNewer: Boolean = false): SyncRuntime = copy(
    blocked = block.id,
    newer = isNewer,
    attempt = 0,
    notBefore = 0,
    retryAfter = 0,
    timeouts = 0,
    serverErrors = 0,
    probeAt = if (block == SyncBlock.UPGRADE) now + PROBE_INTERVAL else probeAt,
    appVersion = appVersion,
)

/** The state after the server took a request: the protocol fits, the session holds and the server works. */
internal fun SyncRuntime.afterAnswer(): SyncRuntime = copy(blocked = null, newer = false, timeouts = 0, serverErrors = 0)

/** The state after a complete run. [hasParked]: changes are set aside; [retriedParked]: this run tried them again. */
internal fun SyncRuntime.afterRun(now: Long, appVersion: Long, hasParked: Boolean, retriedParked: Boolean): SyncRuntime = copy(
    blocked = null,
    newer = false,
    attempt = 0,
    notBefore = 0,
    retryAfter = 0,
    timeouts = 0,
    serverErrors = 0,
    maxChanges = SyncRuntime().maxChanges,
    probeAt = if (!hasParked) 0 else if (retriedParked || probeAt == 0L) now + PROBE_INTERVAL else probeAt,
    appVersion = appVersion,
)

/** A probe further away than its interval was planned by a clock that has been set back since; it is due. */
internal fun SyncRuntime.isProbeDue(now: Long): Boolean = probeAt > 0 && probeAt !in now + 1..now + PROBE_INTERVAL

/** Another version than the one that last got an answer. A new installation is not an update. */
internal fun SyncRuntime.isUpdated(appVersion: Long): Boolean = this.appVersion != 0L && this.appVersion != appVersion

/** Whether a run by [trigger] also tries the changes that are set aside once more. */
internal fun SyncRuntime.retriesParked(trigger: SyncTrigger, appVersion: Long, now: Long): Boolean =
    trigger == SyncTrigger.MANUAL || trigger == SyncTrigger.APP_UPDATE || trigger == SyncTrigger.PROBE || isUpdated(appVersion) || isProbeDue(now)

/**
 * Why a run by [trigger] must not send anything now, or null when it may. [isSessionRefused]: the server refused this very
 * session before. A start, a return to the foreground, a network that is back and a request by the user do not wait for the
 * engine's own backoff, but everything waits as long as the server asked.
 */
internal fun SyncRuntime.refusal(trigger: SyncTrigger, isSessionRefused: Boolean, appVersion: Long, now: Long): RunOutcome? {
    val isAsked = trigger == SyncTrigger.MANUAL
    val isUpdate = trigger == SyncTrigger.APP_UPDATE || isUpdated(appVersion)
    val isOpened = trigger == SyncTrigger.START || trigger == SyncTrigger.FOREGROUND
    val mayTry = when (SyncBlock.of(blocked)) {
        null -> true
        SyncBlock.UPGRADE -> isAsked || isUpdate || isOpened || trigger == SyncTrigger.PROBE || isProbeDue(now)
        SyncBlock.INVALID -> isAsked || isUpdate
        SyncBlock.AUTH, SyncBlock.DELETED -> isAsked || !isSessionRefused
        SyncBlock.ACCOUNT -> false
    }
    if (!mayTry) return RunOutcome.BLOCKED
    // A time further away than any wait can be was set by a clock that has been set back since.
    if (retryAfter in now + 1..now + LONGEST_RETRY_AFTER) return RunOutcome.OFFLINE
    val waits = trigger == SyncTrigger.EDIT || trigger == SyncTrigger.PERIODIC || trigger == SyncTrigger.RETRY
    return if (waits && notBefore in now + 1..now + LONGEST_WAIT) RunOutcome.OFFLINE else null
}
