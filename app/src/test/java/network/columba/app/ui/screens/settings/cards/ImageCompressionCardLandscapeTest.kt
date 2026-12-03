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
 * Layer C, short-landscape variant for [ImageCompressionCard] (issue 123): a phone turned sideways leaves
 * ~176 dp of scrolling band for a card whose header, description paragraph, chip row and description block
 * together are taller than that, so nothing below the card's header is reachable without scrolling and the
 * chip row itself may already overflow the band.
 *
 * The same surface the portrait variant pins is pinned here, reached the only way it can be:
 * `performScrollToNode` on the column that hosts the card, then whole-in-band and whole-in-window
 * containment on unclipped bounds plus measured height and width floors — a chip the band squeezed to a
 * sliver would still lie inside the window, which is exactly what the floors refuse. The tail checks (the
 * card's last content row, and nothing of the card under the viewport afterwards) matter most in a window
 * this short: with a viewport this small, "scrollable" and "reachable" are far from the same claim.
 *
 * The measured numbers behind the floors (probe: floor set above the real value, the assertion message
 * printing the offender's `DpRect`), 640 dp landscape at 1x font — chip boxes
 * `DpRect(left=32.0, top=922.0, right=112.5, bottom=954.0)` for `LOW` and the widest of the row
 * `DpRect(left=32.0, top=922.0, right=228.9, bottom=954.0)`; the floors sit far below the narrowest.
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
