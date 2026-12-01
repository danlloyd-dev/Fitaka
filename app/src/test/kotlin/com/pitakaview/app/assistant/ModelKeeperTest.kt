package com.pitakaview.app.assistant

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The rules that keep the model loaded, let it go, and stop it (ModelKeeper, stoppable), with stand-ins for the runner. */
@OptIn(ExperimentalCoroutinesApi::class)
class ModelKeeperTest {
    private val log = mutableListOf<String>()

    private inner class FakeEngine(val name: String, val pictures: Boolean) : AutoCloseable {
        override fun close() { log += "$name closed" }
    }

    private inner class FakeChat(val name: String) : AutoCloseable {
        override fun close() { log += "$name closed" }
    }

    private var loads = 0
    private val loaded = mutableListOf<Boolean>()

    private fun load(pictures: Boolean): FakeEngine {
        loads++
        loaded += pictures
        return FakeEngine("model $loads", pictures)
    }

    @Test
    fun `a chat made from the model is closed before the model when the model is let go`() = runTest {
        val keeper = ModelKeeper(::load, idleMs = IDLE, scope = backgroundScope, blocking = StandardTestDispatcher(testScheduler))
        keeper.use { keep(FakeChat("chat")) }

        advanceTimeBy(IDLE + 1)
        runCurrent()

        assertEquals(listOf("chat closed", "model 1 closed"), log)
        assertFalse(keeper.loaded)
        assertEquals(1, keeper.generation)
    }

    @Test
    fun `the model is not let go while an answer is still being written`() = runTest {
        val keeper = ModelKeeper(::load, idleMs = IDLE, scope = backgroundScope, blocking = StandardTestDispatcher(testScheduler))
        keeper.use { }
        // The second answer runs longer than the idle time; the old countdown must not end it.
        val answering = launch { keeper.use { delay(IDLE * 2) } }
        advanceTimeBy(IDLE * 2 - 1)
        runCurrent()
        assertTrue("let go while answering: $log", log.isEmpty())

        answering.join()
        advanceTimeBy(IDLE - 1)
        runCurrent()
        assertTrue("let go before the idle time after the answer: $log", log.isEmpty())
        advanceTimeBy(2)
        runCurrent()
        assertEquals(listOf("model 1 closed"), log)
    }

    @Test
    fun `each use after the model is let go loads it again, and a chat sees the new generation`() = runTest {
        val keeper = ModelKeeper(::load, idleMs = IDLE, scope = backgroundScope, blocking = StandardTestDispatcher(testScheduler))
        val first = keeper.use { generation }
        advanceTimeBy(IDLE + 1)
        runCurrent()
        val second = keeper.use { generation }

        assertEquals(2, loads)
        assertTrue("a chat must be able to tell its model is gone", first != second)
    }

    @Test
    fun `words load the model without its picture part, a picture loads it again with it, and words then reuse it`() = runTest {
        val keeper = ModelKeeper(::load, idleMs = IDLE, scope = backgroundScope, blocking = StandardTestDispatcher(testScheduler))
        keeper.use { keep(FakeChat("chat")) }
        val forPicture = keeper.use(pictures = true) { engine.name }
        val forWords = keeper.use { engine.name }

        assertEquals(listOf(false, true), loaded)
        assertEquals("model 2", forPicture)
        assertEquals("model 2", forWords)
        // The words-only model was let go (its chat first) before the one with pictures was loaded.
        assertEquals(listOf("chat closed", "model 1 closed"), log)
    }

    @Test
    fun `release lets the model go at once and closes its chats first`() = runTest {
        val keeper = ModelKeeper(::load, idleMs = IDLE, scope = backgroundScope, blocking = StandardTestDispatcher(testScheduler))
        keeper.use { keep(FakeChat("a")); keep(FakeChat("b")) }

        keeper.release()

        assertEquals(listOf("b closed", "a closed", "model 1 closed"), log)
        advanceTimeBy(IDLE * 2)
        runCurrent()
        assertEquals("the countdown must not close anything twice", 3, log.size)
    }

    @Test
    fun `a chat closed by its owner is closed once, and not again with the model`() = runTest {
        val keeper = ModelKeeper(::load, idleMs = IDLE, scope = backgroundScope, blocking = StandardTestDispatcher(testScheduler))
        val chat = keeper.use { keep(FakeChat("chat")) }

        keeper.close(chat)
        keeper.release()

        assertEquals(listOf("chat closed", "model 1 closed"), log)
    }

    @Test
    fun `a model that finished loading after the owner left is still let go later`() = runTest {
        val keeper = ModelKeeper(::load, idleMs = IDLE, scope = backgroundScope, blocking = StandardTestDispatcher(testScheduler))
        // Runs until the load is lined up on the blocking dispatcher, then waits for it.
        val asking = launch(start = CoroutineStart.UNDISPATCHED) { keeper.use { error("the answer must not run after the owner left") } }
        assertEquals(0, loads)

        // The owner leaves while the model is loading.
        asking.cancel()
        runCurrent()
        asking.join()

        assertEquals("the load runs to its end", 1, loads)
        advanceTimeBy(IDLE + 1)
        runCurrent()
        assertEquals(listOf("model 1 closed"), log)
    }

    @Test
    fun `leaving stops the model's answer and waits for it to end`() = runBlocking {
        val started = CountDownLatch(1)
        val stopped = CountDownLatch(1)
        val ended = AtomicBoolean(false)
        val result = CompletableDeferred<String>()
        val asking = launch(Dispatchers.Default) {
            result.complete(
                stoppable(stop = { stopped.countDown() }) {
                    started.countDown()
                    // A blocking call, like the runner's: it ends only when told to stop.
                    check(stopped.await(10, TimeUnit.SECONDS)) { "never told to stop" }
                    Thread.sleep(50)
                    ended.set(true)
                    "answer nobody reads"
                },
            )
        }
        assertTrue(started.await(10, TimeUnit.SECONDS))

        withTimeout(10_000) { asking.cancelAndJoin() }

        assertEquals("stop was called", 0L, stopped.count)
        assertTrue("returned before the model's call ended", ended.get())
        assertFalse(result.isCompleted)
    }

    @Test
    fun `an answer that ends normally is returned and stop is not called`() = runBlocking {
        var stops = 0
        val answer = stoppable(stop = { stops++ }) { "Spent 150 on jeep" }
        assertEquals("Spent 150 on jeep", answer)
        assertEquals(0, stops)
    }

    private companion object {
        const val IDLE = 180_000L
    }
}
