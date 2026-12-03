package network.columba.app.ui.screens.flasher

import android.app.Application
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C, short-landscape variant for [PyxisUpdaterScreen] (issue 105): a phone turned sideways
 * leaves ~320 dp for a top bar plus the package card, the trust warning, the USB device card and
 * the flash action, so any control taller than the leftover band would leave it unreachable with no
 * scroll that helps. Device shape is pinned through the `@Config` qualifier per the harness helper's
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
class PyxisUpdaterScreenLandscapeTest : PyxisUpdaterScreenReachabilityFixture() {
    @Test
    fun shortLandscape_keepsEveryUpdaterActionReachable() {
        renderAt(windowHeightDp = 320)

        assertActionsReachable()
    }
}
