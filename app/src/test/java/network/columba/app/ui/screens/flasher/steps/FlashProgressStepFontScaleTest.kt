package network.columba.app.ui.screens.flasher.steps

import android.app.Application
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C, large-type variant for [FlashProgressStep] (issue 112): at font scale 2 in the 411x891dp
 * frame a phone actually has, every row of every branch — including the action a user needs — must keep
 * its real measured height and sit wholly inside the frame. The frame is asserted at both dimensions
 * before any content assertion runs, so these checks cannot silently degrade into a wider window
 * (`withWindowHeightDp` pins 640dp wide, which is why this fixture builds its own frame).
 *
 * Measured in this frame, unmodified production, unclipped bounds in dp:
 *
 * ```
 * ```
 *
 * The floors below sit under the smallest healthy measurement of each row and far above what the same
 * row measures when the Box has centred an over-tall Column and the row has been pushed out of the
 * frame, so a `WithFontScale` that ignored its argument, or a layout change that strands the action,
 * fails here rather than in a manual checklist.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    qualifiers = "w411dp-h891dp-xhdpi",
)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FlashProgressStepFontScaleTest : FlashProgressStepReachabilityFixture() {
    @Test
    fun largeType_flashingBranchKeepsTheProgressAndTheCancelActionWhole() {
        renderInWindow(PHONE_WIDTH_DP, PHONE_HEIGHT_DP, LARGE_FONT_SCALE) { FlashingState() }
        assertWholeInWindow("Flashing Firmware", 30f)
        assertWholeInWindow("45%", 40f)
        assertWholeInWindow("Erasing application region", 15f)
        assertWholeInWindow("Do not disconnect the device while flashing is in progress.", 15f)
        assertActionWholeInWindow("Cancel", 40f)
    }

    @Test
    fun largeType_manualResetBranchKeepsItsResetActionWhole() {
        renderInWindow(PHONE_WIDTH_DP, PHONE_HEIGHT_DP, LARGE_FONT_SCALE) { ManualResetState() }
        assertWholeInWindow("Reset Required", 30f)
        assertWholeInWindow("Flashing complete!", 20f)
        assertWholeInWindow("Bootloader ready, waiting for the reset", 15f)
        assertWholeInWindow(
            "Press the RESET (RST) button on your device, then tap the button below to continue with provisioning.",
            15f,
        )
        assertActionWholeInWindow("I've Reset the Device", 40f)
    }

    @Test
    fun largeType_provisioningBranchKeepsItsNoteWhole() {
        renderInWindow(PHONE_WIDTH_DP, PHONE_HEIGHT_DP, LARGE_FONT_SCALE) { ProvisioningState() }
        assertWholeInWindow("Provisioning Device", 30f)
        assertWholeInWindow("Writing the identity keypair", 15f)
        assertWholeInWindow("Setting up device identity and firmware verification. This may take a moment.", 15f)
    }

    private companion object {
        const val PHONE_WIDTH_DP = 411
        const val PHONE_HEIGHT_DP = 891
        const val LARGE_FONT_SCALE = 2f
    }
}
