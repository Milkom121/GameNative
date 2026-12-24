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
import io.mockk.verify
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SekiroFixTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val applied = mutableListOf<ContainerData>()
    private val extras = mutableMapOf<String, String>()
    private val container = mockk<Container>(relaxed = true)
    private var wine = "proton-10.0-arm64ec-2"

    @Before
    fun setUp() {
        mockkObject(ContainerUtils, ProtonSlotsPatch)
        every { ContainerUtils.toContainerData(any()) } returns
            ContainerData(envVars = "A=1 PROTON_NO_NTSYNC=1 TU_DEBUG=sysmem", language = "italian")
        every { ContainerUtils.applyToContainer(any(), any<Container>(), capture(applied)) } answers {
            wine = thirdArg<ContainerData>().wineVersion
        }
        every { ProtonSlotsPatch.install(any()) } returns true
        every { container.wineVersion } answers { wine }
        every { container.getExtra(any()) } answers { extras[firstArg()] ?: "" }
        every { container.putExtra(any(), any()) } answers { extras[firstArg()] = secondArg<Any>().toString() }
    }

    @After
    fun tearDown() = unmockkAll()

    private fun launch() = STEAM_Fix_814380.apply(context, "814380", "/game", "A:\\", container)

    @Test
    fun aFreshInstallGetsFastSyncAndTheLargerTable() {
        assertTrue(launch())

        val data = applied.single()
        val env = EnvVars(data.envVars)
        assertEquals(ProtonSlotsPatch.WINE_VERSION, data.wineVersion)
        assertFalse(env.has("PROTON_NO_NTSYNC"))
        assertEquals("1", env.get("A"))
        assertEquals("noconform,deck_emu", env.get("TU_DEBUG"))
        assertEquals("dxvk.enableGraphicsPipelineLibrary=False", env.get("DXVK_CONFIG"))
        assertEquals("italian", data.language)
        verify(exactly = 1) { ProtonSlotsPatch.install(any()) }
    }

    @Test
    fun laterLaunchesKeepTheUsersSettingsButCheckThePatch() {
        launch()
        launch()

        assertEquals(1, applied.size)
        verify(exactly = 2) { ProtonSlotsPatch.install(any()) }
    }

    @Test
    fun anotherProtonChosenByTheUserIsNotPatched() {
        extras[VILLA_RECIPE_EXTRA] = SEKIRO_RECIPE_VERSION

        launch()

        assertTrue(applied.isEmpty())
        verify(exactly = 0) { ProtonSlotsPatch.install(any()) }
    }

    @Test
    fun theFixIsKeyedToSekiroOnSteam() {
        assertEquals(GameSource.STEAM, STEAM_Fix_814380.gameSource)
        assertEquals("814380", STEAM_Fix_814380.gameId)
    }
}
