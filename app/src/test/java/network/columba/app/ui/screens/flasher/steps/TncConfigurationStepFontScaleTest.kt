package network.columba.app.ui.screens.flasher.steps

import android.app.Application
import androidx.compose.ui.unit.dp
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C, font-scale variant for [TncConfigurationStep] (issue 113): 2x type inflates the tallest
 * branch of the step — heading, standalone note, six region chips, eight preset cards each stacked with
 * a description row and three parameter chips, the five override fields and finally the Apply / Skip
 * pair. Rendered in the visible host window the `w411dp-h891dp-xhdpi` qualifier produces — 411 wide and
 * 835 tall after system bars, never the 640dp-wide frame the shared `withWindowHeightDp` helper forces —
 * the heading must stay whole and everything below the fold must be reachable by scrolling to it and
 * land wholly in the window at its real measured size: every preset card, every override field, and
 * both actions, with Apply being the one the step cannot be completed without.
 *
 * Each height floor below sits under the measured height of the same node in this window and far above
 * the few dp a row clipped at the window edge measures (measurements in
 * [TncConfigurationStepReachabilityFixture]), so the class also fails if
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
class TncConfigurationStepFontScaleTest : TncConfigurationStepReachabilityFixture() {

    /** Measured in this window by the tail-bound probe (issue 146): 0.0dp below `Skip (configure later)`. */
    override val maxTailBelowDeepestActionDp = 0.dp + 8.dp

    @Test
    fun largeFont_keepsTheHeadingAndBothSectionTitlesWhole() {
        renderInWindow(PHONE_WIDTH_DP, MIN_PHONE_HEIGHT_DP, MAX_PHONE_HEIGHT_DP, 2f) { ConfiguredStep() }
        assertWholeInWindow("Flash Successful", 35f)
        assertWholeInWindow("Configure transport mode", 25f)
        assertWholeInWindow("Region", 30f)
        assertWholeInWindow("Modem Preset", 30f)
    }

    @Test
    fun largeFont_reachesEveryPresetCardByScrolling() {
        renderInWindow(PHONE_WIDTH_DP, MIN_PHONE_HEIGHT_DP, MAX_PHONE_HEIGHT_DP, 2f) { ConfiguredStep() }
        assertScrollableContentOverflows()
        for (preset in PRESET_LABELS) {
            scrollToAndAssertWholeInWindow(preset, PRESET_CARD_MIN_HEIGHT_DP)
        }
    }

    @Test
    fun largeFont_reachesEveryOverrideFieldAndItsActionBelow() {
        renderInWindow(PHONE_WIDTH_DP, MIN_PHONE_HEIGHT_DP, MAX_PHONE_HEIGHT_DP, 2f) { ConfiguredStep() }
        openAdvanced()
        assertScrollableContentOverflows()
        for (field in OVERRIDE_FIELD_LABELS) {
            scrollToAndAssertWholeInWindow(field, 70f)
        }
        // The tail is the secondary action: scrolling to it brings both actions into view together,
        // whereas scrolling only to Apply leaves Skip below the fold (where clipped bounds are empty).
        scrollToAndAssertWholeInWindow(SECONDARY_ACTION, 35f)
        assertWholeInWindow(PRIMARY_ACTION, 45f)
        assertScrolledToTheTail(SECONDARY_ACTION)
    }

    @Test
    fun largeFont_reachesTheRegionChoiceAndTheRequiredActionFromTheTop() {
        renderInWindow(PHONE_WIDTH_DP, MIN_PHONE_HEIGHT_DP, MAX_PHONE_HEIGHT_DP, 2f) { ConfiguredStep() }
        assertScrollableContentOverflows()
        scrollToAndAssertWholeInWindow("US / Americas", 30f)
        scrollToAndAssertWholeInWindow(PRIMARY_ACTION, 45f)
    }

    companion object {
        private const val PHONE_WIDTH_DP = 411

        /** Bounds that make "this window is a tall phone" true; measured height in the fixture KDoc. */
        private const val MIN_PHONE_HEIGHT_DP = 700f
        private const val MAX_PHONE_HEIGHT_DP = 891f
        private const val PRIMARY_ACTION = "Apply Configuration"
        private const val SECONDARY_ACTION = "Skip (configure later)"

        /** Preset cards measure 133.5-196dp tall here (fixture KDoc); 120dp leaves rounding room. */
        private const val PRESET_CARD_MIN_HEIGHT_DP = 120f

        /** The eight modem-preset titles, in the order the step stacks them. */
        private val PRESET_LABELS =
            listOf(
                "Short Turbo",
                "Short Fast",
                "Short Slow",
                "Medium Fast",
                "Medium Slow",
                "Long Fast",
                "Long Moderate",
                "Long Slow",
            )

        /** The step's five override fields, top to bottom. */
        private val OVERRIDE_FIELD_LABELS =
            listOf("Frequency (MHz)", "BW (kHz)", "SF (7-12)", "CR (5-8)", "TX Power (dBm)")
    }
}
