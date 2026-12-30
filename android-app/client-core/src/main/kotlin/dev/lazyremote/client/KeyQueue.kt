package dev.lazyremote.client

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * What touches the keys of the phone, one after the other in the order it was asked: cleaning, forgetting, and the
 * attempts, which make and delete keys. For the main thread only.
 */
internal class KeyQueue(private val scope: CoroutineScope, private val io: CoroutineDispatcher) {
    /** Ends when everything asked so far has ended. */
    private var last: Job? = null

    /** Runs [work] off the main thread after what was asked before, and then [then] back on it. */
    fun add(then: () -> Unit = {}, work: () -> Unit) {
        val before = last
        last = scope.launch {
            before?.join()
            withContext(io) { work() }
            then()
        }
    }

    /** Starts an attempt, or a return, after what was asked before. Giving it up does not let the next get ahead. */
    fun attempt(work: suspend CoroutineScope.() -> Unit): Job {
        val before = last
        val attempt = scope.launch {
            before?.join()
            work()
        }
        // Apart from the attempt: one given up while it waits still holds the next behind what it was waiting for.
        last = scope.launch {
            before?.join()
            attempt.join()
        }
        return attempt
    }
}
