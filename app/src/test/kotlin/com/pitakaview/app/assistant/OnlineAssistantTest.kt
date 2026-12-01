package com.pitakaview.app.assistant

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.pitakaview.app.data.prefs.AssistantEngine
import com.pitakaview.app.data.prefs.SettingsRepository
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Where the assistant thinks (online or on the phone), and the owner's Cloudflare key: kept, checked and sealed. */
class OnlineAssistantTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val data = AssistantTestData()
    private val storeJob = Job()
    private val settings by lazy {
        SettingsRepository(PreferenceDataStoreFactory.create(scope = CoroutineScope(Dispatchers.IO + storeJob), produceFile = { File(tmp.root, "settings.preferences_pb") }))
    }
    private val files by lazy { ModelFiles(File(tmp.root, "assistant")) }
    private val downloads = FakeModelDownloads()
    private val keyFile by lazy { File(tmp.root, "no_backup/assistant-cloud-key.json") }

    /** Seals by scrambling, so a token in the file never reads as itself. */
    private object Scramble : Secrets {
        override fun seal(plain: ByteArray) = plain.map { (it.toInt() xor 0x33).toByte() }.toByteArray()
        override fun open(sealed: ByteArray) = seal(sealed)
    }

    private val keys by lazy { CloudKeyStore(keyFile, Scramble) }

    /** A brain that says which one it is, and counts being let go. */
    private class Named(val name: String) : Brain {
        var releases = 0
        override suspend fun chat(system: String, tools: List<ToolSpec>, history: List<ChatTurn>) = object : BrainChat {
            override suspend fun send(text: String) = BrainTurn(name)
            override suspend fun sendToolResults(results: List<ToolResult>) = BrainTurn(name)
            override fun close() {}
        }
        override suspend fun json(system: String, prompt: String, schemaJson: String) = name
        override suspend fun readImage(system: String, images: List<ByteArray>, prompt: String, schemaJson: String) = name
        override suspend fun release() {
            releases++
        }
    }

    private val phone = Named("phone")
    private val cloud = Named("cloud")
    private var check: suspend (CloudKey) -> Unit = {}
    private val checked = mutableListOf<CloudKey>()

    private val assistant by lazy {
        Assistant(
            settings, files, downloads = { downloads }, phoneBrain = { phone }, cloudBrain = { cloud },
            cloudKeys = keys, checkKey = { checked += it; check(it) },
            tools = data.tools(), today = { data.today },
        )
    }

    private val key = CloudKey("0123456789abcdef0123456789abcdef", "tok_abcdefghijklmnopqrstuvwxyz0123456789")

    @After
    fun close() = runBlocking {
        storeJob.cancelAndJoin()
        data.close()
    }

    @Test
    fun `online is the default, and it needs a key before it is ready`() = runBlocking {
        assistant.turnOn()
        assertEquals(AssistantEngine.ONLINE, assistant.engine.first())
        assertEquals(ModelState.NeedsKey, assistant.model.first())
        assertFalse(assistant.ready.first())
        assertEquals("turning it on online downloads nothing", 0, downloads.starts)

        assertNull(assistant.saveKey(key))
        assertEquals(listOf(key), checked)
        assertEquals(ModelState.Ready, assistant.model.first())
        assertTrue(assistant.ready.first())
        assertEquals("cdef", assistant.savedAccountEnd())
    }

    @Test
    fun `a key Cloudflare turns down is not kept, one it could not check, or that hit today's limit, is`() = runBlocking {
        check = { throw CloudProblem.BadKey() }
        assertEquals(AssistantText.CLOUD_BAD_KEY, assistant.saveKey(key))
        assertFalse(keys.isSaved.first())

        check = { throw CloudProblem.Offline() }
        assertEquals(AssistantText.CLOUD_SAVED_UNCHECKED, assistant.saveKey(key))
        assertTrue(keys.isSaved.first())

        assistant.removeKey()
        assertFalse(keys.isSaved.first())
        check = { throw CloudProblem.DailyLimit("8:00 AM") }
        assertEquals(AssistantText.cloudDailyLimit("8:00 AM"), assistant.saveKey(key))
        assertTrue(keys.isSaved.first())
    }

    @Test
    fun `questions go to the brain the owner chose, and a switch counts at once`() = runBlocking {
        val agentBrain = assistant.brain
        assertEquals("cloud", agentBrain.chat("s", emptyList()).send("hi").text)
        assertEquals("cloud", agentBrain.json("s", "p", "{}"))

        assistant.setEngine(AssistantEngine.PHONE)
        assertEquals("phone", agentBrain.chat("s", emptyList()).send("hi").text)
        assertEquals("phone", agentBrain.readImage("s", listOf(byteArrayOf(1)), "p", "{}"))
    }

    @Test
    fun `moving online lets the phone model out of memory, moving to the phone starts its download only when on`() = runBlocking {
        assistant.setEngine(AssistantEngine.PHONE)
        assertEquals("off: nothing downloads", 0, downloads.starts)
        assistant.setEngine(AssistantEngine.ONLINE)
        assertEquals(1, phone.releases)

        assistant.turnOn()
        assistant.setEngine(AssistantEngine.PHONE)
        assertEquals(1, downloads.starts)
        assertEquals(ModelState.Waiting, assistant.model.first())

        modelOnPhone(files)
        assistant.setEngine(AssistantEngine.ONLINE)
        assistant.setEngine(AssistantEngine.PHONE)
        assertEquals("a model already there is not downloaded again", 1, downloads.starts)
        assertEquals(ModelState.Ready, assistant.model.first())
    }

    @Test
    fun `removing the phone model keeps the assistant on and online`() = runBlocking {
        assistant.turnOn()
        assistant.saveKey(key)
        modelOnPhone(files)
        assertEquals(ModelState.Ready, assistant.phoneModel.first())

        assistant.removePhoneModel()

        assertFalse(files.file.exists())
        assertEquals(1, downloads.cancels)
        assertEquals(1, phone.releases)
        assertEquals(ModelState.Missing, assistant.phoneModel.first())
        assertTrue(assistant.on.first())
        assertEquals("online still ready", ModelState.Ready, assistant.model.first())
    }

    @Test
    fun `the key is kept sealed, survives a restart, and is gone after Remove`() = runBlocking {
        keys.save(key)
        val written = keyFile.readText()
        assertFalse("the token is not in the file as it is", written.contains(key.token))
        assertTrue(written.contains(key.accountId))

        val again = CloudKeyStore(keyFile, Scramble)
        assertEquals(key, again.load())
        assertTrue(again.isSaved.first())

        again.clear()
        assertFalse(keyFile.exists())
        assertNull(CloudKeyStore(keyFile, Scramble).load())
    }

    @Test
    fun `a key sealed elsewhere, or a damaged file, counts as no key`() = runBlocking {
        keys.save(key)
        val otherPhone = object : Secrets {
            override fun seal(plain: ByteArray) = plain
            override fun open(sealed: ByteArray): ByteArray = throw javax.crypto.AEADBadTagException("not this phone's key")
        }
        assertNull(CloudKeyStore(keyFile, otherPhone).load())
        assertFalse(CloudKeyStore(keyFile, otherPhone).isSaved.first())

        keyFile.writeText("{not json")
        assertNull(CloudKeyStore(keyFile, Scramble).load())
    }
}
