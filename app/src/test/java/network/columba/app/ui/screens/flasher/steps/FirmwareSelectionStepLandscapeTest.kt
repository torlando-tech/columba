package network.columba.app.ui.screens.flasher.steps

import android.app.Application
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C, short-landscape variant for [FirmwareSelectionStep] (issue 110): sideways a phone leaves a
 * 320dp-tall frame for a step whose populated branch is several screens long, so every action in it is
 * behind a fold. The class asserts both branches end in a control a user can actually reach — the
 * `Provision Only (Skip Flashing)` button of the official branch and the `Pick .zip file` button of the
 * custom branch — plus the band choice and the heading at large type.
 *
 * Device shape is pinned via the `@Config` qualifier per the harness helper's Robolectric caveat; the
 * frame the assertions measure against is the helper's 640x320dp window, and `renderInWindow` checks
 * both of those numbers before any content assertion runs. Heights are the measured unclipped ones
 * recorded in [FirmwareSelectionStepReachabilityFixture].
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    qualifiers = "w640dp-h320dp-xhdpi",
)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FirmwareSelectionStepLandscapeTest : FirmwareSelectionStepReachabilityFixture() {
    @Test
    fun shortLandscape_reachesTheProvisionActionAfterScrolling() {
        renderInWindow(SHORT_WINDOW_WIDTH_DP, SHORT_WINDOW_DP, 1f) { PopulatedStep() }
        assertScrollableContentOverflows()
        scrollToAndAssertWholeInWindow(PROVISION_LABEL, 40f)
        assertScrolledToTheTail()
    }

    @Test
    fun shortLandscape_reachesThePickFileActionOfTheCustomBranch() {
        renderInWindow(SHORT_WINDOW_WIDTH_DP, SHORT_WINDOW_DP, 1f) { CustomStep() }
        assertScrollableContentOverflows()
        scrollToAndAssertWholeInWindow("Pick .zip file", 40f)
    }

    @Test
    fun shortLandscape_keepsTheHeadingAndBandChoiceWholeAtLargeType() {
        renderInWindow(SHORT_WINDOW_WIDTH_DP, SHORT_WINDOW_DP, 2f) { PopulatedStep() }
        assertWholeInWindow("Firmware Selection", 40f)
        scrollToAndAssertWholeInWindow("433 MHz", 40f)
    }

    companion object {
        private const val SHORT_WINDOW_WIDTH_DP = 640
        private const val SHORT_WINDOW_DP = 320
        private const val PROVISION_LABEL = "Provision Only (Skip Flashing)"
    }
}
