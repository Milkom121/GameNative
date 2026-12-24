package app.gamenative.villa

import android.content.Context
import app.gamenative.api.SupportApi
import app.gamenative.utils.DebugReportUtils
import com.anthropic.core.jsonMapper
import com.anthropic.errors.AnthropicIoException
import com.anthropic.errors.AnthropicServiceException
import com.anthropic.errors.PaymentRequiredException
import com.anthropic.errors.PermissionDeniedException
import com.anthropic.errors.RateLimitException
import com.anthropic.errors.UnauthorizedException
import com.anthropic.models.beta.messages.BetaMessageParam
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import timber.log.Timber
import java.io.File
import java.io.InputStream
import java.time.Instant
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipInputStream

/**
 * Prende il posto del server di assistenza: conserva le conversazioni sul telefono, fa ragionare Claude e
 * restituisce gli stessi JSON che [SupportApi] sa già leggere, così la chat e le schede di modifica restano quelle dell'app.
 */
object LocalRelay {

    private const val TAG = "LocalRelay"
    private const val MAX_HEADER = 24_000
    private const val STAGE_THINKING = "analysing"
    private const val GAME_FILES = "game"

    private lateinit var app: Context
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val running = ConcurrentHashMap<String, Job>()
    private val lock = Any()

    fun init(context: Context) {
        app = context.applicationContext
        ClaudeKeyStore.load(app)
    }

    private val root: File get() = File(app.filesDir, "villa/conversations").apply { mkdirs() }

    private fun folder(id: String): File {
        require(id.matches(Regex("[a-z0-9-]{1,64}"))) { "bad id" }
        return File(root, id)
    }

    private fun now(): String = Instant.now().toString()

    private fun readConversation(id: String): JSONObject = JSONObject(File(folder(id), "conversation.json").readText())

    private fun writeAtomically(file: File, text: String) {
        val temporary = File(file.parentFile, file.name + ".tmp")
        temporary.writeText(text)
        if (!temporary.renameTo(file)) {
            file.delete()
            check(temporary.renameTo(file)) { "cannot write ${file.name}" }
        }
    }

    private fun update(id: String, change: JSONObject.() -> Unit): JSONObject = synchronized(lock) {
        readConversation(id).apply {
            change()
            writeAtomically(File(folder(id), "conversation.json"), toString())
        }
    }

    private fun messages(id: String): JSONArray {
        val file = File(folder(id), "messages.json")
        return if (file.exists()) JSONArray(file.readText()) else JSONArray()
    }

    private fun addMessage(id: String, kind: String, text: String, extra: JSONObject.() -> Unit = {}): JSONObject = synchronized(lock) {
        val all = messages(id)
        val message = JSONObject()
            .put("id", (all.optJSONObject(all.length() - 1)?.optLong("id") ?: 0L) + 1)
            .put("kind", kind)
            .put("text", text)
            .put("created_at", now())
        message.extra()
        all.put(message)
        writeAtomically(File(folder(id), "messages.json"), all.toString())
        update(id) { put("last_message_at", message.getString("created_at")) }
        message
    }

    /** Dopo una chiusura forzata resta scritto «sto analizzando», ma nessuno sta più lavorando. */
    private fun present(id: String): JSONObject {
        val conversation = readConversation(id)
        if (conversation.optString("state") == SupportApi.STATE_WAITING && running[id]?.isActive != true) {
            conversation.put("state", SupportApi.STATE_ANSWERED).put("progress", JSONObject.NULL)
        }
        return conversation
    }

    fun list(): String {
        val all = root.listFiles()?.filter { File(it, "conversation.json").exists() }?.mapNotNull { runCatching { present(it.name) }.getOrNull() }
        return JSONObject().put("conversations", JSONArray(all.orEmpty().sortedByDescending { it.optString("last_message_at") })).toString()
    }

    fun get(id: String): String = JSONObject().put("conversation", present(id)).toString()

    fun messagesAfter(id: String, after: Long, limit: Int): String {
        val all = messages(id)
        val page = (0 until all.length()).map { all.getJSONObject(it) }.filter { it.getLong("id") > after }.take(limit)
        return JSONObject()
            .put("messages", JSONArray(page))
            .put("cursor", page.lastOrNull()?.getLong("id") ?: after)
            .put("conversation", present(id))
            .toString()
    }

