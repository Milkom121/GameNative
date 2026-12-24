package app.gamenative.gamefixes

import android.content.Context
import app.gamenative.utils.ContainerUtils
import com.winlator.container.Container
import com.winlator.container.ContainerData
import timber.log.Timber

/** Container extra holding the version of the game-specific setup already applied; cleared by a reset. */
internal const val VILLA_RECIPE_EXTRA = "villaRecipe"

/** Applies a measured setup once per container, so later changes by the user stay. */
internal fun applyRecipeOnce(
    context: Context,
    container: Container,
    version: String,
    game: String,
    setup: (ContainerData) -> ContainerData,
) {
    if (container.getExtra(VILLA_RECIPE_EXTRA) == version) return
    ContainerUtils.applyToContainer(context, container, setup(ContainerUtils.toContainerData(container)))
    container.putExtra(VILLA_RECIPE_EXTRA, version)
    container.saveData()
    Timber.tag("GameFixes").i("Applied the $game setup")
}
