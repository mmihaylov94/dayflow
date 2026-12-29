package app.dayflow.account

import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** How long a log-out or a deletion waits for the last sync. The user can skip it, and is asked afterwards in any case. */
internal val LAST_SYNC_LIMIT = 10.seconds

/** How long a log-out waits for the server to end the session. It logs out here whatever the answer is. */
internal val REVOCATION_LIMIT = 5.seconds

/** What ending the account's use of this device would do now. */
internal class LocalAccount(val removesData: Boolean, val waiting: WaitingChanges)

/** [CHANGED]: something else waits than the user agreed to lose, so nothing was removed. [FAILED]: nothing was removed either. */
internal enum class Removal { DONE, CHANGED, FAILED }

/** Takes the account and its data off this device. It holds no state; [AccountController] decides when, and shows it. */
internal class AccountRemoval(
    private val api: AuthApi,
    private val bindings: AccountBindingStore,
    private val sync: AccountSync?,
    private val wipe: AccountWipe?,
    private val scope: CoroutineScope,
) {
    /** Null when it cannot be read. Only a bound database holds the account's data; anything else stays. */
    suspend fun look(): LocalAccount? = attempt {
        if (sync == null || wipe == null || bindings.read().state != BindingState.BOUND) {
            LocalAccount(removesData = false, WaitingChanges())
        } else {
            LocalAccount(removesData = true, sync.waiting())
        }
    }

    /** What an earlier process has confirmed and not finished. */
    suspend fun leftOver(): PendingWipe? = wipe?.let { attempt { it.pending() } }

    /** Whether the server has ended the session of [token] by now. */
    suspend fun revoke(token: String): Boolean {
        var isEnded = false
        val request = scope.launch {
            val answer = attempt { api.signOut(token) }
            isEnded = answer is AuthResult.Ok ||
                answer is AuthResult.Problem && answer.problem in setOf(AuthProblem.SESSION_REVOKED, AuthProblem.ACCOUNT_DELETED)
        }
        withTimeoutOrNull(REVOCATION_LIMIT) { request.join() }
        request.cancel()
        return isEnded
    }

    /**
     * Marks the removal, stops synchronization, ends the session of [token] on the server if it answers, and wipes. The mark
     * comes first, so a confirmed removal finishes even if the process ends at once. What waits is compared with [agreed] just
     * before the mark and again once synchronization has stopped. The mark is taken back when something else waits or
     * synchronization cannot be stopped; [agreed] is null for a removal that has begun in an earlier process, which can only
     * go on. Once the wipe has begun there is no way back: when it stops, synchronization stays off, so nothing can bring the
     * data back, and it goes on after [awaitRetry]. The next start of the app finishes it otherwise.
     */
    suspend fun remove(agreed: WaitingChanges?, token: String?, awaitRetry: suspend () -> Unit): Removal {
        val wipe = wipe ?: return Removal.FAILED
        var isWiping = false
        val steps: suspend () -> Unit = {
            if (token != null) revoke(token)
            isWiping = true
            while (attempt { wipe.wipe() } == null) awaitRetry()
        }
        val isDone = attempt {
            if (agreed != null) {
                if (sync != null && !sync.waiting().isWithin(agreed)) return@attempt false
                wipe.begin(agreed)
            }
            if (sync != null) {
                sync.remove(agreed, steps)
            } else {
                steps()
                true
            }
        }
        if (isDone != true && agreed != null && !isWiping) takeBack(awaitRetry)
        return when (isDone) {
            true -> Removal.DONE
            false -> Removal.CHANGED
            null -> Removal.FAILED
        }
    }

    /** Removes the mark, now or after [awaitRetry]: while it is there, no session is given out and no reminder is shown. */
    suspend fun takeBack(awaitRetry: suspend () -> Unit) {
        while (wipe != null && attempt { wipe.cancel() } == null) awaitRetry()
    }
}

/** [block]'s result, or null if it failed. The error itself is dropped: it may quote a path or a value. */
internal suspend fun <T> attempt(block: suspend () -> T): T? = try {
    block()
} catch (e: CancellationException) {
    if (!currentCoroutineContext().isActive) throw e
    null
} catch (_: Exception) {
    null
}
