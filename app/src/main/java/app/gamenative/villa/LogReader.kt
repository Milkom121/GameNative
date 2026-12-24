package app.gamenative.villa

import java.io.BufferedReader
import java.io.File
import java.util.regex.PatternSyntaxException
import java.util.zip.GZIPInputStream

/** Consultazione dei registri di una partita a piccoli pezzi: i file completi arrivano a milioni di righe. */
object LogReader {

    private const val MAX_LINE = 320
    private const val MAX_OUTPUT = 14_000
    private const val MAX_TEMPLATES = 60_000
    private val HEX = Regex("\\b(?:0x)?[0-9A-Fa-f]{6,16}\\b")
    private val DIGITS = Regex("\\d+")
    private val LOADED = Regex("""Loaded L"([^"]+)" at [0-9A-Fa-f]+: (native|builtin)""")

    private fun open(file: File): BufferedReader =
        (if (file.name.endsWith(".gz")) GZIPInputStream(file.inputStream(), 1 shl 16) else file.inputStream()).bufferedReader(Charsets.UTF_8)

    private fun clip(line: String): String = if (line.length > MAX_LINE) line.take(MAX_LINE) + "…" else line

    private fun template(line: String): String = clip(line).replace(HEX, "#").replace(DIGITS, "#")

    fun read(file: File, startLine: Int, count: Int): String {
        val out = StringBuilder()
        val from = startLine.coerceAtLeast(1)
        open(file).use { reader ->
            var number = 0
            var shown = 0
            while (shown < count.coerceIn(1, 400)) {
                val line = reader.readLine() ?: break
                number++
                if (number < from) continue
                out.append(number).append(": ").append(clip(line)).append('\n')
                shown++
                if (out.length > MAX_OUTPUT) {
                    out.append("[output limit reached, continue from line ").append(number + 1).append("]\n")
                    break
                }
            }
        }
        return out.toString().ifEmpty { "[no lines there]" }
    }

    /**
     * Righe che corrispondono a [pattern] e non a [exclude]. Le righe identiche a meno di numeri e indirizzi
     * si mostrano poche volte: un crash ricorsivo ne scrive centinaia di migliaia.
     */
    fun search(file: File, pattern: String, exclude: String?, context: Int, max: Int, fromLine: Int): String {
        val include: Regex
        val skip: Regex?
        try {
            include = Regex(pattern, RegexOption.IGNORE_CASE)
            skip = exclude?.takeIf { it.isNotBlank() }?.let { Regex(it, RegexOption.IGNORE_CASE) }
        } catch (e: PatternSyntaxException) {
            return "[invalid regular expression: ${e.description}]"
        }
        val around = context.coerceIn(0, 15)
        val limit = max.coerceIn(1, 200)
        val before = ArrayDeque<Pair<Int, String>>()
        val seen = HashMap<String, Int>()
        val out = StringBuilder()
        var matches = 0
        var shown = 0
        var repeated = 0
        var after = 0
        var lastPrinted = 0
        var full = false
        open(file).use { reader ->
            var number = 0
            while (true) {
                val line = reader.readLine() ?: break
                number++
                if (number < fromLine) continue
                if (skip != null && skip.containsMatchIn(line)) continue
                val hit = include.containsMatchIn(line)
                if (hit) {
                    matches++
                    val key = template(line)
                    val times = (seen[key] ?: 0) + 1
                    if (seen.size < MAX_TEMPLATES || times > 1) seen[key] = times
                    if (times > 3) {
                        repeated++
                    } else if (!full) {
                        if (shown >= limit || out.length > MAX_OUTPUT) {
                            full = true
                        } else {
                            if (around > 0 && lastPrinted > 0 && (before.firstOrNull()?.first ?: number) > lastPrinted + 1) out.append("--\n")
                            before.filter { it.first > lastPrinted }.forEach { (n, text) -> out.append(n).append("  ").append(clip(text)).append('\n') }
                            out.append(number).append(": ").append(clip(line)).append('\n')
                            lastPrinted = number
                            shown++
                            after = around
                        }
                    }
                } else if (after > 0 && !full) {
                    out.append(number).append("  ").append(clip(line)).append('\n')
                    lastPrinted = number
                    after--
                }
                if (around > 0) {
                    before.addLast(number to line)
                    if (before.size > around) before.removeFirst()
                }
            }
        }
        if (matches == 0) return "[no match]"
        out.append("[").append(matches).append(" matches, ").append(shown).append(" shown")
        if (repeated > 0) out.append(", ").append(repeated).append(" near-identical repeats hidden")
        if (full) out.append(", limit reached: narrow the pattern or start from a later line")
        return out.append("]").toString()
    }

    /** Panoramica: dimensione, librerie caricate dal gioco con la loro provenienza, righe che si ripetono di più. */
    fun overview(file: File): String {
        var lines = 0
        val libraries = LinkedHashMap<String, String>()
        val templates = HashMap<String, IntArray>()
        val errors = LinkedHashMap<String, Int>()
        open(file).use { reader ->
            while (true) {
                val line = reader.readLine() ?: break
                lines++
                LOADED.find(line)?.let { match ->
                    val path = match.groupValues[1].replace("\\\\", "\\")
                    libraries[path] = match.groupValues[2]
                }
                val key = template(line).take(140)
                val entry = templates[key]
                if (entry != null) {
                    entry[0]++
                } else if (templates.size < MAX_TEMPLATES) {
                    templates[key] = intArrayOf(1, lines)
                }
                if (errors.size < 40 && line.contains(":err:")) errors.putIfAbsent(template(line).take(200), lines)
            }
        }
        val out = StringBuilder("$lines lines\n")
        if (libraries.isNotEmpty()) {
            val outside = libraries.filterKeys { !it.contains("\\windows\\", ignoreCase = true) }
            out.append("Loaded from the game folder:\n")
            outside.entries.take(60).forEach { out.append("  ").append(it.key).append(" (").append(it.value).append(")\n") }
            out.append("Windows libraries loaded as NATIVE (not the ones built into Wine):\n")
            libraries.filter { it.key !in outside && it.value == "native" }.keys.take(60).forEach { out.append("  ").append(it).append('\n') }
            out.append("Graphics libraries: ")
            out.append(
                libraries.filterKeys { Regex("(dxgi|d3d\\d+(core)?|d3d10core|wined3d|vulkan-1|opengl32)\\.dll$", RegexOption.IGNORE_CASE).containsMatchIn(it) }
                    .entries.joinToString { it.key.substringAfterLast('\\') + "=" + it.value }.ifEmpty { "none" },
            ).append('\n')
        }
        if (errors.isNotEmpty()) {
            out.append("First err: lines (line number, text):\n")
            errors.entries.take(25).forEach { out.append("  ").append(it.value).append(": ").append(it.key).append('\n') }
        }
        out.append("Most repeated lines (count, first line number, text):\n")
        templates.entries.sortedByDescending { it.value[0] }.take(12).forEach {
            out.append("  ").append(it.value[0]).append("x from ").append(it.value[1]).append(": ").append(it.key).append('\n')
        }
        return out.toString()
    }

    fun tail(file: File, count: Int): String {
        val last = ArrayDeque<Pair<Int, String>>()
        var number = 0
        open(file).use { reader ->
            while (true) {
                val line = reader.readLine() ?: break
                number++
                last.addLast(number to line)
                if (last.size > count.coerceIn(1, 200)) last.removeFirst()
            }
        }
        return last.joinToString("\n") { "${it.first}: ${clip(it.second)}" }
    }
}
