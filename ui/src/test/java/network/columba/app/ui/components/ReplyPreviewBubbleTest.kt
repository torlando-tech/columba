package network.columba.app.ui.components

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import network.columba.app.ui.R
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
 * Layer B (interaction contract) for [ReplyPreviewBubble], mounted alone rather than inside a
 * message row in `MessagingScreen` (issue 161, `plan-harness.md` §1).
 *
 * `MessagingTextGoldenTest` renders this bubble for text goldens; nothing pinned its one callback
 * or the content branch, which is where the privacy contract lives: when the original was deleted,
 * the bubble must show the placeholder and must not leak the stored preview it is still handed.
 * The remaining branches are the three ways a preview says what it quotes — image marker, file
 * marker with its name, or the generic label when there is neither text nor attachment.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ReplyPreviewBubbleTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private var jumps = 0

    @Test
    fun oneTapOnTheQuotedText_jumpsToTheOriginalOnce() {
        mount(preview(contentPreview = "the original line"))

        composeRule.onNodeWithText("the original line").performClick()
        composeRule.waitForIdle()

        assertEquals(1, jumps)
    }

    @Test
    fun receivedReply_showsWhoSaidWhat() {
        mount(preview(senderName = "Milo", contentPreview = "on the relay"))

        composeRule.onNodeWithText("Milo").assertIsDisplayed()
        composeRule.onNodeWithText("on the relay").assertIsDisplayed()
    }

    @Test
    fun deletedOriginal_showsThePlaceholderAndNeverTheStoredPreview() {
        mount(
            preview(
                senderName = "Milo",
                contentPreview = "the text that was deleted",
                isDeletedPlaceholder = true,
            ),
        )

        composeRule.onNodeWithText(resText(R.string.message_deleted)).assertIsDisplayed()
        composeRule.onNodeWithText("the text that was deleted").assertDoesNotExist()
    }

    @Test
    fun imageReply_marksTheImageAndSuppressesTheGenericLabel() {
        mount(preview(senderName = "Milo", contentPreview = "", hasImage = true))

        composeRule.onNodeWithContentDescription(resText(R.string.reply_comp_image)).assertIsDisplayed()
        composeRule.onNodeWithContentDescription(resText(R.string.attachment_file)).assertDoesNotExist()
        composeRule.onNodeWithText(resText(R.string.reply_comp_message)).assertDoesNotExist()
    }

    @Test
    fun fileAttachmentReply_showsTheFileMarkerAndItsName() {
        mount(
            preview(
                senderName = "Milo",
                contentPreview = "",
                hasFileAttachment = true,
                firstFileName = "plan.pdf",
            ),
        )

        composeRule.onNodeWithContentDescription(resText(R.string.attachment_file)).assertIsDisplayed()
        composeRule.onNodeWithText("plan.pdf").assertIsDisplayed()
        composeRule.onNodeWithContentDescription(resText(R.string.reply_comp_image)).assertDoesNotExist()
    }

    @Test
    fun replyWithNeitherTextNorAttachment_fallsBackToTheGenericLabel() {
        mount(preview(senderName = "Milo", contentPreview = ""))

        composeRule.onNodeWithText(resText(R.string.reply_comp_message)).assertIsDisplayed()
    }

    private fun preview(
        senderName: String = "Milo",
        contentPreview: String = "quoted",
        hasImage: Boolean = false,
        hasFileAttachment: Boolean = false,
        firstFileName: String? = null,
        isDeletedPlaceholder: Boolean = false,
    ) = ReplyPreviewUi(
        messageId = "msg-1",
        senderName = senderName,
        contentPreview = contentPreview,
        hasImage = hasImage,
        hasFileAttachment = hasFileAttachment,
        firstFileName = firstFileName,
        isDeletedPlaceholder = isDeletedPlaceholder,
    )

    private fun mount(replyPreview: ReplyPreviewUi) {
        composeRule.setContent {
            MaterialTheme {
                ReplyPreviewBubble(
                    replyPreview = replyPreview,
                    isFromMe = false,
                    onClick = { jumps++ },
                )
            }
        }
        composeRule.waitForIdle()
    }

    private fun resText(id: Int): String = ApplicationProvider.getApplicationContext<Application>().getString(id)
}
