package network.columba.app.ui.screens.flasher.steps

import android.app.Application
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C, short-landscape variant for [FlashProgressStep] (issue 112): sideways a phone leaves a
 * 320dp-tall frame, and this step has no scroll container anywhere. What the window does not have is
 * then not hidden behind a fold — the branch is measured against the height that is left, so rows past
 * that point are measured at **zero** height, inside the frame, with their top and bottom edges on the
 * same line. A displacement check cannot see them; only the height floor can, which is what this class
 * asserts, on the rows that genuinely survive.
 *
 * Measured here, unmodified production, unclipped boxes in dp against the 640x320 frame (fixture KDoc
 * has the phone frame for comparison):
 *
 * ```
 *                        scale 1                        scale 2
 * flashing   title      112…144 h32  whole             112…160 h48  whole
 *            '45%'      192…236 h44  whole             208…240 h32  whole (title ate the budget)
 *            status     h0                             h0
 *            warning    h0                             h0
 *            Cancel     264…264 h0                     264…264 h0
 * reset      heading 112…144 h32, 'Flashing complete!' h24 / h32, status h8 / h0, note h0, button h0
 * provisioning heading h32 / h48, status h20 / h8, note h0
 * ```
 *
 * So this class asserts the head of each branch — the heading and, at 1x, the first content row; and at
 * 2x the heading plus the progress number — and stops before everything the collapse has removed. It
 * deliberately does *not* assert that the `Cancel` and `I've Reset the Device` buttons are unreachable:
 * measured above they are 0dp tall at both type sizes, and pinning "the only way out of a flash in
 * progress is not there" as expected behaviour would bless the bug. The measurements are the record;
 * `.scratch/ui-extraction-harness/findings/flash-progress-step-collapses-its-actions-in-short-windows.md`
 * carries the fix it should drive (a scroll container, or `verticalScroll` on each branch), following the
 * `DeviceDetectionStep` precedent, and the extraction is expected to gain those assertions back.
 *
 * The scale-2 progress number is asserted at a 25dp floor rather than the 35dp the 1x render clears,
 * because at 2x the heading takes more of the budget and the row really is smaller: the honest reading
 * of this window is that larger type leaves *less* of the step standing, and the two floors are what
 * that looks like in numbers.
 *
 * Device shape is pinned via the `@Config` qualifier per the harness helper's Robolectric caveat; the
 * frame the assertions measure against is this fixture's 640x320dp frame, and `renderInWindow` checks
 * both numbers before any content assertion runs.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    qualifiers = "w640dp-h368dp-xhdpi",
)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FlashProgressStepLandscapeTest : FlashProgressStepReachabilityFixture() {
    @Test
    fun shortWindow_keepsTheFlashingHeadingAndProgressNumberWhole() {
        renderInWindow(SHORT_WINDOW_WIDTH_DP, SHORT_WINDOW_DP, 1f) { FlashingState() }
        assertWholeInWindow("Flashing Firmware", 25f)
        assertWholeInWindow("45%", 35f)
    }

    @Test
    fun shortWindowAtLargeType_keepsTheFlashingHeadingAndProgressNumberWhole() {
        renderInWindow(SHORT_WINDOW_WIDTH_DP, SHORT_WINDOW_DP, 2f) { FlashingState() }
        assertWholeInWindow("Flashing Firmware", 38f)
        assertWholeInWindow("45%", 25f)
    }

    @Test
    fun shortWindow_keepsTheManualResetHeadingsWhole() {
        renderInWindow(SHORT_WINDOW_WIDTH_DP, SHORT_WINDOW_DP, 1f) { ManualResetState() }
        assertWholeInWindow("Reset Required", 25f)
        assertWholeInWindow("Flashing complete!", 18f)
    }

    @Test
    fun shortWindow_keepsTheProvisioningHeadingsWhole() {
        renderInWindow(SHORT_WINDOW_WIDTH_DP, SHORT_WINDOW_DP, 1f) { ProvisioningState() }
        assertWholeInWindow("Provisioning Device", 25f)
        assertWholeInWindow("Writing the identity keypair", 15f)
    }

    private companion object {
        const val SHORT_WINDOW_WIDTH_DP = 640
        const val SHORT_WINDOW_DP = 320
    }
}
