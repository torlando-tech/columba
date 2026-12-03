package network.columba.app.ui.screens

import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToNode
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import network.columba.app.nomadnet.NomadNetSavedSite
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.assertWithinWindow
import network.columba.app.viewmodel.NomadNetSitesViewModel
import org.junit.Rule
import org.junit.rules.RuleChain

/**
 * Shared layer-C rig for [NomadNetHomeScreen] (issue 090): the tab home over a strict-mocked
 * [NomadNetSitesViewModel] in the shape where the fold bites — a Continue row plus two saved
 * pages, none of which announces a name (so every row is hash-named and identifiable).
 *
 * The reachability contract, pinned identically at 2x font and in the short landscape window:
 *  - the address field's `Go` button — the screen's primary action — sits inside the window
 *    without any scrolling, because a user who cannot submit an address cannot use the tab;
 *  - the `Continue` row, the item directly under the header, is likewise visible;
 *  - the last content row (the second saved page) may start below the fold but must come
 *    inside the window once scrolled to, otherwise its open/menu actions are unreachable.
 *
 * Named without a `Test` suffix on purpose (plan §0.11): CI derives shard membership from the
 * `*Test.kt` filename pattern, so a shared rig living in such a file would never run there.
 */
abstract class NomadNetHomeScreenReachabilityFixture {
    protected val registerActivityRule = RegisterComponentActivityRule()
    protected val composeRule: ComposeContentTestRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    /** Strict mock: the two reads the home makes, nothing relaxed. */
    protected fun stubViewModel(): NomadNetSitesViewModel {
        val viewModel = mockk<NomadNetSitesViewModel>()
        every { viewModel.savedSites } returns MutableStateFlow(listOf(SITE_THREAD, SITE_HOME))
        every { viewModel.nodeSummary(any()) } returns flowOf(null)
        return viewModel
    }

    protected fun assertReachability() {
        assertWithinWindow(composeRule.onNodeWithContentDescription("Go"))
        assertWithinWindow(composeRule.onNodeWithText(SHORT_CONTINUE))

        composeRule.onNode(hasScrollAction()).performScrollToNode(hasText(SHORT_HOME))
        assertWithinWindow(composeRule.onNodeWithText(SHORT_HOME))
    }

    companion object {
        const val NODE_CONTINUE = "a1b2c3d4e5f60718293a4b5c6d7e8f90"
        const val NODE_THREAD = "0fedcab9876543210fedcab987654321"
        const val NODE_HOME = "9e8d7c6b5a4938271605f4e3d2c1b0af"

        /** `NodeRow`'s fallback headline: first 8 characters of the hash. */
        const val SHORT_CONTINUE = "a1b2c3d4"
        const val SHORT_HOME = "9e8d7c6b"

        val SITE_THREAD =
            NomadNetSavedSite(
                nodeHash = NODE_THREAD,
                persistPath = "/page/forum/thread.mu",
                label = "Thread One",
                savedAt = 1_700_000_000_000,
            )
        val SITE_HOME =
            NomadNetSavedSite(
                nodeHash = NODE_HOME,
                persistPath = "/page/index.mu",
                label = "Home Page",
                savedAt = 1_700_000_001_000,
                requestData = "{\"q\":\"columba\"}",
            )
    }
}
