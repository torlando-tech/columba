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
 * Layer C, font-scale variant for [AboutCard] (issue 116): the card at 2x font in a real
 * phone-portrait window (411 dp wide — `ComposeUiHarness.withWindowHeightDp` renders 640 dp and would
 * measure the wrapping pressure away).
 *
 * This is the card's worst case by construction: its body is ~40 stacked rows, and nearly all of them
 * grow with the font — the app-name headline, the wrapped tagline, every `Label / value` row in four
 * info sections, the three link buttons, the legal block, four attribution lines and the updates
 * section. At 2x the card is several thousand dp tall, so nothing below the first screens is reachable
 * except by scrolling, and each enlarged control still has to arrive whole inside the band.
 *
 * The window is the rule's own: the fixture pins the device shape through the qualifier below and
 * measures against a frame [AboutCardReachabilityFixture] certifies equals the composition root, i.e.
 * 835 dp of the 891 dp screen height — the 56 dp difference is the status and navigation bar band,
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
class AboutCardFontScaleTest : AboutCardReachabilityFixture() {
    override val windowWidthDp = 411.dp
    override val windowHeightDp = 835.dp

    /** Measured in this window by the tail-bound probe (issue 146): 32.0dp below `Report Bug`. */
    override val maxTailBelowDeepestActionDp = 32.dp + 8.dp

    @Test
    fun largeFont_expandedCardKeepsItsHeaderAndUpdatesSectionReachable() {
        renderExpandedCard { content -> WithFontScale(2f) { content() } }

        assertCollapseChevronStaysInsideWindow()
        assertUpdatesSectionReachable()
    }

    @Test
    fun largeFont_copyAndReportBugButtonsRemainReachableAtTheEndOfTheCard() {
        renderExpandedCard { content -> WithFontScale(2f) { content() } }

        assertTailButtonsReachable()
        assertReportBugRestsAtTheScrollEnd()
    }

    @Test
    fun largeFont_resourceLinksAndLicenseActionRemainReachable() {
        renderExpandedCard { content -> WithFontScale(2f) { content() } }

        assertResourceLinksReachable()
    }

    /** `View Release` exists only while a newer release is on offer, so it needs its own render. */
    @Test
    fun largeFont_releaseActionStaysReachableBesideItsUpdateLine() {
        renderExpandedCard(updateCheckResult = RELEASE_FOUND) { content -> WithFontScale(2f) { content() } }

        assertReleaseActionReachable()
    }
}
