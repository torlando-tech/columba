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
 * every one of those grows, and the controls the user actually needs — the own-instance switch and the RPC
 * key field where a Sideband access configuration gets pasted — are at the bottom of the stack. Measured in
 * this window the enlarged card overflows the band by 253 dp (`ScrollAxisRange(value=0.0, maxValue=506.0px)`
 * at the xhdpi runner's density 2.0, against a band of 891 − 64 = 827 dp), so the claim here is the
 * scrollable one: every control must be bringable whole into the band, and the card's last row must end the
 * scrollable content rather than sit below it. A "visible without scrolling" claim would be false at 2x, and
 * the assertion machinery reads the axis rather than assuming either way.
 *
 * The window is the rule's own: the fixture pins the device shape through the qualifier below and measures
 * against a frame [SharedInstanceBannerCardReachabilityFixture] certifies equals the composition root — the
 * whole 411x891 dp screen. This rig launches its activity through `createAndroidComposeRule`, whose window
 * carries no status/navigation band, so the claim here is the full screen height minus the 64 dp app-bar
 * inset the fixture reserves, rather than the shorter inset-clipped frame a `createComposeRule` rig reports
 * for the same qualifier.
 *
 * `@GraphicsMode(GraphicsMode.Mode.NATIVE)` per plan §2.1: without it `Paint.measureText` is stubbed and font
 * scale has no observable effect on layout — which the third test below proves is not the case here.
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
    fun largeFont_switchAndRpcKeyFieldAreReachableByScrolling() {
        renderExpandedCard { content -> WithFontScale(2f) { content() } }

        assertEveryActionReachableByScrolling()
    }

    @Test
    fun largeFont_lastContentRowRestsAtTheEndOfTheScrollableContent() {
        renderExpandedCard { content -> WithFontScale(2f) { content() } }

        assertLastContentRowRestsAtTheScrollEnd()
    }

    @Test
    fun largeFont_enlargesTheLayoutThisVariantClaimsToMeasure() {
        assertLayoutGrewUnder { content: @Composable () -> Unit -> WithFontScale(2f) { content() } }
    }
}
