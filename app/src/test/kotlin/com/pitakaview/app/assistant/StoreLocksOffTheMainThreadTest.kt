package com.pitakaview.app.assistant

import com.pitakaview.app.ui.assistant.ChatStore
import com.pitakaview.app.ui.assistant.SavedChat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/**
 * The chat store and the key store guard their files with a lock. A change started from the main thread, as a
 * screen starts it, must not hold that lock until the main thread runs again.
 *
 * Found on 2026-12-03 with a thread dump of a full test run that had stood still for minutes: the main thread was
 * waiting, in a test's clean-up, for the chat store's lock (to delete every chat), while a chat save the screen had
 * started still held it. The save had taken the lock on the main thread and written its file on another; it could
 * only give the lock back on the main thread, which was the one waiting. Neither could go on. It showed only when
 * a save was still going as a test ended, so a run stood still now and then.
 *
 * Under Robolectric the main thread's queue runs only when it is told to, and these tests never tell it: a change
 * that needs the main thread to give its lock back cannot finish here, and the wait below runs out.
 */
@RunWith(RobolectricTestRunner::class)
class StoreLocksOffTheMainThreadTest {
    @get:Rule
    val tmp = TemporaryFolder()

    /** [started] from the main thread; then the main thread waits for [next] and runs nothing else. Whether [next] finished. */
    private fun waitsOnTheMainThread(started: suspend () -> Unit, next: suspend () -> Unit): Boolean {
        val screen = CoroutineScope(Dispatchers.Main.immediate)
        try {
            screen.launch { started() }
            return runBlocking { withTimeoutOrNull(5_000) { next() } } != null
        } finally {
            screen.cancel()
        }
    }

    @Test
    fun aChatSaveStartedOnTheMainThreadGivesItsLockBackWithoutIt() {
        val chats = ChatStore(tmp.newFolder("chats"))
        val finished = waitsOnTheMainThread(
            started = { chats.save(SavedChat(id = 1, title = "How much did I spend?", startedAt = 0, updatedAt = 0, lines = emptyList())) },
            next = { chats.deleteAll() },
        )
        assertEquals("every chat could be deleted while the main thread did nothing but wait for it", true, finished)
    }

    @Test
    fun aKeySaveStartedOnTheMainThreadGivesItsLockBackWithoutIt() {
        val asIs = object : Secrets {
            override fun seal(plain: ByteArray) = plain
            override fun open(sealed: ByteArray) = sealed
        }
        val keys = CloudKeyStore(File(tmp.newFolder("keys"), "key.json"), asIs)
        val finished = waitsOnTheMainThread(
            started = { keys.save(CloudKey("0123456789abcdef", "made-up-token")) },
            next = { keys.clear() },
        )
        assertEquals("the key could be removed while the main thread did nothing but wait for it", true, finished)
    }
}
