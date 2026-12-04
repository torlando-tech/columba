package network.columba.app.ui.screens.settings.cards

import android.app.Application
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C, short-landscape variant for [ShareColumbaCard] (issue 131): a phone turned sideways leaves 320 dp,
 * and the frame this rig's window certifies at measures 272 dp inside that qualifier (48 dp of status and
 * navigation bar this theme does not draw under), of which the 64 dp `TopAppBar` leaves **208 dp** of
 * scrolling band. The card's paragraph plus its full-width action does not fit that alongside the page above
 * it, so everything measured here is reached by scrolling — and with a viewport this short, "scrollable" and
 * "reachable" are furthest apart, which is what the tail check is for.
 *
 * Same rig and same claims as the portrait variant, at 1x font: the fixture certifies the window against the
 * composition root, the first test proves the rig is really scrolled to the card before asserting anything
 * about reachability, and each control is then measured wholly inside the band and the window, tall enough to
 * press (chevron, action) or wide enough to read (paragraph).
 *
 * The second test is the card's tail contract: after "Share Columba APK" — the card's last row — has been
 * brought into the band, only padding may remain under the viewport. Nothing in the containment checks can
 * see content that appeared *below* the action, so this is the assertion that keeps the two claims apart.
 *
 * No `WithFontScale` here: this variant's stress is the window, not the text size — the 2x case is
 * [ShareColumbaCardFontScaleTest]'s.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    qualifiers = "w640dp-h320dp-xhdpi",
)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ShareColumbaCardLandscapeTest : ShareColumbaCardReachabilityFixture() {
    override val windowWidthDp: Dp = 640.dp
    override val windowHeightDp: Dp = 272.dp

    @Test
    fun shortLandscape_chevronParagraphAndApkActionAreAllBringableIntoTheBandWhole() {
        renderExpandedCard()

        assertCardSitsBelowTheBandAtRest()
        assertEveryControlReachableAndUnsquizzed()
    }

    @Test
    fun shortLandscape_apkActionRemainsTheLastRowOfTheCard() {
        renderExpandedCard()

        assertApkActionIsTheCardTail()
    }
}
