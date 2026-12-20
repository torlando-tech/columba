package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import network.columba.app.ui.R
import network.columba.app.data.db.entity.ContactStatus
import network.columba.app.data.model.EnrichedContact
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.TestFactories
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

/**
 * Layer B (interaction contract) for [PendingContactBottomSheet] (issue 173, `plan-harness.md` §1).
 *
 * `ContactsScreenTest` proves the two action rows exist and that tapping each one reaches its
 * own callback. Unpinned is everything the sheet adds on top of that: both rows also dismiss the
 * sheet (a retry that leaves the sheet open keeps showing a contact whose state is already
 * changing, and a removed contact would stay on screen), each status asks for its own action with
 * its own wording — "Search Again Now" while the identity lookup is still running versus "Retry
 * Search" once it has failed — and backing out must not act, which is the difference between a
 * sheet and a confirmation.
 */
@RunWith(RobolectricTestRunner::class)
// The sheet is tall (header + explanation + two full-width buttons); the default 320dp window
// puts the remove row below the fold, where a tap silently no-ops.
@Config(sdk = [34], qualifiers = "w411dp-h891dp", application = Application::class)
class PendingContactBottomSheetTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    /** Every callback the sheet can fire, in the order it fired them. */
    private val calls = mutableListOf<String>()

    private val pending =
        TestFactories.createEnrichedContact(
            displayName = "Pending Contact",
            status = ContactStatus.PENDING_IDENTITY,
        )

    @Test
    fun retrySearch_requestsTheSearchThenDismissesTheSheet() {
        mountSheet(pending)

        composeRule.onNodeWithText(resText(R.string.contacts_search_again_now)).performClick()
        composeRule.waitForIdle()

        assertEquals(
            "retry must reach the lookup and close the sheet it is reporting on",
            listOf("retrySearch", "dismiss"),
            calls,
        )
    }

    @Test
    fun removeContact_removesThenDismissesTheSheet() {
        mountSheet(pending)

        composeRule.onNodeWithText(resText(R.string.contacts_remove_contact)).performClick()
        composeRule.waitForIdle()

        assertEquals(
            "a removed contact must not stay on screen behind the closed sheet",
            listOf("removeContact", "dismiss"),
            calls,
        )
    }

    @Test
    fun whileTheLookupRuns_theRowAsksToSearchAgainNotToRetry() {
        mountSheet(TestFactories.createEnrichedContact(status = ContactStatus.PENDING_IDENTITY))

        composeRule.onNodeWithText(resText(R.string.contacts_search_again_now)).assertIsDisplayed()
        composeRule.onNodeWithText(resText(R.string.contacts_retry_search_now)).assertDoesNotExist()
    }

    @Test
    fun onceTheLookupFailed_theRowOffersToRetryTheSearch() {
        mountSheet(TestFactories.createEnrichedContact(status = ContactStatus.UNRESOLVED))

        composeRule.onNodeWithText(resText(R.string.contacts_retry_search_now)).assertIsDisplayed()
        composeRule.onNodeWithText(resText(R.string.contacts_search_again_now)).assertDoesNotExist()
    }

    @Test
    fun eachStatus_explainsItsOwnSituation() {
        mountSheet(TestFactories.createEnrichedContact(status = ContactStatus.UNRESOLVED))

        composeRule.onNodeWithText(resText(R.string.contacts_identity_unresolved_body)).assertIsDisplayed()
        composeRule.onNodeWithText(resText(R.string.contacts_identity_pending_body)).assertDoesNotExist()
    }

    @Test
    fun sheet_showsTheDestinationHashBeingActedOn() {
        mountSheet(pending)

        composeRule
            .onNodeWithText(TestFactories.TEST_DEST_HASH)
            .assertIsDisplayed()
    }

    @Test
    fun backingOutOfTheSheet_takesNoAction() {
        mountSheet(pending)

        val sheet =
            requireNotNull(ShadowDialog.getLatestDialog()) {
                "a ModalBottomSheet owns a dialog window; back must reach its dismiss request"
            }
        sheet.onBackPressed()
        composeRule.waitForIdle()

        assertEquals("backing out is not a decision about this contact", listOf("dismiss"), calls)
    }

    private fun mountSheet(contact: EnrichedContact) {
        composeRule.setContent {
            MaterialTheme {
                PendingContactBottomSheet(
                    contact = contact,
                    onDismiss = { calls += "dismiss" },
                    onRetrySearch = { calls += "retrySearch" },
                    onRemoveContact = { calls += "removeContact" },
                )
            }
        }
        composeRule.waitForIdle()
    }

    private fun resText(id: Int): String = ApplicationProvider.getApplicationContext<Application>().getString(id)
}
