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
 * Layer C, font-scale variant for [AutoAnnounceCard] (issue 118): the card at 2x font in a real
 * phone-portrait window (411 dp wide — `ComposeUiHarness.withWindowHeightDp` renders 640 dp and would
 * measure the wrapping pressure away).
 *
 * The card's body is short, so this variant's job is the doubling of everything the band has to hold: the
 * two-sentence description wraps to several tall lines, the five interval chips re-flow into more rows, and
 * the two status sentences grow with the text. Every control still has to arrive whole inside the band, and
 * the deepest one — `Announce Now` — has to be the tail of the scrollable content, which is what
 * [assertManualAnnounceRestsAtTheScrollEnd] measures. Whether the enlarged card still fits the band
 * (scroll range 0, nothing under the fold) or has to be scrolled to it is measured, not assumed, and shows
 * up in each failure message.
 *
 * The window is the rule's own: the fixture pins the device shape through the qualifier below and measures
 * against a frame [AutoAnnounceCardReachabilityFixture] certifies equals the composition root, i.e. 835 dp
 * of the 891 dp screen height — the 56 dp difference is the status and navigation bar band, which this test
 * theme does not draw under.
 *
 * `@GraphicsMode(NATIVE)` per plan §2.1: without it `Paint.measureText` is stubbed and font scale has no
 * observable effect on layout.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    qualifiers = "w411dp-h891dp-xhdpi",
)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AutoAnnounceCardFontScaleTest : AutoAnnounceCardReachabilityFixture() {
    override val windowWidthDp = 411.dp
    override val windowHeightDp = 835.dp

    @Test
    fun largeFont_expandedCardKeepsItsHeaderAndEnableSwitchReachable() {
        renderExpandedCard { content -> WithFontScale(2f) { content() } }

        assertCollapseChevronStaysInsideWindow()
        assertEnableSwitchReachable()
    }

    @Test
    fun largeFont_intervalPresetAndCustomChipsRemainReachable() {
        renderExpandedCard(intervalHours = PRESET_INTERVAL_HOURS) { content -> WithFontScale(2f) { content() } }

        assertPresetChipsReachable()
        assertCustomChipReachable()
    }

    /** The value-labelled custom chip and the announce button live in the same render of the card. */
    @Test
    fun largeFont_announceButtonStaysReachableBeneathItsCustomIntervalChip() {
        renderExpandedCard(intervalHours = CUSTOM_INTERVAL_HOURS) { content -> WithFontScale(2f) { content() } }

        assertCustomChipWithValueReachable()
        assertManualAnnounceButtonReachable()
        assertManualAnnounceRestsAtTheScrollEnd()
    }
}
