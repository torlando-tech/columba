package network.columba.app.ui.screens.tcpclient

import android.app.Application
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C, short-landscape variant for [TcpClientWizardScreen] (issue 139): a phone turned sideways
 * gives a `w640dp-h320dp` qualifier, and this rig's certified window measures 640 x 272 dp inside it
 * (48 dp of status/navigation band the theme does not draw under). The 64 dp `TopAppBar` at its head and
 * the pinned `WizardBottomBar` at its foot leave the step's scrolling column a region measured at
 * 156.0..176.0 dp — a **20 dp** sliver, shorter than one community-server card, which is why this runner
 * takes the rig's middle-of-region branch for the step's last row. Recorded as finding
 * `tcp-wizard-server-list-region-shorter-than-a-row-in-landscape.md`.
 *
 * That is where "scrollable" and "reachable" are furthest apart for this shell, which is what the
 * rig's checks are for: the step region must still lie between the two pieces of pinned chrome, the
 * list must still overflow it at rest, and the last community-server row must still come to rest with
 * its middle inside that region, with only the step's own declared 100 dp navigation clearance between
 * it and the end of the content (measured after the reveal: the row bottoms out at 212.0 dp, 50.0 dp of
 * content still under the viewport). The review step's equivalent squeeze is issue 137's finding
 * `tcp-wizard-review-step-taller-than-short-landscape-band.md`.
 *
 * Same rig and same claims as the portrait variant, at 1x font: the window, not the text, is the
 * stress here. Device shape is pinned by the class qualifier because a JUnit rule cannot resize the
 * host activity's window (plan §2.1 item 3).
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    qualifiers = "w640dp-h320dp-xhdpi",
)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TcpClientWizardScreenLandscapeTest : TcpClientWizardScreenReachabilityFixture() {
    override val windowWidthDp: Dp = 640.dp
    override val windowHeightDp: Dp = 272.dp

    // The one variant that declares the degraded claim: its list column is measured 156.0..176.0 dp, so
    // no scroll position shows a community-server card whole and the rig measures the row's middle instead.
    override val regionShowsLastRowWhole: Boolean = false

    @Test
    fun shortLandscape_keepsWizardChromeWholeInsideTheWindow() {
        renderWizard()

        assertWizardChromeReachableAndUnsquizzed()
        assertPrimaryActionPinnedToTheWindowFoot()
    }

    @Test
    fun shortLandscape_stepRegionStaysBetweenTheChromeAndItsLastRowIsReachable() {
        renderWizard()

        assertStepRegionAndItsLastRowReachable()
    }
}
