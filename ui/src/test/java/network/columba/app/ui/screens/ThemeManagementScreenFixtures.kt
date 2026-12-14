package network.columba.app.ui.screens

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import network.columba.app.data.repository.CustomThemeData
import network.columba.app.data.repository.ThemeColorSet

/**
 * Fixtures shared by the three harness layers of [ThemeManagementScreen] (issue 096), so the
 * semantics golden, the interaction contract and the reachability variants all characterize the
 * same rows rather than three hand-copied approximations.
 *
 * Named without a `Test` suffix on purpose (plan §0.11): CI derives shard membership from the
 * `*Test.kt` filename pattern, so a shared rig living in such a file would never run there.
 */
object ThemeManagementScreenFixtures {
    /** Records the delete callback the hoisted screen fires. */
    class ThemeManagementRecorder {
        val deleteCalls = mutableListOf<Long>()
    }

    const val THEME_ONE_ID = 41L
    const val THEME_TWO_ID = 42L
    const val THEME_ONE_NAME = "Ocean Drift"
    const val THEME_TWO_NAME = "Ember Ash"
    const val THEME_ONE_DESCRIPTION = "Deep blue with warm accents"

    /** Enough rows that the list genuinely overflows a large-font or short landscape window. */
    const val REACHABILITY_THEME_COUNT = 8

    const val FIRST_REACHABILITY_NAME = "Swatch Set 1"
    const val LAST_REACHABILITY_NAME = "Swatch Set $REACHABILITY_THEME_COUNT"

    private const val PRIMARY = 0xFF6200EE.toInt()
    private const val SECONDARY = 0xFF03DAC6.toInt()
    private const val TERTIARY = 0xFFCF6679.toInt()

    private val LIGHT_COLORS =
        ThemeColorSet(
            primary = PRIMARY,
            onPrimary = 0xFFFFFFFF.toInt(),
            primaryContainer = 0xFF3700B3.toInt(),
            onPrimaryContainer = 0xFFFFFFFF.toInt(),
            secondary = SECONDARY,
            onSecondary = 0xFF000000.toInt(),
            secondaryContainer = 0xFF018786.toInt(),
            onSecondaryContainer = 0xFFFFFFFF.toInt(),
            tertiary = TERTIARY,
            onTertiary = 0xFF000000.toInt(),
            tertiaryContainer = 0xFFB00020.toInt(),
            onTertiaryContainer = 0xFFFFFFFF.toInt(),
            error = 0xFFB00020.toInt(),
            onError = 0xFFFFFFFF.toInt(),
            errorContainer = 0xFFF9DEDC.toInt(),
            onErrorContainer = 0xFF410E0B.toInt(),
            background = 0xFFFFFFFF.toInt(),
            onBackground = 0xFF000000.toInt(),
            surface = 0xFFFFFFFF.toInt(),
            onSurface = 0xFF000000.toInt(),
            surfaceVariant = 0xFFF5F5F5.toInt(),
            onSurfaceVariant = 0xFF666666.toInt(),
            outline = 0xFF999999.toInt(),
            outlineVariant = 0xFFCCCCCC.toInt(),
        )

    private val DARK_COLORS =
        LIGHT_COLORS.copy(
            background = 0xFF121212.toInt(),
            onBackground = 0xFFFFFFFF.toInt(),
            surface = 0xFF121212.toInt(),
            onSurface = 0xFFFFFFFF.toInt(),
        )

    /**
     * The second theme's description is blank on purpose: the row renders its description line
     * only for a non-blank one, so this pair pins both branches of that condition.
     */
    val themeWithDescription: CustomThemeData = theme(THEME_ONE_ID, THEME_ONE_NAME, THEME_ONE_DESCRIPTION)
    val themeWithoutDescription: CustomThemeData = theme(THEME_TWO_ID, THEME_TWO_NAME, "   ")

    /** Names are unique and never substrings of one another, so a row can be addressed exactly. */
    val reachabilityThemes: List<CustomThemeData> =
        (1..REACHABILITY_THEME_COUNT).map { index ->
            theme(id = index.toLong(), name = "Swatch Set $index", description = "Palette $index")
        }

    /** Screen text, read from the resources the screen itself reads. */
    fun resText(
        id: Int,
        vararg formatArgs: Any?,
    ): String = ApplicationProvider.getApplicationContext<Application>().getString(id, *formatArgs)

    fun theme(
        id: Long,
        name: String,
        description: String,
    ): CustomThemeData =
        CustomThemeData(
            id = id,
            name = name,
            description = description,
            seedPrimary = PRIMARY,
            seedSecondary = SECONDARY,
            seedTertiary = TERTIARY,
            lightColors = LIGHT_COLORS,
            darkColors = DARK_COLORS,
            baseTheme = "Light",
            createdTimestamp = 1_700_000_000_000L + id,
            modifiedTimestamp = 1_700_000_000_000L + id,
        )
}
