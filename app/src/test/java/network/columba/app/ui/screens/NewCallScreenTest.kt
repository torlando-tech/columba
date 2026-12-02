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
import androidx.test.core.app.ApplicationProvider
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
 * Every test wires all three callbacks into one ordered event log and asserts the *exact* sequence
 * the taps produced, so a screen that fires nothing, fires an extra time, or fires an unrelated
 * callback fails as hard as one that passes the wrong argument. The screen's whole contract is:
 *  - the top-bar back action → one `onBackClick`,
 *  - the two mode buttons → `onModeSelected` with the [NewCallInputMode] that is their only
 *    difference, in tap order; the paired tests hold the two arguments against each other,
 *  - each recent chip → `onRecentSelected` with the exact [NewCallRecentDestination] row tapped,
 *  - the `recentDestinations.isNotEmpty()` guard: with an empty list the "Recent" header and every
 *    chip are absent while both mode buttons stay clickable.
 *
 * The ViewModel seam is a strict `mockk` stubbed only on `recentDestinations`, the one property the
 * screen reads; every assertion is on values the screen produced, never on a mock verification.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class NewCallScreenTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    /** One callback the screen fired, with the argument it passed. */
    private sealed interface Callback {
        data object Back : Callback

        data class ModeSelected(
            val mode: NewCallInputMode,
        ) : Callback

        data class RecentSelected(
            val destination: NewCallRecentDestination,
        ) : Callback
    }

    @Test
    fun backArrow_firesOnBackClickOnceAndNothingElse() {
        val calls = renderAndRecord(listOf(incomingPeer, outgoingPeer))

        composeRule.onNodeWithContentDescription(resText(R.string.back)).performClick()

        assertCalls(listOf(Callback.Back), calls)
    }

    @Test
    fun identityHashButton_selectsIdentityHashModeAndNothingElse() {
        val calls = renderAndRecord(listOf(incomingPeer, outgoingPeer))

        composeRule.onNodeWithText(resText(R.string.new_call_find_by_identity_hash)).performClick()

        assertCalls(listOf(Callback.ModeSelected(NewCallInputMode.IDENTITY_HASH)), calls)
    }

    @Test
    fun lxstDestinationButton_selectsLxstDestinationHashModeAndNothingElse() {
        val calls = renderAndRecord(listOf(incomingPeer, outgoingPeer))

        composeRule.onNodeWithText(resText(R.string.new_call_find_by_lxst_destination_hash)).performClick()

        assertCalls(listOf(Callback.ModeSelected(NewCallInputMode.LXST_DESTINATION_HASH)), calls)
    }

    @Test
    fun secondRecentChip_selectsExactlyThatDestinationAndNothingElse() {
        val calls = renderAndRecord(listOf(incomingPeer, outgoingPeer))

        composeRule.onNodeWithText(outgoingPeer.label).performClick()

        assertCalls(listOf(Callback.RecentSelected(outgoingPeer)), calls)
    }

    @Test
    fun firstRecentChip_selectsTheFirstRowNotTheSecond() {
        val calls = renderAndRecord(listOf(incomingPeer, outgoingPeer))

        composeRule.onNodeWithText(incomingPeer.label).performClick()

        assertCalls(listOf(Callback.RecentSelected(incomingPeer)), calls)
    }

    @Test
    fun tappingBothModeButtons_selectsBothModesInTapOrder() {
        val calls = renderAndRecord(listOf(incomingPeer, outgoingPeer))

        composeRule.onNodeWithText(resText(R.string.new_call_find_by_identity_hash)).performClick()
        composeRule.onNodeWithText(resText(R.string.new_call_find_by_lxst_destination_hash)).performClick()

        assertCalls(
            listOf(
                Callback.ModeSelected(NewCallInputMode.IDENTITY_HASH),
                Callback.ModeSelected(NewCallInputMode.LXST_DESTINATION_HASH),
            ),
            calls,
        )
    }

    @Test
    fun emptyRecentList_hidesSectionAndKeepsBothModeButtonsUsable() {
        val calls = renderAndRecord(emptyList())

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

        assertCalls(
            listOf(
                Callback.ModeSelected(NewCallInputMode.IDENTITY_HASH),
                Callback.ModeSelected(NewCallInputMode.LXST_DESTINATION_HASH),
            ),
            calls,
        )
    }

    @Test
    fun recentWithIconTriple_rendersOneProfileIconAndTheColorlessRowNone() {
        renderAndRecord(listOf(incomingPeer, outgoingPeer))

        // Only a row carrying icon name + both colors reaches ProfileIcon's MDI branch, which
        // labels itself "Profile icon"; the other row falls back to an identicon, which is
        // pixel-only and publishes no semantics (see
        // `.scratch/ui-extraction-harness/findings/identicon-fallback-is-pixel-only.md`).
        composeRule
            .onAllNodesWithContentDescription(PROFILE_ICON_DESCRIPTION)
            .assertCountEquals(1)
    }

    /** Renders the real screen with all three callbacks wired to one ordered log — no silent no-ops. */
    private fun renderAndRecord(recents: List<NewCallRecentDestination>): MutableList<Callback> {
        val calls = mutableListOf<Callback>()
        val viewModel =
            mockk<NewCallPickerViewModel>().apply {
                every { this@apply.recentDestinations } returns MutableStateFlow(recents)
            }
        composeRule.setContent {
            MaterialTheme {
                NewCallScreen(
                    onBackClick = { calls += Callback.Back },
                    onModeSelected = { calls += Callback.ModeSelected(it) },
                    onRecentSelected = { calls += Callback.RecentSelected(it) },
                    viewModel = viewModel,
                )
            }
        }
        composeRule.waitForIdle()
        return calls
    }

    /** Exact sequence, so a missing, duplicated or unrelated callback fails the test. */
    private fun assertCalls(
        expected: List<Callback>,
        calls: List<Callback>,
    ) {
        assertTrue(
            "expected the callbacks $expected, got $calls",
            calls == expected,
        )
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
