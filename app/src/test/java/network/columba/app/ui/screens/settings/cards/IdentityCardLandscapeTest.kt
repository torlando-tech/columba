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
 * Layer C, short-landscape variant for [IdentityCard] (issue 122): a phone turned sideways leaves ~176 dp
 * below the settings top bar for a card whose expanded body is two paragraphs and two buttons, so the band
 * shows barely one control at a time and everything below the header has to be scrolled to.
 *
 * The same controls the portrait variant pins are pinned here, reached the only way they can be:
 * `performScrollToNode` on the column that hosts the card, then whole-in-band and whole-in-window
 * containment on unclipped bounds plus measured height and width floors — a button the band squeezed to a
 * sliver would still lie inside the window, which is exactly what the floors refuse. The tail check
 * matters most in a window this short: with a viewport this small, "scrollable" and "reachable" are far
 * from the same claim.
 *
 * Device shape is pinned through the `@Config` qualifier per the harness helper's Robolectric caveat; the
 * frame the assertions measure against is certified against the composition root by the fixture — and
 * why the height below is the 272 dp that frame actually measures inside the 320 dp qualifier (48 dp of
 * status and navigation bar this theme does not draw under), not 320.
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
class IdentityCardLandscapeTest : IdentityCardReachabilityFixture() {
    override val windowWidthDp: Dp = 640.dp
    override val windowHeightDp: Dp = 272.dp

    @Test
    fun shortLandscape_collapseChevronAndPrimaryActionRemainInsideTheBand() {
        renderExpandedCard()

        assertCollapseChevronReachable()
        assertViewIdentityActionReachable()
    }

    @Test
    fun shortLandscape_secondaryActionRemainsInsideTheBandAsTheTailOfThePage() {
        renderExpandedCard()

        assertManageIdentitiesActionReachable()
        assertDeepestActionRestsAtTheScrollEnd()
    }
}
