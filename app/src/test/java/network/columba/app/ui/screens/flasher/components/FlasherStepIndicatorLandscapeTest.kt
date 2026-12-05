package network.columba.app.ui.screens.flasher.components

import android.app.Application
import androidx.compose.ui.unit.dp
import network.columba.app.viewmodel.FlasherStep
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C, short-landscape variant for [FlasherStepIndicator] (issue 107): the flasher wizard is a flow a
 * user plausibly runs with the phone lying flat while docking a device, and the stepper shares its width
 * with nothing — it is the whole window.
 *
 * Same contract as the font-scale variant, in a 640x272 dp window (the `w640dp-h320dp` qualifier's
 * viewport minus the 48 dp bar this rig's host window reports, certified by the fixture): every circle and
 * every label whole, with the size floors that tell a rendered row apart from one the layout measured
 * away. The second runner is the worst corner this widget has — sideways AND 2x type, on the step where
 * every circle is completed — and it is included because a stepper that survives both separately is not
 * yet shown to survive them together.
 *
 * Device shape comes from the `@Config` qualifier per the harness helper's Robolectric caveat; the frame
 * the assertions measure against is certified against the composition root by the fixture.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    qualifiers = "w640dp-h320dp-xhdpi",
)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FlasherStepIndicatorLandscapeTest : FlasherStepIndicatorReachabilityFixture() {
    @Test
    fun shortLandscape_keepsEveryStepCircleAndLabelWhole() {
        renderInWindow(landscapeWindow, 1f)
        circleNumbers.forEach { assertWholeInWindow(it, SMALL_MIN_HEIGHT_DP, SMALL_DIGIT_MIN_WIDTH_DP) }
        stepLabels.forEach { assertWholeInWindow(it, SMALL_MIN_HEIGHT_DP, LABEL_MIN_WIDTH_DP) }
        assertLeftToRightWithoutOverlap(stepLabels)
        stepLabels.zip(circleNumbers).forEach { (label, circle) ->
            assertCircleCentredOverItsLabel(circle, label)
        }
    }

    @Test
    fun shortLandscapeWithLargeType_keepsEveryStepCircleAndLabelWhole() {
        renderInWindow(landscapeWindow, 2f, FlasherStep.COMPLETE)
        circleNumbers.forEach { assertWholeInWindow(it, LARGE_MIN_HEIGHT_DP, LARGE_DIGIT_MIN_WIDTH_DP) }
        stepLabels.forEach { assertWholeInWindow(it, LARGE_MIN_HEIGHT_DP, LABEL_MIN_WIDTH_DP) }
        assertLeftToRightWithoutOverlap(stepLabels)
        stepLabels.zip(circleNumbers).forEach { (label, circle) ->
            assertCircleCentredOverItsLabel(circle, label)
        }
    }

    companion object {
        // 1x measures h 16 / digit w 8; a row the Column measured away lands near 7 dp.
        private val SMALL_MIN_HEIGHT_DP = 12.dp
        private val SMALL_DIGIT_MIN_WIDTH_DP = 6.dp

        // 2x measures h 28 (digit) / h 32 (label); the floor sits above the 1x h 16 instead.
        private val LARGE_MIN_HEIGHT_DP = 20.dp
        private val LARGE_DIGIT_MIN_WIDTH_DP = 10.dp

        // 1/5 of a 640 dp row is 122 dp for a label — a squeeze floor, not a scale floor.
        private val LABEL_MIN_WIDTH_DP = 40.dp
    }
}
