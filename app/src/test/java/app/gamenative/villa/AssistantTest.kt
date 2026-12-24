package app.gamenative.villa

import com.anthropic.client.okhttp.AnthropicOkHttpClient
import com.anthropic.core.jsonMapper
import com.anthropic.models.beta.messages.BetaMessageParam
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.util.zip.GZIPOutputStream

@RunWith(RobolectricTestRunner::class)
class AssistantTest {

    @get:Rule val folder = TemporaryFolder()

    private fun log(text: String): File = folder.newFile("wine.log.gz").also { file ->
        GZIPOutputStream(file.outputStream()).use { it.write(text.toByteArray()) }
    }

    private fun view(log: File, header: JSONObject = JSONObject()) = object : GameView {
        override val reports = listOf(GameView.Report(1, header, mapOf("wine" to log)))
        override fun resolve(path: String): File? = null
        override fun list(path: String) = "[none]"
        override fun components() = "wine: proton-test"
    }

    private val config = JSONObject().put(
        "configs",
        JSONObject().put("wineVersion", "old").put("envVars", "WINEESYNC=1 WINEDLLOVERRIDES=gameinput=n,b").put("wincomponents", "vcrun2022=1,opengl=0"),
    )

    @Test
    fun searchCollapsesRepeatsAndKeepsLineNumbers() {
        val noise = (1..5000).joinToString("\n") { "0148:trace:seh:unwind frame ${it.toString(16).padStart(8, '0')}" }
        val file = log("first line\n0148:err:seh:first real fault c0000005\n$noise\nlast line")
        val found = LogReader.search(file, "seh", null, 0, 50, 1)
        assertTrue(found, found.startsWith("2: 0148:err:seh:first real fault"))
        assertTrue(found, found.contains("near-identical repeats hidden"))
        assertTrue(found.length < 2000)
        assertTrue(LogReader.tail(file, 1).endsWith("last line"))
        assertTrue(LogReader.search(file, "(", null, 0, 5, 1).startsWith("[invalid"))
    }

    @Test
    fun proposalCarriesCurrentValuesAndRejectsWhatTheAppCannotApply() {
        val tools = AgentTools(view(log("x"), config))
        fun change(key: String, to: String, name: String? = null) = JSONObject().put("key", key).put("to", to).put("why", "prova").apply { name?.let { put("name", it) } }
        val good = tools.run(
            "propose_fix",
            JSONObject().put("message", "ciao").put("rerun", true).put(
                "changes",
                JSONArray().put(change("wineVersion", "new")).put(change("envVars", "gameinput=n,b;a,c=b", "WINEDLLOVERRIDES")).put(change("wincomponents.vcrun2022", "0")),
            ),
        )
        assertFalse(good.text, good.isError)
        val changes = good.proposal!!.getJSONObject("suggestion").getJSONArray("changes")
        assertEquals("old", changes.getJSONObject(0).getString("from"))
        assertEquals("gameinput=n,b", changes.getJSONObject(1).getString("from"))
        assertEquals("1", changes.getJSONObject(2).getString("from"))
        assertTrue(tools.run("propose_fix", JSONObject().put("message", "x").put("changes", JSONArray().put(change("inventata", "1")))).isError)
    }

    private fun stream(stop: String, vararg blocks: JSONObject): MockResponse {
        val out = StringBuilder()
        fun event(type: String, data: JSONObject) = out.append("event: ").append(type).append("\ndata: ").append(data.put("type", type)).append("\n\n")
        val usage = JSONObject().put("input_tokens", 1000).put("output_tokens", 0).put("cache_read_input_tokens", 0).put("cache_creation_input_tokens", 0)
        event(
            "message_start",
            JSONObject().put(
                "message",
                JSONObject().put("id", "msg_1").put("type", "message").put("role", "assistant").put("model", ClaudeAgent.MODEL)
                    .put("content", JSONArray()).put("stop_reason", JSONObject.NULL).put("stop_sequence", JSONObject.NULL).put("usage", usage),
            ),
        )
        blocks.forEachIndexed { i, block ->
            val tool = block.getString("type") == "tool_use"
            val start = JSONObject(block.toString()).apply { if (tool) put("input", JSONObject()) else put("text", "") }
            event("content_block_start", JSONObject().put("index", i).put("content_block", start))
            val delta = if (tool) {
                JSONObject().put("type", "input_json_delta").put("partial_json", block.getJSONObject("input").toString())
            } else {
                JSONObject().put("type", "text_delta").put("text", block.getString("text"))
            }
            event("content_block_delta", JSONObject().put("index", i).put("delta", delta))
            event("content_block_stop", JSONObject().put("index", i))
        }
        event("message_delta", JSONObject().put("delta", JSONObject().put("stop_reason", stop).put("stop_sequence", JSONObject.NULL)).put("usage", JSONObject().put("output_tokens", 100)))
        event("message_stop", JSONObject())
        return MockResponse().setHeader("content-type", "text/event-stream").setBody(out.toString())
    }

