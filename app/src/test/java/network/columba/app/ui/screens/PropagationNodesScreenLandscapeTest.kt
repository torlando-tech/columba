package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.unit.dp
import network.columba.app.test.withWindowHeightDp
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer C, short-landscape variant for [PropagationNodesScreen] (issue 092): a phone turned
 * sideways leaves ~320dp for the top bar, the active-relay card and the priority list together,
 * so a card that keeps its full height there leaves the list — and every action below the first
 * node — unreachable with no scroll that helps. Device shape is pinned via the `@Config`
 * qualifier per the harness helper's Robolectric caveat; the frame the assertions measure
 * against is the same size, established by the helper.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    qualifiers = "w640dp-h320dp-xhdpi",
)
class PropagationNodesScreenLandscapeTest : PropagationNodesScreenReachabilityFixture() {
    /** Measured in this window by the tail-bound probe: 8.0dp under the last node's Remove action,
     *  plus the 88dp FAB-clearance spacer that now terminates the list, plus 8dp of slack. */
    override val maxTailBelowLastActionDp = 8.dp + 88.dp + 8.dp

    @Test
    fun shortLandscape_keepsPropagationNodesScreenReachable() {
        val viewModel = pinnedNodesViewModel()
        composeRule.setContent {
            MaterialTheme {
                withWindowHeightDp(320) {
                    PropagationNodesScreen(
                        onBackClick = {},
                        viewModel = viewModel,
                    )
                }
            }
        }
        composeRule.waitForIdle()
        assertScreenReachable()
    }
}
