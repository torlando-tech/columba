package network.columba.app.ui.screens.rnode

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
 * Layer C, font-scale variant for [RNodeWizardScreen] (issue 061): at 2x font
 * in a phone-sized window the step title and the Next action must stay
 * displayed and window-intersecting. `@GraphicsMode(NATIVE)` gives real text
 * measurement — the legacy renderer stubs glyph widths, so font scale would
 * have no observable effect (see `ComposeUiHarnessSelfTest`).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RNodeWizardScreenFontScaleTest : RNodeWizardScreenReachabilityFixture() {
    @Test
    fun largeFont_keepsWizardActionsOnScreen() {
        composeRule.setContent {
            MaterialTheme {
                withWindowHeightDp(800) {
                    WithFontScale(2f) {
                        RNodeWizardScreen(
                            onNavigateBack = {},
                            onComplete = {},
                            actions = discoveryViewModel(),
                            state = lastRenderedState,
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
        assertWizardActionsReachable("Select RNode Device")
    }
}
