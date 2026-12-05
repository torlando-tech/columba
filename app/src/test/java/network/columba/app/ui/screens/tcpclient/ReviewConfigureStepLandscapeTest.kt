package network.columba.app.ui.screens.tcpclient

import android.app.Application
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C, short-landscape variant for `ReviewConfigureStep` (issue 137): the same deepest state — Tor
 * fields and the KISS block both open — in a window 2.6 times shorter than the phone portrait one, at the
 * default font scale. Shortness is the whole stress here: with the wizard's `TopAppBar` and `WizardBottomBar`
 * claiming their own height, the step's scroll column is left with a band roughly one card tall, so every
 * one of its controls except the first sits behind a fold, and any layout that strands the tail — a fixed
 * height, a spacer that does not shrink, a scroll container that stops short — strands most of the form.
 *
 * Rendered in the visible host window the `w640dp-h320dp-xhdpi` qualifier produces (640 x 272 after the
 * status band), *not* in `ComposeUiHarness.withWindowHeightDp`: that helper pins the width at 640 dp via a
 * `requiredSize` frame the host viewport centres by overflowing it, so containment against it certifies
 * content above and below the display. [ReviewConfigureStepReachabilityFixture] tags `fillMaxSize()` and
 * proves the tagged frame coincides with the composition root before measuring anything.
 * Measured on unmodified production, this window's reachable band is
 * `DpRect(16.0, 80.0)-(624.0, 176.0)`: 608 x 96 dp — one card of this step, and one inch shorter than the
 * step's fixed-MTU block (576 x 100 dp), which is why that row's band claim degrades to middle-visible and
 * why its tail bound is the strict one (`findings/tcp-wizard-review-step-taller-than-short-landscape-band.md`).
 *
 * `@GraphicsMode(NATIVE)` matches the font-scale runner so both characterize real text metrics; here it
 * additionally keeps the description paragraphs at their real line counts, which decide how tall the tail is.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    qualifiers = "w640dp-h320dp-xhdpi",
)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReviewConfigureStepLandscapeTest : ReviewConfigureStepReachabilityFixture() {
    override val windowWidthDp: Int = LANDSCAPE_WIDTH_DP

    override val minVisibleHeightDp: Float = MIN_LANDSCAPE_HEIGHT_DP

    override val maxVisibleHeightDp: Float = MAX_LANDSCAPE_HEIGHT_DP

    @Test
    fun shortWindow_reachesEveryControlOnTheStep() {
        renderStep(1f)
        assertStepOverflowsTheBandAtRest()
        assertEveryControlReachableAndUnsquizzed()
    }

    @Test
    fun shortWindow_lastContentRowEndsTheScrollableStep() {
        renderStep(1f)
        assertStepOverflowsTheBandAtRest()
        assertNothingLiesBelowTheLastContentRow()
    }

    @Test
    fun shortWindow_withLargeFontStillReachesTheTail() {
        renderStep(2f)
        assertStepOverflowsTheBandAtRest()
        assertNothingLiesBelowTheLastContentRow()
    }

    companion object {
        private const val LANDSCAPE_WIDTH_DP = 640

        /**
         * Bounds that make "this window is a short landscape screen" true. The visible height under this
         * qualifier is 272 dp (the `h320dp` frame minus the 48 dp status band); the step's band is
         * [ReviewConfigureStepReachabilityFixture]'s narrower scroll column inside it.
         */
        private const val MIN_LANDSCAPE_HEIGHT_DP = 250f

        private const val MAX_LANDSCAPE_HEIGHT_DP = 320f
    }
}
