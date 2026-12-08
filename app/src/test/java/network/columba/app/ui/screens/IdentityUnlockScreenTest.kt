package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.mockk.every
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.R
import network.columba.app.test.IdentityUnlockTestFixtures
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.viewmodel.IdentityUnlockUiState
import network.columba.app.viewmodel.UiMessage
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B for [IdentityUnlockScreen]: which callbacks the screen issues, and which paths it
 * deliberately does not take. The pre-existing test here pinned only that the hash-mismatch dialog
 * is fail-closed and offers no replacement; every other command the screen can issue — dismissing
 * an error, cancelling a mismatch, running a start-fresh reset, staying put when the ViewModel
 * reports a fresh identity instead of a restored one — was unobserved.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class IdentityUnlockScreenTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun hashMismatchIsFailClosedAndDoesNotOfferReplacement() {
        val viewModel =
            IdentityUnlockTestFixtures.viewModel(
                state = IdentityUnlockTestFixtures.hashMismatch(),
            )

        composeRule.setContent {
            IdentityUnlockScreen(
                onResolved = {},
                viewModel = viewModel,
            )
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Different identity").assertIsDisplayed()
        composeRule.onNodeWithText("Choose another file").assertIsDisplayed()
        composeRule.onAllNodesWithText("Replace").assertCountEquals(0)
    }

    @Test
    fun restoredStateNavigatesOutOfTheScreen() {
        var resolved = false
        composeRule.setContent {
            IdentityUnlockScreen(
                onResolved = { resolved = true },
                viewModel = IdentityUnlockTestFixtures.viewModel(state = IdentityUnlockUiState.Restored),
            )
        }
        composeRule.waitForIdle()

        assertTrue("A restored identity must leave the unlock screen", resolved)
    }

    /**
     * `StartedFresh` is deliberately absent from the screen's navigation effect: the ViewModel
     * kills the process right after emitting it, so an in-process `onResolved()` would race the
     * shutdown and land the user on Chats with no active identity. The same composition is then
     * flipped to `Restored`, because a one-sided `StartedFresh` assertion also passes when the
     * effect never runs at all, or when its state test has been dropped and it navigates on every
     * state; this pair separates the three cases.
     */
    @Test
    fun startedFreshDoesNotNavigateInProcessButRestoredDoes() {
        var resolved = false
        val states = MutableStateFlow<IdentityUnlockUiState>(IdentityUnlockUiState.StartedFresh)
        composeRule.setContent {
            IdentityUnlockScreen(
                onResolved = { resolved = true },
                viewModel = IdentityUnlockTestFixtures.viewModel(stateFlow = states),
            )
        }
        composeRule.waitForIdle()
        composeRule.mainClock.advanceTimeBy(SETTLE_MS)

        assertFalse("Starting fresh must not navigate in front of the process restart", resolved)

        states.value = IdentityUnlockUiState.Restored
        composeRule.waitForIdle()

        assertTrue("A restored identity must still leave the unlock screen", resolved)
    }

    @Test
    fun bothRecoveryActionsAreDisabledWhileAnAttemptIsInFlight() {
        composeRule.setContent {
            IdentityUnlockScreen(
                onResolved = {},
                viewModel =
                    IdentityUnlockTestFixtures.viewModel(
                        state = IdentityUnlockUiState.Loading(UiMessage.Text(R.string.identity_unlock_reading)),
                    ),
            )
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText(IMPORT_ACTION).assertIsNotEnabled()
        composeRule.onNodeWithText(FRESH_ACTION).assertIsNotEnabled()
    }

    @Test
    fun startFreshConfirmationRunsTheResetOnceAndCloses() {
        val viewModel = IdentityUnlockTestFixtures.viewModel()
        composeRule.setContent {
            IdentityUnlockScreen(
                onResolved = {},
                viewModel = viewModel,
            )
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText(FRESH_ACTION).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Start fresh?").assertIsDisplayed()

        // The confirm button carries the same label as the row that opened the dialog, so it is
        // addressed as the second node with that text; the assertion below pins that there are
        // exactly two, which is what makes the index meaningful.
        composeRule.onAllNodesWithText(FRESH_ACTION).assertCountEquals(2)
        composeRule.onAllNodesWithText(FRESH_ACTION)[1].performClick()
        composeRule.waitForIdle()

        verify(exactly = 1) { viewModel.startFresh() }
        composeRule.onNodeWithText("Start fresh?").assertDoesNotExist()
    }

    @Test
    fun cancellingTheConfirmationKeepsTheIdentity() {
        val viewModel = IdentityUnlockTestFixtures.viewModel()
        composeRule.setContent {
            IdentityUnlockScreen(
                onResolved = {},
                viewModel = viewModel,
            )
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText(FRESH_ACTION).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Cancel").performClick()
        composeRule.waitForIdle()

        verify(exactly = 0) { viewModel.startFresh() }
        composeRule.onNodeWithText("Start fresh?").assertDoesNotExist()
    }

    @Test
    fun whyButtonOpensTheExplanationAndGotItClosesIt() {
        composeRule.setContent {
            IdentityUnlockScreen(
                onResolved = {},
                viewModel = IdentityUnlockTestFixtures.viewModel(),
            )
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Why this happens").assertDoesNotExist()
        composeRule.onNodeWithText(WHY_ACTION).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Why this happens").assertIsDisplayed()

        composeRule.onNodeWithText("Got it").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Why this happens").assertDoesNotExist()
    }

    /**
     * `Try again` is the error block's only exit: it must ask the ViewModel to clear the error, and
     * the block must go away when it does — the pinned UI consequence, not just the call.
     */
    @Test
    fun tryAgainOnAnErrorAsksTheViewModelToClearIt() {
        val states =
            MutableStateFlow<IdentityUnlockUiState>(
                IdentityUnlockUiState.Error(UiMessage.Text(R.string.identity_unlock_no_active)),
            )
        val viewModel = IdentityUnlockTestFixtures.viewModel(stateFlow = states)
        every { viewModel.dismissError() } answers { states.value = IdentityUnlockUiState.Idle }
        composeRule.setContent {
            IdentityUnlockScreen(
                onResolved = {},
                viewModel = viewModel,
            )
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText(ERROR_MESSAGE).assertIsDisplayed()
        composeRule.onNodeWithText("Try again").performClick()
        composeRule.waitForIdle()

        verify(exactly = 1) { viewModel.dismissError() }
        composeRule.onNodeWithText("Try again").assertDoesNotExist()
        composeRule.onNodeWithText(ERROR_MESSAGE).assertDoesNotExist()
    }

    /**
     * The mismatch dialog's only action sends the user back to file picking: it must call
     * `cancelHashMismatch`, and the dialog must actually leave, returning the user to the prompt
     * with the import action in front of them.
     */
    @Test
    fun mismatchDialogSendsTheUserBackToFilePicking() {
        val states = MutableStateFlow<IdentityUnlockUiState>(IdentityUnlockTestFixtures.hashMismatch())
        val viewModel = IdentityUnlockTestFixtures.viewModel(stateFlow = states)
        every { viewModel.cancelHashMismatch() } answers { states.value = IdentityUnlockUiState.Idle }
        composeRule.setContent {
            IdentityUnlockScreen(
                onResolved = {},
                viewModel = viewModel,
            )
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText(MISMATCH_TITLE).assertIsDisplayed()
        composeRule.onNodeWithText("Choose another file").performClick()
        composeRule.waitForIdle()

        verify(exactly = 1) { viewModel.cancelHashMismatch() }
        composeRule.onNodeWithText(MISMATCH_TITLE).assertDoesNotExist()
        composeRule.onNodeWithText(IMPORT_ACTION).assertIsDisplayed()
    }

    @Test
    fun noActiveIdentityHidesTheLookingForLine() {
        val viewModel =
            IdentityUnlockTestFixtures.viewModel(
                state = IdentityUnlockUiState.Idle,
                activeIdentity = null,
            )
        composeRule.setContent {
            IdentityUnlockScreen(
                onResolved = {},
                viewModel = viewModel,
            )
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Looking for:", substring = true).assertDoesNotExist()
    }

    @Test
    fun activeIdentityIsNamedWithItsHashPrefix() {
        val viewModel =
            IdentityUnlockTestFixtures.viewModel(
                state = IdentityUnlockUiState.Idle,
                activeIdentity = IdentityUnlockTestFixtures.identity(),
            )
        composeRule.setContent {
            IdentityUnlockScreen(
                onResolved = {},
                viewModel = viewModel,
            )
        }
        composeRule.waitForIdle()

        composeRule
            .onNodeWithText(
                "Looking for: Work (${IdentityUnlockTestFixtures.ACTIVE_PREFIX}…)",
            ).assertIsDisplayed()
    }

    private companion object {
        const val SETTLE_MS = 500L
        const val IMPORT_ACTION = "Import identity file"
        const val FRESH_ACTION = "Start fresh"
        const val WHY_ACTION = "Why did this happen?"
        const val ERROR_MESSAGE = "No active identity to restore into"
        const val MISMATCH_TITLE = "Different identity"
    }
}
