package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.unit.dp
import network.columba.app.test.WithFontScale
import network.columba.app.test.withWindowHeightDp
import network.columba.app.ui.screens.ThemeEditorScreenFixtures.THEME_ID
import network.columba.app.ui.screens.ThemeEditorScreenFixtures.loadedTheme
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C, font-scale variant for [ThemeEditorScreen] (issue 095): at an enlarged font the pinned
 * top-bar actions (back, save, save-and-apply) must stay inside the harness window and the last
 * preview row - the surface-variant swatch - must still scroll into it. Nothing else in the harness
 * renders this screen under a larger font, so a card that grows with the type size, or a body column
 * that loses its `verticalScroll`, would ship with the lower rows stranded below the fold unnoticed.
 * `@GraphicsMode(NATIVE)` gives real text measurement; the legacy renderer stubs glyph widths, so
 * font scale would have no observable effect.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ThemeEditorScreenFontScaleTest : ThemeEditorScreenReachabilityFixture() {
    /** Measured in this window by the tail-bound probe: 60.0dp under the last preview row. */
    override val maxTailBelowLastRowDp = 60.dp + 8.dp

    @Test
    fun largeFont_keepsThemeEditorScreenReachable() {
        composeRule.setContent {
            MaterialTheme {
                withWindowHeightDp(800) {
                    WithFontScale(2f) {
                        ThemeEditorScreen(
                            themeId = THEME_ID,
                            onBackClick = {},
                            onSave = {},
                            state = loadedTheme,
                            selectedColor = ThemeEditorScreenFixtures.selectedColor,
                            onUpdateThemeName = {},
                            onUpdateThemeDescription = {},
                            onToggleHarmonizedMode = {},
                            onSelectColorRole = {},
                            onUpdateSelectedColor = {},
                            onSaveTheme = {},
                            onSaveAndApplyTheme = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
        assertScreenReachable()
    }
}
