package network.columba.app.ui.screens.settings.cards

import android.app.Application
import androidx.compose.ui.unit.dp
import network.columba.app.data.model.ImageCompressionPreset
import network.columba.app.test.WithFontScale
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C, font-scale variant for [ImageCompressionCard] (issue 123): the card at 2x font in a real
 * phone-portrait window (411 dp wide — `ComposeUiHarness.withWindowHeightDp` renders 640 dp and would
 * measure the wrapping pressure of this card's chip row away).
 *
 * The card's stress is its five chips. `LOW`, `MEDIUM`, `HIGH`, `ORIGINAL`, `AUTO` are laid out in a
 * `FlowRow` with 8 dp gaps (`ImageCompressionCard.kt:66-88`); at 2x font in the 347 dp of card content a
 * 411 dp screen leaves, they no longer fit one line and must wrap onto several, and a wrapped chip has to
 * arrive whole in the band — while each keeps a chip's width, not a sliver's. That is the shape the width
 * floors of `ImageCompressionCardReachabilityFixture` exist for: containment alone would also accept a chip
 * crushed into a stack of one-word lines.
 *
 * The measured numbers behind those floors (probe: floor set above the real value, the assertion message
 * printing the offender's `DpRect`), 411 dp portrait at 2x font — chip boxes
 * `DpRect(left=32.0, top=1085.0, right=131.9, bottom=1148.0)` for `LOW` and
 * `DpRect(left=32.0, top=1085.0, right=283.9, bottom=1148.0)` for the widest of the row: the floors sit
 * far below the narrowest of them and far above zero, so a chip squeezed sideways reddens here while no
 * correct rendering approaches the floor.
 *
 * The window is the rule's own: the fixture pins the device shape through the qualifier below and measures
 * against a frame `assertFrameIsWindow` proves equals the composition root, i.e. 835 dp of the 891 dp
 * screen height — the 56 dp difference is the status and navigation bar band, which this test theme does
 * not draw under.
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
class ImageCompressionCardFontScaleTest : ImageCompressionCardReachabilityFixture() {
    override val windowWidthDp = 411.dp
    override val windowHeightDp = 835.dp

    @Test
    fun largeFont_collapseChevronStaysReachableAboveTheChipRow() {
        renderExpandedCard { content -> WithFontScale(2f) { content() } }

        assertCollapseChevronReachable()
    }

    @Test
    fun largeFont_allFivePresetChipsRemainReachableAndUnsquizzed() {
        renderExpandedCard { content -> WithFontScale(2f) { content() } }

        assertAllPresetChipsReachable()
    }

    @Test
    fun largeFont_limitLineRemainsTheLastRowOfTheCard() {
        renderExpandedCard(
            selectedPreset = ImageCompressionPreset.LOW,
            wrapper = { content -> WithFontScale(2f) { content() } },
        )

        assertMaxDimensionRowIsTheCardTail()
    }

    /** The warning only exists in one state, so it gets its own render of the card. */
    @Test
    fun largeFont_slowInterfaceWarningRemainsReachableAtTheEndOfTheCard() {
        renderExpandedCard(
            selectedPreset = ImageCompressionPreset.ORIGINAL,
            hasSlowInterface = true,
            wrapper = { content -> WithFontScale(2f) { content() } },
        )

        assertWarningRowIsTheCardTail()
    }
}
