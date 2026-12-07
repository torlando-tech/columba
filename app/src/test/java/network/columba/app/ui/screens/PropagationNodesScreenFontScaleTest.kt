package network.columba.app.ui.screens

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
 * Layer C, font-scale variant for [PropagationNodesScreen] (issue 092): at 2x font the pinned
 * chrome (back action, add FAB, active-relay card) must stay inside the harness window and the
 * fifth node's Remove must still scroll into it. Nothing else in the harness renders this
 * screen under an enlarged font, so a row that grows with the type size — or a body column that
 * loses its `weight(1f)` and stops scrolling — would ship with the lower nodes' actions stranded
 * below the fold unnoticed. `@GraphicsMode(NATIVE)` gives real text measurement; the legacy
 * renderer stubs glyph widths, so font scale would have no observable effect.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PropagationNodesScreenFontScaleTest : PropagationNodesScreenReachabilityFixture() {
    /** Measured in this window by the tail-bound probe: 4.0dp under the last node's Remove action,
     *  plus the 88dp FAB-clearance spacer that now terminates the list, plus 8dp of slack. */
    override val maxTailBelowLastActionDp = 4.dp + 88.dp + 8.dp

    @Test
    fun largeFont_keepsPropagationNodesScreenReachable() {
        val viewModel = pinnedNodesViewModel()
        composeRule.setContent {
            MaterialTheme {
                withWindowHeightDp(800) {
                    WithFontScale(2f) {
                        PropagationNodesScreen(
                            onBackClick = {},
                            viewModel = viewModel,
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
        assertScreenReachable()
    }
}
