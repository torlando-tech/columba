package network.columba.app.ui.screens.settings.cards

import android.app.Application
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import network.columba.app.data.model.ImageCompressionPreset
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C, short-landscape variant for [ImageCompressionCard] (issue 123): a phone turned sideways gives
 * the settings column 272 dp of window, of which the `TopAppBar` and the page padding leave **176 dp** of
 * scrolling band — less than the card's own header + description + chip row + description block need, so
 * every control measured here lies outside the window at rest and is reached by scrolling. That is decided
 * by measurement, not assumption: the fixture reads the column's published `ScrollAxisRange` and takes the
 * scrolled branch only because the residual is positive.
 *
 * The same surface the portrait variant pins is pinned here — `performScrollToNode` on the column that
 * hosts the card, the column's own `ScrollBy` action closing the residual, then whole-in-band and
 * whole-in-window containment on unclipped bounds plus measured height and width floors. A chip the band
 * squeezed to a sliver would still lie wholly inside the window, which is exactly what the floors refuse;
 * the tail checks (the card's last content row, and nothing of the card left under the viewport after it)
 * matter most in a band this short, where "scrollable" and "reachable" are furthest apart.
 *
 * Measured at rest in this window, all five chips fit a single line at 1x font — `Low` 59.0 dp wide at
 * `DpRect(left=32.0, top=1028.0, right=91.0, bottom=1060.0)`, `Medium` `left=99.0 … right=184.0`, `High`
 * `left=192.0 … right=254.5`, `Original` `left=262.5 … right=344.5`, `Auto` ending at `right=415.5` — so
 * this runner's pressure is vertical while the portrait runner's is sideways. The floors come from these
 * numbers (probe: floor set above the real value, the offender's `DpRect` read out of the failure message,
 * then set far below): 24 dp for a chip against a 59.0 dp narrowest, and 16 dp for a label strip against
 * the 27.0 dp `Low` measures here.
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
class ImageCompressionCardLandscapeTest : ImageCompressionCardReachabilityFixture() {
    override val windowWidthDp: Dp = 640.dp
    override val windowHeightDp: Dp = 272.dp

    @Test
    fun shortLandscape_collapseChevronStaysReachableAboveTheChipRow() {
        renderExpandedCard()

        assertCollapseChevronReachable()
    }

    @Test
    fun shortLandscape_allFivePresetChipsRemainReachableAndUnsquizzed() {
        renderExpandedCard()

        assertAllPresetChipsReachable()
    }

    /**
     * Same contract as the plain row above, against `Auto (Medium)`: the widest chip label this card
     * produces (`buildPresetLabel`, `ImageCompressionCard.kt:109-114`), and the label the chip really
     * carries once detection has run. In this window the five chips share one line, so the extra label
     * width is what decides whether the row still fits that line or wraps and takes band the tail rows
     * need.
     */
    @Test
    fun shortLandscape_detectedAutoChipRemainsReachableAndUnsquizzed() {
        renderExpandedCard(
            selectedPreset = ImageCompressionPreset.AUTO,
            detectedPreset = ImageCompressionPreset.MEDIUM,
        )

        assertAllPresetChipsReachable(detectedPreset = ImageCompressionPreset.MEDIUM)
    }

    @Test
    fun shortLandscape_limitLineRemainsTheLastRowOfTheCard() {
        renderExpandedCard(selectedPreset = ImageCompressionPreset.LOW)

        assertMaxDimensionRowIsTheCardTail()
    }

    /** The warning only exists in one state, so it gets its own render of the card. */
    @Test
    fun shortLandscape_slowInterfaceWarningRemainsReachableAtTheEndOfTheCard() {
        renderExpandedCard(
            selectedPreset = ImageCompressionPreset.ORIGINAL,
            hasSlowInterface = true,
        )

        assertWarningRowIsTheCardTail()
    }
}
