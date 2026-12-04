package network.columba.app.ui.screens.flasher.steps

import android.app.Application
import androidx.compose.ui.unit.dp
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C, short-landscape variant for [FirmwareSelectionStep] (issue 110): sideways a phone leaves a
 * 272dp-tall visible window (`w640dp-h320dp-xhdpi` after system bars, recorded in the fixture) for a
 * step whose populated branch is several screens long, so every action in it is behind a fold. The class
 * asserts both branches end in a control a user can actually reach — the
 * `Provision Only (Skip Flashing)` button of the official branch and the `Pick .zip file` button of the
 * custom branch — plus the band choice and the heading at large type.
 *
 * Device shape is pinned via the `@Config` qualifier; the frame the assertions measure against is that
 * qualifier's visible window, tagged by the fixture, and `renderInWindow` checks its width, the height
 * range that makes "short landscape" true, and that the tagged frame really is the composition root
 * before any content assertion runs. Heights are the measured unclipped ones recorded in
 * [FirmwareSelectionStepReachabilityFixture].
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    qualifiers = "w640dp-h320dp-xhdpi",
)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FirmwareSelectionStepLandscapeTest : FirmwareSelectionStepReachabilityFixture() {
    /** Measured in this window by the tail-bound probe: 20.0dp under the provision button's label. */
    override val maxTailBelowActionDp = 20.dp + 8.dp

    @Test
    fun shortLandscape_reachesTheProvisionActionAfterScrolling() {
        renderInWindow(SHORT_WINDOW_WIDTH_DP, MIN_SHORT_HEIGHT_DP, MAX_SHORT_HEIGHT_DP, 1f) { PopulatedStep() }
        assertScrollableContentOverflows()
        scrollToAndAssertWholeInWindow(PROVISION_LABEL, 32f)
        assertScrolledToTheTail(PROVISION_LABEL)
    }

    @Test
    fun shortLandscape_reachesThePickFileActionOfTheCustomBranch() {
        renderInWindow(SHORT_WINDOW_WIDTH_DP, MIN_SHORT_HEIGHT_DP, MAX_SHORT_HEIGHT_DP, 1f) { CustomStep() }
        assertScrollableContentOverflows()
        scrollToAndAssertWholeInWindow("Pick .zip file", 32f)
    }

    @Test
    fun shortLandscape_keepsTheHeadingAndBandChoiceWholeAtLargeType() {
        renderInWindow(SHORT_WINDOW_WIDTH_DP, MIN_SHORT_HEIGHT_DP, MAX_SHORT_HEIGHT_DP, 2f) { PopulatedStep() }
        assertWholeInWindow("Firmware Selection", 40f)
        scrollToAndAssertWholeInWindow("433 MHz", 32f)
    }

    companion object {
        private const val SHORT_WINDOW_WIDTH_DP = 640

        /** Bounds that make "this window is a short landscape" true; measured height in the fixture KDoc. */
        private const val MIN_SHORT_HEIGHT_DP = 200f
        private const val MAX_SHORT_HEIGHT_DP = 320f
        private const val PROVISION_LABEL = "Provision Only (Skip Flashing)"
    }
}
