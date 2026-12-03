package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.R
import network.columba.app.data.repository.Announce
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.ui.components.PropagationNodeRow
import network.columba.app.viewmodel.PropagationNodesUiState
import network.columba.app.viewmodel.PropagationNodesViewModel
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B for the add flow of [PropagationNodesScreen] (issue 092): the FAB opens a dialog
 * whose three tabs reach the same two ViewModel entry points by different routes, and only
 * the "By destination hash" tab can confirm — so both halves of that guard are pinned.
 *
 * Covered: the FAB opens the dialog on "Saved relays" and loads only that tab's candidates
 * (announces load lazily); a candidate row tap adds exactly that announce and closes the
 * dialog; a candidate whose hash is already preferred is labelled "Added" and carries no tap
 * action at all, so a tap cannot double-add; the empty saved-relay hint replaces the rows; the
 * announces tab loads once on first open and its row taps add; the confirm button stays
 * disabled while the hash is invalid (length and non-hex), while the typed hash is already
 * preferred, and what it does send is the validator's normalized lowercase hash with the
 * nickname trimmed or null; cancel closes without adding.
 *
 * The dialog lives in its own compose window; every node here is addressed through it, and
 * the ViewModel is the seam with only the reached methods stubbed — no relaxed mocks.
 */
@RunWith(RobolectricTestRunner::class)
// A modern-phone screen so the dialog, both of its text fields and the confirm button are all in
// the window: this class pins what the dialog sends, not whether it fits (layer C does that).
@Config(
    sdk = [34],
    qualifiers = "w411dp-h891dp",
    application = Application::class,
)
class PropagationNodesScreenAddDialogTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun fab_click_opensDialogOnSavedRelaysTabAndLoadsOnlyThatTab() {
        val viewModel = openDialog()

