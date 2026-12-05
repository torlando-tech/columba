package network.columba.app.ui.screens.settings.cards

import android.app.Application
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import network.columba.app.test.WithFontScale
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C, font-scale variant for [IdentityCard] (issue 122): the expanded card at 2x font in a real
 * phone-portrait window (411 dp wide — `ComposeUiHarness.withWindowHeightDp` renders 640 dp and would
 * measure the wrapping pressure away).
 *
 * The card's worst case by construction: its body is two long paragraphs of body copy above two
 * full-width actions, and both paragraphs grow with the font. Enlarging them pushes the actions down the
 * band, and the deeper they sit the more of the card has to be scrolled before a user can reach
 * `Manage Identities` at all. Whether that scroll exists is measured, not assumed — the rig reads the
 * column's published scroll range and holds the controls to the corresponding claim (whole inside the band
 * at rest, or whole inside it after being scrolled to), and the tail check then refuses whatever separates
 * the deepest action from the end of the scrollable content — measured from the action's own edge as band
 * remainder plus unscrolled remainder, and from the card's own bottom edge where the column reports no
 * extent to scroll. The last two tests below hold both readings.
 *
 * The window is the rule's own: the fixture pins the device shape through the qualifier below and measures
 * against a frame [IdentityCardReachabilityFixture] certifies equals the composition root — 835 dp of the
 * 891 dp screen height, the 56 dp difference being the status and navigation bar band this test theme does
 * not draw under.
 *
 * `@GraphicsMode(GraphicsMode.Mode.NATIVE)` per plan §2.1: without it `Paint.measureText` is stubbed and
 * font scale has no observable effect on layout.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    qualifiers = "w411dp-h891dp-xhdpi",
)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class IdentityCardFontScaleTest : IdentityCardReachabilityFixture() {
    override val windowWidthDp: Dp = 411.dp
    override val windowHeightDp: Dp = 835.dp

    @Test
    fun largeFont_collapseChevronAndPrimaryActionRemainInsideTheBand() {
        renderExpandedCard { content -> WithFontScale(2f) { content() } }

        assertCollapseChevronReachable()
        assertViewIdentityActionReachable()
    }

    @Test
    fun largeFont_secondaryActionRemainsInsideTheBandAsTheTailOfThePage() {
        renderExpandedCard { content -> WithFontScale(2f) { content() } }

        assertManageIdentitiesActionReachable()
        assertDeepestActionRestsAtTheScrollEnd()
    }

    /**
     * The tail claim's card-edge branch, checked in: with the page stand-in gone the card is the whole page,
     * the band contains it, and the column publishes an axis with **zero** extent. The claim then measures
     * from the tail control's edge to the card's own bottom edge — not to the band foot, which sits 367.5 dp
     * below an unmutated card in this window, and not to the viewport, which has no extent left to report.
     */
    @Test
    fun largeFont_tailClaimHoldsOnTheCardEdgeWhenTheColumnHasNoExtent() {
        renderExpandedCard(pageAboveCardDp = 0.dp) { content -> WithFontScale(2f) { content() } }

        assertManageIdentitiesActionReachable()
        assertDeepestActionRestsAtTheScrollEnd()
    }

    /**
     * The same page with a row grown under the card's last control, inside the card's container, must go
     * red. This is the state the viewport-form read was blind to: with no extent to subtract, `maxValue -
     * value` is `0.dp` however much content sits under the action, so the assertion this branch replaced
     * passed it at `0.0.dp <= 40.dp`. Delete the branch and this test goes red; the one above keeps the
     * branch from being replaced by something that merely happens to be green here.
     */
    @Test
    fun largeFont_rowGrownUnderTheCardReddensTheTailClaimWhenTheColumnHasNoExtent() {
        renderExpandedCard(pageAboveCardDp = 0.dp, belowCard = { RowUnderCard() }) { content ->
            WithFontScale(2f) { content() }
        }

        assertManageIdentitiesActionReachable()
        val failure = assertThrows(AssertionError::class.java) { assertDeepestActionRestsAtTheScrollEnd() }
        assertTrue(
            "the tail claim failed, but not through the card-edge branch: ${failure.message}",
            checkNotNull(failure.message).contains("no scroll extent"),
        )
    }
}
