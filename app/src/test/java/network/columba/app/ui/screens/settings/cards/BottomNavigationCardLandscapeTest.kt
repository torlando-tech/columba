package network.columba.app.ui.screens.settings.cards

import android.app.Application
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import network.columba.app.navigation.NavTab
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C, short-landscape variant for [BottomNavigationCard] (issue 120): a phone turned sideways leaves a
 * 272 dp window, of which the settings app bar takes 64 dp and the page's padding another 16 dp, so the
 * band shows about one-and-a-half rows of a card whose content is a paragraph, one row per shortcut, a
 * pinned row, a caption and a chip row. Everything but the top of the card has to be scrolled to, and the
 * card is not at the top: on the Settings screen eleven other cards come first, which is what the fixture's
 * page block stands in for and what [assertCardBeginsBelowTheFold] certifies.
 *
 * The same controls the portrait variant pins are pinned here, reached the only way they can be:
 * `performScrollToNode` on the column that hosts the card, then whole-in-band and whole-in-window
 * containment on unclipped bounds plus a measured height floor — a row the band squeezed to nothing would
 * still lie inside the window, which is exactly what the floor refuses. The tail check (the last add-chip
 * at the end of the scrollable content) matters most in a window this short: with a viewport this small,
 * "scrollable" and "reachable" are far from the same claim.
 *
 * Device shape is pinned through the `@Config` qualifier per the harness helper's Robolectric caveat; the
 * frame the assertions measure against is certified against the composition root by the fixture, which is
 * why the height below is the 272 dp that frame actually measures inside the 320 dp qualifier (48 dp of
 * status and navigation bar this theme does not draw under), not 320.
 *
 * No `WithFontScale` here: this variant's stress is the window, not the text size.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    qualifiers = "w640dp-h320dp-xhdpi",
)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BottomNavigationCardLandscapeTest : BottomNavigationCardReachabilityFixture() {
    override val windowWidthDp: Dp = 640.dp
    override val windowHeightDp: Dp = 272.dp

    @Test
    fun shortLandscape_headerAndEveryShortcutRowButtonReachableByScrolling() {
        renderExpandedCard(tabs = NavTab.DEFAULT)

        assertCardBeginsBelowTheFold()
        assertCollapseChevronReachable()
        assertShortcutRowButtonsReachable(NavTab.DEFAULT)
    }

    @Test
    fun shortLandscape_pinnedRowAndAddChipsReachableWithTheLastChipAtTheScrollEnd() {
        renderExpandedCard(tabs = NavTab.DEFAULT)

        assertPinnedSettingsRowReachable()
        assertAddChipsReachable(NavTab.DEFAULT)
        assertDeepestChipRestsAtTheScrollEnd(NavTab.DEFAULT)
    }
}
