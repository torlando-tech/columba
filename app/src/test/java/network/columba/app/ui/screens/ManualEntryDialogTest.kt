package network.columba.app.ui.screens

import android.app.Application
import android.os.Looper
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import network.columba.app.R
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.TestFactories
import network.columba.app.ui.util.validation.ValidationConstants
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Layer B (interaction contract) for [ManualEntryDialog] (issue 173, `plan-harness.md` §1).
 *
 * `ContactsScreenTest` checks that this dialog's title, both fields and both buttons are on screen.
 * Nothing pinned what the dialog is for: that `onConfirm` receives the pasted identity string
 * verbatim (not the parsed destination hash) with a blank nickname collapsed to `null`, that
 * surrounding whitespace is trimmed on entry so a copy-paste with a trailing newline still
 * validates, that an unparsable identity is refused in place — the validator's message replaces the
 * hint, nothing is reported, and the dialog stays open so the input can be corrected — and that the
 * nickname field enforces `MAX_NICKNAME_LENGTH` by rejecting the edit outright instead of truncating
 * it, which the user only sees in the counter.
 *
 * The clock is parked and every wait is a manual drain: with text in a field, `waitForIdle` can burn
 * espresso's 60s cap (`findings/outlined-textfield-in-alertdialog-never-idle.md`). Hence
 * `assertExists` rather than `assertIsDisplayed` throughout.
 *
 * No `qualifiers`, deliberately: pinned to `w411dp-h891dp` this class spun to
 * `AppNotIdleException: Compose did not get idle after … attempts in 60 SECONDS` inside `setContent`
 * itself, before any interaction — the pinned-viewport member of that never-idles family, whose
 * remedy this copies (`findings/thread-rename-dialog-never-idles-under-pinned-phone-viewport.md`).
 * The taller window only existed so a gesture tap on Add landed on-window (#1505);
 * `performSemanticsAction(SemanticsActions.OnClick)` drives the same real `onClick` without a gesture.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ManualEntryDialogTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private val confirmed = mutableListOf<Pair<String, String?>>()
    private var dismissals = 0

    @Test
    fun addWithAValidDestinationHash_reportsTheIdentityAndNoNickname() {
        mountDialog()
        typeIntoIdentity(TestFactories.TEST_DEST_HASH)

        clickAdd()

        assertEquals(
            "the caller stores what the user pasted, and an empty nickname means no nickname",
            listOf(TestFactories.TEST_DEST_HASH to null),
            confirmed,
        )
        assertEquals("closing the dialog is the caller's job", 0, dismissals)
    }

    @Test
    fun addTrimsWhitespaceAroundThePastedIdentity() {
        mountDialog()
        typeIntoIdentity("  ${TestFactories.TEST_DEST_HASH}  ")

        clickAdd()

        assertEquals(
            "a pasted identity arrives with whitespace; it must not reach the contact store that way",
            listOf(TestFactories.TEST_DEST_HASH to null),
            confirmed,
        )
    }

    /**
     * The other accepted form. Every other case here uses the 32-character hash, which a dialog that
     * quietly reduced the identity to its hash half would also pass; a full `lxma://<hash>:<DER>`
     * identity - 193 characters, hash embedded - only survives if the string the user pasted is the
     * string reported.
     */
    @Test
    fun addWithAFullLxmaIdentity_reportsThatIdentityUnchanged() {
        val fullIdentity = "lxma://${TestFactories.TEST_DEST_HASH}:" + "ab".repeat(64)
        mountDialog()
        typeIntoIdentity(fullIdentity)

        clickAdd()

        assertEquals(
            "the caller stores the whole identity URI, not the hash parsed out of it",
            listOf(fullIdentity to null),
            confirmed,
        )
    }

    @Test
    fun addWithAnUnparsableIdentity_refusesItInPlaceAndReportsNothing() {
        mountDialog()
        typeIntoIdentity("not-an-identity")

        clickAdd()

        composeRule.onNodeWithText(resText(R.string.validation_identity_input_format)).assertExists()
        composeRule.onNodeWithText(resText(R.string.contacts_full_lxma_hint)).assertDoesNotExist()
        assertEquals("an invalid identity must never reach the caller", emptyList<Pair<String, String?>>(), confirmed)
        assertEquals("the user has to be able to correct the input", 0, dismissals)
    }

    @Test
    fun addWithAnEmptyIdentity_asksForOneAndStaysOpen() {
        mountDialog()

        clickAdd()

        composeRule.onNodeWithText(resText(R.string.validation_identity_input_required)).assertExists()
        assertEquals(emptyList<Pair<String, String?>>(), confirmed)
        assertEquals(0, dismissals)
    }

    @Test
    fun editingTheIdentityAfterARejection_clearsTheStaleError() {
        mountDialog()
        typeIntoIdentity("not-an-identity")
        clickAdd()
        composeRule.onNodeWithText(resText(R.string.validation_identity_input_format)).assertExists()

        typeIntoIdentity("lxma://")

        composeRule.onNodeWithText(resText(R.string.validation_identity_input_format)).assertDoesNotExist()
        composeRule.onNodeWithText(resText(R.string.contacts_full_lxma_hint)).assertExists()
    }

    @Test
    fun cancel_dismissesAndReportsNothing() {
        mountDialog()
        typeIntoIdentity(TestFactories.TEST_DEST_HASH)

        composeRule.onNodeWithText(resText(R.string.cancel)).performSemanticsAction(SemanticsActions.OnClick)
        settleParkedClock()

        assertEquals(1, dismissals)
        assertEquals("cancel must not add the contact", emptyList<Pair<String, String?>>(), confirmed)
    }

    @Test
    fun nicknameCounterTracksWhatWasTyped() {
        mountDialog()

        typeIntoNickname("Alice")

        composeRule.onNodeWithText("5/$MAX").assertExists()
    }

    @Test
    fun aNicknameOverTheLimit_isRejectedRatherThanTruncated() {
        mountDialog()
        typeIntoNickname("x".repeat(MAX + 1))
        typeIntoIdentity(TestFactories.TEST_DEST_HASH)

        clickAdd()

        composeRule.onNodeWithText("0/$MAX").assertExists()
        assertEquals(
            "an over-long nickname is neither stored nor silently cut down",
            listOf(TestFactories.TEST_DEST_HASH to null),
            confirmed,
        )
    }

    @Test
    fun aNicknameAtTheLimit_isReportedInFull() {
        val atLimit = "n".repeat(MAX)
        mountDialog()
        typeIntoNickname(atLimit)
        typeIntoIdentity(TestFactories.TEST_DEST_HASH)

        clickAdd()

        assertEquals(
            "the limit is inclusive: the last accepted character belongs to the nickname",
            listOf(TestFactories.TEST_DEST_HASH to atLimit),
            confirmed,
        )
    }

    private fun typeIntoIdentity(text: String) {
        composeRule.onNodeWithText(resText(R.string.contacts_identity_or_address)).performTextInput(text)
        settleParkedClock()
    }

    private fun typeIntoNickname(text: String) {
        composeRule.onNodeWithText(resText(R.string.contacts_nickname_optional)).performTextInput(text)
        settleParkedClock()
    }

    private fun clickAdd() {
        composeRule.onNodeWithText(resText(R.string.contacts_add)).performSemanticsAction(SemanticsActions.OnClick)
        settleParkedClock()
    }

    private fun mountDialog() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            MaterialTheme {
                ManualEntryDialog(
                    onDismiss = { dismissals++ },
                    onConfirm = { identity, nickname -> confirmed += identity to nickname },
                )
            }
        }
        settleParkedClock()
    }

    /**
     * Deliver the snapshot writes an interaction published and the recomposition they queue,
     * without waiting for an idle the focused field never reports
     * (`findings/outlined-textfield-in-alertdialog-never-idle.md`).
     */
    private fun settleParkedClock() {
        shadowOf(Looper.getMainLooper()).runToEndOfTasks()
        composeRule.mainClock.advanceTimeBy(1_000)
        shadowOf(Looper.getMainLooper()).runToEndOfTasks()
    }

    private fun resText(id: Int): String = ApplicationProvider.getApplicationContext<Application>().getString(id)

    private companion object {
        const val MAX = ValidationConstants.MAX_NICKNAME_LENGTH
    }
}
