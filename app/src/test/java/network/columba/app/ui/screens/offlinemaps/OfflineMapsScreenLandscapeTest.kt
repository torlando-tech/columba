package network.columba.app.ui.screens.offlinemaps

import android.app.Application
import androidx.compose.ui.unit.dp
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C, short-landscape variant for [OfflineMapsScreen] (issue 115): a phone turned sideways leaves a
 * 272dp-tall visible window (`w640dp-h320dp-xhdpi` after system bars, recorded in the fixture) for a
 * screen whose six region cards run to several screens, so every region below the first is behind a
 * fold and the card actions of the last one are the deepest thing on it.
 *
 * Device shape is pinned through the `@Config` qualifier; the frame the assertions measure against is
 * that qualifier's visible window, tagged by the fixture, and `renderInWindow` checks its width, the
 * height range that makes "short landscape" true, and that the tagged frame really is the composition
 * root before any content assertion runs. The last test re-runs the reachability contract at 2x type in
 * this window, where a card's own height grows and the leftover band shrinks at once.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    qualifiers = "w640dp-h320dp-xhdpi",
)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OfflineMapsScreenLandscapeTest : OfflineMapsScreenReachabilityFixture() {
    /** Sized from the probe run of this class, plus 8dp of slack; see the fixture's `maxTailBelowLastCardDp`. */
    override val maxTailBelowLastCardDp = 0.dp

    @Test
    fun shortLandscape_keepsTopBarActionsAndFabWholeInWindow() {
        renderInWindow(SHORT_WINDOW_WIDTH_DP, MIN_SHORT_HEIGHT_DP, MAX_SHORT_HEIGHT_DP, scale = 1f)

        assertChromeWholeInWindow()
    }

    @Test
    fun shortLandscape_reachesTheLastRegionsActionsByScrolling() {
        renderInWindow(SHORT_WINDOW_WIDTH_DP, MIN_SHORT_HEIGHT_DP, MAX_SHORT_HEIGHT_DP, scale = 1f)

        assertExactlyOneScrollingList()
        assertListOverflowsWindow()
        assertTailActionsReachableByScrolling()
        assertFabWholeInWindow()
    }

    @Test
    fun shortLandscape_lastRegionIsTheEndOfTheList() {
        renderInWindow(SHORT_WINDOW_WIDTH_DP, MIN_SHORT_HEIGHT_DP, MAX_SHORT_HEIGHT_DP, scale = 1f)

        assertListOverflowsWindow()
        scrollToListTail()

        assertLastRegionRestsAtTheScrollEnd()
    }

    @Test
    fun shortLandscapeAtLargeType_stillReachesTheLastRegionActions() {
        renderInWindow(SHORT_WINDOW_WIDTH_DP, MIN_SHORT_HEIGHT_DP, MAX_SHORT_HEIGHT_DP, scale = 2f)

        assertListOverflowsWindow()
        assertTailActionsReachableByScrolling()
    }

    companion object {
        private const val SHORT_WINDOW_WIDTH_DP = 640

        /** Bounds that make "this window is a short landscape" true; measured height in the fixture KDoc. */
        private const val MIN_SHORT_HEIGHT_DP = 200f
        private const val MAX_SHORT_HEIGHT_DP = 320f
    }
}
