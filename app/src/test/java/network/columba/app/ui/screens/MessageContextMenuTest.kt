package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import network.columba.app.R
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
 * Layer B (interaction contract) for [MessageContextMenu], mounted alone rather than through a
 * long-pressed bubble in `MessagingScreen` (issue 161, `plan-harness.md` §1).
 *
 * The menu is a callback router with three guards, so each guard is pinned on its own axis: `Retry`
 * needs a failed message (not merely a supplied callback — a delivered message must never offer to
 * resend), `View Details` needs the message to be the user's own, `Reply` needs its callback, and
 * `Copy` is the one item every message gets. `expanded` is pinned too: the host toggles it and a
 * closed menu that still routes clicks would double-fire actions. Item order is pinned because the
 * items share one Column and a swapped branch would not change any single item's presence.
 *
 * No item dismisses the menu itself — the host wires every action to close it — so `onDismiss` is
 * asserted to stay quiet on a click. That asymmetry with `PeerContextMenu` (which dismisses itself)
 * is deliberate and is pinned here so a future edit has to change it on purpose.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class MessageContextMenuTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private val calls = mutableListOf<String>()

    @Test
    fun closedMenu_offersNoItemAtAll() {
        mount(
            expanded = false,
            isFromMe = true,
            isFailed = true,
            retry = { calls += "retry" },
            reply = { calls += "reply" },
            details = { calls += "details" },
        )

        listOf(retryLabel, replyLabel, copyLabel, detailsLabel).forEach { label ->
            composeRule.onNodeWithText(label).assertDoesNotExist()
        }
        assertEquals("a collapsed menu must not have been dismissed, it was never open", emptyList<String>(), calls)
    }

    @Test
    fun deliveredMessageFromSomeoneElse_offersCopyOnly() {
        mount(
            expanded = true,
            isFromMe = false,
            isFailed = false,
            retry = { calls += "retry" },
            reply = { calls += "reply" },
            details = { calls += "details" },
        )

        composeRule.onNodeWithText(copyLabel).assertIsDisplayed()
        composeRule.onNodeWithText(retryLabel).assertDoesNotExist()
        composeRule.onNodeWithText(detailsLabel).assertDoesNotExist()
    }

    @Test
    fun failedOwnMessage_listsRetryReplyCopyDetailsInThatOrder() {
        mount(
            expanded = true,
            isFromMe = true,
            isFailed = true,
            retry = { calls += "retry" },
            reply = { calls += "reply" },
            details = { calls += "details" },
        )

        val labels = listOf(retryLabel, replyLabel, copyLabel, detailsLabel)
        labels.forEach { label -> composeRule.onNodeWithText(label).assertIsDisplayed() }

        val tops = labels.map { label -> composeRule.onNodeWithText(label).fetchSemanticsNode().boundsInRoot.top }
        for (i in 1 until tops.size) {
            assertTrue(
                "${labels[i]} is at y=${tops[i]}, above ${labels[i - 1]} at y=${tops[i - 1]}: the menu items were " +
                    "reordered",
                tops[i] > tops[i - 1],
            )
        }
    }

    @Test
    fun deliveredMessage_offersNoRetryEvenWhenTheCallbackExists() {
        mount(
            expanded = true,
            isFromMe = true,
            isFailed = false,
            retry = { calls += "retry" },
            reply = { calls += "reply" },
            details = { calls += "details" },
        )

        composeRule.onNodeWithText(retryLabel).assertDoesNotExist()
        // The other guards are untouched by the failed check, so the menu did render.
        composeRule.onNodeWithText(replyLabel).assertIsDisplayed()
    }

    @Test
    fun receivedMessage_offersNoDetailsEvenWhenTheCallbackExists() {
        mount(
            expanded = true,
            isFromMe = false,
            isFailed = true,
            retry = { calls += "retry" },
            reply = { calls += "reply" },
            details = { calls += "details" },
        )

        composeRule.onNodeWithText(detailsLabel).assertDoesNotExist()
        composeRule.onNodeWithText(retryLabel).assertIsDisplayed()
    }

    @Test
    fun optionalItemsAreAbsentWhenTheirCallbacksAreNull() {
        mount(expanded = true, isFromMe = true, isFailed = true)

        composeRule.onNodeWithText(copyLabel).assertIsDisplayed()
        composeRule.onNodeWithText(retryLabel).assertDoesNotExist()
        composeRule.onNodeWithText(replyLabel).assertDoesNotExist()
        composeRule.onNodeWithText(detailsLabel).assertDoesNotExist()
    }

    @Test
    fun eachItem_firesOnlyItsOwnCallbackAndLeavesDismissalToTheHost() {
        mount(
            expanded = true,
            isFromMe = true,
            isFailed = true,
            retry = { calls += "retry" },
            reply = { calls += "reply" },
            details = { calls += "details" },
        )

        listOf(retryLabel, replyLabel, copyLabel, detailsLabel).forEach { label -> composeRule.onNodeWithText(label).performClick() }
        composeRule.waitForIdle()

        assertEquals(
            "each item routes to its own callback, once, and to nothing else",
            listOf("retry", "reply", "copy", "details"),
            calls,
        )
    }

    private fun mount(
        expanded: Boolean,
        isFromMe: Boolean,
        isFailed: Boolean,
        retry: (() -> Unit)? = null,
        reply: (() -> Unit)? = null,
        details: (() -> Unit)? = null,
    ) {
        composeRule.setContent {
            MaterialTheme {
                MessageContextMenu(
                    expanded = expanded,
                    onDismiss = { calls += "dismiss" },
                    onCopy = { calls += "copy" },
                    isFromMe = isFromMe,
                    isFailed = isFailed,
                    onViewDetails = details,
                    onRetry = retry,
                    onReply = reply,
                )
            }
        }
        composeRule.waitForIdle()
    }

    private fun resText(id: Int): String = ApplicationProvider.getApplicationContext<Application>().getString(id)

    private val retryLabel get() = resText(R.string.messaging_retry)
    private val replyLabel get() = resText(R.string.messaging_reply)
    private val copyLabel get() = resText(R.string.messaging_copy)
    private val detailsLabel get() = resText(R.string.messaging_view_details)
}
