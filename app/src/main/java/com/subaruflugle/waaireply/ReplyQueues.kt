package com.subaruflugle.waaireply

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * One queue per chat. Every incoming message becomes its own job, the jobs of a chat run
 * in the order they arrived, and two chats never wait on each other.
 */
object ReplyQueues {

    private val queues = ConcurrentHashMap<String, Channel<suspend () -> Unit>>()

    fun submit(scope: CoroutineScope, chatKey: String, gapMillis: Long, task: suspend () -> Unit) {
        val queue = queues.computeIfAbsent(chatKey) {
            val channel = Channel<suspend () -> Unit>(Channel.UNLIMITED)
            scope.launch(Dispatchers.IO) {
                for (job in channel) {
                    try {
                        job()
                    } catch (t: Throwable) {
                        // one failed reply must not stop the chat's queue
                    }
                    if (gapMillis > 0) delay(gapMillis)
                }
            }
            channel
        }
        queue.trySend(task)
    }
}
