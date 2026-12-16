package network.columba.app.ui.screens.settings.dialogs

import android.app.Application
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C, short-landscape variant for [IdentityQrCodeDialog] (issue 136): a phone turned sideways
 * leaves 320 dp of height, and the dialog reserves 64 dp of that for its app bar and 280 dp for the
 * QR image it always draws (`IdentityQrCodeDialogContent.kt:124-127`) — more than the whole screen.
 * The whole slot this issue owns (Share button, divider, two hash rows with their copy actions)
 * therefore starts below the fold, so every claim here is a scrolled one, and the part the scroll
 * cannot excuse is Close: it is the only way out of the dialog and it must lie whole inside the band
 * with nothing driven at all.
 *
 * Below it, Share, both copy actions and both hash rows must each be bringable wholly inside the
 * band — measured on `getUnclippedBoundsInRoot`, so a control half-cut by the band's foot or slipped
 * under the app bar fails — and each is floored for height and width, because with a viewport this
 * short "scrollable" and "reachable" are different claims. The last check pins the tail: at the end
 * of the scroll the deepest action lies inside the band with nothing rendered below it.
 *
 * The device shape comes from the `@Config` qualifier; the box the containment checks measure against
 * is the dialog's own window, certified against that shape by the rig
 * ([IdentityQrCodeDialogReachabilityFixture]) before any of these claims runs.
 * `@GraphicsMode(GraphicsMode.Mode.NATIVE)` per plan §2.1 for real text measurement.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    qualifiers = "w640dp-h320dp-xhdpi",
)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class IdentityQrCodeDialogLandscapeTest : IdentityQrCodeDialogReachabilityFixture() {
    override val windowWidthDp: Dp = 640.dp
    override val windowHeightDp: Dp = 320.dp

    @Test
    fun shortLandscape_closeActionStaysInsideWindowWithoutScrolling() {
        renderDialog()

        assertCloseActionStaysInsideWindow()
    }

    @Test
    fun shortLandscape_shareActionStaysReachable() {
        renderDialog()

        assertShareActionReachable()
    }

    @Test
    fun shortLandscape_copyActionsStayReachable() {
        renderDialog()

        assertCopyActionsReachable()
    }

    @Test
    fun shortLandscape_hashRowsStayInsideTheBand() {
        renderDialog()

        assertHashRowsReachable()
    }

    @Test
    fun shortLandscape_deepestActionIsTheTailAtTheEndOfTheScroll() {
        renderDialog()

        assertDeepestActionIsTheTailAtTheEndOfTheScroll()
    }
}
