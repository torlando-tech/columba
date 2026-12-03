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
 * Layer C, short-landscape variant for [NotificationSettingsCard] (issue 128): a phone turned sideways
 * leaves 320 dp, and the band `SettingsScreen` gives a card inside it measures 256 dp once the 64 dp app bar
 * is reserved — barely more than this card's header, hint and route button.
 *
 * That is close to the card's budget, so the claim here is tight rather than merely "scrollable": the
 * collapse chevron, the master notification switch and the "Manage Notifications" action all land whole
 * inside the band on first paint, and the band reports no scroll extent beyond the button's own tail. A hint
 * that grew by another wrapped line, or a taller gap under the header, would push the button's lower edge out
 * of the band and redden the containment check — with a viewport this short, "scrollable" and "reachable" are
 * far from the same claim, and this variant pins the stronger one.
 *
 * The same rig as the portrait variant: the device shape comes from the qualifier, and the frame the
 * containment checks measure against is certified against the composition root by the fixture — the whole
 * 640x320 dp screen. This rig's `createAndroidComposeRule` window carries no status/navigation band, so the
 * claim here is the full qualifier height rather than the 272 dp a `createComposeRule` rig reports for the
 * same qualifier; the assertion measures what the harness really shows either way.
 *
 * No `WithFontScale` here: this variant's stress is the window, not the text size — the 2x case is
 * [NotificationSettingsCardFontScaleTest]'s.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    qualifiers = "w640dp-h320dp-xhdpi",
)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NotificationSettingsCardLandscapeTest : NotificationSettingsCardReachabilityFixture() {
    override val windowWidthDp: Dp = 640.dp
    override val windowHeightDp: Dp = 320.dp

    @Test
    fun shortLandscape_expandedCardKeepsItsSwitchChevronAndRouteActionInsideTheWindow() {
        renderExpandedCard()

        assertCollapseChevronStaysInsideWindow()
        assertMasterSwitchStaysInsideWindow()
        assertManageActionVisibleWithoutScrolling()
    }

    @Test
    fun shortLandscape_nothingLiesBelowTheRouteAction() {
        renderExpandedCard()

        assertNothingLiesBelowTheAction()
    }
}
