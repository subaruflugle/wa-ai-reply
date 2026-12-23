package com.subaruflugle.waaireply

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap

/**
 * Every incoming message gets its own answer, and the answers are prepared in parallel so a
 * burst never queues up behind one slow model call. Only the WhatsApp interaction itself is
 * serialized (that lives in ReplyAccessibilityService), because two replies must never drive
 * the app at the same time.
 *
 * A chat keeps its own order: an answer waits for the earlier answers of the same chat to go
 * out first, and the gap he set between two answers in one chat still applies. An answer that
 * fails on the way never holds up the ones behind it.
 */
object ReplyPipeline {

    /** How many answers may be prepared at the same time. */
    private const val MAX_PARALLEL = 3

    /** A chat never waits forever for an earlier answer that got stuck. */
    private const val TURN_TIMEOUT_MS = 180_000L

    private val preparing = Semaphore(MAX_PARALLEL)
    private val lastSentAt = ConcurrentHashMap<String, Long>()
    private val turns = ConcurrentHashMap<String, CompletableDeferred<Unit>>()

    fun <T> submit(
        scope: CoroutineScope,
        chatKey: String,
        gapMillis: Long,
        prepare: suspend () -> T,
        send: suspend (T) -> Unit
    ) {
        val mine = CompletableDeferred<Unit>()
        val previous = turns.put(chatKey, mine) ?: openGate()
        scope.launch(Dispatchers.IO) {
            try {
                val prepared = preparing.withPermit { prepare() }
                withTimeoutOrNull(TURN_TIMEOUT_MS) { previous.await() }
                waitForGap(chatKey, gapMillis)
                send(prepared)
                lastSentAt[chatKey] = System.currentTimeMillis()
            } catch (t: Throwable) {
                // One failed answer must not hold up the rest of the burst.
            } finally {
                mine.complete(Unit)
            }
        }
    }

    private suspend fun waitForGap(chatKey: String, gapMillis: Long) {
        if (gapMillis <= 0) return
        val last = lastSentAt[chatKey] ?: return
        val wait = last + gapMillis - System.currentTimeMillis()
        if (wait > 0) delay(wait)
    }

    private fun openGate(): CompletableDeferred<Unit> =
        CompletableDeferred<Unit>().apply { complete(Unit) }
}
