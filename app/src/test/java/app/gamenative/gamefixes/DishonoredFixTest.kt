package app.gamenative.gamefixes

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.gamenative.data.GameSource
import app.gamenative.utils.ContainerUtils
import com.winlator.container.Container
import com.winlator.container.ContainerData
import com.winlator.core.envvars.EnvVars
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkAll
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class DishonoredFixTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val applied = mutableListOf<ContainerData>()
    private val extras = mutableMapOf<String, String>()
    private val container = mockk<Container>(relaxed = true)
    private var wine = "proton-10.0-arm64ec-2"

    @Before
    fun setUp() {
        mockkObject(ContainerUtils)
        every { ContainerUtils.toContainerData(any()) } returns
            ContainerData(envVars = "A=1 PROTON_NO_NTSYNC=1 TU_DEBUG=sysmem", language = "italian")
        every { ContainerUtils.applyToContainer(any(), any<Container>(), capture(applied)) } answers {
            wine = thirdArg<ContainerData>().wineVersion
        }
        every { container.wineVersion } answers { wine }
        every { container.getExtra(any()) } answers { extras[firstArg()] ?: "" }
        every { container.putExtra(any(), any()) } answers { extras[firstArg()] = secondArg<Any>().toString() }
    }

    @After
    fun tearDown() = unmockkAll()

    private fun launch() = STEAM_Fix_205100.apply(context, "205100", "/game", "A:\\", container)

    @Test
    fun aFreshInstallGetsTheCoolerSetupAndStaysItalian() {
        assertTrue(launch())

        val data = applied.single()
        val env = EnvVars(data.envVars)
        assertEquals("proton-11.0-3-x86_64-4", data.wineVersion)
        assertEquals("Box64", data.emulator)
        // INTERMEDIATE and PERFORMANCE drop strong memory ordering, and the game stops at start.
        assertEquals("COMPATIBILITY", data.box64Preset)
        assertEquals("1", env.get("BOX64_DYNAREC_BIGBLOCK"))
        assertFalse(env.has("BOX64_DYNAREC_STRONGMEM"))
        assertEquals(Container.DISPLAY_SERVER_X11, data.displayServer)
        assertEquals("italian", data.language)
        assertEquals("1", env.get("A"))
        assertEquals("noconform", env.get("TU_DEBUG"))
        assertFalse(env.has("PROTON_NO_NTSYNC"))
    }

    @Test
    fun laterLaunchesKeepTheUsersSettings() {
        launch()
        launch()

        assertEquals(1, applied.size)
        assertEquals(DISHONORED_RECIPE_VERSION, extras[VILLA_RECIPE_EXTRA])
    }

    @Test
    fun theFixIsKeyedToDishonoredOnSteam() {
        assertEquals(GameSource.STEAM, STEAM_Fix_205100.gameSource)
        assertEquals("205100", STEAM_Fix_205100.gameId)
    }
}
