package network.columba.app.ui.screens

import android.app.Application
import network.columba.app.test.WithFontScale
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C, font-scale variant for [NewCallScreen] (issue 088): at font scale 2 in the test
 * viewport's window, the back action must stay in place and both mode buttons — the last two rows
 * of the scrolling column, below four recent chips — must stay scroll-reachable and land inside the
 * window. Rendered at [NewCallPickerViewModel]'s cap of four recents, the worst case the picker can
 * show.
 *
 * `@GraphicsMode(NATIVE)` gives real text measurement — Robolectric's legacy renderer stubs glyph
 * widths, so font scale would have no observable effect (see `ComposeUiHarnessSelfTest`).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NewCallScreenFontScaleTest : NewCallScreenReachabilityFixture() {
    @Test
    fun largeFont_keepsModeSelectionReachable() {
        val viewModel = stackedRecentsViewModel()
        composeRule.setContent {
            WithFontScale(FONT_SCALE) {
                NewCallScreen(
                    onBackClick = {},
                    onModeSelected = {},
                    onRecentSelected = {},
                    viewModel = viewModel,
                )
            }
        }
        composeRule.waitForIdle()
        assertReachability()
    }

    private companion object {
        const val FONT_SCALE = 2f
    }
}
