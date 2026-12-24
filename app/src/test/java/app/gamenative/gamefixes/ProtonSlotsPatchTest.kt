package app.gamenative.gamefixes

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.winlator.contents.ContentsManager
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import kotlin.io.path.createTempDirectory

@RunWith(RobolectricTestRunner::class)
class ProtonSlotsPatchTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val proton = createTempDirectory("proton").toFile()
    private val ntdll = File(proton, "lib/wine/aarch64-unix/ntdll.so")
    private val server = File(proton, "bin/wineserver")

    @After
    fun tearDown() {
        proton.deleteRecursively()
    }

    private fun stock(commit: String = "6403ad6b8a4ef5a920db91d8f0a7910d1c13498c") {
        listOf(ntdll, server).forEach {
            it.parentFile!!.mkdirs()
            it.writeText("stock")
        }
        File(proton, "share/wine").mkdirs()
        File(proton, "share/wine/build-commit").writeText("$commit\n")
    }

    private fun asset(name: String) =
        context.assets.open("villa/${ProtonSlotsPatch.WINE_VERSION}/$name").use { it.readBytes() }

    @Test
    fun theStockBuildGetsBothFiles() {
        stock()

        assertTrue(ProtonSlotsPatch.install(context, proton))

        assertArrayEquals(asset("ntdll.so"), ntdll.readBytes())
        assertArrayEquals(asset("wineserver"), server.readBytes())
        assertTrue(server.canExecute())
        assertFalse(File(server.path + ".villa").exists())
    }

    @Test
    fun theBuildIsFoundWhereTheAppInstallsIt() {
        stock()
        // profile.json of the package, read the way the app names the install folder.
        val profile = File(proton, "profile.json").apply {
            writeText(
                """{"type":"Proton","versionName":"11.0-3-arm64ec","versionCode":9,"description":"","files":[],
                "wine":{"binPath":"bin","libPath":"lib","prefixPack":"prefixPack.txz"}}""",
            )
        }
        val manager = ContentsManager(context)
        val installed = ContentsManager.getInstallDir(context, manager.readProfile(profile))
        proton.copyRecursively(installed, overwrite = true)

        assertTrue(ProtonSlotsPatch.install(context))
        assertArrayEquals(asset("wineserver"), File(installed, "bin/wineserver").readBytes())
    }

    @Test
    fun aPatchedBuildIsLeftAlone() {
        stock()
        ProtonSlotsPatch.install(context, proton)
        ntdll.setLastModified(1_000_000)

        assertTrue(ProtonSlotsPatch.install(context, proton))

        assertEquals(1_000_000, ntdll.lastModified())
    }

    @Test
    fun anotherBuildIsNotTouched() {
        stock(commit = "aa20b309133f1797808d081397f54956fd45fca7")

        assertFalse(ProtonSlotsPatch.install(context, proton))
        assertEquals("stock", ntdll.readText())
        assertEquals("stock", server.readText())
    }

    @Test
    fun nothingIsReplacedWhenOneFileIsMissing() {
        stock()
        server.delete()

        assertThrows(IllegalStateException::class.java) { ProtonSlotsPatch.install(context, proton) }
        assertEquals("stock", ntdll.readText())
    }
}
