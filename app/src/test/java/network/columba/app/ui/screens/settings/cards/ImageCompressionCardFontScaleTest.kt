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
 * The card's stress is its five chips. `Low`, `Medium`, `High`, `Original`, `Auto` are laid out in a
 * `FlowRow` with 8 dp gaps (`ImageCompressionCard.kt:65-86`), and at 2x font the 347 dp of card content a
 * 411 dp screen leaves holds only three of them on a line: measured at rest, the first line carries `Low`
 * (`DpRect(left=32.0, top=1173.0, right=114.0, bottom=1210.5)`, 82.0 dp), `Medium`
 * (`left=122.0 … right=251.0`, 129.0 dp) and `High` (`left=259.0 … right=346.5`, 87.5 dp), while
 * `Original` (`left=32.0, top=1229.0 … right=156.0`) and `Auto` (`left=164.0 … right=252.5`) start a
 * second line 56 dp below it. So the row itself grows with the font, and each wrapped chip has to arrive
 * whole in the band while keeping a chip's width, not a sliver's — the shape the width and label floors of
 * `ImageCompressionCardReachabilityFixture` exist for, since containment alone would also accept a chip
 * crushed into a stack of one-word lines. Both floors were probed rather than guessed: set deliberately
 * above the real values, the offender's `DpRect` read out of the failure message, then set far below them.
 *
 * In this window the narrowest chip is `Low` at 82.0 dp wide with a 50.0 dp label strip; the landscape
 * runner measures 59.0 dp and 27.0 dp for the same chip at 1x, and the floors sit between that and zero.
 *
 * The window is the rule's own: the fixture pins the device shape through the qualifier below and measures
 * against a frame `network.columba.app.test.assertHarnessWindowFitsViewport` certifies inside the
 * viewport — 835 dp of the 891 dp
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

    /**
     * The `Auto` chip is the one label here that is not a fixed resource: once detection has run it reads
     * `Auto (Medium)` (`buildPresetLabel`, `ImageCompressionCard.kt:109-114`), which is both the state
     * `SettingsViewModel` leaves the card in and the widest label the row can carry. Running the floors
     * against it measures the wrapping pressure this window exists for in the shape the card ships in, not
     * only in its shortest form.
     */
    @Test
    fun largeFont_detectedAutoChipRemainsReachableAndUnsquizzed() {
        renderExpandedCard(
            selectedPreset = ImageCompressionPreset.AUTO,
            detectedPreset = ImageCompressionPreset.MEDIUM,
            wrapper = { content -> WithFontScale(2f) { content() } },
        )

        assertAllPresetChipsReachable(detectedPreset = ImageCompressionPreset.MEDIUM)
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
