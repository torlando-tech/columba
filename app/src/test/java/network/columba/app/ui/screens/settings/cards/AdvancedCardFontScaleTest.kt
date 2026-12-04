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
 * Layer C, font-scale variant for [AdvancedCard] (issue 117): the card at 2x type in a real
 * phone-portrait window (411 dp wide — `ComposeUiHarness.withWindowHeightDp` renders 640 dp and would
 * measure the wrapping pressure away).
 *
 * 2x is this card's worst case by construction: every section is a label row followed by a wrapped
 * paragraph in `bodySmall` — transport, Share Instance, Filter Announces, Threads, Start-on-boot — and
 * at 2x each of those paragraphs is several lines taller while the switch on its row stays 32 dp, so
 * the card runs to more than two screenfuls. Nothing below the first screen is reachable except by
 * scrolling, and each enlarged control still has to arrive whole inside the band.
 *
 * The window is the rule's own: the fixture pins the device shape through the qualifier below and
 * measures against a frame [AdvancedCardReachabilityFixture] certifies equals the composition root,
 * i.e. 835 dp of the 891 dp screen height — the 56 dp difference is the status and navigation bar band,
 * which this test theme does not draw under.
 *
 * `@GraphicsMode(NATIVE)` per plan §2.1: without it `Paint.measureText` is stubbed and font scale has
 * no observable effect on layout.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    qualifiers = "w411dp-h891dp-xhdpi",
)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AdvancedCardFontScaleTest : AdvancedCardReachabilityFixture() {
    override val windowWidthDp = 411.dp
    override val windowHeightDp = 835.dp

    /** Measured in this window by the tail-bound probe (issue 146): 32.0dp below the last row. */
    override val maxTailBelowLastRowDp = 32.dp + 8.dp

    @Test
    fun largeFont_expandedCardKeepsItsChevronAndEverySwitchReachable() {
        renderExpandedCard { content -> WithFontScale(2f) { content() } }

        assertCollapseChevronStaysInsideWindow()
        assertTaggedSwitchesReachable()
        assertShareInstanceSwitchReachable()
    }

    @Test
    fun largeFont_filterOptionsAndLastContentRowRemainReachableAtTheEndOfTheCard() {
        renderExpandedCard { content -> WithFontScale(2f) { content() } }

        assertFilterOptionsButtonReachable()
        assertLastContentRowRestsAtTheScrollEnd()
    }

    @Test
    fun largeFont_inlineRestartRemainsReachableWithAPendingChange() {
        renderExpandedCard(shareInstanceHostingPending = true) { content -> WithFontScale(2f) { content() } }

        assertInlineRestartButtonReachable()
    }
}
