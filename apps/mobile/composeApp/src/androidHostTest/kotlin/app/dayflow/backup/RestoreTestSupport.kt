package app.dayflow.backup

import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/**
 * Holds a restore inside its transaction, with the writer connection held, after every row is inserted and counted
 * ([RestorePhase.VERIFIED]): [holding] completes there and the restore waits for [release]. With [rollBack] it then
 * throws, so the transaction rolls back.
 */
internal class RestoreGate(private val rollBack: Boolean = false) {
    val holding = CompletableDeferred<Unit>()
    val release = CompletableDeferred<Unit>()

    val injector = RestoreFaultInjector { phase, _ ->
        if (phase == RestorePhase.VERIFIED) {
            holding.complete(Unit)
            release.await()
            if (rollBack) error("injected rollback")
        }
    }
}

/**
 * Runs [block] on a real dispatcher with a real-time [timeout]. Inside `runTest` a plain `withTimeout` uses virtual
 * time, which the test scheduler skips while the test waits for Room's own threads.
 */
internal suspend fun <T> realTime(timeout: Duration = 20.seconds, block: suspend CoroutineScope.() -> T): T =
    withContext(Dispatchers.Default) { withTimeout(timeout, block) }
