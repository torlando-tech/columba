package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import network.columba.app.test.WithFontScale
import network.columba.app.test.withWindowHeightDp
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C, font-scale variant for [ThreadSheet] (issue 097): at 2x font the header, the
 * search field and both pinned section footers must stay inside the window, and the last
 * active thread must still scroll into it. The sheet keeps the list at `weight(1f)` precisely
 * so this holds; nothing else in the harness renders it under an enlarged font, so a header
 * or footer that stopped yielding height would ship unnoticed.
 * `@GraphicsMode(NATIVE)` gives real text measurement — the legacy renderer stubs glyph
 * widths, so font scale would have no observable effect (see `ComposeUiHarnessSelfTest`).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ThreadSheetFontScaleTest : ThreadSheetReachabilityFixture() {
    @Test
    fun largeFont_keepsThreadSheetReachable() {
        composeRule.setContent {
            MaterialTheme {
                withWindowHeightDp(800) {
                    WithFontScale(2f) {
                        ReachableThreadSheet()
                    }
                }
            }
        }
        composeRule.waitForIdle()

        assertSheetReachable()
    }
}
