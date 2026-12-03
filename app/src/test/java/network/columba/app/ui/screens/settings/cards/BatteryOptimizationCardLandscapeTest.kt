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
 * Layer C, short-landscape variant for [BatteryOptimizationCard] (issue 119): a phone turned sideways
 * leaves ~208 dp below the settings top bar for a card whose expanded body is a picker plus a status hint
 * plus two buttons, so the band shows barely a row at a time and everything but the header has to be
 * scrolled to.
 *
 * The same controls the portrait variant pins are pinned here, reached the only way they can be:
 * `performScrollToNode` on the column that hosts the card, then whole-in-viewport and whole-in-window
 * containment on unclipped bounds plus a measured height floor — a row the band squeezed to nothing would
 * still lie inside the window, which is exactly what the floor refuses. The tail checks (each branch's
 * deepest action at the end of the scrollable content) matter most in a window this short: with a viewport
 * this small, "scrollable" and "reachable" are far from the same claim.
 *
 * Device shape is pinned through the `@Config` qualifier per the harness helper's Robolectric caveat; the
 * frame the assertions measure against is certified against the composition root by the fixture, which is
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
class BatteryOptimizationCardLandscapeTest : BatteryOptimizationCardReachabilityFixture() {
    override val windowWidthDp: Dp = 640.dp
    override val windowHeightDp: Dp = 272.dp

    @Test
    fun shortLandscape_expandedCardKeepsItsHeaderAndProfilePickerReachable() {
        renderExpandedCard()

        assertCollapseChevronStaysInsideWindow()
        assertProfilePickerRowsReachable()
    }

    @Test
    fun shortLandscape_requestAndManualButtonsRemainReachableWhileRestricted() {
        renderExpandedCard()

        assertExemptionButtonsReachable()
        assertManualSettingsRestsAtTheScrollEnd()
    }

    @Test
    fun shortLandscape_exemptedBranchKeepsItsSingleActionReachableAtTheEnd() {
        renderExpandedCard(exempted = true)

        assertViewSettingsButtonReachable()
        assertViewSettingsRestsAtTheScrollEnd()
    }
}
