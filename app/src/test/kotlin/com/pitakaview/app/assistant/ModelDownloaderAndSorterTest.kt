package com.pitakaview.app.assistant

import com.pitakaview.app.domain.CategoryKind
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.security.MessageDigest
import kotlin.random.Random

/**
 * The model download (picking up where it stopped, keeping only the right file) with a stand-in server, and
 * the import sorter with a scripted model. A small file stands in for the 3.66 GB one.
 */
class ModelDownloaderAndSorterTest {
    private val dir: File = Files.createTempDirectory("fitaka-model").toFile()
    private val files = ModelFiles(dir)
    private val bytes = Random(7).nextBytes(3 * 1024 * 1024 + 123)
    private val sha = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    @After
    fun clean() {
        dir.deleteRecursively()
    }

    /** Serves [content] from the asked byte on; [cutAfter] breaks the connection after that many bytes; [honoursRange] false sends all from 0. */
    private inner class Server(
        val content: ByteArray = bytes,
        var cutAfter: Int? = null,
        val honoursRange: Boolean = true,
        val total: Long = content.size.toLong(),
    ) : ModelSource {
        val asked = mutableListOf<Long>()
        override fun open(from: Long): ModelSource.Opened {
            asked += from
            val start = if (honoursRange) from.toInt() else 0
            val rest = content.copyOfRange(start, content.size)
            val cut = cutAfter
            cutAfter = null
            val stream: InputStream = if (cut == null) ByteArrayInputStream(rest) else object : InputStream() {
                private val inner = ByteArrayInputStream(rest)
                private var given = 0
                override fun read(): Int {
                    if (given >= cut) throw IOException("connection reset")
                    given++
                    return inner.read()
                }

                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    if (given >= cut) throw IOException("connection reset")
                    val n = inner.read(b, off, minOf(len, cut - given))
                    if (n > 0) given += n
                    return n
                }
            }
            return ModelSource.Opened(start.toLong(), total, stream)
        }
    }

    private fun downloader(server: ModelSource) = ModelDownloader(files, server, size = bytes.size.toLong(), sha256 = sha)

    @Test
    fun aBrokenDownloadGoesOnFromWhereItStoppedAndEndsWithTheRightFile() = runBlocking {
        val server = Server(cutAfter = 1_000_000)
        try {
            downloader(server).run { }
            fail("the cut connection must be reported, so the work is tried again")
        } catch (e: IOException) {
            // expected
        }
        assertEquals(1_000_000L, files.part.length())
        assertFalse(files.file.exists())
        downloader(server).run { }
        assertEquals(listOf(0L, 1_000_000L), server.asked)
        assertArrayEquals(bytes, files.file.readBytes())
        assertFalse(files.part.exists())
    }

    @Test
    fun aServerThatIgnoresTheResumeIsTakenFromTheStart() = runBlocking {
        files.part.parentFile!!.mkdirs()
        files.part.writeBytes(bytes.copyOfRange(0, 5_000))
        downloader(Server(honoursRange = false)).run { }
        assertArrayEquals(bytes, files.file.readBytes())
    }

    @Test
    fun aFileThatFailsItsCheckIsThrownAway() = runBlocking {
        val wrong = bytes.copyOf().also { it[42] = (it[42] + 1).toByte() }
        try {
            downloader(Server(content = wrong)).run { }
            fail("a wrong file must not be kept")
        } catch (e: ModelDownloadProblem) {
            assertTrue(e.message!!, e.message!!.contains("did not pass its check"))
        }
        assertFalse(files.file.exists())
        assertFalse("nothing of it is kept to resume from", files.part.exists())
    }

    @Test
    fun aDifferentFileOnTheServerIsRefusedBeforeDownloading() = runBlocking {
        try {
            downloader(Server(total = 99)).run { }
            fail("a file of another size is not the pinned one")
        } catch (e: ModelDownloadProblem) {
            assertTrue(e.message!!.contains("not the one Fitaka expects"))
        }
        assertEquals(0L, files.part.length())
    }

    @Test
    fun theRealModelIsPinnedAndProgressIsTold() = runBlocking {
        assertEquals(3_659_530_240L, AssistantModel.SIZE_BYTES)
        assertTrue(AssistantModel.URL.contains("/resolve/${AssistantModel.COMMIT}/gemma-4-E4B-it.litertlm"))
        assertEquals("3.66 GB", AssistantModel.gigabytes(AssistantModel.SIZE_BYTES))
        val told = mutableListOf<Long>()
        downloader(Server()).run { told += it }
        assertEquals(0L, told.first())
        assertEquals(bytes.size.toLong(), told.last())
        assertTrue(files.file.length() == bytes.size.toLong())
    }

    // ---------- sorting imported lines ----------

    @Test
    fun theSorterKeepsOnlyTheOwnersCategoriesAndTheLinesItWasAsked() = runBlocking {
        val data = AssistantTestData()
        try {
            val expense = data.db.categoryDao().observeActive(CategoryKind.EXPENSE).first()
            val brain = ScriptedBrain { _, _ -> BrainTurn("") }
            var schema = ""
            brain.jsonAnswer = { _, s ->
                schema = s
                """{"picks":[{"line":3,"category":"Transport"},{"line":5,"category":"Food"},{"line":9,"category":"Food"},{"line":5,"category":"Gadgets"}]}"""
            }
            val picks = ImportSorter(brain).sort(
                listOf(LineToSort(3, "ANGKAS RIDE", moneyIn = false), LineToSort(5, "MANG INASAL", moneyIn = false)),
                expense, emptyList(),
            )
            // Line 9 was never asked about, and "Gadgets" is not one of the owner's categories.
            assertEquals(mapOf(3 to data.transport, 5 to data.food), picks)
            assertTrue(schema, schema.contains(""""enum":["Food","Transport","Other"]"""))
            // A model that answers with nonsense changes nothing.
            brain.jsonAnswer = { _, _ -> "not json" }
            assertEquals(emptyMap<Int, Long>(), ImportSorter(brain).sort(listOf(LineToSort(1, "X", false)), expense, emptyList()))
        } finally {
            data.close()
        }
    }
}
