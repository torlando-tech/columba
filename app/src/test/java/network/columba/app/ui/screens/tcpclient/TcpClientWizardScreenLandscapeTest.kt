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
 * (48 dp of status/navigation band the theme does not draw under), of which the 64 dp `TopAppBar` and
 * the pinned `WizardBottomBar` leave the step a scrolling column roughly 80 dp tall.
 *
 * That is where "scrollable" and "reachable" are furthest apart for this shell, which is what the
 * rig's checks are for: the step region must still lie between the two pieces of pinned chrome, the
 * list must still overflow it at rest, and the last community-server row must still come wholly
 * inside it — with only the step's own declared 100 dp navigation clearance below it (finding
 * `tcp-wizard-review-step-taller-than-short-landscape-band.md` measures the review step's equivalent
 * row at 100 dp against this same band; that step's middle-of-band claim belongs to issue 137).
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
