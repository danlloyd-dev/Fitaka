package com.pitakaview.app.assistant

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.sun.net.httpserver.HttpServer
import java.io.IOException
import java.net.InetSocketAddress
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** The online brain against a pretend Cloudflare: what Fitaka sends, and how each answer and failure is read. */
class CloudflareBrainTest {
    private val key = CloudKey("0123456789abcdef0123456789abcdef", "tok_abcdefghijklmnopqrstuvwxyz0123456789")

    /** Records each request and answers with the next scripted reply. */
    private class FakeCloudflare(vararg replies: CloudReply) : CloudPost {
        val urls = mutableListOf<String>()
        val tokens = mutableListOf<String>()
        val bodies = mutableListOf<JsonObject>()
        private val queue = ArrayDeque(replies.toList())
        override fun post(url: String, token: String, body: String): CloudReply {
            urls += url
            tokens += token
            bodies += JsonParser.parseString(body).asJsonObject
            return queue.removeFirst()
        }
    }

    private fun ok(result: String) = CloudReply(200, """{"result":$result,"success":true,"errors":[],"messages":[]}""")
    private fun chatAnswer(content: String) = ok("""{"choices":[{"index":0,"message":{"role":"assistant","content":"$content"},"finish_reason":"stop"}]}""")

    private fun brain(http: CloudPost, key: CloudKey? = this.key) = CloudflareBrain(
        key = { key }, http = http,
        zone = { ZoneId.of("Asia/Manila") }, now = { Instant.parse("2026-11-30T10:00:00Z") },
    )

    private val spending = ToolSpec("spending", "Money spent in a period", listOf(ToolParamSpec("period", "this_month, last_month…", required = true)))

    @Test
    fun `a question goes to the owner's account and Gemma 4, with the tools and without thinking out loud`() = runBlocking {
        val cf = FakeCloudflare(chatAnswer("Hello po!"))
        val turn = brain(cf).chat("You are the helper.", listOf(spending)).send("Kumusta?")

        assertEquals("Hello po!", turn.text)
        assertTrue(turn.toolCalls.isEmpty())
        assertEquals("https://api.cloudflare.com/client/v4/accounts/0123456789abcdef0123456789abcdef/ai/run/@cf/google/gemma-4-26b-a4b-it", cf.urls.single())
        assertEquals(key.token, cf.tokens.single())
        val body = cf.bodies.single()
        val messages = body.getAsJsonArray("messages")
        assertEquals("system", messages[0].asJsonObject.get("role").asString)
        assertEquals("You are the helper.", messages[0].asJsonObject.get("content").asString)
        assertEquals("user", messages[1].asJsonObject.get("role").asString)
        assertEquals("Kumusta?", messages[1].asJsonObject.get("content").asString)
        val tool = body.getAsJsonArray("tools")[0].asJsonObject
        assertEquals("function", tool.get("type").asString)
        assertEquals("spending", tool.getAsJsonObject("function").get("name").asString)
        assertEquals("period", tool.getAsJsonObject("function").getAsJsonObject("parameters").getAsJsonArray("required")[0].asString)
        assertFalse(body.getAsJsonObject("chat_template_kwargs").get("enable_thinking").asBoolean)
        assertEquals(CloudflareBrain.CHAT_TOKENS, body.get("max_completion_tokens").asInt)
        assertFalse("no JSON format on a chat", body.has("response_format"))
    }

    @Test
    fun `a tool call is read, run by Fitaka, and its result goes back tied to the call`() = runBlocking {
        val cf = FakeCloudflare(
            ok("""{"choices":[{"message":{"role":"assistant","content":null,"tool_calls":[{"id":"call_7","type":"function","function":{"name":"spending","arguments":"{\"period\":\"this_month\",\"top\":3}"}}]},"finish_reason":"tool_calls"}]}"""),
            chatAnswer("You spent it on food."),
        )
        val chat = brain(cf).chat("system", listOf(spending))
        val first = chat.send("How much did I spend?")
        val call = first.toolCalls.single()
        assertEquals("spending", call.name)
        assertEquals("this_month", call.arguments["period"])
        assertEquals(3.0, call.arguments["top"])

        val second = chat.sendToolResults(listOf(ToolResult("spending", mapOf("total" to "₱1,400.50"))))
        assertEquals("You spent it on food.", second.text)
        val sent = cf.bodies[1].getAsJsonArray("messages")
        // system, user, the assistant's call, then the tool's answer with the call's id.
        val asked = sent[2].asJsonObject
        assertEquals("assistant", asked.get("role").asString)
        assertEquals("call_7", asked.getAsJsonArray("tool_calls")[0].asJsonObject.get("id").asString)
        val answered = sent[3].asJsonObject
        assertEquals("tool", answered.get("role").asString)
        assertEquals("call_7", answered.get("tool_call_id").asString)
        assertEquals("₱1,400.50", JsonParser.parseString(answered.get("content").asString).asJsonObject.get("total").asString)
    }

