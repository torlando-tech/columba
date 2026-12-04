package network.columba.app.ui.screens.tcpclient

import android.app.Application
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C, font-scale variant for `ReviewConfigureStep` (issue 137): 2x type inflates the tallest state the
 * step can be put into — the TCP wizard's review screen with the Tor block open (two extra fields) and the
 * KISS block open (a field plus its supporting-text row), stacked under a server recap card, three
 * connection fields, the IFAC card with two fields, a three-segment network-restriction row, the mode
 * dropdown and two switch cards whose descriptions wrap to several lines each.
 *
 * Rendered in the visible host window the `w411dp-h891dp-xhdpi` qualifier produces — 411 wide, and 835 tall
 * after the status band this theme does not draw under — inside the wizard's own chrome, so the band is what
 * [ReviewConfigureStepReachabilityFixture] describes: the step's scroll column between the `TopAppBar` and
 * the `WizardBottomBar`, never the 640 dp-wide frame the shared harness helper forces. Every control must be
 * reachable by scrolling and land wholly inside that band at its real measured size, and the fixed-MTU
 * supporting text must be the end of the scrollable content.
 *
 * `@GraphicsMode(NATIVE)` gives real text measurement: Robolectric's legacy renderer stubs glyph widths at
 * 5 px/char at any size, so font scale would have no observable effect and every claim here would
 * characterize a 1x step (plan §2.1 item 1). [largeFont_actuallyEnlargedTheLayout] proves that it did take
 * effect rather than assuming it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    qualifiers = "w411dp-h891dp-xhdpi",
)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReviewConfigureStepFontScaleTest : ReviewConfigureStepReachabilityFixture() {
    override val windowWidthDp: Int = PHONE_WIDTH_DP

    override val minVisibleHeightDp: Float = MIN_PHONE_HEIGHT_DP

    override val maxVisibleHeightDp: Float = MAX_PHONE_HEIGHT_DP

    @Test
    fun largeFont_reachesEveryControlOnTheStep() {
        renderStep(2f)
        assertStepOverflowsTheBandAtRest()
        assertEveryControlReachableAndUnsquizzed()
    }

    @Test
    fun largeFont_lastContentRowEndsTheScrollableStep() {
        renderStep(2f)
        assertStepOverflowsTheBandAtRest()
        assertNothingLiesBelowTheLastContentRow()
    }

    @Test
    fun largeFont_actuallyEnlargedTheLayout() {
        assertLayoutGrewUnderFontScale()
    }

    @Test
    fun probeLargeFontGeometry() {
        renderStep(2f)
        throw AssertionError(probeReport())
    }

    @Test
    fun probeUnscaledGeometry() {
        renderStep(1f)
        throw AssertionError(probeReport())
    }

    companion object {
        private const val PHONE_WIDTH_DP = 411

        /**
         * Bounds that make "this window is a tall phone" true. The visible height under this qualifier is
         * 835 dp (the `h891dp` frame minus the 56 dp status band this theme does not draw under); the band
         * the step scrolls inside is narrower again, by the app bar and the wizard's Save bar.
         */
        private const val MIN_PHONE_HEIGHT_DP = 700f

        private const val MAX_PHONE_HEIGHT_DP = 891f
    }
}
