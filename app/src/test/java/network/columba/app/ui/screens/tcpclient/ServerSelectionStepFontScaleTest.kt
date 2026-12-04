package network.columba.app.ui.screens.tcpclient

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
 * Layer C, large-font variant for `ServerSelectionStep.kt` (issue 138): font scale 2 on a phone portrait
 * window. `WithFontScale(2f)` wraps the whole rig — bars included — because a device font scale is a property
 * of the display, and the wizard's bottom bar grows with it, which is part of the space left to the step.
 *
 * The certified window is `DpRect(0, 0, 411, 835)` (the `h891dp` qualifier's frame less the 56 dp status band
 * this theme does not draw under), of which the 64 dp `TopAppBar`, the `WizardBottomBar` grown by the same
 * font scale, and the step's own 16 dp padding leave a band measured at **474.5 dp** for the list. At 2x the
 * rows measure 110 dp, and the pinned catalog of six community servers plus the custom card plus the 100 dp
 * clearance does not fit: the last row is not composed at rest, so the checks below are about reaching it, not
 * about first paint. Reaching it clamps the list against the end of its content, which is what makes the tail
 * bound a distance rather than an extrapolation.
 *
 * Claims, and what each would miss on its own: [ServerSelectionStepReachabilityFixture] documents them. In
 * this window the band is taller than a row, so the strong form — four-edge containment in band and window,
 * with measured floors — is what is asserted; the reduced sliver form is
 * [ServerSelectionStepLandscapeTest]'s, where the band cannot hold a row at all.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    qualifiers = "w411dp-h891dp-xhdpi",
)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ServerSelectionStepFontScaleTest : ServerSelectionStepReachabilityFixture() {
    override val windowWidthDp: Dp = 411.dp

    override val windowHeightDp: Dp = 835.dp

    @Test
    fun largeFont_everyPrimaryActionStaysInsideTheReachableBand() {
        renderForReachability { content -> WithFontScale(SCALE_LARGE) { content() } }

        assertLastServerRowIsOffscreenAtRest()
        assertEveryPrimaryActionFitsWholeInBand()
    }

    @Test
    fun largeFont_lastServerRowRemainsTheEndOfTheScrollableContent() {
        renderForReachability { content -> WithFontScale(SCALE_LARGE) { content() } }

        assertLastServerRowIsTheEndOfTheScrollableContent()
    }

    /**
     * The rig's own non-vacuity: if `WithFontScale` stopped reaching the composition, every number in the two
     * tests above would still be green while describing a 1x step.
     */
    @Test
    fun largeFont_renderingActuallyGrew() {
        renderGrowthPair(scale = SCALE_LARGE)

        assertTextGrewUnder(SCALE_LARGE)
    }

    private companion object {
        /** Plan §1's "font scale 2.0" condition; renders at an effective ~1.7x through the framework's table. */
        private const val SCALE_LARGE = 2f
    }
}