    @Test
    fun `Workers AI's older answer shape is read too`() = runBlocking {
        val cf = FakeCloudflare(ok("""{"response":"","tool_calls":[{"name":"spending","arguments":{"period":"last_month"}}]}"""))
        val turn = brain(cf).chat("system", listOf(spending)).send("Last month?")
        assertEquals("spending", turn.toolCalls.single().name)
        assertEquals("last_month", turn.toolCalls.single().arguments["period"])
    }

    @Test
    fun `a JSON question asks for the schema and returns the answer, also when it comes back as an object`() = runBlocking {
        val schema = """{"type":"object","properties":{"picks":{"type":"array"}},"required":["picks"]}"""
        val cf = FakeCloudflare(
            chatAnswer("""{\"picks\":[]}"""),
            ok("""{"response":{"picks":[{"line":1,"category":"Food"}]}}"""),
        )
        val b = brain(cf)
        assertEquals("""{"picks":[]}""", b.json("Sort these.", "1: Jollibee", schema))
        val second = JsonParser.parseString(b.json("Sort these.", "1: Jollibee", schema)).asJsonObject
        assertEquals("Food", second.getAsJsonArray("picks")[0].asJsonObject.get("category").asString)

        val format = cf.bodies[0].getAsJsonObject("response_format")
        assertEquals("json_schema", format.get("type").asString)
        assertEquals(JsonParser.parseString(schema), format.getAsJsonObject("json_schema").get("schema"))
        assertEquals(CloudflareBrain.SORT_TOKENS, cf.bodies[0].get("max_completion_tokens").asInt)
    }

