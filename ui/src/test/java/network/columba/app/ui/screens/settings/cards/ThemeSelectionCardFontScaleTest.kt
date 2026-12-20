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
 * Layer C, font-scale variant for [ThemeSelectionCard] (issue 133): the expanded, fullest card at 2x font in
 * a real phone-portrait window (411 dp wide — `ComposeUiHarness.withWindowHeightDp` renders 640 dp and would
 * measure the wrapping pressure away).
 *
 * This card's stress is its length. At 2x font the description wraps to several lines, the header's title
 * half — the only weighted child of the header `Row` (`CollapsibleSettingsCard.kt:90`) — absorbs the squeeze
 * so the route button and chevron keep their width, and the three `FlowRow`s of chips wrap to stacked lines
 * that push the custom row, the theme description and the preview row far below the band the Settings screen
 * gives the card (the 411x891 window less the 64 dp app bar and the screen's own 16 dp padding). So the
 * claims here are the scrolled ones: the header must still be operable at first paint, and every chip, the
 * deepest action and the preview row must be bringable wholly inside that band — not merely somewhere on
 * screen.
 *
 * The window is the rule's own: the fixture pins the device shape through the qualifier below and measures
 * against a frame [ThemeSelectionCardReachabilityFixture] certifies equals the composition root — the whole
 * 411x891 dp screen. This rig launches its activity through `createAndroidComposeRule`, whose window carries
 * no status/navigation band, so the claim here is the full screen height rather than the 835 dp a
 * `createComposeRule` rig reports for the same qualifier; the assertion measures what the harness really
 * shows either way, and the 64 dp app bar the band starts below is reserved by the fixture.
 *
 * `@GraphicsMode(GraphicsMode.Mode.NATIVE)` per plan §2.1: without it `Paint.measureText` is stubbed and font
 * scale has no observable effect on layout — [largeFont_enlargesTheLayoutThisVariantClaimsToMeasure] is the
 * test that says this runner really is looking at enlarged layout.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    qualifiers = "w411dp-h891dp-xhdpi",
)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ThemeSelectionCardFontScaleTest : ThemeSelectionCardReachabilityFixture() {
    override val windowWidthDp = 411.dp
    override val windowHeightDp = 891.dp

    /** Measured in this window by the tail-bound probe: 189.0dp below the deepest clickable. */
    override val maxTailBelowDeepestActionDp = 189.dp + 8.dp

    /** Same probe, the card's `Preview:` row: 48.0dp below it. */
    override val maxTailBelowLastContentRowDp = 48.dp + 8.dp

    @Test
    fun largeFont_headerTitleRouteAndChevronStayReachableWithoutScrolling() {
        renderFullestCard { content -> WithFontScale(2f) { content() } }

        assertHeaderControlsStayInsideWindow()
    }

    @Test
    fun largeFont_modeChipsStayReachable() {
        renderFullestCard { content -> WithFontScale(2f) { content() } }

        assertModeChipsReachable()
    }

    @Test
    fun largeFont_builtInChipsStayReachable() {
        renderFullestCard { content -> WithFontScale(2f) { content() } }

        assertBuiltInChipsReachable()
    }

    @Test
    fun largeFont_customChipsStayReachable() {
        renderFullestCard { content -> WithFontScale(2f) { content() } }

        assertCustomChipsReachable()
    }

    @Test
    fun largeFont_deepestActionLiesInsideTheBandAtTheEndOfTheScroll() {
        renderFullestCard { content -> WithFontScale(2f) { content() } }

        assertDeepestActionInsideBandAtTheEndOfTheScroll()
    }

    @Test
    fun largeFont_previewRowLiesInsideTheBandAtTheEndOfTheScroll() {
        renderFullestCard { content -> WithFontScale(2f) { content() } }

        assertPreviewRowInsideBandAtTheEndOfTheScroll()
    }

    @Test
    fun largeFont_enlargesTheLayoutThisVariantClaimsToMeasure() {
        assertRouteButtonGrewUnder { content: @Composable () -> Unit -> WithFontScale(2f) { content() } }
    }
}
