package network.columba.app.ui.screens.settings.cards

import android.app.Application
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import network.columba.app.test.WithFontScale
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
 * at rest, or whole inside it after being scrolled to), and the tail check then refuses any content left
 * under the viewport below the deepest action.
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
}
