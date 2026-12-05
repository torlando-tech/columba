package network.columba.app.ui.screens

import android.app.Application
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C, short-landscape variant, for the rows of `InterfaceManagementScreen.kt` (issue 182; the
 * naming rationale is in [InterfaceCardFontScaleTest]).
 *
 * Sideways a phone leaves about 320dp for the whole list, so roughly three interface cards fit at once
 * and every row below them needs a scroll that lands the enable switch — the row's only primary action —
 * wholly inside the window. A card that grows (another status line, a taller chip) strands that control
 * below the fold, which is what the class fails.
 *
 * Both conditions of the band are asserted: plain type, and 2x type, where a card measures roughly 1.7x
 * taller and the same list has proportionally more of it off-screen. The shared contract in
 * [InterfaceCardReachabilityFixture] proves the list overflows the frame first, so neither test can pass
 * by nothing having to scroll.
 *
 * Device shape is pinned with the `@Config` qualifier per the harness helper's Robolectric caveat, with
 * more height than the 320dp window asks for: `requiredSize` draws the frame past a viewport that is too
 * short for it and Compose centres the excess, so [network.columba.app.test.assertHarnessWindowFitsViewport]
 * — which runs before any content assertion — reddens a frame that is not inside the screen the rule
 * shows. Robolectric's fake system bars take ~56dp of a `h…dp` qualifier.
 *
 * This is not a screen-level layer-C class: [InterfaceManagementScreen] builds
 * `hiltViewModel<InterfaceImportViewModel>()` in its body (`InterfaceManagementScreen.kt:133`), so the
 * Scaffold's back action and `+` FAB cannot be mounted outside a Hilt graph (the limit issue 079
 * recorded).
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    qualifiers = "w640dp-h400dp-xhdpi",
)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class InterfaceCardLandscapeTest : InterfaceCardReachabilityFixture() {
    @Test
    fun shortLandscape_keepsInterfaceCardSwitchReachable() {
        renderInWindow(SHORT_WINDOW_WIDTH_DP, SHORT_WINDOW_DP, 1f)
        assertRowsReachable()
    }

    @Test
    fun shortLandscapeWithLargeFont_keepsInterfaceCardSwitchReachable() {
        renderInWindow(SHORT_WINDOW_WIDTH_DP, SHORT_WINDOW_DP, 2f)
        assertRowsReachable()
    }

    companion object {
        private const val SHORT_WINDOW_WIDTH_DP = 640
        private const val SHORT_WINDOW_DP = 320
    }
}
