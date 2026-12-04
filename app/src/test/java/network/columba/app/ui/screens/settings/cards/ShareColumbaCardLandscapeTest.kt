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
 * Layer C, short-landscape variant for [ShareColumbaCard] (issue 131): a phone turned sideways gives a
 * `w640dp-h320dp` qualifier, and this rig's certified window measures `DpRect(left=0.0.dp, top=0.0.dp,
 * right=640.0.dp, bottom=272.0.dp)` inside it (48 dp of status and navigation band the theme does not draw
 * under), of which the 64 dp `TopAppBar` leaves **208 dp** of scrolling band. The expanded card is only ~180
 * dp tall here, so it can be brought into that band — but not seen from where the page leaves it: the column
 * reports `ScrollAxisRange(value=0.0, maxValue=2656.0)` px, 1328 dp of content under the viewport at rest.
 * With a viewport this short, "scrollable" and "reachable" are furthest apart, which is what the tail check
 * is for.
 *
 * Same rig and same claims as the portrait variant, at 1x font: the fixture certifies the window against the
 * composition root, the first test proves the rig is really scrolled to the card before asserting anything
 * about reachability, and each control is then measured wholly inside the band and the window, tall enough to
 * press (chevron, action) or wide enough to read (paragraph).
 *
 * The second test is the card's tail contract: after "Share Columba APK" — the card's last row — has been
 * brought into the band, the distance from its own bottom edge to the end of the scrollable content may be
 * padding only. The number is the part of that distance still visible in the band plus the part the axis
 * reports under the viewport, so the 48 dp flick step cannot hide a row by leaving the action short of the
 * band's foot. Nothing in the containment checks can see content that appeared *below* the action, so this is
 * the assertion that keeps "scrollable" and "reachable" apart.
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
