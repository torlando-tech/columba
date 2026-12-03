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
 * Layer C, short-landscape variant for [MapSourcesCard] (issue 125): a phone turned sideways leaves a 208 dp
 * band under the settings top bar for a card whose expanded body is a description, two section labels and
 * two two-line toggle rows. Measured at rest, even the collapse chevron starts below that band
 * (`DpRect(top=356.0, bottom=396.0)` against a band ending at `272.0`) with 388 dp of content still under
 * the viewport, and the card is not the first thing on the page either — the rig stacks what
 * `SettingsScreen` places ahead of it — so every control here, header included, has to be scrolled to.
 *
 * The same controls the portrait variant pins are pinned here, reached the only way they can be:
 * `performScrollToNode` on the column that hosts the card, then whole-in-band and whole-in-window
 * containment on unclipped bounds plus measured height and width floors — a row the band squeezed to
 * nothing would still lie inside the window, which is exactly what the floors refuse. The tail check (the
 * declutter row as the end of the scrollable content) matters most in a window this short: with a viewport
 * this small, "scrollable" and "reachable" are far from the same claim.
 *
 * Device shape is pinned through the `@Config` qualifier per the harness helper's Robolectric caveat; the
 * frame the assertions measure against is certified against the composition root by the fixture (640x272 dp
 * here: the qualifier's 320 dp minus the 48 dp system bar this rig's host window reports).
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
class MapSourcesCardLandscapeTest : MapSourcesCardReachabilityFixture() {
    override val windowWidthDp: Dp = 640.dp
    override val windowHeightDp: Dp = 272.dp

    @Test
    fun shortLandscape_collapseChevronAndHttpSourceRowRemainInsideTheBand() {
        renderExpandedCard()

        assertCollapseChevronReachable()
        assertHttpSourceRowReachable()
    }

    @Test
    fun shortLandscape_declutterRowRemainsInsideTheBandAsTheTailOfThePage() {
        renderExpandedCard()

        assertDeclutterRowReachable()
        assertDeepestActionRestsAtTheScrollEnd()
    }
}
