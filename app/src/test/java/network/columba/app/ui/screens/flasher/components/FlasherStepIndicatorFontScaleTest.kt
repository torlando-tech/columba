package network.columba.app.ui.screens.flasher.components

import android.app.Application
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C, font-scale variant for [FlasherStepIndicator] (issue 107): 2x type in a real phone-portrait
 * window (411 dp — `withWindowHeightDp` renders 640 dp, where the sideways squeeze this widget suffers
 * would be measured away).
 *
 * Containment is the cheap half here: the stepper is ~76 dp of content in an 835 dp window, so nothing
 * moves off screen at 2x on its own. What carries the class is the size floors, chosen from the
 * measurements in [FlasherStepIndicatorReachabilityFixture] (digit `h 16 → 28`, label `h 16 → 32`): every
 * floor sits above the scale-1 measurement, so the class fails if [network.columba.app.test.WithFontScale]
 * ever stops applying the scale, and every floor sits far above the ~7 dp a label row measures when the
 * Column it lives in runs out of vertical budget — the failure a weighted row produces instead of moving
 * its children off window, and invisible to the shared overlap-only `assertWithinWindow`.
 *
 * `@GraphicsMode(GraphicsMode.Mode.NATIVE)` per plan §2.1: without it `Paint.measureText` is stubbed and
 * font scale has no observable effect on layout.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    qualifiers = "w411dp-h891dp-xhdpi",
)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FlasherStepIndicatorFontScaleTest : FlasherStepIndicatorReachabilityFixture() {
    @Test
    fun largeFont_keepsEveryStepCircleAndLabelWholeInsideAPhoneWindow() {
        renderInWindow(portraitWindow, 2f)
        circleNumbers.forEach { assertWholeInWindow(it, LARGE_DIGIT_MIN_HEIGHT_DP, DIGIT_MIN_WIDTH_DP) }
        stepLabels.forEach { assertWholeInWindow(it, LARGE_LABEL_MIN_HEIGHT_DP, LABEL_MIN_WIDTH_DP) }
    }

    @Test
    fun largeFont_keepsTheLabelRowInItsOwnColumnsUnderTheCircles() {
        renderInWindow(portraitWindow, 2f)
        assertLeftToRightWithoutOverlap(stepLabels)
        stepLabels.zip(circleNumbers).forEach { (label, circle) ->
            val labelRect = boundsOf(label)
            val circleRect = boundsOf(circle)
            assertTrue(
                "'$label' ($labelRect) does not sit below its circle '$circle' ($circleRect): the label " +
                    "row no longer reads as the caption of the circle above it",
                labelRect.top >= circleRect.bottom,
            )
            assertCircleCentredOverItsLabel(circle, label)
        }
    }

    companion object {
        // Above the scale-1 measurement (h 16), below the scale-2 one — see the fixture's table.
        private val LARGE_DIGIT_MIN_HEIGHT_DP = 20.dp
        private val LARGE_LABEL_MIN_HEIGHT_DP = 20.dp

        // Squeeze floors: 1/5 of a 411 dp row is 75.5 dp at any scale, 8-15.5 dp for a digit.
        private val DIGIT_MIN_WIDTH_DP = 6.dp
        private val LABEL_MIN_WIDTH_DP = 40.dp
    }
}
