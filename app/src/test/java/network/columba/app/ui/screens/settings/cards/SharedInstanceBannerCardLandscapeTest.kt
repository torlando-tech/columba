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
 * Layer C, short-landscape variant for [SharedInstanceBannerCard] (issue 132): a phone turned sideways leaves
 * 320 dp, and the band `SettingsScreen` gives a card inside it is that frame less the 64 dp app bar the
 * scrolling column starts below — measured
 * `DpRect(left=0.0.dp, top=64.0.dp, right=640.0.dp, bottom=320.0.dp)`, i.e. 256 dp. The card's own box in
 * that band measures 416.5 dp tall even at 1x font: client body, three bullets, toggle row, hint, RPC-key
 * label, field-and-Save row and trailing hint do not fit, so the column does publish a scroll range here.
 *
 * So the claim here is the band's, and it is the same two-part claim the font-scale variant makes (its
 * window overflows too, by 253 dp): the column must publish a positive scroll extent (otherwise the checks
 * below would be measuring a card that never needed scrolling), every control must arrive whole inside the
 * band after the measured `ScrollBy` flicks, and the card's last row — the RPC-key paste hint — must sit at
 * the END of the scrollable content rather than still below it. With a viewport this short, "scrollable" and
 * "reachable" are far from the same claim, and the tail check is what keeps them apart: it is the only one
 * that reddens when a row appears under the last control, which no per-control containment check can see.
 *
 * The same rig as the portrait variant: the device shape comes from the qualifier, and the frame the
 * containment checks measure against is certified against the composition root by the fixture. This rig's
 * `createAndroidComposeRule` window carries no status/navigation band, so the claim here is the full
 * qualifier height; the band the assertions actually narrow to is measured per run.
 *
 * No `WithFontScale` here: this variant's stress is the window, not the text size — the 2x case is
 * [SharedInstanceBannerCardFontScaleTest]'s.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    qualifiers = "w640dp-h320dp-xhdpi",
)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SharedInstanceBannerCardLandscapeTest : SharedInstanceBannerCardReachabilityFixture() {
    override val windowWidthDp: Dp = 640.dp
    override val windowHeightDp: Dp = 320.dp

    @Test
    fun shortLandscape_chevronAndEveryControlAreReachableByScrolling() {
        renderExpandedCard()

        assertEveryActionReachableByScrolling()
    }

    @Test
    fun shortLandscape_lastContentRowRestsAtTheEndOfTheScrollableContent() {
        renderExpandedCard()

        assertLastContentRowRestsAtTheScrollEnd()
    }
}
