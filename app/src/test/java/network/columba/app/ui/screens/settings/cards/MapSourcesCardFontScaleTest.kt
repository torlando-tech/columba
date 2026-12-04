package network.columba.app.ui.screens.settings.cards

import android.app.Application
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import network.columba.app.test.WithFontScale
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C, font-scale variant for [MapSourcesCard] (issue 125): the expanded card at 2x font in a real
 * phone-portrait window (411 dp wide — `ComposeUiHarness.withWindowHeightDp` renders 640 dp and would
 * measure the wrapping pressure away).
 *
 * The card's body stacks a description, a section label, one toggle row (title + description), a second
 * section label and a second toggle row, and every one of those lines grows with the font. Measured at rest
 * in this runner the header chevron (`DpRect(top=356.0, bottom=396.0)`) and the HTTP row
 * (`top=590.0, bottom=691.5`) already lie inside the 771 dp band, while the tail row runs to
 * `bottom=862.5` against a band that ends at `835.0` with 59.5 dp of content still under the viewport — so
 * the enlarged tail row is what this variant has to deliver: whole inside the band, and at the end of the
 * scrollable content, on a page that does not even start this card at the top.
 *
 * The window is the rule's own: the fixture pins the device shape through the qualifier below and measures
 * against a frame [MapSourcesCardReachabilityFixture] certifies equals the composition root. This rig
 * launches through `createComposeRule`, whose host window reports the qualifier height minus the status bar
 * (411x835 dp here, not the 891 dp the qualifier asks for); the assertion measures what the harness really
 * shows, and the 64 dp app bar the band starts below is reserved by the fixture.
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
class MapSourcesCardFontScaleTest : MapSourcesCardReachabilityFixture() {
    override val windowWidthDp: Dp = 411.dp
    override val windowHeightDp: Dp = 835.dp

    @Test
    fun largeFont_collapseChevronAndHttpSourceRowRemainInsideTheBand() {
        renderExpandedCard { content -> WithFontScale(2f) { content() } }

        assertCollapseChevronReachable()
        assertHttpSourceRowReachable()
    }

    @Test
    fun largeFont_declutterRowRemainsInsideTheBandAsTheTailOfThePage() {
        renderExpandedCard { content -> WithFontScale(2f) { content() } }

        assertDeclutterRowReachable()
        assertDeepestActionRestsAtTheScrollEnd()
    }
}
