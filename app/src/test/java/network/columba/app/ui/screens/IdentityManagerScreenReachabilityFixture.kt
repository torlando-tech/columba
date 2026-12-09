package network.columba.app.ui.screens

import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performScrollToIndex
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.data.db.entity.LocalIdentityEntity
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.assertWithinWindow
import network.columba.app.viewmodel.IdentityManagerUiState
import network.columba.app.viewmodel.IdentityManagerViewModel
import org.junit.Rule
import org.junit.rules.RuleChain

/**
 * Shared wiring for the layer-C variants of [IdentityManagerScreen] (issue 076).
 *
 * The screen pins two actions — the top bar's back action and the create-identity floating
 * action button, which is deliberately lifted 88dp above the bottom navigation — and holds the
 * identities in a list with 160dp of bottom content padding so the last card clears the button.
 * Reachability contract: back and the create button sit inside the harness window without
 * scrolling, the first card is legible unscrolled, and the last card is reachable at all and
 * lands inside that window once scrolled to.
 *
 * Rows are addressed by a substring matcher on the display name: an `ElevatedCard(onClick = …)`
 * merges its descendants, so exact-text lookups of the row's own `Text` are not stable. The
 * scroll request goes to the list by index because a row that is not composed cannot be asked
 * to scroll itself.
 *
 * The runners live in `IdentityManagerScreenFontScaleTest` /
 * `IdentityManagerScreenLandscapeTest` — one class per file so CI's filename-based
 * test-shard discovery selects them.
 */
abstract class IdentityManagerScreenReachabilityFixture {
    protected val registerActivityRule = RegisterComponentActivityRule()
    protected val composeRule: ComposeContentTestRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    protected fun pinnedIdentitiesViewModel(): IdentityManagerViewModel {
        val viewModel = mockk<IdentityManagerViewModel>()
        every { viewModel.identities } returns MutableStateFlow(identities)
        every { viewModel.activeIdentity } returns MutableStateFlow(identities.first())
        every { viewModel.uiState } returns MutableStateFlow<IdentityManagerUiState>(IdentityManagerUiState.Idle)
        return viewModel
    }

    protected fun rowNode(label: String) =
        composeRule
            .onAllNodes(hasText(label, substring = true))
            .onFirst()

    protected fun assertActionsReachable() {
        assertWithinWindow(composeRule.onNodeWithContentDescription("Navigate back"))
        assertWithinWindow(composeRule.onNodeWithContentDescription("Create identity"))
        assertWithinWindow(rowNode(FIRST_IDENTITY))

        composeRule.onNode(hasScrollAction()).performScrollToIndex(IDENTITY_COUNT - 1)

        rowNode(LAST_IDENTITY).assertExists()
        assertWithinWindow(rowNode(LAST_IDENTITY))
        // the create button floats above the list, so it must survive the scroll too
        assertWithinWindow(composeRule.onNodeWithContentDescription("Create identity"))
    }

    companion object {
        /** Enough cards that the list genuinely overflows a large-font or landscape window. */
        const val IDENTITY_COUNT = 6

        const val FIRST_IDENTITY = "Identity 1"

        const val LAST_IDENTITY = "Identity 6"

        val identities: List<LocalIdentityEntity> =
            (1..IDENTITY_COUNT).map { index ->
                LocalIdentityEntity(
                    identityHash = "%02x".format(index) + "0123456789abcdef0123456789abcdef".drop(2),
                    displayName = "Identity $index",
                    destinationHash = "%02x".format(index) + "f1e2d3c4b5a697887695a4b3c2d1e0",
                    filePath = "/data/user/0/network.columba.app/files/identities/id$index.identity",
                    createdTimestamp = 1735689600000L,
                    lastUsedTimestamp = if (index == 1) 1764601200000L else 0L,
                    isActive = index == 1,
                )
            }
    }
}
