package network.columba.app.ui.screens.offlinemaps

import android.app.Application
import androidx.compose.ui.unit.dp
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C, font-scale variant for [OfflineMapsScreen] (issue 115): 2x type inflates every region card
 * — status chip, size, radius/zoom line, the map-data line and the update row — so six of them plus
 * the storage summary no longer fit a phone held upright. Rendered in the visible host window the
 * `w411dp-h891dp-xhdpi` qualifier produces (411 wide, 835 tall after system bars — never the 640dp-wide
 * frame the shared harness helper forces), the top bar's two actions and the download FAB must stay
 * whole in the window, and the last region's own actions (`Set as default`, `Update Now`, `Delete`)
 * must be bringable wholly into it, ending at the tail of the list rather than a screenful above it.
 *
 * Each height floor in the fixture sits under the measured height of the same node in this window and
 * far above what a row clipped at the window edge measures, so the class also fails if
 * [network.columba.app.test.WithFontScale] ever stops applying the scale rather than only if the layout
 * moves. `@GraphicsMode(NATIVE)` gives real text measurement: the legacy renderer stubs glyph widths, so
 * font scale would have no observable effect.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    qualifiers = "w411dp-h891dp-xhdpi",
)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OfflineMapsScreenFontScaleTest : OfflineMapsScreenReachabilityFixture() {
    /** Sized from the probe run of this class, plus 8dp of slack; see the fixture's `maxTailBelowLastCardDp`. */
    override val maxTailBelowLastCardDp = 0.dp

    @Test
    fun largeFont_keepsTopBarActionsAndFabWholeInWindow() {
        renderInWindow(PHONE_WIDTH_DP, MIN_PHONE_HEIGHT_DP, MAX_PHONE_HEIGHT_DP, scale = 2f)

        assertChromeWholeInWindow()
    }

    @Test
    fun largeFont_reachesTheLastRegionsActionsByScrolling() {
        renderInWindow(PHONE_WIDTH_DP, MIN_PHONE_HEIGHT_DP, MAX_PHONE_HEIGHT_DP, scale = 2f)

        assertExactlyOneScrollingList()
        assertListOverflowsWindow()
        assertTailActionsReachableByScrolling()
        // the FAB is chrome, not content: reaching the tail must not cost the primary action
        assertFabWholeInWindow()
    }

    @Test
    fun largeFont_lastRegionIsTheEndOfTheList() {
        renderInWindow(PHONE_WIDTH_DP, MIN_PHONE_HEIGHT_DP, MAX_PHONE_HEIGHT_DP, scale = 2f)

        assertListOverflowsWindow()
        scrollToListTail()

        assertLastRegionRestsAtTheScrollEnd()
    }

    companion object {
        private const val PHONE_WIDTH_DP = 411

        /** Bounds that make "this window is a tall phone" true; the measured height is in the fixture KDoc. */
        private const val MIN_PHONE_HEIGHT_DP = 700f
        private const val MAX_PHONE_HEIGHT_DP = 891f
    }
}
