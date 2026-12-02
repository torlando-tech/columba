package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertDoesNotExist
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.R
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.viewmodel.NewCallInputMode
import network.columba.app.viewmodel.NewCallPickerViewModel
import network.columba.app.viewmodel.NewCallRecentDestination
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B for [NewCallScreen] (`.scratch/ui-extraction-harness/plan-harness.md` §1,
 * issue 088): state in → UI out over the real screen.
 *
 * The screen has exactly three user-triggered callbacks and one guarded section:
 *  - `onBackClick` behind the top-bar back action,
 *  - `onModeSelected` behind the two mode buttons, whose *argument* is the whole
 *    contract — the buttons differ only by which [NewCallInputMode] they pass, so each
 *    test pins the exact value and the paired test proves they are not swapped,
 *  - `onRecentSelected` behind each recent chip, pinning the exact
 *    [NewCallRecentDestination] row that was tapped rather than "a chip fired",
 *  - the `recentDestinations.isNotEmpty()` guard: with an empty list the "Recent"
 *    header and every chip are absent while both mode buttons stay clickable.
 *
 * The ViewModel seam is a strict `mockk` stubbed only on `recentDestinations`, the one
 * property the screen reads; every assertion is on values the screen produced, never on
 * a mock verification.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class NewCallScreenTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun backArrow_invokesOnBackClickOnceAndSelectsNothing() {
        var backClicks = 0
        var modeSelections = 0
        render(
            recents = listOf(incomingPeer, outgoingPeer),
            onBackClick = { backClicks++ },
            onModeSelected = { modeSelections++ },
        )

        composeRule.onNodeWithContentDescription(resText(R.string.back)).performClick()

        assertTrue("back action fired $backClicks onBackClick callbacks, expected exactly 1", backClicks == 1)
        assertTrue(
            "back action must not select an input mode (modeSelections=$modeSelections)",
            modeSelections == 0,
        )
    }

    @Test
    fun identityHashButton_selectsIdentityHashMode() {
        var selectedMode: NewCallInputMode? = null
        var recentSelections = 0
        render(
            recents = listOf(incomingPeer, outgoingPeer),
            onModeSelected = { selectedMode = it },
            onRecentSelected = { recentSelections++ },
        )

        composeRule.onNodeWithText(resText(R.string.new_call_find_by_identity_hash)).performClick()

        assertTrue(
            "identity button passed $selectedMode to onModeSelected, expected IDENTITY_HASH",
            selectedMode == NewCallInputMode.IDENTITY_HASH,
        )
        assertTrue(
            "tapping a mode button must not select a recent destination (recentSelections=$recentSelections)",
            recentSelections == 0,
        )
    }

    @Test
    fun lxstDestinationButton_selectsLxstDestinationHashMode() {
        var selectedMode: NewCallInputMode? = null
        var recentSelections = 0
        render(
            recents = listOf(incomingPeer, outgoingPeer),
            onModeSelected = { selectedMode = it },
            onRecentSelected = { recentSelections++ },
        )

        composeRule.onNodeWithText(resText(R.string.new_call_find_by_lxst_destination_hash)).performClick()

        assertTrue(
            "LXST button passed $selectedMode to onModeSelected, expected LXST_DESTINATION_HASH",
            selectedMode == NewCallInputMode.LXST_DESTINATION_HASH,
        )
        assertTrue(
            "tapping a mode button must not select a recent destination (recentSelections=$recentSelections)",
            recentSelections == 0,
        )
    }

    @Test
    fun secondRecentChip_selectsExactlyThatDestination() {
        var selected: NewCallRecentDestination? = null
        var modeSelections = 0
        render(
            recents = listOf(incomingPeer, outgoingPeer),
            onModeSelected = { modeSelections++ },
            onRecentSelected = { selected = it },
        )

        composeRule.onNodeWithText(outgoingPeer.label).performClick()

        assertTrue(
            "tapping the second chip passed $selected to onRecentSelected, expected the exact row $outgoingPeer",
            selected == outgoingPeer,
        )
        assertTrue(
            "tapping a recent chip must not select an input mode (modeSelections=$modeSelections)",
            modeSelections == 0,
        )
    }

    @Test
    fun firstRecentChip_selectsTheFirstRowNotTheSecond() {
        val selected = mutableListOf<NewCallRecentDestination>()
        render(recents = listOf(incomingPeer, outgoingPeer), onRecentSelected = { selected += it })

        composeRule.onNodeWithText(incomingPeer.label).performClick()

        assertTrue(
            "tapping the first chip produced $selected, expected exactly [$incomingPeer]",
            selected == listOf(incomingPeer),
        )
    }

    @Test
    fun emptyRecentList_hidesSectionAndKeepsBothModeButtonsUsable() {
        val selectedModes = mutableListOf<NewCallInputMode>()
        render(recents = emptyList(), onModeSelected = { selectedModes += it })

        composeRule.onNodeWithText(resText(R.string.new_call_recent)).assertDoesNotExist()
        composeRule.onNodeWithText(incomingPeer.label).assertDoesNotExist()
        composeRule
            .onNodeWithText(resText(R.string.new_call_find_by_identity_hash))
            .assertIsDisplayed()
            .performClick()
        composeRule
            .onNodeWithText(resText(R.string.new_call_find_by_lxst_destination_hash))
            .assertIsDisplayed()
            .performClick()

        assertTrue(
            "empty-recents state must still route both mode buttons, got $selectedModes",
            selectedModes == listOf(NewCallInputMode.IDENTITY_HASH, NewCallInputMode.LXST_DESTINATION_HASH),
        )
    }

    @Test
    fun recentWithIconTriple_rendersOneProfileIconAndTheColorlessRowNone() {
        render(recents = listOf(incomingPeer, outgoingPeer))

        // Only a row carrying icon name + both colors reaches ProfileIcon's MDI branch,
        // which labels itself "Profile icon"; the other row falls back to an identicon,
        // which is pixel-only and publishes no semantics (see
        // `.scratch/ui-extraction-harness/findings/identicon-fallback-is-pixel-only.md`).
        composeRule
            .onAllNodesWithContentDescription(PROFILE_ICON_DESCRIPTION)
            .assertCountEquals(1)
    }

    private fun render(
        recents: List<NewCallRecentDestination>,
        onBackClick: () -> Unit = {},
        onModeSelected: (NewCallInputMode) -> Unit = {},
        onRecentSelected: (NewCallRecentDestination) -> Unit = {},
    ) {
        val viewModel =
            mockk<NewCallPickerViewModel>().apply {
                every { this@apply.recentDestinations } returns MutableStateFlow(recents)
            }
        composeRule.setContent {
            MaterialTheme {
                NewCallScreen(
                    onBackClick = onBackClick,
                    onModeSelected = onModeSelected,
                    onRecentSelected = onRecentSelected,
                    viewModel = viewModel,
                )
            }
        }
        composeRule.waitForIdle()
    }

    private fun resText(id: Int): String = ApplicationProvider.getApplicationContext<Application>().getString(id)

    private companion object {
        const val PROFILE_ICON_DESCRIPTION = "Profile icon"

        /** A history row carrying the fused announce icon triple. */
        val incomingPeer =
            NewCallRecentDestination(
                hash = "a1b2c3d4e5f60718293a4b5c6d7e8f90",
                mode = NewCallInputMode.IDENTITY_HASH,
                label = "RNS-GoldenRepeater",
                iconName = "account",
                iconForegroundColor = "FFFFFF",
                iconBackgroundColor = "1E88E5",
            )

        /** A history row without any icon colors: ProfileIcon falls back to an identicon. */
        val outgoingPeer =
            NewCallRecentDestination(
                hash = "0f1e2d3c4b5a69788796a5b4c3d2e1f0",
                mode = NewCallInputMode.LXST_DESTINATION_HASH,
                label = "GoldenBbsNode",
            )
    }
}
