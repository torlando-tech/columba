package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C, short-landscape variant for [NomadNetBrowserScreen] (issue 089): in a 640x320dp window
 * the vertical budget roughly halves, so the top-bar actions that drive the browser (back,
 * identify, refresh, overflow) still have to sit entirely inside the window, and the last row of a
 * page longer than the window must still be bringable into view by the page's own scroll.
 *
 * `@Config(qualifiers = "w640dp-h320dp")` is what establishes the shape: the device itself reports
 * the short screen, so the composition root the containment check measures against IS the window
 * the user would have (plan §2.1 note 3 — a layout frame alone cannot resize the host activity
 * under Robolectric 4.16.1, and an oversized frame would overflow the root symmetrically). Same
 * shape the other screen-level landscape classes pin.
 *
 * `@GraphicsMode(NATIVE)` per plan §2.1: text measurement, and therefore what overflows a short
 * window, is only real under the native renderer.
 */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w640dp-h320dp", application = Application::class)
class NomadNetBrowserScreenLandscapeTest : NomadNetBrowserScreenHarness() {
    @Test
    fun shortLandscape_keepsBrowserActionsAndLastPageRowReachable() {
        stubCachedPage(source = TALL_PAGE_SOURCE)
        renderBrowser(wrapper = { content -> MaterialTheme { content() } })

        val extentPx = verticalScrollExtentPx()
        assertTrue(
            "The page column published a scroll extent of $extentPx px in the 640x320dp window; " +
                "a page of $TALL_PAGE_ROWS rows must overflow it and be scrollable.",
            extentPx > 0f,
        )
        assertBrowserReachable(LAST_TALL_ROW)
    }
}