    fun create(report: JSONObject, logFile: File, perfFile: File?, logcatFile: File?, prepare: (File) -> Unit = {}): String {
        val id = UUID.randomUUID().toString()
        folder(id).mkdirs()
        val created = now()
        writeAtomically(
            File(folder(id), "conversation.json"),
            JSONObject()
                .put("id", id)
                .put("game", report.optString("gameName"))
                .put("app_id", report.optString("appId"))
                .put("tier", "pro")
                .put("state", SupportApi.STATE_WAITING)
                .put("outcome", JSONObject.NULL)
                .put("created_at", created)
                .put("last_message_at", created)
                .put("composer", JSONObject().put("allowed", true))
                .toString(),
        )
        val number = keepRun(id, report, logFile, perfFile, logcatFile)
        prepare(File(folder(id), "runs/$number"))
        val text = report.optString("issueText").trim()
        addMessage(id, SupportApi.KIND_USER, text) { put("report", true) }
        answer(id, runIntroduction(number, report, text))
        return get(id)
    }

    /** Apre un rapporto salvato in uno zip: header.json, i registri e, se ci sono, alcuni file del gioco nella cartella game. */
    fun importReport(source: InputStream): String {
        val temporary = File(app.cacheDir, "villa-report-${UUID.randomUUID()}").apply { mkdirs() }
        try {
            val base = temporary.canonicalPath + File.separator
            ZipInputStream(source.buffered()).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    val target = File(temporary, entry.name)
                    require(target.canonicalPath.startsWith(base)) { "bad entry" }
                    if (entry.isDirectory) continue
                    target.parentFile?.mkdirs()
                    target.outputStream().use { zip.copyTo(it) }
                }
            }
            val header = JSONObject(File(temporary, "header.json").readText())
            fun part(name: String) = File(temporary, name).takeIf { it.isFile }
            val conversation = create(header, requireNotNull(part("wine.log.gz")) { "no log" }, part("perf.json"), part("logcat.log.gz")) { run ->
                File(temporary, GAME_FILES).takeIf { it.isDirectory }?.copyRecursively(File(run, GAME_FILES), overwrite = true)
            }
            return JSONObject(conversation).getJSONObject("conversation").getString("id")
        } finally {
            temporary.deleteRecursively()
        }
    }

    fun post(id: String, text: String): String {
        val message = addMessage(id, SupportApi.KIND_USER, text)
        answer(id, text)
        return JSONObject().put("message", message).put("conversation", present(id)).toString()
    }

    fun addRun(id: String, text: String?, report: JSONObject?, logFile: File?, perfFile: File?, logcatFile: File?): String {
        val header = report ?: JSONObject()
        val number = keepRun(id, header, logFile, perfFile, logcatFile)
        val message = addMessage(id, SupportApi.KIND_USER, text.orEmpty()) { put("report", true) }
        answer(id, runIntroduction(number, header, text.orEmpty()))
        return JSONObject().put("message", message).put("conversation", present(id)).toString()
    }

    fun outcome(id: String, solved: Boolean): String {
        update(id) { put("outcome", solved).put("state", if (solved) SupportApi.STATE_SOLVED else SupportApi.STATE_ANSWERED) }
        addMessage(id, SupportApi.KIND_NOTICE, "") { put("notice", JSONObject().put("type", "outcome").put("solved", solved)) }
        return get(id)
    }

    /** L'app cancella il rapporto appena lo crede spedito: qui se ne tiene una copia. */
    private fun keepRun(id: String, report: JSONObject, logFile: File?, perfFile: File?, logcatFile: File?): Int {
        val runs = File(folder(id), "runs").apply { mkdirs() }
        val number = (runs.listFiles()?.mapNotNull { it.name.toIntOrNull() }?.maxOrNull() ?: 0) + 1
        val target = File(runs, number.toString()).apply { mkdirs() }
        File(target, "header.json").writeText(report.toString())
        mapOf(
            "wine.log.gz" to logFile,
            "logcat.log.gz" to logcatFile,
            "perf.json" to perfFile,
            "exit_trace.txt" to DebugReportUtils.exitTraceBeside(logFile),
        ).forEach { (name, source) -> source?.takeIf { it.isFile }?.copyTo(File(target, name), overwrite = true) }
        return number
    }

    private fun runs(id: String): List<GameView.Report> =
        File(folder(id), "runs").listFiles().orEmpty().mapNotNull { dir ->
            val number = dir.name.toIntOrNull() ?: return@mapNotNull null
            GameView.Report(
                number = number,
                header = runCatching { JSONObject(File(dir, "header.json").readText()) }.getOrDefault(JSONObject()),
                files = mapOf("wine" to "wine.log.gz", "logcat" to "logcat.log.gz", "perf" to "perf.json", "exit_trace" to "exit_trace.txt")
                    .mapValues { File(dir, it.value) }.filterValues { it.isFile },
            )
        }.sortedBy { it.number }

    internal fun runIntroduction(number: Int, header: JSONObject, text: String): String = buildString {
        append("Run ").append(number).append(" of the game. Header:\n").append(header.toString(1).take(MAX_HEADER))
        append("\n\nWhat the user wrote: ").append(text.ifBlank { "nothing" })
    }

    private fun answer(id: String, prompt: String) {
        val previous = running[id]
        update(id) { put("state", SupportApi.STATE_WAITING).put("progress", progress(null)) }
        running[id] = scope.launch {
            previous?.join()
            runAgent(id, prompt)
        }
    }

    private fun progress(detail: String?): JSONObject {
        val time = System.currentTimeMillis()
        return JSONObject().put("stage", STAGE_THINKING).put("startedAt", time).put("updatedAt", time).put("detail", detail ?: JSONObject.NULL)
    }

    private fun runAgent(id: String, prompt: String) {
        val transcript = File(folder(id), "transcript.jsonl")
        val mapper = jsonMapper()
        val job = running[id]
        try {
            val key = ClaudeKeyStore.read(app) ?: throw MissingKey()
            val history = if (transcript.exists()) {
                transcript.readLines().filter { it.isNotBlank() }.map { mapper.readValue(it, BetaMessageParam::class.java) }.toMutableList()
            } else {
                mutableListOf()
            }
            val keep: (BetaMessageParam) -> Unit = { transcript.appendText(mapper.writeValueAsString(it) + "\n") }
            if (dropInterruptedTurn(history)) {
                writeAtomically(transcript, history.joinToString("") { mapper.writeValueAsString(it) + "\n" })
            }
            BetaMessageParam.ofUser(prompt).let {
                history += it
                keep(it)
            }
            val conversation = readConversation(id)
            val tools = AgentTools(PhoneGameView(app, conversation.optString("app_id").ifEmpty { null }, runs(id), File(folder(id), "runs/1/$GAME_FILES")))
            val client = ClaudeAgent.client(key)
            val reply = try {
                ClaudeAgent(client, tools).reply(
                    history = history,
                    onAppend = keep,
                    onStep = { step -> update(id) { put("progress", progress(step)) } },
                    isCancelled = { job?.isActive == false },
                )
            } finally {
                client.close()
            }
            val cost = String.format(Locale.ITALY, "%.2f", reply.dollars)
            addMessage(id, SupportApi.KIND_AGENT, reply.text.ifBlank { "Non ho una risposta utile. Prova a descrivermi meglio cosa succede." } + "\n\nCosto: circa $cost \$") {
                reply.suggestion?.let { put("suggestion", it) }
            }
        } catch (e: Exception) {
            Timber.tag(TAG).w(e, "The assistant stopped")
            addMessage(id, SupportApi.KIND_AGENT, explain(e))
        } finally {
            update(id) { put("state", SupportApi.STATE_ANSWERED).put("progress", JSONObject.NULL) }
        }
    }

    /** Una storia che finisce con uno strumento richiesto e mai eseguito verrebbe rifiutata: si toglie quell'ultima richiesta. */
    internal fun dropInterruptedTurn(history: MutableList<BetaMessageParam>): Boolean {
        val last = history.lastOrNull()?.takeIf { it.isAssistant() } ?: return false
        val pending = last.asAssistant().content().contentBlockParams().orElse(emptyList()).any { it.isToolUse() }
        if (pending) history.removeAt(history.lastIndex)
        return pending
    }

    private class MissingKey : Exception()

    private fun explain(error: Exception): String = when (error) {
        is MissingKey -> "Manca la chiave di Claude. Aggiungila nelle Impostazioni dell'app, nella sezione Claude, poi scrivimi di nuovo."
        is UnauthorizedException, is PermissionDeniedException -> "Claude non accetta la chiave salvata. Controllala nelle Impostazioni dell'app, nella sezione Claude."
        is PaymentRequiredException -> "Il credito di Claude è finito. Va ricaricato sul sito di Claude, poi scrivimi di nuovo."
        is RateLimitException -> "Claude ha ricevuto troppe richieste in poco tempo. Riprova fra qualche minuto."
        is ClaudeAgent.BudgetReached -> "Mi sono fermato: questa ricerca ha già speso circa ${String.format(Locale.ITALY, "%.2f", error.dollars)} \$. Se vuoi che continui, scrivimi «continua»."
        is ClaudeAgent.Refused -> "Claude non ha voluto rispondere a questa richiesta. Prova a descrivere il problema con altre parole."
        is AnthropicIoException -> "Non riesco a raggiungere Claude. Controlla la connessione, poi scrivimi di nuovo."
        is AnthropicServiceException ->
            if (error.message?.contains("credit balance", ignoreCase = true) == true) {
                "Il credito di Claude è finito. Va ricaricato sul sito di Claude, poi scrivimi di nuovo."
            } else {
                "Claude ha risposto con un errore (codice ${error.statusCode()}). Riprova fra poco."
            }
        else -> "Qualcosa è andato storto mentre lavoravo (${error.javaClass.simpleName}). Scrivimi di nuovo per riprovare."
    }
}
