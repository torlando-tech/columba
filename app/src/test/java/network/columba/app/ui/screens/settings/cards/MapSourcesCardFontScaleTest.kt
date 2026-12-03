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
 * section label and a second toggle row, and every one of those lines grows with the font: at 2x the two
 * row descriptions wrap to more lines each, the whole card is taller than the band left below the settings
 * app bar, and it does not even start at the top of the page — the rig stacks the content the Settings
 * screen puts ahead of it, so nothing below the card's header arrives on screen by itself. Each enlarged
 * control still has to reach the band whole, and the card's tail row has to be the end of the scrollable
 * content.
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
