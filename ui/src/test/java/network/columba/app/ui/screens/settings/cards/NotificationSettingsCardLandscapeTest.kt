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
 * Layer C, short-landscape variant for [NotificationSettingsCard]: a phone turned sideways leaves ~256 dp
 * below the settings top bar for a card whose expanded body embeds the permission warning, seven type
 * rows and the message privacy chooser, so the band shows barely a row at a time and everything but the
 * header has to be scrolled to.
 *
 * The same controls the portrait variant pins are pinned here, reached the only way they can be: the
 * node's own `performScrollTo`, then whole-in-band and whole-in-window containment on unclipped bounds
 * plus measured extent floors — a row the band squeezed to nothing would still lie inside the window,
 * which is what the floors refuse. The deepest action has to be inside the band once the scroll is at
 * its stop.
 *
 * Device shape is pinned through the `@Config` qualifier; the frame the assertions measure against is
 * certified against the composition root by the fixture — the whole 640x320 dp screen.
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
class NotificationSettingsCardLandscapeTest : NotificationSettingsCardReachabilityFixture() {
    override val windowWidthDp: Dp = 640.dp
    override val windowHeightDp: Dp = 320.dp

    @Test
    fun shortLandscape_headerStaysReachableAtRest() {
        renderFullestCard()

        assertCardOverflowsTheBand()
        assertHeaderControlsStayInsideWindow()
    }

    @Test
    fun shortLandscape_embeddedControlsStayReachable() {
        renderFullestCard()

        assertPermissionWarningActionReachable()
        assertPrivacyLevelRowsReachable()
        assertTypeRowsReachable()
    }

    @Test
    fun shortLandscape_deepestActionLiesInsideTheBandAtTheEndOfTheScroll() {
        renderFullestCard()

        assertDeepestActionInsideBandAtTheEndOfTheScroll()
    }
}
