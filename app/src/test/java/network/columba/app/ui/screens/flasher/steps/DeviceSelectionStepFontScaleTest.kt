package network.columba.app.ui.screens.flasher.steps

import android.app.Application
import network.columba.app.test.WithFontScale
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C, font-scale variant for [DeviceSelectionStep] (issue 109): at 2x font in a phone-sized
 * window every device card grows by its text lines while the permission-denied banner grows too, so
 * the scrolling band left for the list shrinks from both ends at once — the size at which the
 * bottom-most candidate is most likely to end up unselectable. `@GraphicsMode(NATIVE)` gives real
 * text measurement; the legacy renderer stubs glyph widths, so font scale would have no observable
 * effect (plan §2.1 note 1).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DeviceSelectionStepFontScaleTest : DeviceSelectionStepReachabilityFixture() {
    @Test
    fun largeFont_keepsRefreshAndEveryDeviceRowReachable() {
        renderAt(windowHeightDp = 800) { content -> WithFontScale(2f) { content() } }

        assertActionsReachable()
    }
}
