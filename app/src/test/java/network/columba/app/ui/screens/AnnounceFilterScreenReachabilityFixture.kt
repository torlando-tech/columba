package network.columba.app.ui.screens

import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.assertWithinWindow
import network.columba.app.viewmodel.SettingsState
import network.columba.app.viewmodel.SettingsViewModel
import org.junit.Rule
import org.junit.rules.RuleChain

/**
 * Shared wiring for the layer-C variants of [AnnounceFilterScreen] (issue 046).
 *
 * The screen is one `verticalScroll` column, so all rows exist in the tree and
 * the last content row (the custom-types note) can be brought to view with
 * `performScrollTo` (no lazy reuse to fight). Reachability contract: the pinned
 * navigation action and the first persisted switch sit inside the harness
 * window without scrolling, and the last row becomes window-intersecting after
 * one scroll.
 *
 * The runners live in `AnnounceFilterScreenFontScaleTest` /
 * `AnnounceFilterScreenLandscapeTest` — one class per file so CI's
 * filename-based test-shard discovery selects them.
 */
abstract class AnnounceFilterScreenReachabilityFixture {
    protected val registerActivityRule = RegisterComponentActivityRule()
    protected val composeRule: ComposeContentTestRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    protected fun pinnedStateViewModel(): SettingsViewModel {
        val viewModel = mockk<SettingsViewModel>()
        every { viewModel.state } returns MutableStateFlow(SettingsState())
        return viewModel
    }

    /**
     * Navigation action and the first persisted switch must be inside the
     * harness window without scrolling; the last content row (custom-types
     * note) must become window-intersecting after `performScrollTo`.
     */
    protected fun assertRowsReachable() {
        assertWithinWindow(composeRule.onNodeWithContentDescription("Navigate up"))
        assertWithinWindow(composeRule.onNodeWithTag("announce_filter_master_toggle"))
        val lastRow = composeRule.onNodeWithText("Kept when sharing turns off; dormant until on.")
        lastRow.performScrollTo()
        assertWithinWindow(lastRow)
    }
}
