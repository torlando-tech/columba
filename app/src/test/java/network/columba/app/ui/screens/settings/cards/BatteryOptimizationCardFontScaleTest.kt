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
 * Layer C, font-scale variant for [BatteryOptimizationCard] (issue 119): the expanded card at 2x font in
 * a real phone-portrait window (411 dp wide — `ComposeUiHarness.withWindowHeightDp` renders 640 dp and
 * would measure the wrapping pressure away).
 *
 * This is the card's worst case by construction: its body stacks a picker hint, three profile rows whose
 * two-line descriptions wrap at 2x, a divider, a four-line status hint and two full-width buttons — and
 * every one of those grows with the font. At 2x the card is far taller than the band, so nothing below the
 * header is reachable except by scrolling, and each enlarged control still has to arrive whole inside it.
 *
 * The window is the rule's own: the fixture pins the device shape through the qualifier below and measures
 * against a frame [BatteryOptimizationCardReachabilityFixture] certifies equals the composition root — the
 * whole 411x891 dp screen. This rig launches its activity through `createAndroidComposeRule`, whose window
 * carries no status/navigation band, so the claim here is the full screen height rather than the 835 dp a
 * `createComposeRule` rig reports for the same qualifier; the assertion measures what the harness really
 * shows either way, and the 64 dp app bar the band starts below is reserved by the fixture.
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
class BatteryOptimizationCardFontScaleTest : BatteryOptimizationCardReachabilityFixture() {
    override val windowWidthDp = 411.dp
    override val windowHeightDp = 891.dp

    @Test
    fun largeFont_expandedCardKeepsItsHeaderAndProfilePickerReachable() {
        renderExpandedCard { content -> WithFontScale(2f) { content() } }

        assertCollapseChevronStaysInsideWindow()
        assertProfilePickerRowsReachable()
    }

    @Test
    fun largeFont_requestAndManualButtonsRemainReachableWhileRestricted() {
        renderExpandedCard { content -> WithFontScale(2f) { content() } }

        assertExemptionButtonsReachable()
        assertManualSettingsRestsAtTheScrollEnd()
    }

    @Test
    fun largeFont_exemptedBranchKeepsItsSingleActionReachableAtTheEnd() {
        renderExpandedCard(exempted = true) { content -> WithFontScale(2f) { content() } }

        assertViewSettingsButtonReachable()
        assertViewSettingsRestsAtTheScrollEnd()
    }
}
