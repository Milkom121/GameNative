package app.gamenative.villa

import app.gamenative.api.SupportSuggestion
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Quello che l'assistente può vedere di una partita. Tutto in sola lettura. */
interface GameView {
    val reports: List<Report>
    fun resolve(path: String): File?
    fun list(path: String): String
    fun components(): String

    class Report(val number: Int, val header: JSONObject, val files: Map<String, File>)
}

class ToolSpec(
    val name: String,
    val description: String,
    val properties: Map<String, Map<String, Any>>,
    val required: List<String>,
)

class ToolResult(val text: String, val isError: Boolean = false, val proposal: JSONObject? = null)

class AgentTools(private val game: GameView) {

    val specs: List<ToolSpec> = listOf(
        ToolSpec(
            "log_overview",
            "Overview of one log of a run: number of lines, libraries loaded and whether they are native or built into Wine, " +
                "first error lines, most repeated lines. Start here.",
            mapOf("log" to LOG, "run" to RUN),
            listOf("log"),
        ),
        ToolSpec(
            "search_log",
            "Search a log with a case-insensitive regular expression. Near-identical repeats are collapsed. " +
                "Use exclude to drop noise and context to see the surrounding lines.",
            mapOf(
                "log" to LOG,
                "run" to RUN,
                "pattern" to text("Regular expression"),
                "exclude" to text("Lines matching this expression are ignored, also in the context"),
                "context" to number("Lines of context, 0-15"),
                "max" to number("Maximum matches shown, 1-200"),
                "from_line" to number("Start from this line"),
            ),
            listOf("log", "pattern"),
        ),
        ToolSpec(
            "read_log",
            "Read consecutive lines of a log. Without start_line it returns the last lines.",
            mapOf("log" to LOG, "run" to RUN, "start_line" to number("First line, from 1"), "count" to number("How many lines, up to 400")),
            listOf("log"),
        ),
        ToolSpec(
            "list_files",
            "List a folder. Paths are relative to the game folder ('.' is its root); %WINEPREFIX%/drive_c/windows/system32 " +
                "and the other tokens %APPDATA%, %LOCALAPPDATA%, %DOCUMENTS% reach the Windows environment.",
            mapOf("path" to text("Folder")),
            listOf("path"),
        ),
        ToolSpec(
            "inspect_executable",
            "Processor architecture (x64, ARM64EC, ARM64, 32-bit) and imported libraries of an .exe or .dll. Same paths as list_files.",
            mapOf("path" to text("File")),
            listOf("path"),
        ),
        ToolSpec(
            "read_text_file",
            "Read the first 12,000 characters of a small text or configuration file. Same paths as list_files.",
            mapOf("path" to text("File")),
            listOf("path"),
        ),
        ToolSpec(
            "list_components",
            "Versions of Wine/Proton, FEXCore, Box64, DXVK, VKD3D and graphics drivers that this app can install.",
            emptyMap(),
            emptyList(),
        ),
        ToolSpec(
            "propose_fix",
            "Propose settings changes to the user, who sees them as a card and decides whether to apply them; the previous settings can be " +
                "restored with one tap. It ends your turn. Change as little as possible, one hypothesis at a time.",
            mapOf(
                "message" to text("Your message to the user, in Italian: what is wrong, what you change, what they should see"),
                "changes" to mapOf(
                    "type" to "array",
                    "description" to "Up to 20 changes. Keys: " + SupportSuggestion.TOP_LEVEL_KEYS.joinToString() +
                        "; sub-keys such as dxwrapperConfig.version, graphicsDriverConfig.version, wincomponents.vcrun2022 (0 = built into Wine, 1 = native); " +
                        "envVars with name and op for an environment variable.",
                    "items" to mapOf(
                        "type" to "object",
                        "properties" to mapOf(
                            "key" to text("Setting"),
                            "name" to text("Variable name, only when key is envVars"),
                            "op" to mapOf("type" to "string", "enum" to listOf("set", "unset"), "description" to "Only when key is envVars"),
                            "to" to text("New value"),
                            "why" to text("Reason in one short sentence, in Italian"),
                        ),
                        "required" to listOf("key", "why"),
                    ),
                ),
                "rerun" to mapOf("type" to "boolean", "description" to "Ask the user to start the game again with logging, to check the result"),
                "channels" to mapOf(
                    "type" to "array",
                    "items" to mapOf("type" to "string"),
                    "description" to "Extra Wine debug channels for that run, for example +seh. Leave empty unless you need them.",
                ),
            ),
            listOf("message", "changes"),
        ),
    )

    fun describe(name: String, input: JSONObject): String = when (name) {
        "log_overview" -> "Leggo il registro della partita"
        "search_log" -> "Cerco nel registro"
        "read_log" -> "Leggo una parte del registro"
        "list_files" -> "Guardo i file del gioco"
        "inspect_executable" -> "Esamino " + input.optString("path").substringAfterLast('/').substringAfterLast('\\').take(40)
        "read_text_file" -> "Leggo un file di impostazioni"
        "list_components" -> "Controllo i componenti disponibili"
        "propose_fix" -> "Preparo la modifica"
        else -> "Sto lavorando"
    }

