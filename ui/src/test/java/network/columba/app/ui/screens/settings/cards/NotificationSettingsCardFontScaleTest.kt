package network.columba.app.ui.screens.settings.cards

import android.app.Application
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import network.columba.app.test.WithFontScale
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C, font-scale variant for [NotificationSettingsCard]: the expanded card at 2x font in a real
 * phone-portrait window (411 dp wide).
 *
 * The expanded body embeds the permission warning, the per-type rows and the message privacy chooser —
 * every one of which grows with the font — so at 2x the card is far taller than the band and every
 * control below the header is reachable only by scrolling. Each enlarged row still has to arrive whole
 * inside the band: a privacy-level row that lands half behind the app bar, or a switch squeezed to a
 * sliver by the rows above it, fails here. The header controls stay reachable at rest.
 *
 * The claim that the card really overflows the band is measured, not assumed: [assertCardOverflowsTheBand]
 * fails the moment the layout fits and the scroll-dependent checks would stop testing anything. Font scale
 * itself is measured too: [assertPrivacyParagraphGrewUnder] compares the unscaled and scaled privacy
 * paragraph in one host band, so a regression that stops applying [WithFontScale] cannot pass at 1x. The
 * window is the rule's own: the fixture certifies the tagged frame equals the composition root, and the 64
 * dp app bar the band starts below is reserved by the fixture.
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
class NotificationSettingsCardFontScaleTest : NotificationSettingsCardReachabilityFixture() {
    override val windowWidthDp = 411.dp
    override val windowHeightDp = 891.dp

    private fun renderAtLargeFont() =
        renderFullestCard { content ->
            WithFontScale(2f) { content() }
        }

    @Test
    fun largeFont_headerStaysReachableAtRest() {
        renderAtLargeFont()

        assertCardOverflowsTheBand()
        assertHeaderControlsStayInsideWindow()
    }

    @Test
    fun largeFont_embeddedControlsStayReachable() {
        renderAtLargeFont()

        assertPermissionWarningActionReachable()
        assertPrivacyLevelRowsReachable()
        assertTypeRowsReachable()
    }

    @Test
    fun largeFont_deepestActionLiesInsideTheBandAtTheEndOfTheScroll() {
        renderAtLargeFont()

        assertDeepestActionInsideBandAtTheEndOfTheScroll()
    }

    @Test
    fun largeFont_enlargesThePrivacyParagraphThisVariantClaimsToMeasure() {
        assertPrivacyParagraphGrewUnder { content: @Composable () -> Unit -> WithFontScale(2f) { content() } }
    }
}
