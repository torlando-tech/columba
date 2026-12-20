package network.columba.app.ui.screens

import android.app.Application
import android.os.Looper
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import network.columba.app.R
import network.columba.app.test.RegisterComponentActivityRule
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
 * Layer B (interaction contract) for [EditNicknameDialog] (issue 173, `plan-harness.md` §1).
 *
 * `ContactsScreenTest` checks the dialog's title, the contact-hash line, that an existing nickname
 * pre-fills the field, and that Save and Cancel exist. Unpinned is the argument the dialog exists to
 * produce: a blanked or whitespace-only nickname must arrive at `onConfirm` as `null`, so the
 * contact falls back to its announce name instead of rendering as an empty label, and saving must
 * not dismiss anything itself. Also unpinned: the in-field clear button, which only appears while
 * there is something to clear, and which — with the "clearing will use the announce name" hint — is
 * how a user learns that emptying the field is a real choice rather than a mistake, plus the
 * `MAX_NICKNAME_LENGTH` guard, which rejects an over-long edit instead of truncating it.
 *
 * The clock is parked and every wait is a manual drain, because idling is not trustworthy around a
 * dialog-hosted `OutlinedTextField` once anything has typed into it: `waitForIdle` can burn
 * espresso's 60s cap (`findings/outlined-textfield-in-alertdialog-never-idle.md`). Hence reachability
 * is asserted with `assertExists`, never `assertIsDisplayed`, and every tap is
 * `performSemanticsAction(SemanticsActions.OnClick)` on the real node instead of a gesture, so it
 * lands wherever the control lays out.
 *
 * No `qualifiers`, deliberately. With `w411dp-h891dp` pinned this class spun to
 * `AppNotIdleException: Compose did not get idle after 437958 attempts in 60 SECONDS` inside
 * `setContent` itself — the "never idles at a pinned device viewport" family, whose recorded remedy
 * this copies (`findings/thread-rename-dialog-never-idles-under-pinned-phone-viewport.md`): the same
 * focus-driven field settles at Robolectric's default shape. The larger window was only wanted so
 * Save stayed on-window for a gesture tap (`#1505`), which the semantics action makes unnecessary.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class EditNicknameDialogTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private val confirmed = mutableListOf<String?>()
    private var dismissals = 0

    @Test
    fun saveWithTheNicknameUntouched_reportsTheCurrentNickname() {
        mountDialog(currentNickname = "Alice")

        clickSave()

        assertEquals(listOf("Alice" as String?), confirmed)
        assertEquals("closing the dialog is the caller's job", 0, dismissals)
    }

    @Test
    fun clearingTheNicknameAndSaving_reportsNullSoTheAnnounceNameWins() {
        mountDialog(currentNickname = "Alice")

        clickClear()
        composeRule.onNodeWithText(resText(R.string.contacts_clear_nickname_hint)).assertExists()
        clickSave()

        assertEquals(
            "an emptied nickname is a request to drop it, not an empty string to render",
            listOf(null),
            confirmed,
        )
    }

    @Test
    fun aTypedNickname_isReportedBySave() {
        mountDialog(currentNickname = null)
        typeIntoNickname("Bob")

        clickSave()

        assertEquals(listOf("Bob" as String?), confirmed)
    }

    @Test
    fun whitespaceOnlyNickname_reportsNull() {
        mountDialog(currentNickname = null)
        typeIntoNickname("   ")

        clickSave()

        assertEquals("spaces are not a nickname", listOf(null), confirmed)
    }

    @Test
    fun clearButtonAppearsOnlyWhileTheFieldHasText() {
        mountDialog(currentNickname = null)
        composeRule.onNodeWithContentDescription(resText(R.string.contacts_clear_nickname)).assertDoesNotExist()

        typeIntoNickname("Bob")

        composeRule.onNodeWithContentDescription(resText(R.string.contacts_clear_nickname)).assertExists()
    }

    @Test
    fun theAnnounceNameHintOnlyAppearsForAContactThatHadANickname() {
        mountDialog(currentNickname = null)
        typeIntoNickname("Bob")

        clickClear()

        composeRule.onNodeWithText(resText(R.string.contacts_clear_nickname_hint)).assertDoesNotExist()
    }

    @Test
    fun aNicknameOverTheLimit_isRejectedRatherThanTruncated() {
        mountDialog(currentNickname = null)

        typeIntoNickname("x".repeat(MAX + 1))

        composeRule.onNodeWithText("0/$MAX").assertExists()
        clickSave()
        assertEquals(
            "the first $MAX characters would be a name the user never typed, so the field rejects " +
                "them instead of accepting a truncated version",
            listOf(null),
            confirmed,
        )
    }

    @Test
    fun cancel_dismissesWithoutSaving() {
        mountDialog(currentNickname = "Alice")

        composeRule.onNodeWithText(resText(R.string.cancel)).performSemanticsAction(SemanticsActions.OnClick)
        settleParkedClock()

        assertEquals(1, dismissals)
        assertEquals("cancel must not write a nickname", emptyList<String?>(), confirmed)
    }

    private fun typeIntoNickname(text: String) {
        composeRule.onNodeWithText(resText(R.string.contacts_nickname)).performTextInput(text)
        settleParkedClock()
    }

    private fun clickClear() {
        composeRule.onNodeWithContentDescription(resText(R.string.contacts_clear_nickname))
            .performSemanticsAction(SemanticsActions.OnClick)
        settleParkedClock()
    }

    private fun clickSave() {
        composeRule.onNodeWithText(resText(R.string.contacts_save)).performSemanticsAction(SemanticsActions.OnClick)
        settleParkedClock()
    }

    private fun mountDialog(currentNickname: String?) {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            MaterialTheme {
                EditNicknameDialog(
                    destinationHash = "abcdef0123456789",
                    currentNickname = currentNickname,
                    onDismiss = { dismissals++ },
                    onConfirm = { confirmed += it },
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
