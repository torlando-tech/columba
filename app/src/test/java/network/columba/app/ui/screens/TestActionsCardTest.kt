package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import network.columba.app.R
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.viewmodel.TestAnnounceResult
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B (interaction contract) for [TestActionsCard] (issue 174, `plan-harness.md` §1).
 *
 * The card is the identity screen's diagnostic trigger: one button, and a result surface the host
 * hoists in as [TestAnnounceResult]. Both callbacks were unpinned — nothing proved the button reaches
 * the announce action, nor that the two Dismiss buttons are wired to the clearing callback rather
 * than to the announce they sit under (a card whose Dismiss re-sends an announce is a card that
 * hammers a mesh with a duplicate each time the user tries to get rid of it). Both surfaces are
 * pinned, with and without the optional payload each one gates: the success hash line, and the raw
 * error detail on the failure surface.
 *
 * The result surfaces differ only in container colour plus icon, which never reach semantics, so each
 * outcome is pinned through its own heading text plus its payload line.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class TestActionsCardTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private val announced = mutableListOf<String>()
    private val cleared = mutableListOf<String>()

    @Test
    fun pressingTheSendButton_firesTheTestAnnounceOnce() {
        mount(testResult = null)

        composeRule.onNodeWithText(resText(R.string.identity_send_test_announce)).performClick()

        assertEquals(listOf(ANNOUNCED), announced)
        assertEquals("the button must not clear a result it did not create", emptyList<String>(), cleared)
    }

    @Test
    fun withNoResultYet_theCardOffersOnlyItsHeadingAndTheButton() {
        mount(testResult = null)

        assertEquals(1, countText(resText(R.string.identity_test_actions)))
        assertEquals(1, countText(resText(R.string.identity_send_test_announce)))
        assertEquals(
            "neither result surface, and so no Dismiss either",
            0,
            countText(resText(R.string.identity_test_announce_sent)) +
                countText(resText(R.string.identity_error_sending_announce)) +
                countText(resText(R.string.identity_dismiss)),
        )
    }

    @Test
    fun aSuccessfulResult_showsTheHeadingWithTheHashOfTheAnnounceItSent() {
        mount(testResult = TestAnnounceResult(success = true, hexHash = SENT_HASH))

        assertEquals(1, countText(resText(R.string.identity_test_announce_sent)))
        assertEquals(
            "the hash is the only handle the user has on the announce afterwards, so it must be " +
                "rendered through the labelled string, not dropped",
            1,
            countText(resText(R.string.identity_test_announce_hash, SENT_HASH)),
        )
        assertEquals(0, countText(resText(R.string.identity_error_sending_announce)))
    }

    @Test
    fun aSuccessfulResultWithoutAHash_showsNoHashLineAndStillOffersDismiss() {
        mount(testResult = TestAnnounceResult(success = true, hexHash = null))

        assertEquals(
            "a null hash must leave the hash line out entirely, not print an empty label",
            0,
            countTextStartingWith(resText(R.string.identity_test_announce_hash, "")),
        )
        assertEquals(1, countText(resText(R.string.identity_dismiss)))
    }

    @Test
    fun dismissingASuccessfulResult_clearsItInsteadOfSendingAnotherAnnounce() {
        mount(testResult = TestAnnounceResult(success = true, hexHash = SENT_HASH))

        composeRule.onNodeWithText(resText(R.string.identity_dismiss)).performClick()

        assertEquals(listOf(CLEARED), cleared)
        assertEquals(
            "Dismiss on the success surface must not re-enter the announce path",
            emptyList<String>(),
            announced,
        )
    }

    @Test
    fun aFailedResult_showsTheErrorHeadingAndTheDetailTheServiceGave() {
        mount(testResult = TestAnnounceResult(success = false, error = REJECT_REASON))

        assertEquals(1, countText(resText(R.string.identity_error_sending_announce)))
        assertEquals(
            "the reason the service refused is the only actionable part of the failure",
            1,
            countText(REJECT_REASON),
        )
        assertEquals(0, countText(resText(R.string.identity_test_announce_sent)))
    }

    @Test
    fun aFailedResultWithoutADetail_stillShowsTheHeadingAndDismiss() {
        mount(testResult = TestAnnounceResult(success = false, error = null))

        assertEquals(1, countText(resText(R.string.identity_error_sending_announce)))
        assertEquals(1, countText(resText(R.string.identity_dismiss)))
    }

    @Test
    fun dismissingAFailedResult_clearsItInsteadOfRetryingTheAnnounce() {
        mount(testResult = TestAnnounceResult(success = false, error = REJECT_REASON))

        composeRule.onNodeWithText(resText(R.string.identity_dismiss)).performClick()

        assertEquals(listOf(CLEARED), cleared)
        assertEquals(
            "Dismiss on the error surface must not re-fire the failed announce",
            emptyList<String>(),
            announced,
        )
    }

    private fun mount(testResult: TestAnnounceResult?) {
        composeRule.setContent {
            MaterialTheme {
                TestActionsCard(
                    onTestAnnounce = { announced += ANNOUNCED },
                    testResult = testResult,
                    onClearResult = { cleared += CLEARED },
                )
            }
        }
        composeRule.waitForIdle()
    }

    private fun countText(value: String): Int = composeRule.onAllNodesWithText(value).fetchSemanticsNodes().size

    private fun countTextStartingWith(prefix: String): Int =
        composeRule
            .onAllNodes(
                SemanticsMatcher("Text starts with \"$prefix\"") { node ->
                    node.config.contains(SemanticsProperties.Text) &&
                        node.config[SemanticsProperties.Text].any { it.text.startsWith(prefix) }
                },
            ).fetchSemanticsNodes().size

    private fun resText(
        id: Int,
        vararg args: Any,
    ): String = ApplicationProvider.getApplicationContext<Application>().getString(id, *args)

    private companion object {
        const val ANNOUNCED = "announce"
        const val CLEARED = "clear"
        const val SENT_HASH = "9f2c1a44be0d"
        const val REJECT_REASON = "no connected interfaces"
    }
}
