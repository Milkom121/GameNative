package app.gamenative.gamefixes

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.gamenative.utils.ContainerUtils
import com.winlator.container.Container
import com.winlator.container.ContainerData
import com.winlator.core.envvars.EnvVars
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.runs
import io.mockk.unmockkAll
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import kotlin.io.path.createTempDirectory

@RunWith(RobolectricTestRunner::class)
class KingdomComeFixTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val game = createTempDirectory("kcd2").toFile()
    private val exeDir = File(game, KCD2_EXE_DIR).apply { mkdirs() }
    private val bridge = File(exeDir, "gameinput.dll")
    private val applied = mutableListOf<ContainerData>()
    private val extras = mutableMapOf<String, String>()
    private val container = mockk<Container>(relaxed = true)

    @Before
    fun setUp() {
        mockkObject(ContainerUtils)
        every { ContainerUtils.toContainerData(any()) } returns
            ContainerData(envVars = "A=1 WINEDLLOVERRIDES=foo=n;vcruntime140=n", language = "italian")
        every { ContainerUtils.applyToContainer(any(), any<Container>(), capture(applied)) } just runs
        every { container.getExtra(any()) } answers { extras[firstArg()] ?: "" }
        every { container.putExtra(any(), any()) } answers { extras[firstArg()] = secondArg<Any>().toString() }
    }

    @After
    fun tearDown() {
        unmockkAll()
        game.deleteRecursively()
    }

    private fun launch() = STEAM_Fix_1771300.apply(context, "1771300", game.path, "A:\\", container)

    @Test
    fun aFreshInstallGetsTheNativeSetupAndTheControllerBridge() {
        File(exeDir, KCD2_ARM_MODULE).writeText("arm")

        assertTrue(launch())

        val data = applied.single()
        assertEquals("proton-11.0-3-arm64ec-2", data.wineVersion)
        assertEquals(Container.DISPLAY_SERVER_X11, data.displayServer)
        assertEquals("italian", data.language)
        assertEquals("1", EnvVars(data.envVars).get("A"))
        assertEquals(
            "foo=n;gameinput=n,b;vcruntime140,vcruntime140_1=b",
            EnvVars(data.envVars).get("WINEDLLOVERRIDES"),
        )
        assertTrue(bridge.readBytes().take(2) == "MZ".toByteArray().toList())
    }

    @Test
    fun laterLaunchesKeepTheUsersSettingsButRestoreTheBridge() {
        File(exeDir, KCD2_ARM_MODULE).writeText("arm")
        launch()
        bridge.delete()

        launch()

        assertEquals(1, applied.size)
        assertTrue(bridge.isFile)
    }

    @Test
    fun anOlderBuildWithoutTheNativeModuleKeepsItsConfiguration() {
        launch()

        assertTrue(applied.isEmpty())
        assertFalse(extras.containsKey(VILLA_RECIPE_EXTRA))
        assertTrue(bridge.isFile)
    }

    @Test
    fun overridesAreNotDuplicated() {
        val once = withDllOverrides("", "gameinput=n,b;vcruntime140,vcruntime140_1=b")
        assertEquals(once, withDllOverrides(once, "gameinput=n,b;vcruntime140,vcruntime140_1=b"))
    }
}
