package com.pitakaview.app.assistant

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Keeps the model loaded while the assistant is used, and lets it go [idleMs] after the last use ends, because
 * it holds a few GB of the phone's memory.
 *
 * - One use at a time: the model runner's engine and chats are not safe to use from two threads at once, and
 *   one answer at a time is all the phone's graphics chip should carry.
 * - The countdown starts when a use ends (an answer, not the opening of a chat), so the model is never let go
 *   while it is still answering.
 * - What was made from a loaded model ([Loaded.keep], a chat) is closed before the model itself: the runner
 *   frees a model without closing its chats, and a chat kept past its model would point into freed memory.
 *   [generation] changes on every unload, so a chat can tell it has to start again.
 * - A model loaded for words only is loaded again with its picture part when a picture comes ([load]'s
 *   `pictures`); a model with the picture part also answers words, so it is kept.
 *
 * Plain Kotlin over a stand-in [E], so these rules are tested without the model runner (whose classes cannot
 * load in the JVM tests).
 */
class ModelKeeper<E : AutoCloseable>(
    private val load: (pictures: Boolean) -> E,
    private val idleMs: Long,
    private val scope: CoroutineScope,
    /** Where the blocking load runs. */
    private val blocking: CoroutineDispatcher = Dispatchers.IO,
) {
    private val lock = Mutex()
    private var engine: E? = null
    private var withPictures = false
    private val kept = mutableListOf<AutoCloseable>()
    private var idle: Job? = null

    /** Changes each time the model is let go; anything made from the old one is gone. */
    var generation = 0
        private set

    /** Whether a model is loaded now. */
    val loaded: Boolean get() = engine != null

    inner class Loaded(val engine: E) {
        val generation: Int get() = this@ModelKeeper.generation

        /** Closes [thing] when the model is let go, before the model itself. */
        fun <C : AutoCloseable> keep(thing: C): C = thing.also { kept += it }

        /** Closes [thing] now and stops keeping it. */
        fun drop(thing: AutoCloseable) {
            if (kept.remove(thing)) runCatching { thing.close() }
        }
    }

    /** Runs [block] with the model loaded (with its picture part if [pictures]), loading it first if needed. */
    suspend fun <T> use(pictures: Boolean = false, block: suspend Loaded.() -> T): T = lock.withLock {
        idle?.cancel()
        try {
            if (engine != null && pictures && !withPictures) unload()
            val e = engine ?: withContext(NonCancellable + blocking) {
                // NonCancellable: a model that finished loading is always recorded, so it is let go later
                // even if the owner left before it was ready.
                load(pictures).also { engine = it; withPictures = pictures }
            }
            Loaded(e).block()
        } finally {
            idle = scope.launch(blocking) {
                delay(idleMs)
                lock.withLock { unload() }
            }
        }
    }

    /** Closes [thing] (made in an earlier [use]) if the model it came from is still loaded. */
    suspend fun close(thing: AutoCloseable) = withContext(blocking) {
        lock.withLock { if (kept.remove(thing)) runCatching { thing.close() } }
    }

    /**
     * Lets the model go now: the assistant was switched off, or its file removed. Waits for a use in progress.
     * Off the caller's thread: freeing a few GB is not for the screen's thread.
     */
    suspend fun release() = withContext(blocking) {
        lock.withLock {
            idle?.cancel()
            unload()
        }
    }

    private fun unload() {
        kept.asReversed().forEach { runCatching { it.close() } }
        kept.clear()
        engine?.let { e ->
            engine = null
            generation++
            e.close()
        }
    }
}

/**
 * Runs [work], a blocking call into the model runner, on [dispatcher]. If the caller stops waiting (the owner
 * left the screen), [stop] is called so the model stops too: a blocking call cannot be cancelled, and without
 * this the phone's graphics chip would go on with an answer nobody will read. Returns only once [work] has
 * ended either way, so nothing else uses the model while it still runs.
 */
suspend fun <T> stoppable(stop: () -> Unit, dispatcher: CoroutineDispatcher = Dispatchers.IO, work: () -> T): T = coroutineScope {
    val running = async(dispatcher) { work() }
    try {
        running.await()
    } catch (e: CancellationException) {
        runCatching(stop)
        throw e
    }
}
