package network.columba.app.ui.screens.flasher.steps

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.unit.dp
import network.columba.app.test.WithFontScale
import network.columba.app.test.withWindowHeightDp
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C, font-scale variant for [FlashCompleteStep] (issue 111): the failure branch stacks a
 * headline, a details card, a recovery-tips card and two actions inside a `verticalScroll`, and
 * 2x font inflates every one of them — the size at which "Done" is most likely to end up below
 * anything the user can reach. `@GraphicsMode(NATIVE)` gives real text measurement; the legacy
 * renderer stubs glyph widths, so font scale would have no observable effect.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FlashCompleteStepFontScaleTest : FlashCompleteStepReachabilityFixture() {
    /** Sized from the probe run of this class, plus 8dp of slack; see the fixture's `maxTailBelowActionsDp`. */
    override val maxTailBelowActionsDp = 0.dp

    @Test
    fun largeFont_keepsFailureActionsReachable() {
        composeRule.setContent {
            MaterialTheme {
                withWindowHeightDp(800) {
                    WithFontScale(2f) {
                        FailureStep()
                    }
                }
            }
        }
        composeRule.waitForIdle()
        assertActionsReachable()
    }
}
