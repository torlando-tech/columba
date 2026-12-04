package network.columba.app.ui.screens.settings.cards

import android.app.Application
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import network.columba.app.test.WithFontScale
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C, font-scale variant for [ShareColumbaCard] (issue 131): the expanded card at 2x font in a real
 * phone-portrait window (411 dp wide — `ComposeUiHarness.withWindowHeightDp` renders 640 dp and would
 * measure the wrapping pressure away, and this card's whole height *is* one wrapping paragraph).
 *
 * The card sits fifteenth in `SettingsScreen`'s scrolling column, so no variant of it gets a first-paint
 * claim: the fixture's 1300 dp page stand-in puts it where the page puts it — the column publishes
 * `ScrollAxisRange(value=0.0, maxValue=1836.0)` px, i.e. 918 dp of content still under the viewport at rest —
 * and the first test certifies that before any reachability claim is made. Measured here at 2x font the
 * description paragraph is 187.5 dp tall (`DpRect(left=32.0, top=1468.0, right=379.0, bottom=1655.5)`), which
 * puts the whole expanded card at ~322 dp inside the **771 dp** band this window leaves below the 64 dp app
 * bar, so every control arrives *whole* rather than only partly.
 *
 * `@GraphicsMode(GraphicsMode.Mode.NATIVE)` per plan §2.1: without it `Paint.measureText` is stubbed and font
 * scale has no observable effect on layout; [largeFont_enlargesTheLayoutThisVariantClaimsToMeasure] measures
 * that the paragraph really did grow, in the same window, instead of trusting the annotation.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    qualifiers = "w411dp-h891dp-xhdpi",
)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ShareColumbaCardFontScaleTest : ShareColumbaCardReachabilityFixture() {
    override val windowWidthDp: Dp = 411.dp
    override val windowHeightDp: Dp = 835.dp

    @Test
    fun largeFont_chevronParagraphAndApkActionAreAllBringableIntoTheBandWhole() {
        renderExpandedCard { content -> WithFontScale(2f) { content() } }

        assertCardSitsBelowTheBandAtRest()
        assertEveryControlReachableAndUnsquizzed()
    }

    @Test
    fun largeFont_apkActionRemainsTheLastRowOfTheCard() {
        renderExpandedCard { content -> WithFontScale(2f) { content() } }

        assertApkActionIsTheCardTail()
    }

    @Test
    fun largeFont_enlargesTheLayoutThisVariantClaimsToMeasure() {
        assertLayoutGrewUnder { content: @Composable () -> Unit -> WithFontScale(2f) { content() } }
    }
}
