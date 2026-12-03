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
 * Layer C, short-landscape variant for [AutoAnnounceCard] (issue 118): a phone turned sideways leaves ~272
 * dp for a card whose enabled body — description, interval line, a chip row that re-flows at the narrow
 * width, two status sentences and the announce button — is taller than that, so most of the card's surface
 * has to be scrolled to and each control still has to arrive whole.
 *
 * The same controls the portrait variant pins are pinned here, reached the only way they can be:
 * `performScrollToNode` on the column that hosts the card, closed out by the column's own `ScrollBy`
 * flicks, then whole-in-viewport and whole-in-window containment on unclipped bounds plus a measured height
 * floor — a control the band squeezed to nothing would still lie inside the window, which is exactly what
 * the floor refuses. The tail check (`Announce Now` at the end of the scrollable content) matters most in a
 * window this short: with a viewport this small, "scrollable" and "reachable" are far from the same claim.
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
class AutoAnnounceCardLandscapeTest : AutoAnnounceCardReachabilityFixture() {
    override val windowWidthDp: Dp = 640.dp
    override val windowHeightDp: Dp = 272.dp

    @Test
    fun shortLandscape_expandedCardKeepsItsHeaderAndEnableSwitchReachable() {
        renderExpandedCard()

        assertCollapseChevronStaysInsideWindow()
        assertEnableSwitchReachable()
    }

    @Test
    fun shortLandscape_intervalPresetAndCustomChipsRemainReachable() {
        renderExpandedCard(intervalHours = PRESET_INTERVAL_HOURS)

        assertPresetChipsReachable()
        assertCustomChipReachable()
    }

    /** The value-labelled custom chip and the announce button live in the same render of the card. */
    @Test
    fun shortLandscape_announceButtonStaysReachableBeneathItsCustomIntervalChip() {
        renderExpandedCard(intervalHours = CUSTOM_INTERVAL_HOURS)

        assertCustomChipWithValueReachable()
        assertManualAnnounceButtonReachable()
        assertManualAnnounceRestsAtTheScrollEnd()
    }
}
