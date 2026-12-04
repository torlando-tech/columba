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
 * Layer C, font-scale variant for [SharedInstanceBannerCard] (issue 132): the expanded client-state card at
 * 2x font in a real phone-portrait window (411 dp wide — `ComposeUiHarness.withWindowHeightDp` renders
 * 640 dp and would measure the wrapping pressure away).
 *
 * This card is the longest of the settings cards in the client state: body paragraph, three bullets, the
 * toggle row, the restart hint, the RPC-key label, the field-plus-Save row and a trailing hint. At 2x font
 * every one of those grows — and the RPC key field is the control the user actually needs at the bottom of
 * it, because that is where a Sideband access configuration gets pasted — so the claim this variant pins is
 * that the enlarged stack still lands whole inside the band the Settings screen gives the card, with no
 * scroll extent left under it.
 *
 * The window is the rule's own: the fixture pins the device shape through the qualifier below and measures
 * against a frame [SharedInstanceBannerCardReachabilityFixture] certifies equals the composition root — the
 * whole 411x891 dp screen, so the band the card has to fit is that frame less the 64 dp app-bar inset the
 * fixture reserves on top. This rig launches its activity through `createAndroidComposeRule`, whose window
 * carries no status/navigation band, so the claim here is the full screen height rather than the shorter
 * inset-clipped frame a `createComposeRule` rig reports for the same qualifier.
 *
 * `@GraphicsMode(GraphicsMode.Mode.NATIVE)` per plan §2.1: without it `Paint.measureText` is stubbed and font
 * scale has no observable effect on layout.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    qualifiers = "w411dp-h891dp-xhdpi",
)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SharedInstanceBannerCardFontScaleTest : SharedInstanceBannerCardReachabilityFixture() {
    override val windowWidthDp = 411.dp
    override val windowHeightDp = 891.dp

    @Test
    fun largeFont_expandedCardShowsItsChevronAndEveryControlWithoutScrolling() {
        renderExpandedCard { content -> WithFontScale(2f) { content() } }

        assertCardBodyVisibleAtRestWithoutScrolling()
    }

    @Test
    fun largeFont_enlargesTheLayoutThisVariantClaimsToMeasure() {
        assertLayoutGrewUnder { content: @Composable () -> Unit -> WithFontScale(2f) { content() } }
    }
}
