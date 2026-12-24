package app.gamenative.gamefixes

import android.content.Context
import app.gamenative.data.GameSource
import com.winlator.box86_64.Box86_64Preset
import com.winlator.container.Container
import com.winlator.core.envvars.EnvVars
import timber.log.Timber

/**
 * Dishonored, set up to work on its own after an install: 60 fps at 1280x720 on an Adreno 850.
 *
 * - Box64 needs strong memory ordering (the COMPATIBILITY preset): with INTERMEDIATE the game stops at start
 *   with "Rendering thread exception". The rest of that preset can be relaxed, and the CPU runs much cooler.
 * - FEXCore on an ARM64EC Proton is just as fast and cool, but the picture freezes for 5 seconds every
 *   30-90 seconds (Proton -2 and -9, FEXCore gn-13 and gn-14, with and without ntsync, X11 and gamescope).
 */
val STEAM_Fix_205100: KeyedGameFix = object : KeyedGameFix {
    override val gameSource = GameSource.STEAM
    override val gameId = "205100"

    override fun apply(
        context: Context,
        gameId: String,
        installPath: String,
        installPathWindows: String,
        container: Container,
    ): Boolean = try {
        applyRecipeOnce(context, container, DISHONORED_RECIPE_VERSION, "Dishonored") { data ->
            data.copy(
                containerVariant = Container.BIONIC,
                screenSize = "1280x720",
                wineVersion = "proton-11.0-3-x86_64-4",
                emulator = "Box64",
                box64Version = "0.4.4-1",
                box64Preset = Box86_64Preset.COMPATIBILITY,
                graphicsDriver = "Wrapper",
                graphicsDriverVersion = "Rutabaga-26.10.10",
                graphicsDriverConfig = DISHONORED_DRIVER_CONFIG,
                displayServer = Container.DISPLAY_SERVER_X11,
                dxwrapper = "dxvk",
                dxwrapperConfig = DISHONORED_DXWRAPPER_CONFIG,
                envVars = EnvVars(data.envVars).apply {
                    remove("PROTON_NO_NTSYNC")
                    put("WINEESYNC", "1")
                    put("TU_DEBUG", "noconform")
                    // On top of the preset; its strong memory ordering stays.
                    put("BOX64_DYNAREC_BIGBLOCK", "1")
                    put("BOX64_DYNAREC_CALLRET", "1")
                    put("BOX64_DYNAREC_FORWARD", "512")
                    put("BOX64_DYNAREC_FASTNAN", "1")
                    put("BOX64_DYNAREC_FASTROUND", "1")
                }.toString(),
            )
        }
        true
    } catch (e: Exception) {
        Timber.tag("GameFixes").e(e, "Failed to set up Dishonored")
        false
    }
}

internal const val DISHONORED_RECIPE_VERSION = "1"
private const val DISHONORED_DRIVER_CONFIG =
    "vulkanVersion=1.3,version=System,blacklistedExtensions=,maxDeviceMemory=1024,presentMode=Normal,syncFrame=0," +
        "disablePresentWait=0,resourceType=auto,bcnEmulation=auto,bcnEmulationType=compute,bcnEmulationCache=0," +
        "gpuName=Device"
private const val DISHONORED_DXWRAPPER_CONFIG =
    "version=2.7.1-1-gplasync-0,framerate=0,maxDeviceMemory=0,async=1,asyncCache=1,vkd3dVersion=2.14.1," +
        "vkd3dLevel=12_1,ddrawrapper=none,csmt=3,gpuName=NVIDIA GeForce GTX 480,videoMemorySize=2048," +
        "strict_shader_math=1,OffscreenRenderingMode=fbo,renderer=gl"
