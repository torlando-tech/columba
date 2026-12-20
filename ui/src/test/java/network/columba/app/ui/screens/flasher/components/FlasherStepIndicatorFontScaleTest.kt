package network.columba.app.ui.screens.flasher.components

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import network.columba.app.test.HARNESS_WINDOW_TAG
import network.columba.app.test.WithFontScale
import network.columba.app.test.assertHarnessWindowFitsViewport
import network.columba.app.test.withPhoneWindow
import network.columba.app.viewmodel.FlasherStep
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C, font-scale variant for [FlasherStepIndicator] (issue 182b): at 2x font in a phone-width window,
 * all five steps — circles and labels — stay inside the window, and no step name is squeezed past legibility.
 *
 * The width is the load-bearing choice. `withPhoneWindow`'s 411dp is the viewport a phone reports, so the
 * five `weight(1f)` label slots get the width a real user gets; the harness's 640dp frame would hide a
 * sideways squeeze in slack no phone has ([FlasherStepIndicator] sets `fontSize = 10.sp` with `maxLines = 1`,
 * which is exactly the combination that truncates instead of wrapping). `@GraphicsMode(NATIVE)` gives real
 * text measurement — the legacy renderer stubs glyph widths, so font scale would have no observable effect
 * (plan §2.1 item 1) — and the `h947dp` qualifier leaves the viewport taller than the 891dp window, because
 * Robolectric's fake system bars otherwise cut ~56dp off the stated height and the frame would hang off the
 * screen ([assertHarnessWindowFitsViewport] is what fails when that happens).
 *
 * Both scales are measured because the defect this class pins is scale-specific: at 1x every step name lays
 * out whole ([assertLabelsLayOutWholeWords] — the baseline the finding claims), while at 2x the same slots cut
 * `Firmware` off, so [assertLabelsRemainLegible] asks only for the half that survives and the finding note
 * carries the rest.
 *
 * Mid-wizard (`FIRMWARE_SELECTION`) is recorded because it is the state the layer-A golden records
 * (`FlasherStepIndicatorSemanticsTest`): two steps completed, one current, two ahead. Which side of a step
 * the label sits on changes only paint here — the stepper expresses completed/current/future through three
 * `animateColorAsState` colours and no semantics (finding
 * `flasher-step-indicator-state-is-paint-only.md`) — so the geometry pinned below is the state-independent
 * part of the component's contract.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h947dp-xhdpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FlasherStepIndicatorFontScaleTest : FlasherStepIndicatorReachabilityFixture() {
    @Test
    fun largeFont_keepsEveryStepInsideAndItsLabelLegible() {
        composeRule.setContent {
            MaterialTheme {
                withPhoneWindow(PHONE_WINDOW_WIDTH_DP, PHONE_WINDOW_HEIGHT_DP) {
                    WithFontScale(FONT_SCALE) {
                        FlasherStepIndicator(currentStep = FlasherStep.FIRMWARE_SELECTION)
                    }
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.assertHarnessWindowFitsViewport(PHONE_WINDOW_WIDTH_DP, PHONE_WINDOW_HEIGHT_DP)
        assertStepsInsideWindow(composeRule.onNodeWithTag(HARNESS_WINDOW_TAG).getUnclippedBoundsInRoot())
        assertLabelsRemainLegible()
    }

    /**
     * The 1x half of the same question: in the same phone window at the default font scale, each of the five
     * step names is laid out whole (`FlasherStepIndicator.kt:116-120` weights them evenly and `maxLines = 1`
     * forbids wrapping, so nothing here can wrap-and-shrink instead).
     */
    @Test
    fun defaultFont_laysOutEveryStepNameWhole() {
        composeRule.setContent {
            MaterialTheme {
                withPhoneWindow(PHONE_WINDOW_WIDTH_DP, PHONE_WINDOW_HEIGHT_DP) {
                    FlasherStepIndicator(currentStep = FlasherStep.FIRMWARE_SELECTION)
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.assertHarnessWindowFitsViewport(PHONE_WINDOW_WIDTH_DP, PHONE_WINDOW_HEIGHT_DP)
        assertLabelsLayOutWholeWords()
    }

    private companion object {
        const val PHONE_WINDOW_WIDTH_DP = 411
        const val PHONE_WINDOW_HEIGHT_DP = 891
        const val FONT_SCALE = 2f
    }
}
