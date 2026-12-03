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
 * Layer C, font-scale variant for [RNodeFlasherCard] (issue 130): the expanded card at 2x font in a real
 * phone-portrait window (411 dp wide — `ComposeUiHarness.withWindowHeightDp` renders 640 dp and would
 * measure the wrapping pressure away).
 *
 * For a card this short the interesting claim is not "reachable after scrolling" but "visible when the card
 * opens". At 2x font both hint lines wrap to more lines and the two full-width route buttons grow with
 * them, so this variant pins that the enlarged stack still lands whole inside the band the Settings screen
 * gives the card — measured in this 411x891 window — chevron, primary "Open RNode Flasher" button and
 * secondary "Update Pyxis" button alike, with the settings column left unscrollable so nothing the user
 * came for sits below the fold.
 *
 * The window is the rule's own: the fixture pins the device shape through the qualifier below and measures
 * against a frame [RNodeFlasherCardReachabilityFixture] certifies equals the composition root — the whole
 * 411x891 dp screen. This rig launches its activity through `createAndroidComposeRule`, whose window carries
 * no status/navigation band, so the claim here is the full screen height rather than the 835 dp a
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
class RNodeFlasherCardFontScaleTest : RNodeFlasherCardReachabilityFixture() {
    override val windowWidthDp = 411.dp
    override val windowHeightDp = 891.dp

    @Test
    fun largeFont_expandedCardKeepsItsChevronAndBothRouteActionsInsideTheWindow() {
        renderExpandedCard { content -> WithFontScale(2f) { content() } }

        assertCollapseChevronStaysInsideWindow()
        assertPrimaryActionVisibleWithoutScrolling()
        assertSecondaryActionVisibleWithoutScrolling()
    }

    /**
     * No scroll debt at 2x: the column stays unscrollable with this card in it, and the deepest action is
     * still wholly inside the band at the (non-existent) scroll end. Grows red the moment the enlarged body
     * pushes the tail button out of the first screen.
     */
    @Test
    fun largeFont_nothingLiesBelowTheDeepestAction() {
        renderExpandedCard { content -> WithFontScale(2f) { content() } }

        assertNothingLiesBelowTheActionOnFirstPaint()
        assertDeepestActionRestsAtTheScrollEnd()
    }

    @Test
    fun largeFont_enlargesTheLayoutThisVariantClaimsToMeasure() {
        assertRouteActionGrewUnder { content: @Composable () -> Unit -> WithFontScale(2f) { content() } }
    }
}