    @Test
    fun `a screenshot goes as words first, then the picture as a data URL`() = runBlocking {
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 1, 2, 3)
        val png = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 9)
        val cf = FakeCloudflare(chatAnswer("{}"), chatAnswer("{}"))
        val b = brain(cf)
        b.readImage("Copy the screen.", listOf(jpeg), "What does it show?", """{"type":"object"}""")
        b.readImage("Copy the screen.", listOf(png), "What does it show?", """{"type":"object"}""")

        val parts = cf.bodies[0].getAsJsonArray("messages")[1].asJsonObject.getAsJsonArray("content")
        assertEquals("text", parts[0].asJsonObject.get("type").asString)
        assertEquals("What does it show?", parts[0].asJsonObject.get("text").asString)
        assertEquals("image_url", parts[1].asJsonObject.get("type").asString)
        assertEquals("data:image/jpeg;base64,/9j/4AECAw==", parts[1].asJsonObject.getAsJsonObject("image_url").get("url").asString)
        val pngUrl = cf.bodies[1].getAsJsonArray("messages")[1].asJsonObject.getAsJsonArray("content")[1].asJsonObject.getAsJsonObject("image_url").get("url").asString
        assertTrue(pngUrl, pngUrl.startsWith("data:image/png;base64,"))
        assertEquals(CloudflareBrain.PICTURE_TOKENS, cf.bodies[0].get("max_completion_tokens").asInt)
    }

    @Test
    fun `a tall screenshot goes as its parts in order, each read at full detail`() = runBlocking {
        val top = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 1)
        val bottom = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 2)
        val cf = FakeCloudflare(chatAnswer("{}"))
        brain(cf).readImage("Copy the screen.", listOf(top, bottom), "Two parts.", """{"type":"object"}""")
        val parts = cf.bodies.single().getAsJsonArray("messages")[1].asJsonObject.getAsJsonArray("content")
        assertEquals(3, parts.size())
        assertEquals("text", parts[0].asJsonObject.get("type").asString)
        val urls = (1..2).map { parts[it].asJsonObject.getAsJsonObject("image_url") }
        assertEquals("data:image/jpeg;base64,/9gB", urls[0].get("url").asString)
        assertEquals("data:image/jpeg;base64,/9gC", urls[1].get("url").asString)
        assertTrue(urls.all { it.get("detail").asString == "high" })
    }

    private suspend fun problem(reply: CloudReply?, key: CloudKey? = this.key): CloudProblem {
        val http = CloudPost { _, _, _ -> reply ?: throw IOException("no route to host") }
        try {
            brain(http, key).chat("system", emptyList()).send("Hi")
        } catch (e: CloudProblem) {
            return e
        }
        fail("expected a problem")
        error("unreachable")
    }

    @Test
    fun `each failure is told plainly, with when the free amount comes back in the owner's time`() = runBlocking {
        val limit = problem(CloudReply(429, """{"success":false,"errors":[{"code":3036,"message":"You have used up your daily free allocation of 10,000 neurons."}]}"""))
        assertTrue(limit is CloudProblem.DailyLimit)
        // Midnight UTC is 8:00 AM in Manila.
        assertEquals(AssistantText.cloudDailyLimit("8:00 AM"), limit.message)

        assertTrue(problem(CloudReply(429, """{"success":false,"errors":[{"code":3040,"message":"Capacity temporarily exceeded"}]}""")) is CloudProblem.Busy)
        assertTrue(problem(CloudReply(503, "upstream down")) is CloudProblem.Busy)
        assertTrue(problem(CloudReply(401, """{"success":false,"errors":[{"code":10000,"message":"Authentication error"}]}""")) is CloudProblem.BadKey)
        assertTrue(problem(CloudReply(403, """{"success":false,"errors":[{"code":10000,"message":"Authentication error"}]}""")) is CloudProblem.BadKey)
        val paid = problem(CloudReply(403, """{"success":false,"errors":[{"code":5035,"message":"This model requires a Workers Paid plan."}]}"""))
        assertTrue("a model refusal is not a bad key", paid is CloudProblem.Other)
        assertEquals(AssistantText.cloudOther("This model requires a Workers Paid plan."), paid.message)
        assertTrue(problem(CloudReply(200, """{"success":false,"errors":[{"code":5007,"message":"No such model"}]}""")) is CloudProblem.Other)
        assertTrue(problem(null) is CloudProblem.Offline)
        assertTrue(problem(chatAnswer("never sent"), key = null) is CloudProblem.NoKey)
    }

    @Test
    fun `the key check asks for a one-token answer`() = runBlocking {
        val cf = FakeCloudflare(chatAnswer("OK"))
        brain(cf).check()
        assertEquals(1, cf.bodies.single().get("max_completion_tokens").asInt)
    }

    @Test
    fun `the real HTTPS sender sends the token and JSON, and reads an error's body`() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        var auth: String? = null
        var type: String? = null
        var got = ""
        server.createContext("/client/v4/") { exchange ->
            auth = exchange.requestHeaders.getFirst("Authorization")
            type = exchange.requestHeaders.getFirst("Content-Type")
            got = exchange.requestBody.readBytes().toString(Charsets.UTF_8)
            val answer = """{"success":false,"errors":[{"code":3036,"message":"used up"}]}""".toByteArray()
            exchange.sendResponseHeaders(429, answer.size.toLong())
            exchange.responseBody.use { it.write(answer) }
        }
        server.start()
        try {
            val reply = HttpsCloudPost().post("http://127.0.0.1:${server.address.port}/client/v4/accounts/x/ai/run/m", "secret-token", """{"a":1}""")
            assertEquals(429, reply.status)
            assertTrue(reply.body, reply.body.contains("3036"))
            assertEquals("Bearer secret-token", auth)
            assertEquals("application/json", type)
            assertEquals("""{"a":1}""", got)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `a key prints without its token`() {
        val text = key.toString()
        assertFalse(text, text.contains(key.token))
        assertTrue(text.endsWith("…cdef)"))
    }

    @Test
    fun `the key's shape is checked before anything is sent`() {
        assertTrue(CloudKey.accountLooksRight("0123456789abcdef0123456789ABCDEF"))
        assertFalse(CloudKey.accountLooksRight("0123456789abcdef"))
        assertFalse(CloudKey.accountLooksRight("0123456789abcdef0123456789abcde!"))
        assertTrue(CloudKey.tokenLooksRight("tok_abcdefghijklmnopqrstuvwxyz0123456789"))
        assertFalse(CloudKey.tokenLooksRight("short"))
        assertFalse(CloudKey.tokenLooksRight("has a space inside the token abcdefghijk"))
    }
}
