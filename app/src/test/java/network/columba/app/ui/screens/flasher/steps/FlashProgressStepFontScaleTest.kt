package network.columba.app.ui.screens.flasher.steps

import android.app.Application
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C, large-type variant for [FlashProgressStep] (issue 112): at font scale 2 (effective ~1.7x) in
 * the 411x891dp frame a phone portrait actually has, every row of every branch — including the action a
 * user needs — must keep its real measured height and sit wholly inside the frame on all four edges.
 * [renderInWindow] verifies the frame at both dimensions before any content assertion runs, so these
 * checks cannot degrade into the wider window `withWindowHeightDp` would give (see the fixture).
 *
 * Measured here, unmodified production, unclipped boxes in dp (fixture KDoc has both frames):
 *
 * ```
 *                        scale 1                    scale 2 (asserted below)
 * flashing   title      269.5…301.5 h32             195…243 h48
 *            '45%'      349.5…393.5 h44             291…344 h53
 *            status     433.5…453.5 h20             384…459 h75
 *            warning    513.5…545.5 h32             519…615 h96
 *            Cancel     625.5…665.5 h40             691…744.5 h53.5
 * reset      heading    h32                          h48
 *            'Flashing complete!' h24                h42
 *            status     h20                          h75
 *            instructions h32                        h128
 *            button     603.5…643.5 h40             689.5…743 h53.5
 * provisioning heading  h32 / status h20 / note h32   h48 / h75 / h96
 * ```
 *
 * Every floor sits between the scale-2 measurement and the scale-1 one, so a `WithFontScale` that
 * ignored its argument fails these tests rather than passing them: the status row would measure 20dp
 * against a 60dp floor, the warning row 32dp against 78dp. The actions are located through their click
 * action, so the assertion is about the button, not about its label.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    qualifiers = "w411dp-h947dp-xhdpi",
)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FlashProgressStepFontScaleTest : FlashProgressStepReachabilityFixture() {
    @Test
    fun largeType_flashingBranchKeepsTheProgressAndTheCancelActionWhole() {
        renderInWindow(PHONE_WIDTH_DP, PHONE_HEIGHT_DP, LARGE_FONT_SCALE) { FlashingState() }
        assertWholeInWindow("Flashing Firmware", 38f)
        assertWholeInWindow("45%", 42f)
        assertWholeInWindow("Erasing application region", 60f)
        assertWholeInWindow("Do not disconnect the device while flashing is in progress.", 78f)
        assertActionWholeInWindow("Cancel", 44f)
    }

    @Test
    fun largeType_manualResetBranchKeepsItsResetActionWhole() {
        renderInWindow(PHONE_WIDTH_DP, PHONE_HEIGHT_DP, LARGE_FONT_SCALE) { ManualResetState() }
        assertWholeInWindow("Reset Required", 38f)
        assertWholeInWindow("Flashing complete!", 33f)
        assertWholeInWindow("Bootloader ready, waiting for the reset", 60f)
        assertWholeInWindow(
            "Press the RESET (RST) button on your device, then tap the button below to continue with provisioning.",
            100f,
        )
        assertActionWholeInWindow("I've Reset the Device", 44f)
    }

    @Test
    fun largeType_provisioningBranchKeepsItsNoteWhole() {
        renderInWindow(PHONE_WIDTH_DP, PHONE_HEIGHT_DP, LARGE_FONT_SCALE) { ProvisioningState() }
        assertWholeInWindow("Provisioning Device", 38f)
        assertWholeInWindow("Writing the identity keypair", 60f)
        assertWholeInWindow("Setting up device identity and firmware verification. This may take a moment.", 78f)
    }

    private companion object {
        const val PHONE_WIDTH_DP = 411
        const val PHONE_HEIGHT_DP = 891
        const val LARGE_FONT_SCALE = 2f
    }
}
