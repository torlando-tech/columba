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
 * Layer C, short-landscape variant for [NetworkCard] (issue 127): a phone turned sideways leaves 320 dp, and
 * the band `SettingsScreen` gives a card inside it measures 256 dp — `DpRect(left=0.0.dp, top=64.0.dp,
 * right=640.0.dp, bottom=320.0.dp)` as the rig reports it, i.e. the certified 640x320 frame minus the 64 dp
 * app bar the scrolling column starts below. That is far less than this card's two descriptions plus three
 * full-width actions, so the column does publish a scroll range here (the portrait variant proves the
 * opposite for the same card).
 *
 * So the claim here is the band's, not the first-paint one the portrait variant can afford: the column must
 * publish a positive scroll extent (otherwise the checks below would be measuring a card that never needed
 * scrolling), every action must arrive whole inside the band after `performScrollToNode` plus the closing
 * `ScrollBy` flicks, and the deepest one — "BLE Connections" — must sit at the END of the scrollable content
 * rather than still below it. With a viewport this short, "scrollable" and "reachable" are far from the same
 * claim, and the tail check is what keeps them apart.
 *
 * The same rig as the portrait variant: the device shape comes from the qualifier, and the frame the
 * containment checks measure against is certified against the composition root by the fixture — the whole
 * 640x320 dp screen. This rig's `createAndroidComposeRule` window carries no status/navigation band, so the
 * claim here is the full qualifier height; the band the assertions actually narrow to is measured per run.
 *
 * No `WithFontScale` here: this variant's stress is the window, not the text size — the 2x case is
 * [NetworkCardFontScaleTest]'s.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    qualifiers = "w640dp-h320dp-xhdpi",
)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NetworkCardLandscapeTest : NetworkCardReachabilityFixture() {
    override val windowWidthDp: Dp = 640.dp
    override val windowHeightDp: Dp = 320.dp

    @Test
    fun shortLandscape_chevronAndAllThreeActionsAreBringingIntoTheBand() {
        renderExpandedCard()

        assertEveryActionReachableByScrolling()
    }

    @Test
    fun shortLandscape_bleActionRestsAtTheEndOfTheScrollableContent() {
        renderExpandedCard()

        assertDeepestActionRestsAtTheScrollEnd()
    }
}