        composeRule.onNodeWithText(resText(R.string.propagation_add_node)).assertIsDisplayed()
        composeRule.onNodeWithText(resText(R.string.propagation_tab_saved_relays)).assertIsDisplayed()
        composeRule.onNodeWithText(GAMMA_CANDIDATE.peerName).assertIsDisplayed()
        composeRule.onNodeWithText(RESERVED_CANDIDATE.peerName).assertIsDisplayed()
        coVerify(exactly = 1) { viewModel.loadSavedRelayCandidates() }
        coVerify(exactly = 0) { viewModel.loadTopCandidates(any()) }
    }

    @Test
    fun savedRelayRowTap_addsThatAnnounceAndClosesTheDialog() {
        val viewModel = openDialog()

        composeRule.onNodeWithTag("prop_node_candidate_$GAMMA_HASH").performClick()

        verify(exactly = 1) { viewModel.addFromAnnounce(GAMMA_CANDIDATE) }
        verify(exactly = 0) { viewModel.addFromAnnounce(RESERVED_CANDIDATE) }
        composeRule.onNodeWithText(resText(R.string.propagation_add_node)).assertDoesNotExist()
    }

    @Test
    fun savedRelay_alreadyPreferred_isLabelledAddedAndCarriesNoTapAction() {
        openDialog()

        val addedRow = composeRule.onNodeWithTag("prop_node_candidate_$ALPHA_HASH")
        addedRow.assert(SemanticsMatcher.keyNotDefined(SemanticsActions.OnClick))
        composeRule.onNodeWithText(resText(R.string.propagation_added)).assertIsDisplayed()
        // the not-yet-preferred row keeps its tap action, so the guard is per row and not
        // a dead list
        composeRule.onNodeWithTag("prop_node_candidate_$GAMMA_HASH").assert(hasClickAction())
    }

    @Test
    fun savedRelaysEmpty_showsTheHintInsteadOfRows() {
        openDialog(savedCandidates = emptyList())

        composeRule.onNodeWithText(resText(R.string.propagation_no_saved_relays)).assertIsDisplayed()
        composeRule.onNodeWithTag("prop_node_candidate_$GAMMA_HASH").assertDoesNotExist()
    }

    @Test
    fun announcesTab_firstOpen_loadsCandidatesOnceAndRendersThem() {
        val viewModel = openDialog()
        composeRule.onNodeWithText(ANNOUNCE_CANDIDATE.peerName).assertDoesNotExist()

        composeRule.onNodeWithText(resText(R.string.propagation_tab_from_announces)).performClick()
        composeRule.waitForIdle()

        coVerify(exactly = 1) { viewModel.loadTopCandidates(any()) }
        composeRule.onNodeWithTag("prop_node_candidate_$ANNOUNCE_HASH").assertIsDisplayed()
        composeRule.onNodeWithText(resText(R.string.propagation_loading)).assertDoesNotExist()
    }

    @Test
    fun announceRowTap_addsThatAnnounceAndClosesTheDialog() {
        val viewModel = openDialog()
        composeRule.onNodeWithText(resText(R.string.propagation_tab_from_announces)).performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("prop_node_candidate_$ANNOUNCE_HASH").performClick()

        verify(exactly = 1) { viewModel.addFromAnnounce(ANNOUNCE_CANDIDATE) }
        verify(exactly = 0) { viewModel.addFromAnnounce(GAMMA_CANDIDATE) }
        composeRule.onNodeWithText(resText(R.string.propagation_add_node)).assertDoesNotExist()
    }

    @Test
    fun byHashTab_hashTooShort_confirmStaysDisabledWithLengthError() {
        val viewModel = openDialog()
        openByHashTab()
        val confirm = composeRule.onNodeWithText(resText(R.string.propagation_add))
        confirm.assertIsNotEnabled()

        composeRule.onNodeWithText(resText(R.string.propagation_destination_hash_hex)).performTextInput(SHORT_HASH_INPUT)

        // the supporting line swaps to the error: the "n/32" counter renders only once the
        // input validates, so claiming it here would pin the opposite of the real branch
        composeRule.onNodeWithText("${SHORT_HASH_INPUT.length}/32").assertDoesNotExist()
        composeRule
            .onNodeWithText(resText(R.string.hash_length_mismatch, 32, SHORT_HASH_INPUT.length))
            .assertIsDisplayed()
        confirm.assertIsNotEnabled()
        verify(exactly = 0) { viewModel.addByHash(any(), any()) }
    }

    @Test
    fun byHashTab_nonHexHash_confirmStaysDisabledWithHexError() {
        openDialog()
        openByHashTab()

        composeRule.onNodeWithText(resText(R.string.propagation_destination_hash_hex)).performTextInput(NON_HEX_INPUT)

        composeRule.onNodeWithText(resText(R.string.hash_not_hex)).assertIsDisplayed()
        composeRule.onNodeWithText(resText(R.string.propagation_add)).assertIsNotEnabled()
    }

    @Test
    fun byHashTab_validMixedCaseHash_addsTheNormalizedHashAndClosesTheDialog() {
        val viewModel = openDialog()
        openByHashTab()
        composeRule.onNodeWithText(resText(R.string.propagation_destination_hash_hex)).performTextInput(MIXED_CASE_INPUT)

        composeRule.onNodeWithText("${MIXED_CASE_INPUT.length}/32").assertIsDisplayed()

        composeRule.onNodeWithText(resText(R.string.propagation_add)).performClick()

        verify(exactly = 1) { viewModel.addByHash(MIXED_CASE_INPUT.lowercase(), null) }
        verify(exactly = 0) { viewModel.addFromAnnounce(any()) }
        composeRule.onNodeWithText(resText(R.string.propagation_add_node)).assertDoesNotExist()
    }

    @Test
    fun byHashTab_nickname_isTrimmedAndPassedThrough() {
        val viewModel = openDialog()
        openByHashTab()
        composeRule.onNodeWithText(resText(R.string.propagation_destination_hash_hex)).performTextInput(MIXED_CASE_INPUT)
        composeRule.onNodeWithText(resText(R.string.propagation_nickname_optional)).performTextInput(NICKNAME_INPUT)

        composeRule.onNodeWithText(resText(R.string.propagation_add)).performClick()

        verify(exactly = 1) { viewModel.addByHash(MIXED_CASE_INPUT.lowercase(), NICKNAME_INPUT.trim()) }
        // the confirm is one-shot: the dialog leaves the composition once the intent is sent
        composeRule.onNodeWithText(resText(R.string.propagation_add_node)).assertDoesNotExist()
    }

    @Test
    fun byHashTab_hashAlreadyPreferred_confirmStaysDisabled() {
        val viewModel = openDialog()
        openByHashTab()

        composeRule.onNodeWithText(resText(R.string.propagation_destination_hash_hex)).performTextReplacement(ALPHA_HASH)

        composeRule.onNodeWithText(resText(R.string.propagation_add)).assertIsNotEnabled()
        verify(exactly = 0) { viewModel.addByHash(any(), any()) }
    }

    @Test
    fun cancel_click_closesDialogWithoutAddingAnything() {
        val viewModel = openDialog()

        composeRule.onNodeWithText(resText(R.string.cancel)).performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText(resText(R.string.propagation_add_node)).assertDoesNotExist()
        verify(exactly = 0) { viewModel.addFromAnnounce(any()) }
        verify(exactly = 0) { viewModel.addByHash(any(), any()) }
    }

    private fun openDialog(
        savedCandidates: List<Announce> = listOf(GAMMA_CANDIDATE, RESERVED_CANDIDATE),
        state: PropagationNodesUiState = POPULATED,
    ): PropagationNodesViewModel {
        val viewModel = mockk<PropagationNodesViewModel>()
        every { viewModel.state } returns MutableStateFlow(state)
        coEvery { viewModel.loadSavedRelayCandidates() } returns savedCandidates
        coEvery { viewModel.loadTopCandidates(any()) } returns listOf(ANNOUNCE_CANDIDATE)
        every { viewModel.addFromAnnounce(any()) } just Runs
        every { viewModel.addByHash(any(), any()) } just Runs
        composeRule.setContent {
            MaterialTheme {
                PropagationNodesScreen(
                    onBackClick = {},
                    viewModel = viewModel,
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(ADD_FAB_TAG).performClick()
        composeRule.waitForIdle()
        return viewModel
    }

    private fun openByHashTab() {
        composeRule.onNodeWithText(resText(R.string.propagation_tab_by_hash)).performClick()
        composeRule.waitForIdle()
    }

    private fun resText(
        id: Int,
        vararg args: Any,
    ): String = ApplicationProvider.getApplicationContext<Application>().getString(id, *args)

    companion object {
        private const val ALPHA_HASH = "a1b2c3d4e5f60718293a4b5c6d7e8f90"
        private const val GAMMA_HASH = "5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a5a"
        private const val ANNOUNCE_HASH = "9e8d7c6b5a4f3e2d1c0b9a8f7e6d5c4b"
        private const val ADD_FAB_TAG = "prop_node_add_fab"
        private const val SHORT_HASH_INPUT = "abc"
        private const val NON_HEX_INPUT = "zzzzzzzzzzzzzzzzzzzzzzzzzzzzzzz1"
        private const val MIXED_CASE_INPUT = "A1B2C3D4E5F60718293A4B5C6D7E8F91"
        private const val NICKNAME_INPUT = "  Cave Gateway  "

        val POPULATED =
            PropagationNodesUiState(
                list =
                    listOf(
                        PropagationNodeRow(
                            destinationHash = ALPHA_HASH,
                            displayName = "Alpha Gateway",
                            networkRestriction = "ANY",
                            isActive = true,
                        ),
                    ),
                activeHash = ALPHA_HASH,
                activeName = "Alpine Gateway",
            )

        val GAMMA_CANDIDATE =
            Announce(
                destinationHash = GAMMA_HASH,
                peerName = "Cyan Repeater",
                publicKey = ByteArray(16) { (it + 1).toByte() },
                appData = null,
                hops = 2,
                lastSeenTimestamp = 1764601200000L,
                nodeType = "propagation",
            )

        /**
         * A saved relay whose hash is already on the preferred list: the "Added" row. Its
         * `peerName` deliberately differs from the row's display name, so the dialog's candidate
         * row and the list row behind it stay separately addressable by text.
         */
        val RESERVED_CANDIDATE =
            Announce(
                destinationHash = ALPHA_HASH,
                peerName = "Alpha Repeater",
                publicKey = ByteArray(16) { (it + 2).toByte() },
                appData = null,
                hops = 1,
                lastSeenTimestamp = 1764601200000L,
                nodeType = "propagation",
            )

        val ANNOUNCE_CANDIDATE =
            Announce(
                destinationHash = ANNOUNCE_HASH,
                peerName = "Delta Ridge",
                publicKey = ByteArray(16) { (it + 3).toByte() },
                appData = null,
                hops = 3,
                lastSeenTimestamp = 1764601200000L,
                nodeType = "propagation",
            )
    }
}
