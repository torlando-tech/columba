package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import network.columba.app.test.WithFontScale
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C, font-scale variant for [NomadNetBrowserScreen] (issue 089): with type enlarged on a
 * modern phone window, the top-bar actions that drive the browser — back, identify, refresh,
 * overflow — must each still sit entirely inside the window, and the last row of a page longer
 * than the window must be bringable into view by the page's own scroll.
 *
 * The browser body is a `verticalScroll` column (monospace mode) inside a `PullToRefreshBox` that
 * already pads 88.dp above the app's bottom navigation bar, so the contract is "the last row can be
 * brought to the user", not "it fits". Both halves are pinned: `performScrollTo` on the last row
 * fails if no scrollable ancestor can reach it, and [verticalScrollExtentPx] pins the extent the
 * column publishes, which is what a `.verticalScroll(...)` regression takes away.
 *
 * Containment is checked strictly (whole box inside, zero-area rejected): the shared
 * `assertWithinWindow` accepts a one-pixel overlap, which would pass a control clipped to a sliver
 * (`.scratch/ui-extraction-harness/findings/assert-within-window-only-requires-overlap.md`).
 *
 * `WithFontScale(2f)` reproduces the framework's non-linear curve (~1.7x effective), and
 * `@GraphicsMode(NATIVE)` per plan §2.1: under Robolectric's legacy text stubs enlarged type is
 * measured at normal size, so the squeeze this class characterizes would be invisible.
 */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp", application = Application::class)
class NomadNetBrowserScreenFontScaleTest : NomadNetBrowserScreenHarness() {
    @Test
    fun largeFont_keepsBrowserActionsAndLastPageRowReachable() {
        stubCachedPage(source = TALL_PAGE_SOURCE)
        renderBrowser(
            wrapper = { content ->
                WithFontScale(FONT_SCALE) {
                    MaterialTheme { content() }
                }
            },
        )

        val extentPx = verticalScrollExtentPx()
        assertTrue(
            "The page column published a scroll extent of $extentPx px at font scale $FONT_SCALE; " +
                "a page of $TALL_PAGE_ROWS rows must overflow the window and be scrollable.",
            extentPx > 0f,
        )
        assertBrowserReachable(LAST_TALL_ROW)
    }

    private companion object {
        const val FONT_SCALE = 2f
    }
}
