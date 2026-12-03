package network.columba.app.ui.screens.flasher.steps

import android.app.Application
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C, short-landscape variant for [FlashProgressStep] (issue 112): sideways a phone leaves a
 * 320dp-tall frame, and this step has no scroll container anywhere — its root `Box` *centres* the
 * over-tall branch, so the overflow leaves the frame at both edges at once. This class asserts exactly
 * the part of the contract that holds there: the middle band of the flashing branch, which carries the
 * number and the warning a user is watching, stays whole at both type sizes, and the provisioning
 * branch, short enough that the whole thing fits, is asserted end to end.
 *
 * Measured in this harness, unmodified production, unclipped bounds in dp against the 640x320 frame:
 *
 * ```
 * ```
 *
 * It deliberately stops before the `Cancel` and `I've Reset the Device` buttons. Measured above, both
 * sit with only a sliver inside the frame on unmodified production: asserting that the only way out of
 * a flash in progress is unreachable would bless the bug as expected behaviour, so the measurements go
 * to `.scratch/ui-extraction-harness/findings/flash-progress-step-strands-its-actions-in-short-windows.md`
 * instead, following the `DeviceDetectionStep` precedent, and the extraction is expected to arrive with
 * a scroll container so this class gains those assertions back.
 *
 * Device shape is pinned via the `@Config` qualifier per the harness helper's Robolectric caveat; the
 * frame the assertions measure against is this fixture's 640x320dp frame, and [renderInWindow] checks
 * both numbers before any content assertion runs.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    qualifiers = "w640dp-h320dp-xhdpi",
)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FlashProgressStepLandscapeTest : FlashProgressStepReachabilityFixture() {
    @Test
    fun shortWindow_keepsTheProgressCardAndWarningWhole() {
        renderInWindow(SHORT_WINDOW_WIDTH_DP, SHORT_WINDOW_DP, 1f) { FlashingState() }
        assertWholeInWindow("45%", 30f)
        assertWholeInWindow("Erasing application region", 15f)
        assertWholeInWindow("Do not disconnect the device while flashing is in progress.", 15f)
    }

    @Test
    fun shortWindow_keepsTheManualResetCardsWhole() {
        renderInWindow(SHORT_WINDOW_WIDTH_DP, SHORT_WINDOW_DP, 1f) { ManualResetState() }
        assertWholeInWindow("Flashing complete!", 20f)
        assertWholeInWindow("Bootloader ready, waiting for the reset", 15f)
        assertWholeInWindow(
            "Press the RESET (RST) button on your device, then tap the button below to continue with provisioning.",
            15f,
        )
    }

    @Test
    fun shortWindow_keepsTheProvisioningBranchEndToEnd() {
        renderInWindow(SHORT_WINDOW_WIDTH_DP, SHORT_WINDOW_DP, 1f) { ProvisioningState() }
        assertWholeInWindow("Provisioning Device", 25f)
        assertWholeInWindow("Writing the identity keypair", 15f)
        assertWholeInWindow("Setting up device identity and firmware verification. This may take a moment.", 15f)
    }

    @Test
    fun shortWindowAtLargeType_keepsTheProgressNumberWhole() {
        renderInWindow(SHORT_WINDOW_WIDTH_DP, SHORT_WINDOW_DP, 2f) { FlashingState() }
        assertWholeInWindow("45%", 40f)
    }

    private companion object {
        const val SHORT_WINDOW_WIDTH_DP = 640
        const val SHORT_WINDOW_DP = 320
    }
}
