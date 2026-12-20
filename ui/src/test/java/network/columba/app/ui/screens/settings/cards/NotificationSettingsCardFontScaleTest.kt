package network.columba.app.ui.screens.settings.cards

import android.app.Application
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import network.columba.app.test.WithFontScale
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C, font-scale variant for [NotificationSettingsCard] (issue 128): the expanded card at 2x font in a
 * real phone-portrait window (411 dp wide — `ComposeUiHarness.withWindowHeightDp` renders 640 dp and would
 * measure the wrapping pressure away).
 *
 * For a card this short the interesting claim is not "reachable after scrolling" but "visible when the card
 * opens": the user expands Notifications on the Settings page and the master switch plus the "Manage
 * Notifications" button are what they came for. At 2x font the hint wraps to several more lines and the
 * header's title grows next to the switch, so this variant pins that all three controls still land whole
 * inside the band the Settings screen gives the card — the 411x891 window less the 64 dp app bar the rig
 * reserves, i.e. 827 dp — with nothing left below the button that the user would have to scroll for.
 *
 * The window is the rule's own: the fixture pins the device shape through the qualifier below and measures
 * against a frame [NotificationSettingsCardReachabilityFixture] certifies equals the composition root — the
 * whole 411x891 dp screen. This rig launches its activity through `createAndroidComposeRule`, whose window
 * carries no status/navigation band, so the claim here is the full screen height rather than the 835 dp a
 * `createComposeRule` rig reports for the same qualifier; the assertion measures what the harness really
 * shows either way, and the 64 dp app bar the band starts below is reserved by the fixture.
 *
 * `@GraphicsMode(GraphicsMode.Mode.NATIVE)` per plan §2.1: without it `Paint.measureText` is stubbed and
 * font scale has no observable effect on layout.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    qualifiers = "w411dp-h891dp-xhdpi",
)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NotificationSettingsCardFontScaleTest : NotificationSettingsCardReachabilityFixture() {
    override val windowWidthDp = 411.dp
    override val windowHeightDp = 891.dp

    @Test
    fun largeFont_expandedCardKeepsItsSwitchChevronAndRouteActionInsideTheWindow() {
        renderExpandedCard { content -> WithFontScale(2f) { content() } }

        assertCollapseChevronStaysInsideWindow()
        assertMasterSwitchStaysInsideWindow()
        assertManageActionVisibleWithoutScrolling()
    }

    @Test
    fun largeFont_nothingLiesBelowTheRouteAction() {
        renderExpandedCard { content -> WithFontScale(2f) { content() } }

        assertNothingLiesBelowTheAction()
    }

    @Test
    fun largeFont_enlargesTheLayoutThisVariantClaimsToMeasure() {
        assertRouteActionGrewUnder { content: @Composable () -> Unit -> WithFontScale(2f) { content() } }
    }
}
