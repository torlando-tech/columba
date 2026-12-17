package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.test.core.app.ApplicationProvider
import network.columba.app.viewmodel.ColorRole
import network.columba.app.viewmodel.ThemeEditorState

/**
 * Fixtures shared by the three harness layers of [ThemeEditorScreen] (issue 095), so the semantics
 * goldens, the interaction contract and the reachability variants all characterize the same draft
 * and the same loaded theme instead of three hand-copied approximations.
 *
 * The colors are chosen for two properties the harness leans on: every seed's hex is distinct and
 * none is a substring of another, so the hex readout identifies which color the screen is actually
 * rendering; and [selectedColor] is Material blue, the value `ColorPickerDialogTest` already proves
 * survives the picker's HSL round trip unchanged — which is what lets the confirm path be pinned
 * with an exact color argument instead of "some color".
 *
 * Named without a `Test` suffix on purpose (plan §0.11): CI derives shard membership from the
 * `*Test.kt` filename pattern, so a shared rig living in such a file would never run there.
 */
object ThemeEditorScreenFixtures {
    const val THEME_ID = 42L
    const val THEME_NAME = "Ember Ash"
    const val THEME_DESCRIPTION = "Deep blue with warm accents"
    const val TYPED_NAME = "Harbor Fog"
    const val TYPED_DESCRIPTION = "Slate with sea green"

    private const val PRIMARY_SEED_ARGB = 0xFF7E57C2.toInt()
    private const val SECONDARY_SEED_ARGB = 0xFF2196F3.toInt()
    private const val TERTIARY_SEED_ARGB = 0xFF009688.toInt()

    const val PRIMARY_SEED_HEX = "#7E57C2"
    const val SECONDARY_SEED_HEX = "#2196F3"
    const val TERTIARY_SEED_HEX = "#009688"

    val primarySeed: Color = Color(PRIMARY_SEED_ARGB)
    val secondarySeed: Color = Color(SECONDARY_SEED_ARGB)
    val tertiarySeed: Color = Color(TERTIARY_SEED_ARGB)

    /**
     * What `ThemeEditorViewModel.getSelectedColor()` returns for these renders: the secondary seed,
     * deliberately different from the primary seed so that a screen which rendered
     * `state.primarySeedColor` instead of the ViewModel's selected color is caught by the hex
     * readout rather than passing on a fixture that made the two identical.
     */
    val selectedColor: Color = secondarySeed

    /** A brand-new theme: blank name (so both save actions must stay guarded) and harmonized on. */
    val draftTheme: ThemeEditorState =
        ThemeEditorState(
            primarySeedColor = primarySeed,
            secondarySeedColor = secondarySeed,
            tertiarySeedColor = tertiarySeed,
        )

    /**
     * An existing theme as `loadTheme` leaves it: named, described, custom (non-harmonized) colors
     * with their backups filled in, and the secondary role selected — the shape the editor reaches
     * only by editing, never by creating.
     */
    val loadedTheme: ThemeEditorState =
        ThemeEditorState(
            themeId = THEME_ID,
            themeName = THEME_NAME,
            themeDescription = THEME_DESCRIPTION,
            primarySeedColor = primarySeed,
            secondarySeedColor = secondarySeed,
            tertiarySeedColor = tertiarySeed,
            selectedColorRole = ColorRole.SECONDARY,
            useHarmonizedColors = false,
            lastCustomSecondaryColor = secondarySeed,
            lastCustomTertiaryColor = tertiarySeed,
        )

    /**
     * Records every callback the hoisted [ThemeEditorScreen] can fire, so the
     * layer-B contract asserts on what the screen sent instead of on ViewModel
     * mock invocations.
     */
    class ThemeEditorRecorder {
        var saveCalls = 0
        var applyCalls = 0
        val names = mutableListOf<String>()
        val descriptions = mutableListOf<String>()
        var harmonizeToggles = 0
        val roleSelections = mutableListOf<ColorRole>()
        val colorUpdates = mutableListOf<Color>()
    }

    /**
     * Renders [state] through the screen's hoisted state+callbacks signature
     * with [selectedColor] as the derived color, wiring the callbacks into an
     * optional [recorder].
     */
    fun renderEditor(
        composeRule: ComposeContentTestRule,
        state: ThemeEditorState,
        themeId: Long? = null,
        initialDarkTheme: Boolean = false,
        onBackClick: () -> Unit = {},
        onSave: () -> Unit = {},
        recorder: ThemeEditorRecorder = ThemeEditorRecorder(),
    ): ThemeEditorRecorder {
        composeRule.setContent {
            MaterialTheme {
                ThemeEditorScreen(
                    themeId = themeId,
                    onBackClick = onBackClick,
                    onSave = onSave,
                    initialDarkTheme = initialDarkTheme,
                    state = state,
                    selectedColor = selectedColor,
                    onUpdateThemeName = { recorder.names += it },
                    onUpdateThemeDescription = { recorder.descriptions += it },
                    onToggleHarmonizedMode = { recorder.harmonizeToggles++ },
                    onSelectColorRole = { recorder.roleSelections += it },
                    onUpdateSelectedColor = { recorder.colorUpdates += it },
                    onSaveTheme = { recorder.saveCalls++ },
                    onSaveAndApplyTheme = { recorder.applyCalls++ },
                )
            }
        }
        composeRule.waitForIdle()
        return recorder
    }

    /** Screen text, read from the resources the screen itself reads. */
    fun resText(
        id: Int,
        vararg formatArgs: Any?,
    ): String = ApplicationProvider.getApplicationContext<Application>().getString(id, *formatArgs)
}
