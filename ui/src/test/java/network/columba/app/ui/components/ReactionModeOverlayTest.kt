package network.columba.app.ui.components

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import network.columba.app.ui.R
import network.columba.app.test.RegisterComponentActivityRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B (interaction contract) for [ReactionModeOverlay] (issue 173, `plan-harness.md` §1).
 *
 * `ReactionComponentsTest` pins this overlay's layout maths — that the emoji bar and the action row
 * stay on screen whatever the message's size — and that the select-text action appears only for
 * selectable content. What no test had pinned is the overlay's actual job: it is a modal that has
 * to get out of the way, and it does that three different ways depending on what was tapped. An
 * emoji, reply, copy, retry, thread or voice-download performs the action and then runs the
 * dismiss animation (so the message springs back before the caller sees the result); select-text and
 * view-details call `onDismiss` immediately and skip the animation, because those open a dialog or
 * navigate and the overlay must not be layered behind either; delete and voice-resend do not dismiss
 * at all, since their own confirmation dialogs close it. Each of those is a distinct bug if it
 * drifts, and a tap on an action must never also trigger the scrim's dismiss.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    // Same window as ReactionComponentsTest: the overlay positions its two bars inside the measured
    // container, so it needs a real phone-sized frame rather than the 320dp default.
    qualifiers = "w480dp-h1040dp-xxxhdpi",
)
class ReactionModeOverlayTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    /** Every callback the overlay fired, in order. */
    private val calls = mutableListOf<String>()

    @Test
    fun quickReaction_reportsTheEmojiThenDismissesThroughTheAnimation() {
        mountOverlay()

        composeRule.onNodeWithText(HEART).performClick()
        drain()

        assertEquals(
            "the emoji is reported first, then the spring-back starts and the overlay closes when it lands",
            listOf("reaction:$HEART", "dismissStarted", "dismiss"),
            calls,
        )
    }

    @Test
    fun moreEmojisButton_requestsTheFullPickerWithoutClosingTheOverlay() {
        mountOverlay()

        tapAction(R.string.reaction_more_emojis)

        assertEquals(
            "the full picker opens on top of this overlay and closes it itself",
            listOf("showFullPicker"),
            calls,
        )
    }

    @Test
    fun reply_performsTheReplyThenDismisses() {
        mountOverlay()

        tapAction(R.string.reply_comp_reply)

        assertEquals(listOf("reply", "dismissStarted", "dismiss"), calls)
    }

    @Test
    fun copy_performsTheCopyThenDismisses() {
        mountOverlay()

        tapAction(R.string.qr_composables_copy)

        assertEquals(listOf("copy", "dismissStarted", "dismiss"), calls)
    }

    @Test
    fun retry_reattemptsTheSendThenDismisses() {
        mountOverlay(onRetry = { calls += "retry" })

        tapAction(R.string.call_history_retry)

        assertEquals(listOf("retry", "dismissStarted", "dismiss"), calls)
    }

    @Test
    fun threadFromHere_startsTheThreadThenDismisses() {
        mountOverlay(onThreadFromHere = { calls += "threadFromHere" })

        tapAction(R.string.thread_from_here)

        assertEquals(listOf("threadFromHere", "dismissStarted", "dismiss"), calls)
    }

    @Test
    fun voiceDownload_launchesTheSavePickerBeforeDismiss() {
        mountOverlay(onVoiceDownload = { calls += "voiceDownload" })

        tapAction(R.string.message_voice_download)

        assertEquals(
            "the document picker must be launched while this composition is still alive",
            listOf("voiceDownload", "dismissStarted", "dismiss"),
            calls,
        )
    }

    @Test
    fun voiceResend_leavesTheOverlayToItsConfirmationDialog() {
        mountOverlay(onVoiceResend = { calls += "voiceResend" })

        tapAction(R.string.message_voice_resend)

        assertEquals("the resend confirmation owns the dismiss", listOf("voiceResend"), calls)
    }

    @Test
    fun delete_leavesTheOverlayToItsConfirmationDialog() {
        mountOverlay()

        tapAction(R.string.delete)

        assertEquals("deleting needs a confirm first, so the overlay stays put", listOf("delete"), calls)
    }

    @Test
    fun selectText_exitsReactionModeBeforeShowingTheDialog() {
        mountOverlay()

        tapAction(R.string.reaction_select_text)

        assertEquals(
            "the selection dialog must not open behind the scrim, so this exits first — and " +
                "immediately, since an animated exit would keep the scrim up over it",
            listOf("dismiss", "selectText"),
            calls,
        )
    }

    @Test
    fun viewDetails_exitsReactionModeBeforeNavigating() {
        mountOverlay()

        tapAction(R.string.reaction_details)

        assertEquals(
            "back from the details screen has to land on the chat, not on this overlay",
            listOf("dismiss", "viewDetails"),
            calls,
        )
    }

    @Test
    fun tappingTheBackdropDismissesTheOverlayOnce() {
        mountOverlay()

        // A corner of the scrim: the bars are laid out below the top safe area and the message
        // preview is centred, so nothing but the scrim is under this tap.
        composeRule.onRoot().performTouchInput { click(Offset(4f, 4f)) }
        drain()

        assertEquals(
            "backing out of reaction mode fires no action and dismisses exactly once",
            listOf("dismissStarted", "dismiss"),
            calls,
        )
    }

    @Test
    fun actionsWhoseCallerPassesNullAreAbsent() {
        mountOverlay(
            onSelectText = null,
            onViewDetails = null,
            onRetry = null,
            onVoiceDownload = null,
            onVoiceResend = null,
            onThreadFromHere = null,
            onDelete = null,
        )

        composeRule.onNodeWithContentDescription(resText(R.string.reply_comp_reply)).assertIsDisplayed()
        composeRule.onNodeWithContentDescription(resText(R.string.qr_composables_copy)).assertIsDisplayed()
        for (absent in ACTIONS_HIDDEN_WITHOUT_A_CALLER) {
            composeRule.onNodeWithContentDescription(resText(absent)).assertDoesNotExist()
        }
    }

    private fun tapAction(labelRes: Int) {
        composeRule.onNodeWithContentDescription(resText(labelRes)).performClick()
        drain()
    }

    /** The springs and the fade are driven by the test clock; this lets both run out. */
    private fun drain() {
        composeRule.mainClock.advanceTimeBy(5_000)
        composeRule.waitForIdle()
    }

    private fun mountOverlay(
        onSelectText: (() -> Unit)? = { calls += "selectText" },
        onViewDetails: (() -> Unit)? = { calls += "viewDetails" },
        onRetry: (() -> Unit)? = null,
        onVoiceDownload: (() -> Unit)? = null,
        onVoiceResend: (() -> Unit)? = null,
        onThreadFromHere: (() -> Unit)? = null,
        onDelete: (() -> Unit)? = { calls += "delete" },
    ) {
        composeRule.setContent {
            MaterialTheme {
                ReactionModeOverlay(
                    messageId = "test-message",
                    isFromMe = false,
                    isFailed = onRetry != null,
                    messageBitmap = null,
                    messageX = 100f,
                    messageY = 400f,
                    messageWidth = 300,
                    messageHeight = 120,
                    messageContent = "Snapshot missing, text fallback",
                    onReactionSelected = { calls += "reaction:$it" },
                    onShowFullPicker = { calls += "showFullPicker" },
                    onReply = { calls += "reply" },
                    onCopy = { calls += "copy" },
                    onSelectText = onSelectText,
                    onViewDetails = onViewDetails,
                    onRetry = onRetry,
                    onVoiceDownload = onVoiceDownload,
                    onVoiceResend = onVoiceResend,
                    onDelete = onDelete,
                    onThreadFromHere = onThreadFromHere,
                    onDismissStarted = { calls += "dismissStarted" },
                    onDismiss = { calls += "dismiss" },
                )
            }
        }
        composeRule.waitForIdle()
    }

    private fun resText(id: Int): String = ApplicationProvider.getApplicationContext<Application>().getString(id)

    private companion object {
        const val HEART = "\u2764\uFE0F"

        val ACTIONS_HIDDEN_WITHOUT_A_CALLER =
            intArrayOf(
                R.string.reaction_select_text,
                R.string.reaction_details,
                R.string.call_history_retry,
                R.string.message_voice_download,
                R.string.message_voice_resend,
                R.string.thread_from_here,
                R.string.delete,
            )
    }
}
