package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.test.core.app.ApplicationProvider
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.unmockkAll
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.R
import network.columba.app.data.repository.Announce
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.viewmodel.NewCallInputMode
import network.columba.app.viewmodel.NewCallInvalidReason
import network.columba.app.viewmodel.NewCallLookupState
import network.columba.app.viewmodel.NewCallViewModel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B for [NewCallHashEntryScreen]
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1).
 *
 * Three things are worth pinning here because a `:ui` extraction could silently
 * break each of them:
 *
 *  - the submit guards — the action is dead while the field is blank and while a
 *    lookup is in flight, and it hands the view model the *typed* text plus the
 *    mode that decided its own label;
 *  - the recreation contract in the `LaunchedEffect`: a saved non-blank hash is
 *    submitted once on first composition, never when a search is already running
 *    (resubmitting would cancel the surviving network search), and never for
 *    whitespace;
 *  - which callback each card surface reaches — the found card's body opens node
 *    details, its button starts the call, and the not-found card's button asks the
 *    view model for a network path request rather than calling out to the UI.
 *
 * The view model is mocked strictly: only `state`, `submit` and `searchNetwork`
 * are stubbed, so an unexpected view-model call fails the test instead of being
 * swallowed.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class NewCallHashEntryScreenTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private val lookupState = MutableStateFlow<NewCallLookupState>(NewCallLookupState.Idle)
    private val viewModel = mockk<NewCallViewModel>()
    private var backClicks = 0
    private val nodeDetails = mutableListOf<String>()
    private val startCalls = mutableListOf<String>()

    @Before
    fun stubViewModel() {
        every { viewModel.state } returns lookupState
        every { viewModel.submit(any(), any()) } just Runs
        every { viewModel.searchNetwork(any()) } just Runs
    }

    @After
    fun releaseMocks() {
        unmockkAll()
    }

    @Test
    fun backButtonCallsOnlyTheBackCallback() {
        render(NewCallLookupState.Idle)
        composeRule.onNodeWithContentDescription(resText(R.string.back)).performClick()
        assertEquals(1, backClicks)
        assertEquals(emptyList<String>(), nodeDetails)
        assertEquals(emptyList<String>(), startCalls)
    }

    @Test
    fun identityHashModeLabelsTheFieldAndTheSubmitActionForDerivation() {
        render(NewCallLookupState.Idle, mode = NewCallInputMode.IDENTITY_HASH)
        composeRule.onNodeWithText(resText(R.string.new_call_identity_hash_placeholder)).assertIsDisplayed()
        composeRule.onNodeWithText(resText(R.string.new_call_derive_and_lookup)).assertIsDisplayed()
        composeRule.onNodeWithText(resText(R.string.new_call_lookup_destination)).assertDoesNotExist()
    }

    @Test
    fun destinationHashModeLabelsTheFieldAndTheSubmitActionForDirectLookup() {
        render(NewCallLookupState.Idle, mode = NewCallInputMode.LXST_DESTINATION_HASH)
        composeRule.onNodeWithText(resText(R.string.new_call_lxst_destination_hash_placeholder)).assertIsDisplayed()
        composeRule.onNodeWithText(resText(R.string.new_call_lookup_destination)).assertIsDisplayed()
        composeRule.onNodeWithText(resText(R.string.new_call_derive_and_lookup)).assertDoesNotExist()
    }

    @Test
    fun submitActionIsDisabledWhileTheFieldIsEmpty() {
        render(NewCallLookupState.Idle)
        composeRule.onNodeWithText(resText(R.string.new_call_derive_and_lookup)).assertIsNotEnabled()
        composeRule.onNodeWithText(resText(R.string.new_call_derive_and_lookup)).performClick()
        verify(exactly = 0) { viewModel.submit(any(), any()) }
    }

    @Test
    fun submitActionSendsTheTypedHashAndTheSelectedMode() {
        render(NewCallLookupState.Idle, mode = NewCallInputMode.LXST_DESTINATION_HASH)
        composeRule.onNode(hasSetTextAction()).performTextInput(TYPED_HASH)
        composeRule.onNodeWithText(resText(R.string.new_call_lookup_destination)).performClick()
        verify(exactly = 1) { viewModel.submit(TYPED_HASH, NewCallInputMode.LXST_DESTINATION_HASH) }
        composeRule.onNode(hasSetTextAction()).assertTextContains(TYPED_HASH)
    }

    @Test
    fun savedNonBlankHashIsSubmittedOnceOnFirstComposition() {
        render(NewCallLookupState.Idle, initialHash = TYPED_HASH)
        verify(exactly = 1) { viewModel.submit(TYPED_HASH, NewCallInputMode.IDENTITY_HASH) }
        composeRule.onNode(hasSetTextAction()).assertTextContains(TYPED_HASH)
    }

    @Test
    fun savedHashIsNotResubmittedWhileALookupIsAlreadyRunning() {
        render(NewCallLookupState.Searching, initialHash = TYPED_HASH)
        verify(exactly = 0) { viewModel.submit(any(), any()) }
        composeRule.onNodeWithText(resText(R.string.new_call_searching_local_db)).assertIsDisplayed()
    }

    @Test
    fun whitespaceOnlySavedHashNeverSubmitsOnItsOwn() {
        render(NewCallLookupState.Idle, initialHash = "   ")
        verify(exactly = 0) { viewModel.submit(any(), any()) }
        composeRule.onNodeWithText(resText(R.string.new_call_derive_and_lookup)).assertIsNotEnabled()
    }

    @Test
    fun searchingStateShowsTheLocalLookupRowAndDisablesSubmit() {
        render(NewCallLookupState.Searching, initialHash = TYPED_HASH)
        composeRule.onNodeWithText(resText(R.string.new_call_searching_local_db)).assertIsDisplayed()
        composeRule.onNodeWithText(resText(R.string.new_call_derive_and_lookup)).assertIsNotEnabled()
    }

    @Test
    fun resolvedWithAnnounceShowsTheFoundCardAndWithholdsSearchNetwork() {
        render(NewCallLookupState.Resolved(TELEPHONY_HASH, ANNOUNCE))
        composeRule.onNodeWithText(ANNOUNCE.peerName).assertIsDisplayed()
        composeRule.onNodeWithText(TELEPHONY_HASH).assertIsDisplayed()
        composeRule.onNodeWithText(resText(R.string.new_call_announce_found_hint)).assertIsDisplayed()
        composeRule.onNodeWithText(resText(R.string.new_call_start_call)).assertIsDisplayed()
        composeRule.onNodeWithText(resText(R.string.new_call_search_network)).assertDoesNotExist()
    }

    @Test
    fun startCallButtonCallsOnlyTheStartCallbackWithTheResolvedHash() {
        render(NewCallLookupState.Resolved(TELEPHONY_HASH, ANNOUNCE))
        composeRule.onNodeWithText(resText(R.string.new_call_start_call)).performClick()
        assertEquals(listOf(TELEPHONY_HASH), startCalls)
        assertEquals(emptyList<String>(), nodeDetails)
    }

    @Test
    fun tappingTheFoundCardOpensNodeDetailsWithoutStartingACall() {
        render(NewCallLookupState.Resolved(TELEPHONY_HASH, ANNOUNCE))
        composeRule.onNodeWithText(ANNOUNCE.peerName).performClick()
        assertEquals(listOf(TELEPHONY_HASH), nodeDetails)
        assertEquals(emptyList<String>(), startCalls)
    }

    @Test
    fun resolvedWithoutAnnounceShowsTheNotFoundCardForTheResolvedHash() {
        render(NewCallLookupState.Resolved(TELEPHONY_HASH, null))
        composeRule.onNodeWithText(resText(R.string.new_call_announce_not_found)).assertIsDisplayed()
        composeRule.onNodeWithText(resText(R.string.new_call_search_network_explainer)).assertIsDisplayed()
        composeRule.onNodeWithText(TELEPHONY_HASH).assertIsDisplayed()
        composeRule.onNodeWithText(resText(R.string.new_call_start_call)).assertDoesNotExist()
    }

    @Test
    fun searchNetworkButtonAsksForAPathRequestForTheResolvedHash() {
        render(NewCallLookupState.Resolved(TELEPHONY_HASH, null))
        composeRule.onNodeWithText(resText(R.string.new_call_search_network)).performClick()
        verify(exactly = 1) { viewModel.searchNetwork(TELEPHONY_HASH) }
        composeRule.onNodeWithText(resText(R.string.new_call_announce_not_found)).assertIsDisplayed()
    }

    @Test
    fun requestInFlightDisablesAndRelabelsTheSearchAction() {
        render(NewCallLookupState.RequestingNetwork(TELEPHONY_HASH))
        composeRule.onNodeWithText(resText(R.string.new_call_searching_network)).assertIsDisplayed().assertIsNotEnabled()
        composeRule.onNodeWithText(resText(R.string.new_call_searching_network)).performClick()
        verify(exactly = 0) { viewModel.searchNetwork(any()) }
    }

    @Test
    fun failedPathRequestShowsTheTransportMessageAndStaysRetryable() {
        render(NewCallLookupState.NetworkRequestFailed(TELEPHONY_HASH, TRANSPORT_MESSAGE))
        // The card action sits below the host viewport once the error line is
        // added, and an off-viewport press is a silent no-op here.
        scrollToEndOfColumn()
        composeRule.onNodeWithText(TRANSPORT_MESSAGE).assertIsDisplayed()
        composeRule.onNodeWithText(resText(R.string.new_call_search_network)).performClick()
        verify(exactly = 1) { viewModel.searchNetwork(TELEPHONY_HASH) }
    }

    @Test
    fun failedPathRequestWithoutAMessageFallsBackToTheLocalizedText() {
        render(NewCallLookupState.NetworkRequestFailed(TELEPHONY_HASH, null))
        scrollToEndOfColumn()
        composeRule.onNodeWithText(resText(R.string.new_call_network_request_failed)).assertIsDisplayed()
        composeRule.onNodeWithText(resText(R.string.new_call_search_network)).assertIsDisplayed()
    }

    @Test
    fun invalidIdentityHashExplainsWhatWasExpectedAndNotTheOtherReason() {
        render(NewCallLookupState.InvalidInput(NewCallInvalidReason.INVALID_IDENTITY_HASH))
        composeRule.onNodeWithText(resText(R.string.new_call_invalid_identity_hash)).assertIsDisplayed()
        composeRule.onNodeWithText(resText(R.string.new_call_invalid_destination_hash)).assertDoesNotExist()
    }

    @Test
    fun invalidDestinationHashExplainsWhatWasExpectedForItsOwnMode() {
        render(NewCallLookupState.InvalidInput(NewCallInvalidReason.INVALID_DESTINATION_HASH))
        composeRule.onNodeWithText(resText(R.string.new_call_invalid_destination_hash)).assertIsDisplayed()
        composeRule.onNodeWithText(resText(R.string.new_call_invalid_identity_hash)).assertDoesNotExist()
    }

    private fun render(
        state: NewCallLookupState,
        mode: NewCallInputMode = NewCallInputMode.IDENTITY_HASH,
        initialHash: String? = null,
    ) {
        lookupState.value = state
        composeRule.setContent {
            MaterialTheme {
                NewCallHashEntryScreen(
                    mode = mode,
                    initialHash = initialHash,
                    onBackClick = { backClicks += 1 },
                    onViewNodeDetails = { nodeDetails += it },
                    onStartCall = { startCalls += it },
                    viewModel = viewModel,
                )
            }
        }
    }

    /** Brings the bottom of the scrolling column into the host viewport. */
    private fun scrollToEndOfColumn() {
        repeat(2) {
            composeRule.onNode(hasScrollAction()).performTouchInput { swipeUp() }
            composeRule.waitForIdle()
        }
    }

    private fun resText(id: Int): String = ApplicationProvider.getApplicationContext<Application>().getString(id)

    private companion object {
        const val TYPED_HASH = "a1b2c3d4e5f60718293a4b5c6d7e8f90"
        const val TELEPHONY_HASH = "00aded1f2e3d4c5b6a79887766554433"
        const val TRANSPORT_MESSAGE = "Path request failed: no route to destination"

        val ANNOUNCE =
            Announce(
                destinationHash = TELEPHONY_HASH,
                peerName = "Relay Alpha",
                publicKey = ByteArray(16),
                appData = null,
                hops = 2,
                lastSeenTimestamp = 1_700_000_000_000L,
                nodeType = "node",
                aspect = "lxst.telephony",
            )
    }
}
