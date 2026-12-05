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
 * Layer C, short-landscape variant for [AdvancedCard] (issue 117): a phone turned sideways leaves 272 dp
 * for a card whose five sections are each a label row plus a wrapped paragraph, so the band shows about
 * one and a half sections and every control but the header has to be scrolled to.
 *
 * The same controls the portrait variant pins are pinned here, reached the only way they can be:
 * `performScrollToNode` on the column that hosts the card, then whole-in-viewport and whole-in-window
 * containment on unclipped bounds plus a height floor — a row the band squeezed to nothing would still
 * lie inside the window, which is exactly what the floor refuses. The tail check (the last content row
 * at the end of the scrollable content) matters most in a window this short: with a viewport this small,
 * "scrollable" and "reachable" are far from the same claim.
 *
 * Device shape is pinned through the `@Config` qualifier per the harness helper's Robolectric caveat;
 * the frame the assertions measure against is certified against the composition root by the fixture,
 * which is why the height below is the 272 dp that frame actually measures inside the 320 dp qualifier
 * (48 dp of status and navigation bar this theme does not draw under), not 320.
 *
 * The last test re-runs the reachability contract at 2x type in this window, where a section's own
 * height grows and the leftover band shrinks at once.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    qualifiers = "w640dp-h320dp-xhdpi",
)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AdvancedCardLandscapeTest : AdvancedCardReachabilityFixture() {
    override val windowWidthDp: Dp = 640.dp
    override val windowHeightDp: Dp = 272.dp

    /** Measured in this window by the tail-bound probe (issue 146): 32.0dp below the last row. */
    override val maxTailBelowLastRowDp = 32.dp + 8.dp

    @Test
    fun shortLandscape_expandedCardKeepsItsChevronAndEverySwitchReachable() {
        renderExpandedCard()

        assertCollapseChevronStaysInsideWindow()
        assertTaggedSwitchesReachable()
        assertShareInstanceSwitchReachable()
    }

    @Test
    fun shortLandscape_filterOptionsAndLastContentRowRemainReachableAtTheEndOfTheCard() {
        renderExpandedCard()

        assertFilterOptionsButtonReachable()
        assertLastContentRowRestsAtTheScrollEnd()
    }

    @Test
    fun shortLandscape_inlineRestartRemainsReachableWithAPendingChange() {
        renderExpandedCard(shareInstanceHostingPending = true, announceFilterPending = true)

        assertInlineRestartButtonReachable(occurrence = 0)
        assertInlineRestartButtonReachable(occurrence = 1)
    }

    @Test
    fun shortLandscapeAtLargeType_stillReachesEverySwitchAndTheFilterOptionsButton() {
        renderExpandedCard { content -> WithFontScale(2f) { content() } }

        assertTaggedSwitchesReachable()
        assertShareInstanceSwitchReachable()
        assertFilterOptionsButtonReachable()
    }
}
