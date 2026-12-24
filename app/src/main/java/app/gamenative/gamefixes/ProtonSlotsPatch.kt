package app.gamenative.gamefixes

import android.content.Context
import com.winlator.contents.ContentProfile
import com.winlator.contents.ContentsManager
import timber.log.Timber
import java.io.File

/**
 * Proton 11.0-3-arm64ec-9 rebuilt with room for 65,536 userspace ntsync objects instead of 16,384.
 *
 * Sekiro holds about 13,800 objects after loading a save and crashes when it passes 16,384. Only
 * ntdll.so and wineserver change, and they must change together: they share the object table.
 * Same change as joshuatam/ntsync-android pull request 2. How to rebuild: scripts/villa-proton.
 */
internal object ProtonSlotsPatch {
    const val WINE_VERSION = "proton-11.0-3-arm64ec-9"
    private const val BUILD_COMMIT = "6403ad6b8a4ef5a920db91d8f0a7910d1c13498c"
    private val FILES = mapOf(
        "ntdll.so" to "lib/wine/aarch64-unix/ntdll.so",
        "wineserver" to "bin/wineserver",
    )

    /** Patches the installed Proton. False when that exact build is not there (not installed yet, or another one). */
    fun install(context: Context): Boolean = install(
        context,
        File(ContentsManager.getContentTypeDir(context, ContentProfile.ContentType.CONTENT_TYPE_PROTON), WINE_VERSION),
    )

    internal fun install(context: Context, protonDir: File): Boolean {
        val commit = File(protonDir, "share/wine/build-commit")
        if (!commit.isFile || commit.readText().trim() != BUILD_COMMIT) return false
        val pending = FILES.mapNotNull { (asset, path) ->
            val bytes = context.assets.open("villa/$WINE_VERSION/$asset").use { it.readBytes() }
            val target = File(protonDir, path)
            check(target.isFile) { "$path is missing" }
            if (target.readBytes().contentEquals(bytes)) return@mapNotNull null
            // Both copies are complete before either replaces the original.
            File(target.path + ".villa").apply {
                writeBytes(bytes)
                setExecutable(true, false)
            } to target
        }
        pending.forEach { (copy, target) -> check(copy.renameTo(target)) { "Cannot replace ${target.path}" } }
        if (pending.isNotEmpty()) Timber.tag("GameFixes").i("Patched ${pending.size} files of $WINE_VERSION")
        return true
    }
}
