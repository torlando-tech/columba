package network.columba.app.ui.screens.settings.cards

import android.app.Application
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import network.columba.app.navigation.NavTab
import network.columba.app.test.WithFontScale
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C, font-scale variant for [BottomNavigationCard] (issue 120): the expanded card at 2x font in a
 * real phone-portrait window (411 dp wide — `ComposeUiHarness.withWindowHeightDp` renders 640 dp and would
 * measure both the wrapping pressure and the chips' crowding away).
 *
 * The card's worst case by construction: every row of it grows with the font — the description paragraph,
 * each shortcut row whose label wraps once enlarged, the caption under the rows — and the add-chip row is
 * the only one that does not grow taller but *wider*, which is where this card's real risk sits: three
 * chips with no wrap and no horizontal scroll in a `Column` that hands them the band's width. What the
 * band cannot show has to be scrolled to, and each control has to arrive whole inside it.
 *
 * The window is the rule's own: the fixture pins the device shape through the qualifier below and measures
 * against a frame [BottomNavigationCardReachabilityFixture] certifies equals the composition root —
 * 835 dp of the 891 dp screen height, the 56 dp difference being the status and navigation bar band this
 * test theme does not draw under.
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
class BottomNavigationCardFontScaleTest : BottomNavigationCardReachabilityFixture() {
    override val windowWidthDp: Dp = 411.dp
    override val windowHeightDp: Dp = 835.dp

    @Test
    fun largeFont_headerAndEveryShortcutRowButtonReachableByScrolling() {
        renderExpandedCard(tabs = NavTab.DEFAULT) { content -> WithFontScale(2f) { content() } }

        assertCardBeginsBelowTheFold()
        assertCollapseChevronReachable()
        assertShortcutRowButtonsReachable(NavTab.DEFAULT)
    }

    @Test
    fun largeFont_pinnedRowAndAddChipsReachableWithTheLastChipAtTheScrollEnd() {
        renderExpandedCard(tabs = NavTab.DEFAULT) { content -> WithFontScale(2f) { content() } }

        assertPinnedSettingsRowReachable()
        assertAddChipsReachable(NavTab.DEFAULT)
        assertDeepestChipRestsAtTheScrollEnd(NavTab.DEFAULT)
    }
}
