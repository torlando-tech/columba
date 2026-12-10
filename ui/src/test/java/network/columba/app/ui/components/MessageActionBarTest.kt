package network.columba.app.ui.components

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import network.columba.app.ui.R
import network.columba.app.test.RegisterComponentActivityRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B (interaction contract) for [MessageActionBar], mounted alone rather than through
 * `MessagingScreen` (issue 161, `plan-harness.md` §1).
 *
 * `ReactionComponentsTest` pins the second row: reply/copy fire their own callbacks, and
 * retry/details fire when supplied and vanish when null — but always both optional buttons
 * together. It never touched the first row, the emoji strip this bar exists to provide. Those are
 * the gaps closed here: the emoji strip reports the tapped emoji without touching any action
 * callback, each optional label follows only its own callback (one shared guard would have passed
 * the paired tests), and the row keeps the Retry → Reply → Copy → Details order.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    // The emoji strip (six 48dp buttons + "+") is wider than the default 320dp Robolectric screen;
    // same qualifier as ReactionComponentsTest, which renders this bar.
    qualifiers = "w480dp-h1040dp-xxxhdpi",
)
class MessageActionBarTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private val actions = mutableListOf<String>()
    private val selected = mutableListOf<String>()
    private var fullPickerRequests = 0

    @Test
    fun quickEmoji_reportsTheEmojiAndTouchesNoActionCallback() {
        mount(retry = { actions += "retry" }, details = { actions += "details" })

        composeRule.onNodeWithText(LAUGHING).performClick()
        composeRule.waitForIdle()

        assertEquals(listOf(LAUGHING), selected)
        assertEquals("an emoji tap is not a message action", emptyList<String>(), actions)
        assertEquals(0, fullPickerRequests)
    }

    @Test
    fun moreEmojisButton_requestsTheTrayAndRunsNoAction() {
        mount(retry = { actions += "retry" }, details = { actions += "details" })

        composeRule.onNodeWithContentDescription(resText(R.string.reaction_more_emojis)).performClick()
        composeRule.waitForIdle()

        assertEquals(1, fullPickerRequests)
        assertEquals(emptyList<String>(), actions)
        assertEquals(emptyList<String>(), selected)
    }

    @Test
    fun missingRetryCallback_hidesRetryOnly() {
        mount(retry = null, details = { actions += "details" })

        composeRule.onNodeWithText(resText(R.string.call_history_retry)).assertDoesNotExist()
        composeRule.onNodeWithText(resText(R.string.reaction_details)).assertIsDisplayed()
    }

    @Test
    fun missingDetailsCallback_hidesDetailsOnly() {
        mount(retry = { actions += "retry" }, details = null)

        composeRule.onNodeWithText(resText(R.string.reaction_details)).assertDoesNotExist()
        composeRule.onNodeWithText(resText(R.string.call_history_retry)).assertIsDisplayed()
    }

    @Test
    fun actionRowKeepsTheRetryReplyCopyDetailsOrder() {
        mount(retry = { actions += "retry" }, details = { actions += "details" })

        val labels =
            listOf(
                resText(R.string.call_history_retry),
                resText(R.string.reply_comp_reply),
                resText(R.string.qr_composables_copy),
                resText(R.string.reaction_details),
            )
        val centers = labels.map { label -> composeRule.onNodeWithText(label).fetchSemanticsNode().boundsInRoot.center.x }
        for (i in 1 until centers.size) {
            assertTrue(
                "${labels[i]} is at x=${centers[i]}, left of ${labels[i - 1]} at ${centers[i - 1]}: the action row " +
                    "was reordered",
                centers[i] > centers[i - 1],
            )
        }
    }

    @Test
    fun everyActionButton_firesOnlyItsOwnCallback() {
        mount(retry = { actions += "retry" }, details = { actions += "details" })

        listOf(
            resText(R.string.call_history_retry),
            resText(R.string.reply_comp_reply),
            resText(R.string.qr_composables_copy),
            resText(R.string.reaction_details),
        ).forEach { label -> composeRule.onNodeWithText(label).performClick() }
        composeRule.waitForIdle()

        assertEquals(
            "each label must invoke its own callback once, and only it",
            listOf("retry", "reply", "copy", "details"),
            actions,
        )
    }

    private fun mount(
        retry: (() -> Unit)?,
        details: (() -> Unit)?,
    ) {
        composeRule.setContent {
            MaterialTheme {
                MessageActionBar(
                    onReactionSelected = { selected += it },
                    onShowFullPicker = { fullPickerRequests++ },
                    onReply = { actions += "reply" },
                    onCopy = { actions += "copy" },
                    onViewDetails = details,
                    onRetry = retry,
                    modifier = Modifier,
                )
            }
        }
        composeRule.waitForIdle()
    }

    private fun resText(id: Int): String = ApplicationProvider.getApplicationContext<Application>().getString(id)

    private companion object {
        const val LAUGHING = "\uD83D\uDE02"
    }
}
