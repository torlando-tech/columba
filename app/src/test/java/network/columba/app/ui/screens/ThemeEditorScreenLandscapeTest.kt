package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.unit.dp
import network.columba.app.test.withWindowHeightDp
import network.columba.app.ui.screens.ThemeEditorScreenFixtures.THEME_ID
import network.columba.app.ui.screens.ThemeEditorScreenFixtures.loadedTheme
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer C, short-landscape variant for [ThemeEditorScreen] (issue 095): a phone turned sideways
 * leaves only ~320dp for the top bar, the two text fields, the colour card and the preview card
 * together, so without a working scroll region the last preview row - and every control below the
 * first card - would be unreachable with no scroll that helps. Device shape is pinned via the
 * `@Config` qualifier per the harness helper's Robolectric caveat; the frame the assertions measure
 * against is the same size, established by [withWindowHeightDp].
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    qualifiers = "w640dp-h320dp-xhdpi",
)
class ThemeEditorScreenLandscapeTest : ThemeEditorScreenReachabilityFixture() {
    /** Measured in this window by the tail-bound probe: 60.0dp under the last preview row. */
    override val maxTailBelowLastRowDp = 60.dp + 8.dp

    @Test
    fun shortLandscape_keepsThemeEditorScreenReachable() {
        composeRule.setContent {
            MaterialTheme {
                withWindowHeightDp(320) {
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
        composeRule.waitForIdle()
        assertScreenReachable()
    }
}
