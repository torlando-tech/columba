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
 * leaves ~256 dp below the settings top bar for a card whose expanded body is a picker plus a status hint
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
 * frame the assertions measure against is certified against the composition root by the fixture — the whole
 * 640x320 dp screen. This rig's `createAndroidComposeRule` window carries no status/navigation band, so the
 * claim here is the full qualifier height rather than the 272 dp a `createComposeRule` rig reports for the
 * same qualifier; the assertion measures what the harness really shows either way.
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
    override val windowHeightDp: Dp = 320.dp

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
