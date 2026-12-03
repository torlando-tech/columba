package network.columba.app.ui.screens

import android.app.Application
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C, short-landscape variant for [UsbDeviceActionScreen] (issue 099): a phone turned
 * sideways leaves ~320 dp for the top bar plus the icon, identity and four action cards, so a
 * card taller than the leftover band would leave its action unreachable with no scroll that
 * helps. Device shape is pinned through the `@Config` qualifier per the harness helper's
 * Robolectric caveat; the frame the assertions measure against is the same size, established by
 * `withWindowHeightDp` inside the fixture.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    qualifiers = "w640dp-h320dp-xhdpi",
)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class UsbDeviceActionScreenLandscapeTest : UsbDeviceActionScreenReachabilityFixture() {
    @Test
    fun shortLandscape_keepsEveryUsbActionReachable() {
        renderAt(windowHeightDp = 320)

        assertActionsReachable()
    }
}