    private fun tool(id: String, name: String, input: JSONObject) = JSONObject().put("type", "tool_use").put("id", id).put("name", name).put("input", input)

    @Test
    fun conversationRunsToolsThenStopsAtTheProposalAndSurvivesSaving() {
        val server = MockWebServer()
        server.enqueue(stream("tool_use", tool("t1", "search_log", JSONObject().put("log", "wine").put("pattern", "err"))))
        val change = JSONObject().put("key", "wineVersion").put("to", "new").put("why", "prova")
        server.enqueue(stream("tool_use", tool("t2", "propose_fix", JSONObject().put("message", "Cambio versione.").put("changes", JSONArray().put(change)))))
        server.enqueue(stream("end_turn", JSONObject().put("type", "text").put("text", "Bene.")))
        server.start()
        val client = AnthropicOkHttpClient.builder().apiKey("prova").baseUrl(server.url("/").toString().trimEnd('/')).maxRetries(0).build()
        val saved = mutableListOf<String>()
        val history = mutableListOf(BetaMessageParam.ofUser("Run 1"))
        val steps = mutableListOf<String>()
        val agent = ClaudeAgent(client, AgentTools(view(log("0001:err:module boom"), config)))
        val reply = agent.reply(history, { saved += jsonMapper().writeValueAsString(it) }, { steps += it }, { false })

        assertEquals("Cambio versione.", reply.text)
        assertNotNull(reply.suggestion)
        assertEquals(listOf("Cerco nel registro", "Preparo la modifica"), steps)
        assertEquals(0.012, reply.dollars, 1e-9)
        assertEquals(5, history.size)

        val first = server.takeRequest()
        assertEquals("Bearer prova", first.getHeader("Authorization"))
        val body = JSONObject(first.body.readUtf8())
        assertEquals(ClaudeAgent.MODEL, body.getString("model"))
        assertEquals("default", body.getString("fallbacks"))
        assertEquals(8, body.getJSONArray("tools").length())
        val second = JSONObject(server.takeRequest().body.readUtf8()).getJSONArray("messages")
        assertTrue(second.getJSONObject(2).toString(), second.getJSONObject(2).toString().contains("err:module boom"))

        val restored = saved.map { jsonMapper().readValue(it, BetaMessageParam::class.java) }.toMutableList()
        assertFalse(LocalRelay.dropInterruptedTurn(restored))
        restored.add(0, BetaMessageParam.ofUser("Run 1"))
        restored += BetaMessageParam.ofUser("grazie")
        val answer = agent.reply(restored, {}, {}, { false })
        assertEquals("Bene.", answer.text)
        assertNull(answer.suggestion)
        val third = JSONObject(server.takeRequest().body.readUtf8()).getJSONArray("messages")
        assertEquals(second.getJSONObject(1).toString(), third.getJSONObject(1).toString())
        server.shutdown()
    }

    @Test
    fun interruptedToolRequestIsDropped() {
        val pending = """{"role":"assistant","content":[{"type":"tool_use","id":"t1","name":"read_log","input":{}}]}"""
        val history = mutableListOf(BetaMessageParam.ofUser("a"), jsonMapper().readValue(pending, BetaMessageParam::class.java))
        assertTrue(LocalRelay.dropInterruptedTurn(history))
        assertEquals(1, history.size)
    }

    @Test
    fun recognisesTheNativeBuildOfARealGame() {
        val dir = System.getenv("VILLA_NATIVA")?.let { File(it) }
        assumeTrue(dir != null)
        val native = PeInspector.inspect(File(dir, "WHGameArm.dll"))
        assertTrue(native.architecture, native.architecture.startsWith("ARM64EC"))
        assertTrue(native.imports.contains("VCRUNTIME140.dll"))
        assertEquals("x64", PeInspector.inspect(File(dir, "KingdomCome.exe")).architecture)
    }

    @Test
    fun overviewOfARealCrashStaysShort() {
        val file = System.getenv("VILLA_LOG")?.let { File(it) }
        assumeTrue(file != null)
        val text = LogReader.overview(file!!)
        println(text)
        println(LogReader.search(file, "dispatch_exception code=", null, 3, 6, 1))
        assertTrue(text.length < 14_000)
        assertTrue(text.contains("VCRUNTIME140.dll", ignoreCase = true))
    }
}
