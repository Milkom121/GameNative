package app.gamenative.gamefixes

import android.content.Context
import app.gamenative.data.GameSource
import app.gamenative.utils.ContainerUtils
import com.winlator.container.Container
import com.winlator.core.envvars.EnvVars
import com.winlator.fexcore.FEXCorePreset
import timber.log.Timber

/**
 * Sekiro: Shadows Die Twice, set up to work on its own after an install.
 *
 * With ntsync the game goes from 27 to 59 fps on an Adreno 850 (same save, same spot, 1280x720), but it
 * needs more objects than a stock Proton can hold and closes 10-15 s after loading a save. So ntsync stays
 * on and [ProtonSlotsPatch] makes the room.
 *
 * The configuration is applied once per container, so later changes by the user stay. The patch is checked
 * at every launch, because the first one comes before Proton is downloaded and a reinstall removes it.
 */
val STEAM_Fix_814380: KeyedGameFix = object : KeyedGameFix {
    override val gameSource = GameSource.STEAM
    override val gameId = "814380"

    override fun apply(
        context: Context,
        gameId: String,
        installPath: String,
        installPathWindows: String,
        container: Container,
    ): Boolean = try {
        if (container.getExtra(VILLA_RECIPE_EXTRA) != SEKIRO_RECIPE_VERSION) {
            val data = ContainerUtils.toContainerData(container)
            ContainerUtils.applyToContainer(
                context,
                container,
                data.copy(
                    containerVariant = Container.BIONIC,
                    screenSize = "1280x720",
                    wineVersion = ProtonSlotsPatch.WINE_VERSION,
                    emulator = "FEXCore",
                    fexcoreVersion = "2611-gn-13",
                    fexcorePreset = FEXCorePreset.INTERMEDIATE,
                    graphicsDriver = "Wrapper",
                    graphicsDriverVersion = "Rutabaga-26.10.10",
                    graphicsDriverConfig = SEKIRO_DRIVER_CONFIG,
                    displayServer = Container.DISPLAY_SERVER_GAMESCOPE,
                    dxwrapper = "dxvk",
                    dxwrapperConfig = SEKIRO_DXWRAPPER_CONFIG,
                    envVars = sekiroEnvVars(data.envVars),
                ),
            )
            container.putExtra(VILLA_RECIPE_EXTRA, SEKIRO_RECIPE_VERSION)
            container.saveData()
            Timber.tag("GameFixes").i("Applied the Sekiro setup")
        }
        if (container.wineVersion == ProtonSlotsPatch.WINE_VERSION) ProtonSlotsPatch.install(context)
        true
    } catch (e: Exception) {
        Timber.tag("GameFixes").e(e, "Failed to set up Sekiro")
        false
    }
}

internal const val SEKIRO_RECIPE_VERSION = "1"
private const val SEKIRO_DRIVER_CONFIG =
    "vulkanVersion=1.3,version=Rutabaga-26.10.10,blacklistedExtensions=,maxDeviceMemory=0,presentMode=mailbox," +
        "syncFrame=0,disablePresentWait=0,resourceType=auto,bcnEmulation=auto,bcnEmulationType=software," +
        "bcnEmulationCache=0,gpuName=6088"
private const val SEKIRO_DXWRAPPER_CONFIG =
    "version=2.4.1-gplasync,framerate=0,maxDeviceMemory=0,async=1,asyncCache=1,vkd3dVersion=2.14.1," +
        "vkd3dLevel=12_1,ddrawrapper=none,csmt=3,gpuName=NVIDIA GeForce GTX 480,videoMemorySize=2048," +
        "strict_shader_math=1,OffscreenRenderingMode=fbo,renderer=gl"

/** Turns ntsync back on (other setups disable it to avoid the crash) and sets what the measured setup had. */
internal fun sekiroEnvVars(envVars: String): String = EnvVars(envVars).apply {
    remove("PROTON_NO_NTSYNC")
    put("WINEESYNC", "1")
    put("TU_DEBUG", "noconform,deck_emu")
    put("DXVK_CONFIG", "dxvk.enableGraphicsPipelineLibrary=False")
}.toString()
