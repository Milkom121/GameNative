package app.gamenative.villa

import android.content.Context
import app.gamenative.ui.screen.support.SupportGameFiles
import app.gamenative.utils.ContainerUtils
import app.gamenative.utils.ManifestRepository
import kotlinx.coroutines.runBlocking
import java.io.File

/** I file veri del gioco sul telefono. */
class PhoneGameView(
    private val context: Context,
    private val appId: String?,
    override val reports: List<GameView.Report>,
    savedFiles: File,
) : GameView {

    /** Un rapporto aperto da un file porta con sé i suoi file del gioco: valgono più di quelli del telefono. */
    private val roots by lazy {
        if (savedFiles.isDirectory) SupportGameFiles.Roots(savedFiles, null) else appId?.let { SupportGameFiles.roots(context, it) }
    }

    /** I contenitori leggeri tengono i file di Windows non modificati in un prefisso comune, fuori da quello del gioco. */
    private val basePrefix by lazy {
        appId?.let { runCatching { ContainerUtils.getContainer(context, it).basePrefix }.getOrNull() }
            ?.takeIf { it.isNotEmpty() }?.let { File(it) }
    }

    private fun candidates(path: String): List<File> {
        val roots = roots ?: return emptyList()
        val clean = path.trim().replace('\\', '/').trimEnd('/')
        val first = if (clean.isEmpty() || clean == ".") roots.install else SupportGameFiles.resolve(roots, clean)
        val prefix = "%WINEPREFIX%/"
        val base = basePrefix
        val second = if (base != null && clean.startsWith(prefix, ignoreCase = true)) {
            SupportGameFiles.resolve(SupportGameFiles.Roots(roots.install, null, base), clean)
        } else {
            null
        }
        return listOfNotNull(first, second).filter { it.exists() }
    }

    override fun resolve(path: String): File? = candidates(path).firstOrNull { it.isFile }

    override fun list(path: String): String {
        val folders = candidates(path).filter { it.isDirectory }
        if (folders.isEmpty()) return "[folder not found: $path]"
        val entries = sortedMapOf<String, String>(String.CASE_INSENSITIVE_ORDER)
        folders.reversed().forEach { folder ->
            folder.listFiles()?.forEach { entries[it.name] = if (it.isDirectory) "folder" else it.length().toString() }
        }
        val shown = entries.entries.take(400).joinToString("\n") { "${it.key}  ${it.value}" }
        return if (entries.size > 400) "$shown\n[${entries.size - 400} more]" else shown
    }

    override fun components(): String {
        val manifest = runBlocking { ManifestRepository.loadManifest(context) }
        return manifest.items.entries.joinToString("\n") { (type, items) -> "$type: " + items.joinToString { it.id } }
            .ifEmpty { "[the list is not available offline]" }
    }
}
