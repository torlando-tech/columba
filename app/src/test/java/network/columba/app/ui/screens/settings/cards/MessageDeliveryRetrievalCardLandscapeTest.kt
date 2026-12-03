package network.columba.app.ui.screens.settings.cards

import android.app.Application
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C, short-landscape variant for [MessageDeliveryRetrievalCard] (issue 126): a phone turned sideways
 * leaves ~224 dp below the settings top bar for a card whose expanded body runs to two chip `FlowRow`s, four
 * buttons, three text-bearing rows and three switches, so the band shows barely a row at a time and everything
 * but the header has to be scrolled to.
 *
 * The same controls the portrait variant pins are pinned here, reached the only way they can be:
 * `performScrollToNode` on the column that hosts the card, then whole-in-band and whole-in-window containment
 * on unclipped bounds plus a measured height floor — a control the band squeezed to nothing would still lie
 * inside the window, which is exactly what the floor refuses. The tail check (the sort switch, the card's
 * deepest control, resting at the end of the scrollable content) matters most in a window this short: with a
 * viewport this small, "scrollable" and "reachable" are far from the same claim.
 *
 * Device shape is pinned through the `@Config` qualifier per the harness helper's Robolectric caveat; the frame
 * the assertions measure against is certified against the composition root by the fixture — the whole 640x320
 * dp screen. This rig's `createAndroidComposeRule` window carries no status/navigation band, so the claim here
 * is the full qualifier height rather than the 272 dp a `createComposeRule` rig reports for the same qualifier;
 * the assertion measures what the harness really shows either way.
 *
 * No `WithFontScale` here: this variant's stress is the window, not the text size.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    qualifiers = "w640dp-h320dp-xhdpi",
)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MessageDeliveryRetrievalCardLandscapeTest : MessageDeliveryRetrievalCardReachabilityFixture() {
    override val windowWidthDp: Dp = 640.dp
    override val windowHeightDp: Dp = 320.dp

    @Test
    fun shortLandscape_expandedCardKeepsItsHeaderAndDeliveryControlsReachable() {
        renderExpandedCard()

        assertCollapseChevronStaysInsideWindow()
        assertDeliveryMethodControlsReachable()
    }

    @Test
    fun shortLandscape_relayFormAndRetrievalControlsRemainReachable() {
        renderExpandedCard()

        assertRelayFormAndRetrievalControlsReachable()
    }

    @Test
    fun shortLandscape_sizeChipsAndSortToggleRemainReachableAndTheSortRowIsTheTail() {
        renderExpandedCard()

        assertSizeLimitAndSortControlsReachable()
        assertSortToggleRestsAtTheScrollEnd()
    }
}
