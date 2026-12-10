package network.columba.app.ui.components

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.ui.model.ReplyPreviewUi
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B (interaction contract) for [ReplyInputBar] — the "Replying to …" strip that sits above
 * the composer while a reply is being drafted (issue 169, `plan-harness.md` §1).
 *
 * `ReplyComponentsTest` proves each individual piece of the strip is present for each input flag,
 * and that one tap on the close icon calls `onCancelReply`. Two contracts stay unpinned there, and
 * both are the ones a user feels: the strip is a *display*, so nothing in it but the close icon
 * may consume a tap (an accidental tap-to-dismiss inside a wide preview row is a real regression
 * class), and the file and photo states are announced to accessibility by their own icons, which
 * the text-only assertions never look at. This file pins icon-for-state, tap-exclusivity, and one
 * dispatch per tap.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ReplyInputBarTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun photoReplyAnnouncesItselfWithTheImageIconAndThePhotoLabel() {
        render(ReplyPreviewUi(messageId = "m1", senderName = SENDER, contentPreview = "", hasImage = true))

        composeRule.onNodeWithText("Photo").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Image").assertIsDisplayed()
        composeRule
            .onAllNodesWithContentDescription("File")
            .assertCountEquals(0)
    }

    @Test
    fun fileReplyShowsTheFileNameAlongsideTheQuotedTextAndItsIcon() {
        render(
            ReplyPreviewUi(
                messageId = "m2",
                senderName = SENDER,
                contentPreview = QUOTED_TEXT,
                hasFileAttachment = true,
                firstFileName = FILE_NAME,
            ),
        )

        composeRule.onNodeWithText(FILE_NAME).assertIsDisplayed()
        composeRule.onNodeWithText(QUOTED_TEXT).assertIsDisplayed()
        composeRule.onNodeWithContentDescription("File").assertIsDisplayed()
    }

    @Test
    fun onlyTheCloseButtonCarriesTheCancelAction() {
        var cancelled = 0
        render(
            ReplyPreviewUi(messageId = "m3", senderName = SENDER, contentPreview = QUOTED_TEXT),
            onCancelReply = { cancelled++ },
        )

        composeRule.onNodeWithText("Replying to $SENDER").assertHasNoClickAction()
        composeRule.onNodeWithText(QUOTED_TEXT).assertHasNoClickAction()
        assertEquals("A tap on the preview itself must not dismiss the reply", 0, cancelled)

        composeRule.onNodeWithContentDescription("Cancel reply").performClick()
        assertEquals(1, cancelled)
    }

    @Test
    fun everyTapOnTheCloseButtonCancelsExactlyOnce() {
        var cancelled = 0
        render(
            ReplyPreviewUi(messageId = "m4", senderName = SENDER, contentPreview = QUOTED_TEXT),
            onCancelReply = { cancelled++ },
        )

        repeat(TAPS) { composeRule.onNodeWithContentDescription("Cancel reply").performClick() }

        assertEquals("No tap may be swallowed and none may double-cancel", TAPS, cancelled)
    }

    private fun render(
        replyPreview: ReplyPreviewUi,
        onCancelReply: () -> Unit = {},
    ) {
        composeRule.setContent {
            MaterialTheme {
                ReplyInputBar(
                    replyPreview = replyPreview,
                    onCancelReply = onCancelReply,
                )
            }
        }
        composeRule.waitForIdle()
    }

    private companion object {
        const val SENDER = "Nadia"
        const val QUOTED_TEXT = "Meet at the ridge"
        const val FILE_NAME = "topo-map.webp"
        const val TAPS = 3
    }
}
