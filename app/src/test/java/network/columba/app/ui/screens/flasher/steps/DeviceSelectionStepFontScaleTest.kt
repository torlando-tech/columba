package network.columba.app.ui.screens.flasher.steps

import android.app.Application
import androidx.compose.ui.unit.dp
import network.columba.app.test.WithFontScale
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C, font-scale variant for [DeviceSelectionStep] (issue 109): at 2x font in a 411x800 dp
 * phone-portrait window every device card grows by its text lines while the permission-denied banner
 * grows too, so the scrolling band left for the list shrinks from both ends at once — the size at
 * which the bottom-most candidate is most likely to end up unselectable. The width is a real phone
 * width on purpose: the shared `withWindowHeightDp` helper renders 640 dp wide, and the extra width
 * lets the card's text lines stay short instead of wrapping into an unscrollable row.
 * `@GraphicsMode(NATIVE)` gives real text measurement; the legacy renderer stubs glyph widths, so
 * font scale would have no observable effect (plan §2.1 note 1).
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    qualifiers = "w411dp-h891dp-xhdpi",
)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DeviceSelectionStepFontScaleTest : DeviceSelectionStepReachabilityFixture() {
    /** Sized from the probe run of this class, plus 8dp of slack; see the fixture's `maxTailBelowLastRowDp`. */
    override val maxTailBelowLastRowDp = 0.dp

    @Test
    fun largeFont_keepsRefreshAndEveryDeviceRowReachable() {
        renderAt(windowWidthDp = 411, windowHeightDp = 800) { content -> WithFontScale(2f) { content() } }

        assertActionsReachable()
    }
}
