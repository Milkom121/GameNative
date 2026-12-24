package app.gamenative.gamefixes

import android.content.Context
import app.gamenative.data.GameSource
import app.gamenative.utils.ContainerUtils
import com.winlator.container.Container
import com.winlator.core.envvars.EnvVars
import com.winlator.fexcore.FEXCorePreset
import timber.log.Timber
import java.io.File

/**
 * Kingdom Come: Deliverance II, set up to work on its own after an install.
 *
 * - Since 1.5.3 the game ships a native ARM64EC build (WHGameArm.dll), picked when Wine is ARM64EC:
 *   20 fps emulated, 39-55 fps native on an Adreno 850.
 * - That build crashes on start with Microsoft's x64 vcruntime140, so Wine's own one is forced.
 * - It reads controllers through GameInput, which Wine lacks: a bridge to XInput goes next to the exe.
 * - It exits at once on gamescope with the system Vulkan driver, hence X11.
 *
 * The configuration is applied once per container, so later changes by the user stay. The bridge is
 * restored at every launch, because a Steam update or a reinstall can remove it.
 */
val STEAM_Fix_1771300: KeyedGameFix = object : KeyedGameFix {
    override val gameSource = GameSource.STEAM
    override val gameId = "1771300"

    override fun apply(
        context: Context,
        gameId: String,
        installPath: String,
        installPathWindows: String,
        container: Container,
    ): Boolean = try {
        val exeDir = File(installPath, KCD2_EXE_DIR)
        installBridge(context, exeDir)
        if (File(exeDir, KCD2_ARM_MODULE).exists() && container.getExtra(VILLA_RECIPE_EXTRA) != KCD2_RECIPE_VERSION) {
            val data = ContainerUtils.toContainerData(container)
            ContainerUtils.applyToContainer(
                context,
                container,
                data.copy(
                    containerVariant = Container.BIONIC,
                    wineVersion = "proton-11.0-3-arm64ec-2",
                    emulator = "FEXCore",
                    fexcoreVersion = "2611-gn-13",
                    fexcorePreset = FEXCorePreset.EXTREME,
                    graphicsDriver = "wrapper",
                    graphicsDriverVersion = "",
                    graphicsDriverConfig = KCD2_DRIVER_CONFIG,
                    displayServer = Container.DISPLAY_SERVER_X11,
                    dxwrapper = "vkd3d",
                    dxwrapperConfig = KCD2_DXWRAPPER_CONFIG,
                    envVars = withDllOverrides(data.envVars, KCD2_DLL_OVERRIDES),
                ),
            )
            container.putExtra(VILLA_RECIPE_EXTRA, KCD2_RECIPE_VERSION)
            container.saveData()
            Timber.tag("GameFixes").i("Applied the Kingdom Come: Deliverance II setup")
        }
        true
    } catch (e: Exception) {
        Timber.tag("GameFixes").e(e, "Failed to set up Kingdom Come: Deliverance II")
        false
    }
}

/** Container extra holding the version of the game-specific setup already applied; cleared by a reset. */
internal const val VILLA_RECIPE_EXTRA = "villaRecipe"
internal const val KCD2_RECIPE_VERSION = "1"
internal const val KCD2_EXE_DIR = "Bin/Win64MasterMasterSteamPGO"
internal const val KCD2_ARM_MODULE = "WHGameArm.dll"
private const val KCD2_DLL_OVERRIDES = "gameinput=n,b;vcruntime140,vcruntime140_1=b"
private const val KCD2_DRIVER_CONFIG =
    "vulkanVersion=1.3,version=System,blacklistedExtensions=,maxDeviceMemory=2048,presentMode=mailbox,syncFrame=0," +
        "disablePresentWait=0,resourceType=auto,bcnEmulation=auto,bcnEmulationType=software,bcnEmulationCache=0," +
        "adrenotoolsTurnip=1,exposedDeviceExtensions=all,gpuName=8583,quality=high,transcoder=gpu"
private const val KCD2_DXWRAPPER_CONFIG =
    "version=2.6.1-gplasync,framerate=0,maxDeviceMemory=0,async=1,asyncCache=1,vkd3dVersion=2.14.1,vkd3dLevel=12_1," +
        "ddrawrapper=none,csmt=3,gpuName=NVIDIA GeForce GTX 480,videoMemorySize=2048,strict_shader_math=1," +
        "OffscreenRenderingMode=fbo,renderer=gl,vkd3dFeatureLevel=12_2"

private fun installBridge(context: Context, exeDir: File) {
    if (!exeDir.isDirectory) return
    val target = File(exeDir, "gameinput.dll")
    val bytes = context.assets.open("villa/gameinput.dll").use { it.readBytes() }
    if (target.isFile && target.readBytes().contentEquals(bytes)) return
    target.writeBytes(bytes)
    Timber.tag("GameFixes").i("Installed the GameInput bridge in ${exeDir.path}")
}

/** Adds [overrides] ("a,b=n;c=b") to WINEDLLOVERRIDES, replacing only the entries for the same DLLs. */
internal fun withDllOverrides(envVars: String, overrides: String): String {
    fun names(entry: String) = entry.substringBefore('=').split(',').map { it.trim().lowercase() }
    val wanted = overrides.split(';')
    val owned = wanted.flatMap(::names).toSet()
    val vars = EnvVars(envVars)
    val kept = vars.get("WINEDLLOVERRIDES").split(';').mapNotNull { entry ->
        val left = names(entry).filter { it.isNotEmpty() && it !in owned }
        if (left.isEmpty()) null else left.joinToString(",") + "=" + entry.substringAfter('=', "")
    }
    vars.put("WINEDLLOVERRIDES", (kept + wanted).joinToString(";"))
    return vars.toString()
}
