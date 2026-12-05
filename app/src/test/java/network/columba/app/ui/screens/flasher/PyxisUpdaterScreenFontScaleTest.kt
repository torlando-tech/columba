package network.columba.app.ui.screens.flasher

import android.app.Application
import network.columba.app.test.WithFontScale
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C, font-scale variant for [PyxisUpdaterScreen] (issue 105): at 2x font in a phone-sized
 * window the top bar's back action must stay inside the window without scrolling, and every control
 * — package picker, USB refresh, device row, the flash button, down to the footer row — must still
 * scroll fully into it. Nothing else in the harness renders this screen with enlarged text, so a
 * taller card or a lost clearance that stranded `Flash Pyxis over USB` below the fold would ship
 * unnoticed. `@GraphicsMode(NATIVE)` gives real text measurement: the legacy renderer stubs glyph
 * widths, so font scale would have no observable effect (see `ComposeUiHarnessSelfTest`).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PyxisUpdaterScreenFontScaleTest : PyxisUpdaterScreenReachabilityFixture() {
    @Test
    fun largeFont_keepsEveryUpdaterActionReachable() {
        renderAt(windowHeightDp = 800) { content -> WithFontScale(2f) { content() } }

        assertActionsReachable()
    }
}