    fun run(name: String, input: JSONObject): ToolResult = try {
        when (name) {
            "log_overview" -> withLog(input) { ToolResult(LogReader.overview(it)) }
            "search_log" -> withLog(input) {
                val pattern = input.optString("pattern")
                if (pattern.isBlank()) {
                    ToolResult("pattern is missing", true)
                } else {
                    ToolResult(
                        LogReader.search(
                            it,
                            pattern,
                            input.optString("exclude"),
                            input.optInt("context", 0),
                            input.optInt("max", 40),
                            input.optInt("from_line", 1),
                        ),
                    )
                }
            }
            "read_log" -> withLog(input) {
                val count = input.optInt("count", 80)
                ToolResult(if (input.has("start_line")) LogReader.read(it, input.optInt("start_line", 1), count) else LogReader.tail(it, count))
            }
            "list_files" -> ToolResult(game.list(input.optString("path", ".")))
            "inspect_executable" -> withFile(input) { file ->
                val info = PeInspector.inspect(file)
                ToolResult("${file.name}, ${info.size} bytes\nArchitecture: ${info.architecture}\nImports: ${info.imports.joinToString()}")
            }
            "read_text_file" -> withFile(input) { file ->
                if (file.length() > MAX_TEXT_FILE) {
                    ToolResult("the file is ${file.length()} bytes: too large", true)
                } else {
                    ToolResult(file.readText().take(12_000))
                }
            }
            "list_components" -> ToolResult(game.components())
            "propose_fix" -> propose(input)
            else -> ToolResult("unknown tool $name", true)
        }
    } catch (e: Exception) {
        ToolResult("${e.javaClass.simpleName}: ${e.message}", true)
    }

    private fun withLog(input: JSONObject, block: (File) -> ToolResult): ToolResult {
        val number = input.optInt("run", game.reports.lastOrNull()?.number ?: 0)
        val report = game.reports.firstOrNull { it.number == number }
            ?: return ToolResult("there is no run $number; available: ${game.reports.joinToString { it.number.toString() }.ifEmpty { "none" }}", true)
        val name = input.optString("log")
        val file = report.files[name] ?: return ToolResult("run $number has no '$name' log; available: ${report.files.keys.joinToString()}", true)
        return block(file)
    }

    private fun withFile(input: JSONObject, block: (File) -> ToolResult): ToolResult {
        val path = input.optString("path")
        val file = game.resolve(path)?.takeIf { it.isFile } ?: return ToolResult("file not found: $path", true)
        return block(file)
    }

    private fun propose(input: JSONObject): ToolResult {
        val message = input.optString("message").trim()
        val changes = input.optJSONArray("changes") ?: JSONArray()
        if (message.isEmpty()) return ToolResult("message is missing", true)
        val config = game.reports.lastOrNull()?.header?.optJSONObject("configs")
        val list = JSONArray()
        for (i in 0 until changes.length()) {
            val item = changes.optJSONObject(i) ?: return ToolResult("change $i is not an object", true)
            list.put(JSONObject(item.toString()).put("from", current(config, item) ?: JSONObject.NULL))
        }
        val suggestion = JSONObject().put("v", 1).put("changes", list).put("rerun", input.optBoolean("rerun", false))
        input.optJSONArray("channels")?.takeIf { it.length() > 0 }?.let { suggestion.put("run", JSONObject().put("channels", it)) }
        val parsed = SupportSuggestion.parse(suggestion) ?: return ToolResult("nothing to propose: add a change or set rerun", true)
        if (!parsed.applicable) {
            val bad = parsed.changes.filterNot { SupportSuggestion.isValid(it) }.joinToString { it.key + (it.name?.let { n -> " $n" } ?: "") }
            return ToolResult("the app cannot apply this proposal; invalid or duplicate changes: ${bad.ifEmpty { "duplicates or too many" }}", true)
        }
        return ToolResult("proposed", proposal = JSONObject().put("text", message).put("suggestion", suggestion))
    }

    private fun current(config: JSONObject?, change: JSONObject): String? {
        if (config == null) return null
        val key = change.optString("key")
        if (key == SupportSuggestion.ENV_KEY) {
            val name = change.optString("name")
            return config.optString("envVars").split(' ').firstOrNull { it.startsWith("$name=") }?.substringAfter('=')
        }
        val sub = key.substringAfter('.', "")
        if (sub.isEmpty()) return config.opt(key)?.toString()
        return config.optString(key.substringBefore('.')).split(',').firstOrNull { it.startsWith("$sub=") }?.substringAfter('=')
    }

    private companion object {
        const val MAX_TEXT_FILE = 512 * 1024L
        val LOG = mapOf(
            "type" to "string",
            "enum" to listOf("wine", "logcat", "exit_trace", "perf"),
            "description" to "wine: the Windows side; logcat: Android; exit_trace: native crash; perf: performance samples",
        )
        val RUN = number("Run number; the latest when omitted")
        fun text(description: String): Map<String, Any> = mapOf("type" to "string", "description" to description)
        fun number(description: String): Map<String, Any> = mapOf("type" to "integer", "description" to description)
    }
}
