package network.columba.app.ui.screens.settings.cards

import android.app.Application
import androidx.compose.ui.unit.dp
import network.columba.app.test.WithFontScale
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C, font-scale variant for [PrivacyCard] (issue 129): the expanded card at 2x font in a real
 * phone-portrait window (411 dp wide — `ComposeUiHarness.withWindowHeightDp` renders 640 dp and would
 * measure the wrapping pressure away).
 *
 * This is the card's worst case by construction. Its body stacks two switch rows with a hint line each,
 * the Message Privacy heading, a paragraph of body copy that is among the longest in Settings, the
 * three-row privacy-level chooser with a description line per row, and the Blocked Users navigation row —
 * and every one of those grows with the font. At 2x the card is far taller than the band, so nothing
 * below the header is reachable except by scrolling, and each enlarged row still has to arrive whole
 * inside it: a level row that lands half behind the app bar, or a switch squeezed to a sliver by the
 * rows above it, fails here.
 *
 * That the font really is enlarged is measured, not assumed: the same fullest render at 1f leaves the
 * 411x891dp band with nothing below the viewport (scroll residual 0dp — the card fits), while at 2f it
 * leaves 713dp under it. So `assertCardOverflowsTheBand` here is not a free pass: it fails the moment a
 * `WithFontScale` regression makes this variant render at 1x again.
 *
 * The window is the rule's own: the fixture pins the device shape through the qualifier below and measures
 * against a frame `PrivacyCardReachabilityFixture.assertFrameIsWindow` certifies equals the composition
 * root — the whole 411x891 dp screen. This rig launches its activity through `createAndroidComposeRule`,
 * whose window carries no status/navigation band, so the claim here is the full screen height rather than
 * the 835 dp a `createComposeRule` rig reports for the same qualifier; the assertion measures what the
 * harness really shows either way, and the 64 dp app bar the band starts below is reserved by the fixture.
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
class PrivacyCardFontScaleTest : PrivacyCardReachabilityFixture() {
    override val windowWidthDp = 411.dp
    override val windowHeightDp = 891.dp

    private fun renderAtLargeFont() =
        renderFullestCard { content ->
            WithFontScale(2f) { content() }
        }

    @Test
    fun largeFont_headerAndRestrictionRowsStayReachable() {
        renderAtLargeFont()

        assertCardOverflowsTheBand()
        assertHeaderControlsStayInsideWindow()
        assertRestrictionRowsReachable()
    }

    @Test
    fun largeFont_everyPrivacyLevelRowStaysReachable() {
        renderAtLargeFont()

        assertPrivacyLevelRowsReachable()
    }

    @Test
    fun largeFont_blockedUsersActionLiesInsideTheBandAtTheEndOfTheScroll() {
        renderAtLargeFont()

        assertDeepestActionInsideBandAtTheEndOfTheScroll()
    }
}
