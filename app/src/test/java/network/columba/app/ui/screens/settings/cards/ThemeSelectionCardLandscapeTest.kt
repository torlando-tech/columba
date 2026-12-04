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
 * Layer C, short-landscape variant for [ThemeSelectionCard] (issue 133): a phone turned sideways leaves 320
 * dp, and the band `SettingsScreen` gives a card inside it measures 224 dp once the 64 dp app bar and the
 * screen's own 16 dp padding are reserved — less than a third of the card's fullest body.
 *
 * That is far past the card's budget, so the claims here are the scrolled ones, and the interesting part is
 * what the scroll cannot excuse: the header's title half, its "Custom Themes" route button and the collapse
 * chevron have to sit whole inside the band with no scroll driven at all, because they are what the user
 * reaches before anything else and they stay on screen when the body is folded. Below them every chip, the
 * deepest clickable node and the preview row must be bringable wholly inside the band at some scroll offset,
 * each measured against `getUnclippedBoundsInRoot` so a control half-cut by the band's foot fails, and each
 * floored in height and width so a node squeezed to a sliver by the remaining height fails too. With a
 * viewport this short, "scrollable" and "reachable" are far from the same claim, and this variant pins both
 * halves of it.
 *
 * The same rig as the portrait variant: the device shape comes from the qualifier, and the frame the
 * containment checks measure against is certified against the composition root by the fixture — the whole
 * 640x320 dp screen. This rig's `createAndroidComposeRule` window carries no status/navigation band, so the
 * claim here is the full qualifier height rather than the 272 dp a `createComposeRule` rig reports for the
 * same qualifier; the assertion measures what the harness really shows either way.
 *
 * No `WithFontScale` here: this variant's stress is the window, not the text size — the 2x case is
 * [ThemeSelectionCardFontScaleTest]'s.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    qualifiers = "w640dp-h320dp-xhdpi",
)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ThemeSelectionCardLandscapeTest : ThemeSelectionCardReachabilityFixture() {
    override val windowWidthDp: Dp = 640.dp
    override val windowHeightDp: Dp = 320.dp

    /** Measured in this window by the tail-bound probe: 112.0dp below the deepest clickable. */
    override val maxTailBelowDeepestActionDp: Dp = 112.dp + 8.dp

    /** Same probe, the card's `Preview:` row: 40.0dp below it. */
    override val maxTailBelowLastContentRowDp: Dp = 40.dp + 8.dp

    @Test
    fun shortLandscape_headerTitleRouteAndChevronStayReachableWithoutScrolling() {
        renderFullestCard()

        assertHeaderControlsStayInsideWindow()
    }

    @Test
    fun shortLandscape_modeChipsStayReachable() {
        renderFullestCard()

        assertModeChipsReachable()
    }

    @Test
    fun shortLandscape_builtInChipsStayReachable() {
        renderFullestCard()

        assertBuiltInChipsReachable()
    }

    @Test
    fun shortLandscape_customChipsAndPreviewRowStayReachable() {
        renderFullestCard()

        assertCustomChipsReachable()
        assertPreviewRowInsideBandAtTheEndOfTheScroll()
    }

    @Test
    fun shortLandscape_deepestActionLiesInsideTheBandAtTheEndOfTheScroll() {
        renderFullestCard()

        assertDeepestActionInsideBandAtTheEndOfTheScroll()
    }
}
