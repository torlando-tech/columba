package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import network.columba.app.test.WithFontScale
import network.columba.app.test.withWindowHeightDp
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C (font scale 2) of the UI extraction harness for [ThemeManagementScreen]
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1, issue 096).
 *
 * A theme row is a colour-swatch column beside a name and a description, so 2x font (≈1.7x
 * effective per plan §2.1(2)) grows the text while the swatches keep their dp size: the row's
 * action column is what has to stay reachable, and the create-theme button that floats over the
 * last row does not move out of the way. `@GraphicsMode(NATIVE)` is what makes any of this
 * observable — the legacy Robolectric renderer stubs glyph widths, so text would stay 1x.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ThemeManagementScreenFontScaleTest : ThemeManagementScreenReachabilityFixture() {
    @Test
    fun largeFont_keepsCreateActionAndLastThemeRowReachable() {
        composeRule.setContent {
            MaterialTheme {
                withWindowHeightDp(WINDOW_HEIGHT_DP) {
                    WithFontScale(2f) {
                        ThemeManagementScreen(
                            onBackClick = {},
                            onCreateTheme = {},
                            onEditTheme = {},
                            onApplyTheme = {},
                            themes = themesForRender(),
                        onDeleteTheme = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        assertPrimaryActionsAndFirstRowReachable()
        assertListStartsBelowTopBar()
        assertListOverflowsThisWindow()
        assertLastRowAndItsActionReachable()
    }

    private companion object {
        /** Short enough that the eight fixture rows cannot all fit at once. */
        const val WINDOW_HEIGHT_DP = 600
    }
}
