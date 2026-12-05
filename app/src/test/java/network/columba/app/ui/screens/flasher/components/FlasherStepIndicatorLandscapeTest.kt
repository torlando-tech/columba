package network.columba.app.ui.screens.flasher.components

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import network.columba.app.viewmodel.FlasherStep
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer C, short-landscape variant for [FlasherStepIndicator] (issue 182b): in a 640x320dp window the stepper
 * keeps all five circles and all five labels inside the screen and in wizard order.
 *
 * The short band is the device shape this screen actually has to survive: the flasher wizard pins the stepper
 * above its step content, so the stepper's own height is subtracted from an already short column. The shape
 * comes from the class' `@Config(qualifiers = "w640dp-h320dp")` — a JUnit rule cannot resize the host
 * activity's window from inside the composition (plan §2.1 item 3). The window the assertions measure is a
 * `fillMaxSize` box, not the composition root: [FlasherStepIndicator] fills width but wraps height, so the root
 * node reports the stepper's own 92dp instead of the screen, and both the guard below and the containment
 * checks would then be measuring content rather than the device. [MIN_LANDSCAPE_WIDTH_DP] and
 * [SHORT_BAND_MAX_HEIGHT_DP] together are what prove the qualifier reached the composition: portrait is
 * ~320dp wide and ~470dp tall, so a missing qualifier fails on width as well as on height. A
 * `withWindowHeightDp` frame is not used here, following the merged landscape idiom (e.g.
 * `DiscoveredInterfacesScreenLandscapeTest`): this class is about the real host screen, not a frame sized to
 * the component.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w640dp-h320dp", application = Application::class)
class FlasherStepIndicatorLandscapeTest : FlasherStepIndicatorReachabilityFixture() {
    @Test
    fun shortLandscape_keepsEveryStepInsideAndInOrder() {
        composeRule.setContent {
            MaterialTheme {
                Box(modifier = Modifier.fillMaxSize().testTag(VIEWPORT_TAG)) {
                    FlasherStepIndicator(currentStep = FlasherStep.FIRMWARE_SELECTION)
                }
            }
        }
        composeRule.waitForIdle()

        val window = composeRule.onNodeWithTag(VIEWPORT_TAG).getUnclippedBoundsInRoot()
        val viewportWidth = window.right - window.left
        val viewportHeight = window.bottom - window.top
        assertTrue(
            "the viewport box measures ${viewportWidth.value}x${viewportHeight.value}dp: this class exists to " +
                "characterise the short landscape band, so `w640dp-h320dp` must give a box at least " +
                "${MIN_LANDSCAPE_WIDTH_DP.value}dp wide (the unqualified test screen is ~320dp wide and ~470dp " +
                "tall, so a qualifier that did not apply is caught here instead of silently characterising a " +
                "portrait screen) and no taller than ${SHORT_BAND_MAX_HEIGHT_DP.value}dp",
            viewportWidth >= MIN_LANDSCAPE_WIDTH_DP && viewportHeight <= SHORT_BAND_MAX_HEIGHT_DP,
        )

        assertStepsInsideWindow(window)
        // Neither text check ([FlasherStepIndicatorReachabilityFixture] `assertLabelsRemainLegible` /
        // `assertLabelsLayOutWholeWords`) is called here: both read a `TextLayoutResult`, and this class runs on
        // Robolectric's legacy renderer, which stubs glyph widths — a line break taken under those metrics is a
        // property of the stub, not of the stepper (plan §2.1 item 1). The font-scale runner measures text for
        // real and pins truncation there.
    }

    private companion object {
        /** The device screen the composition is shown on, taken via `fillMaxSize` rather than from content. */
        const val VIEWPORT_TAG = "flasher-step-indicator-landscape-viewport"

        /** Held sideways: five labels sit side by side, and portrait is ~320dp. */
        val MIN_LANDSCAPE_WIDTH_DP = 600.dp

        /** Held sideways: the unqualified test screen is ~470dp tall; a phone landscape band is not. */
        val SHORT_BAND_MAX_HEIGHT_DP = 320.dp
    }
}
