package network.columba.app.ui.screens.flasher.steps

import android.app.Application
import androidx.compose.ui.unit.dp
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C, short-landscape variant for [TncConfigurationStep] (issue 113): sideways a phone leaves a
 * 272dp-tall visible window (`w640dp-h320dp-xhdpi` after system bars) for a step whose content stack —
 * heading, note, six region chips, eight preset cards, the five-field override form, then two actions —
 * is several screens long, so both actions and every field sit behind a fold. The class asserts each one
 * is reachable and lands whole in that window, ending at the tail, at normal type and again at 2x.
 *
 * Device shape comes from the `@Config` qualifier; the frame the assertions measure against is that
 * qualifier's visible window, tagged by the fixture, and `renderInWindow` checks its width, the height
 * range that makes "short landscape" true, and that the tagged frame really is the composition root
 * before any content assertion runs.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    qualifiers = "w640dp-h320dp-xhdpi",
)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TncConfigurationStepLandscapeTest : TncConfigurationStepReachabilityFixture() {

    /** Measured in this window by the tail-bound probe (issue 146): 4.0dp below `Skip (configure later)`. */
    override val maxTailBelowDeepestActionDp = 4.dp + 8.dp

    @Test
    fun shortLandscape_reachesBothActionsAndEndsAtTheTail() {
        renderInWindow(SHORT_WINDOW_WIDTH_DP, MIN_SHORT_HEIGHT_DP, MAX_SHORT_HEIGHT_DP, 1f) { ConfiguredStep() }
        assertScrollableContentOverflows()
        scrollToAndAssertWholeInWindow(PRIMARY_ACTION, ACTION_MIN_HEIGHT_DP)
        scrollToAndAssertWholeInWindow(SECONDARY_ACTION, ACTION_MIN_HEIGHT_DP)
        assertScrolledToTheTail(SECONDARY_ACTION)
    }

    @Test
    fun shortLandscape_reachesTheOverrideFieldsOfTheOpenedForm() {
        renderInWindow(SHORT_WINDOW_WIDTH_DP, MIN_SHORT_HEIGHT_DP, MAX_SHORT_HEIGHT_DP, 1f) { ConfiguredStep() }
        openAdvanced()
        assertScrollableContentOverflows()
        for (field in OVERRIDE_FIELD_LABELS) {
            scrollToAndAssertWholeInWindow(field, 55f)
        }
        scrollToAndAssertWholeInWindow(PRIMARY_ACTION, ACTION_MIN_HEIGHT_DP)
    }

    @Test
    fun shortLandscape_reachesTheLastPresetCardAndTheRegionChoice() {
        renderInWindow(SHORT_WINDOW_WIDTH_DP, MIN_SHORT_HEIGHT_DP, MAX_SHORT_HEIGHT_DP, 1f) { ConfiguredStep() }
        assertScrollableContentOverflows()
        scrollToAndAssertWholeInWindow("US / Americas", 25f)
        scrollToAndAssertWholeInWindow("Long Slow", 60f)
        scrollToAndAssertWholeInWindow(PRIMARY_ACTION, ACTION_MIN_HEIGHT_DP)
    }

    @Test
    fun shortLandscape_keepsTheHeadingWholeAndTheActionsReachableAtLargeType() {
        renderInWindow(SHORT_WINDOW_WIDTH_DP, MIN_SHORT_HEIGHT_DP, MAX_SHORT_HEIGHT_DP, 2f) { ConfiguredStep() }
        assertWholeInWindow("Flash Successful", 35f)
        assertScrollableContentOverflows()
        scrollToAndAssertWholeInWindow("Korea", 30f)
        scrollToAndAssertWholeInWindow(PRIMARY_ACTION, 45f)
        scrollToAndAssertWholeInWindow(SECONDARY_ACTION, 40f)
    }

    companion object {
        private const val SHORT_WINDOW_WIDTH_DP = 640

        /** Bounds that make "this window is a short landscape" true; measured height in the fixture KDoc. */
        private const val MIN_SHORT_HEIGHT_DP = 200f
        private const val MAX_SHORT_HEIGHT_DP = 320f
        private const val PRIMARY_ACTION = "Apply Configuration"
        private const val SECONDARY_ACTION = "Skip (configure later)"

        /** Both actions measure 40dp tall here (fixture KDoc); an equality floor would red on one pixel. */
        private const val ACTION_MIN_HEIGHT_DP = 32f

        /** The step's five override fields, top to bottom. */
        private val OVERRIDE_FIELD_LABELS =
            listOf("Frequency (MHz)", "BW (kHz)", "SF (7-12)", "CR (5-8)", "TX Power (dBm)")
    }
}
