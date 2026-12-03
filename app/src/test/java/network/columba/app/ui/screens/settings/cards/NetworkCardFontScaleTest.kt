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
 * Layer C, font-scale variant for [NetworkCard] (issue 127): the expanded card at 2x font in a real
 * phone-portrait window (411 dp wide — `ComposeUiHarness.withWindowHeightDp` renders 640 dp and would
 * measure the wrapping pressure away).
 *
 * For a card this short the interesting claim is not "reachable after scrolling" but "visible when the
 * card opens": the user expands Network on the Settings page and taps "View Network Status". At 2x font the
 * two body paragraphs grow to several wrapped lines each and the three action rows grow with them, so this
 * variant pins that the enlarged stack still lands whole inside the band the Settings screen gives the card,
 * with no scroll extent left under it.
 *
 * The window is the rule's own: the fixture pins the device shape through the qualifier below and measures
 * against a frame [NetworkCardReachabilityFixture] certifies equals the composition root — the whole
 * 411x891 dp screen. This rig launches its activity through `createAndroidComposeRule`, whose window carries
 * no status/navigation band, so the claim here is the full screen height; the 64 dp app bar the band starts
 * below is reserved by the fixture, which leaves the band its measured height.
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
class NetworkCardFontScaleTest : NetworkCardReachabilityFixture() {
    override val windowWidthDp = 411.dp
    override val windowHeightDp = 891.dp

    @Test
    fun largeFont_expandedCardShowsItsChevronAndAllThreeActionsWithoutScrolling() {
        renderExpandedCard { content -> WithFontScale(2f) { content() } }

        assertCardBodyVisibleAtRestWithoutScrolling()
    }

    @Test
    fun largeFont_enlargesTheLayoutThisVariantClaimsToMeasure() {
        assertLayoutGrewUnder { content: @Composable () -> Unit -> WithFontScale(2f) { content() } }
    }
}
