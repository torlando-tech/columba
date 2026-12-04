package network.columba.app.ui.screens.flasher.steps

import android.app.Application
import androidx.compose.ui.unit.dp
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C, short-landscape variant for [DeviceSelectionStep] (issue 109): a phone turned sideways
 * leaves ~320 dp for the header, the permission-denied banner and the device list together, so the
 * viewport is barely taller than one candidate row — the shape in which a card that no longer fits
 * the viewport, or a header that has drifted into the scrolling band, means a device the user can
 * see but not choose. Device shape is pinned through the `@Config` qualifier per the harness
 * helper's Robolectric caveat; the frame the assertions measure against is the same 640x320,
 * established by the fixture's own `windowFrame` so both dimensions are stated by the test that
 * depends on them.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    qualifiers = "w640dp-h320dp-xhdpi",
)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DeviceSelectionStepLandscapeTest : DeviceSelectionStepReachabilityFixture() {
    /** Sized from the probe run of this class, plus 8dp of slack; see the fixture's `maxTailBelowLastRowDp`. */
    override val maxTailBelowLastRowDp = 0.dp

    @Test
    fun shortLandscape_keepsRefreshAndEveryDeviceRowReachable() {
        renderAt(windowWidthDp = 640, windowHeightDp = 320)

        assertActionsReachable()
    }
}
