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
 * Layer C, short-landscape variant for [RNodeFlasherCard] (issue 130): a phone turned sideways leaves 320 dp,
 * and the band `SettingsScreen` gives a card inside it measures 256 dp once the 64 dp app bar is reserved —
 * barely more than this card's header, two hint lines and two stacked buttons.
 *
 * That is the card's whole budget, so the claims here are the tight ones: the collapse chevron and the
 * primary "Open RNode Flasher" button land whole inside the band on first paint, and the secondary "Update
 * Pyxis" button — the tail of the card — is whole inside the band with nothing left below it once the band
 * has revealed it. Measured on unmodified production, at first paint that tail button sits at
 * `DpRect(left=32.0, top=296.0, right=608.0, bottom=336.0)` against the band
 * `DpRect(left=0.0, top=64.0, right=640.0, bottom=320.0)`: 16 dp of a 40 dp button below the fold. So this
 * variant pins the recovery — one reveal brings it whole inside, and after that reveal at most
 * card-plus-page padding separates the action's own bottom edge from the end of the content (the visible
 * part down to the band foot plus what the axis reports under the viewport), which the second assertion
 * measures — rather than pretending the card fits.
 * With a viewport this short, "scrollable" and "reachable" are far from the same claim, and each is
 * pinned separately: containment per control, then the deepest control at the revealed end.
 * (See `.scratch/ui-extraction-harness/findings/rnode-flasher-card-secondary-action-below-short-landscape-fold.md`.)
 *
 * The same rig as the portrait variant: the device shape comes from the qualifier, and the frame the
 * containment checks measure against is certified against the composition root by the fixture — the whole
 * 640x320 dp screen. This rig's `createAndroidComposeRule` window carries no status/navigation band, so the
 * claim here is the full qualifier height rather than the 272 dp a `createComposeRule` rig reports for the
 * same qualifier; the assertion measures what the harness really shows either way.
 *
 * No `WithFontScale` here: this variant's stress is the window, not the text size — the 2x case is
 * [RNodeFlasherCardFontScaleTest]'s.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    qualifiers = "w640dp-h320dp-xhdpi",
)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RNodeFlasherCardLandscapeTest : RNodeFlasherCardReachabilityFixture() {
    override val windowWidthDp: Dp = 640.dp
    override val windowHeightDp: Dp = 320.dp

    @Test
    fun shortLandscape_expandedCardKeepsItsChevronAndPrimaryRouteActionInsideTheWindow() {
        renderExpandedCard()

        assertCollapseChevronStaysInsideWindow()
        assertPrimaryActionVisibleWithoutScrolling()
    }

    @Test
    fun shortLandscape_secondaryRouteActionIsReachableWithOneReveal() {
        renderExpandedCard()

        assertSecondaryActionReachableByScrolling()
    }

    @Test
    fun shortLandscape_deepestActionRestsAtTheScrollEnd() {
        renderExpandedCard()

        assertDeepestActionRestsAtTheScrollEnd()
    }
}
