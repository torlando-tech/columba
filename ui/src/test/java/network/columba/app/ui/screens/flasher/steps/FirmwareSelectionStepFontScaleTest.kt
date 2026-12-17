package network.columba.app.ui.screens.flasher.steps

import android.app.Application
import androidx.compose.ui.unit.dp
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C, font-scale variant for [FirmwareSelectionStep] (issue 110): 2x type inflates every row of
 * the longest branch in the wizard — four source chips stacked in a column, the board dropdown, the two
 * band chips, two cached-package chips, the download dropdown, the recap card and finally the
 * `Provision Only (Skip Flashing)` button. Rendered in the visible host window the
 * `w411dp-h891dp-xhdpi` qualifier produces — 411 wide and 835 tall after system bars, never the
 * 640dp-wide frame the shared harness helper forces — the step must keep its headings and source
 * choices whole, and everything behind the fold, the required band choice and the provision button,
 * must be reachable by scrolling to it and land wholly in the window at its real measured size.
 *
 * Each height floor below sits under the measured height of the same node in this window and far above
 * the few dp a row clipped at the window edge measures (the measurements are recorded in
 * [FirmwareSelectionStepReachabilityFixture]), so the class also fails if
 * [network.columba.app.test.WithFontScale] ever stops applying the scale rather than only if the layout
 * moves. `@GraphicsMode(NATIVE)` gives real text measurement; the legacy renderer stubs glyph widths, so
 * font scale would have no observable effect.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    qualifiers = "w411dp-h891dp-xhdpi",
)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FirmwareSelectionStepFontScaleTest : FirmwareSelectionStepReachabilityFixture() {
    /** Measured in this window by the tail-bound probe: 16.0dp under the provision button's label. */
    override val maxTailBelowActionDp = 16.dp + 8.dp

    @Test
    fun largeFont_keepsTheHeadingsAndSourceChoicesWhole() {
        renderInWindow(PHONE_WIDTH_DP, MIN_PHONE_HEIGHT_DP, MAX_PHONE_HEIGHT_DP, 2f) { PopulatedStep() }
        assertWholeInWindow("Firmware Selection", 40f)
        assertWholeInWindow("Choose the firmware to flash", 26f)
        assertWholeInWindow("Firmware Source", 35f)
        assertWholeInWindow("RNode Official", 32f)
    }

    @Test
    fun largeFont_reachesTheRequiredFrequencyBandChoiceByScrolling() {
        renderInWindow(PHONE_WIDTH_DP, MIN_PHONE_HEIGHT_DP, MAX_PHONE_HEIGHT_DP, 2f) { PopulatedStep() }
        assertScrollableContentOverflows()
        scrollToAndAssertWholeInWindow("433 MHz", 32f)
        assertWholeInWindow("868/915 MHz", 32f)
    }

    @Test
    fun largeFont_reachesTheProvisionActionAndEndsAtTheTail() {
        renderInWindow(PHONE_WIDTH_DP, MIN_PHONE_HEIGHT_DP, MAX_PHONE_HEIGHT_DP, 2f) { PopulatedStep() }
        assertScrollableContentOverflows()
        scrollToAndAssertWholeInWindow(PROVISION_LABEL, 40f)
        assertScrolledToTheTail(PROVISION_LABEL)
    }

    companion object {
        private const val PHONE_WIDTH_DP = 411

        /** Bounds that make "this window is a tall phone" true; the measured height is in the fixture KDoc. */
        private const val MIN_PHONE_HEIGHT_DP = 700f
        private const val MAX_PHONE_HEIGHT_DP = 891f
        private const val PROVISION_LABEL = "Provision Only (Skip Flashing)"
    }
}
