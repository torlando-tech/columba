package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import network.columba.app.audio.VoiceMessagePlayerState
import network.columba.app.test.RecompositionChurn
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.churn
import network.columba.app.ui.util.FileAttachment
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B (interaction contract) for [MessageInputBar], mounted on its own rather than through
 * `MessagingScreen` (issue 169, `plan-harness.md` §1).
 *
 * `MessagingScreenTest` drives the composer as the screen wires it — with a mocked view model —
 * and covers the keyboard contract there (bare Enter sends, Shift/Ctrl+Enter do not). What a
 * screen-level mount cannot pin is the composer's own argument surface, which is exactly what a
 * `:ui` extraction moves: which of `messageText`, image, file list and voice attachment make the
 * send button live; that taps dispatch `onSendClick` once each; that the attachment toggle
 * re-labels itself from the flag it is handed; that the character counter appears only inside its
 * 100-character window; and that every preview row's remove button reports the *index* the caller
 * has to remove. All of it with recorder lambdas, no mocks.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class MessageInputBarTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    /**
     * Deterministic recomposition trigger the rendered composition reads; see
     * [RecompositionChurn]. Churn between interactions (the default) or
     * suppress with `churnState.withoutChurn { }`.
     */
    private val churnState = RecompositionChurn()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    /** What the caller of `MessageInputBar` hands the composer; the defaults are an empty draft. */
    private data class Draft(
        val messageText: String,
        val imageData: ByteArray? = null,
        val fileAttachments: List<FileAttachment> = emptyList(),
        val totalAttachmentBytes: Int = 0,
        val hasVoiceAttachment: Boolean = false,
        val voiceDurationMillis: Long? = null,
        val placeholder: String? = null,
        val isAttachmentPanelActive: Boolean = false,
    )

    /** Records every callback the composer exposes, so routing and dispatch counts are assertable. */
    private class Recorders {
        val publishedDrafts = mutableListOf<String>()
        val removedFileIndexes = mutableListOf<Int>()
        var sends = 0
        var clearedImages = 0
        var panelToggles = 0
        var voiceToggles = 0
        var voiceRemoves = 0
    }

    @Test
    fun typingInTheFieldPublishesTheDraftThroughTheCallback() {
        val rec = Recorders()
        render(Draft(messageText = ""), rec)

        composeRule.onNode(hasSetTextAction()).performTextInput(TYPED_TEXT)
        composeRule.churn(churnState) // forced recomposition between interactions (recompositional transparency)
        composeRule.waitForIdle()

        assertEquals(
            "The composer must publish exactly what the user typed",
            listOf(TYPED_TEXT),
            rec.publishedDrafts,
        )
    }

    @Test
    fun sendButtonDispatchesExactlyOncePerTap() {
        val rec = Recorders()
        render(Draft(messageText = DRAFT_TEXT), rec)

        val send = composeRule.onNodeWithContentDescription(SEND_LABEL)
        repeat(TAPS) {
            send.performClick()
            composeRule.churn(churnState) // forced recomposition between interactions (recompositional transparency)
        }

        assertEquals("No tap may be swallowed, none may double-send", TAPS, rec.sends)
    }

    @Test
    fun whitespaceOnlyDraftLeavesSendDisabled() {
        render(Draft(messageText = "   "))

        composeRule.onNodeWithContentDescription(SEND_LABEL).assertIsNotEnabled()
    }

    @Test
    fun voiceAttachmentMakesAnEmptyDraftSendable() {
        val rec = Recorders()
        render(Draft(messageText = "", hasVoiceAttachment = true), rec)

        composeRule.onNodeWithContentDescription(SEND_LABEL).performClick()
        composeRule.churn(churnState) // forced recomposition between interactions (recompositional transparency)

        assertEquals("A recorded voice note is a sendable message on its own", 1, rec.sends)
    }

    @Test
    fun fileAttachmentMakesAnEmptyDraftSendable() {
        val rec = Recorders()
        render(
            Draft(
                messageText = "",
                fileAttachments = listOf(attachment("log.txt", "text/plain")),
                totalAttachmentBytes = PAYLOAD_BYTES,
            ),
            rec,
        )

        composeRule.onNodeWithContentDescription(SEND_LABEL).performClick()
        composeRule.churn(churnState) // forced recomposition between interactions (recompositional transparency)

        assertEquals("A picked file is a sendable message on its own", 1, rec.sends)
    }

    @Test
    fun attachedImageMakesAnEmptyDraftSendableAndClearingItIsRouted() {
        val rec = Recorders()
        render(Draft(messageText = "", imageData = ByteArray(IMAGE_BYTE_SIZE)), rec)

        composeRule.onNodeWithText("Image attached (2 KB)").assertIsDisplayed()
        composeRule.onNodeWithContentDescription(SEND_LABEL).performClick()
        composeRule.churn(churnState) // forced recomposition between interactions (recompositional transparency)
        assertEquals(1, rec.sends)

        composeRule.onNodeWithContentDescription("Remove image").performClick()
        composeRule.churn(churnState) // forced recomposition between interactions (recompositional transparency)
        assertEquals(1, rec.clearedImages)
    }

    @Test
    fun attachmentButtonOffersAttachmentsWhileThePanelIsClosed() {
        val rec = Recorders()
        render(Draft(messageText = DRAFT_TEXT), rec)

        composeRule.onNodeWithContentDescription("Attach").performClick()
        composeRule.churn(churnState) // forced recomposition between interactions (recompositional transparency)

        assertEquals(1, rec.panelToggles)
    }

    @Test
    fun attachmentButtonBecomesTheCloseActionWhileThePanelIsOpen() {
        render(Draft(messageText = DRAFT_TEXT, isAttachmentPanelActive = true))

        composeRule.onNodeWithContentDescription("Close attachments").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Attach").assertDoesNotExist()
    }

    @Test
    fun threadPlaceholderReplacesTheDefaultComposerHint() {
        render(Draft(messageText = "", placeholder = THREAD_PLACEHOLDER))

        composeRule.onNodeWithText(THREAD_PLACEHOLDER).assertIsDisplayed()
        composeRule.onNodeWithText(DEFAULT_HINT).assertDoesNotExist()
    }

    @Test
    fun draftNearTheCharacterLimitShowsTheRemainingCount() {
        render(Draft(messageText = "x".repeat(MAX_MESSAGE_LENGTH - NEAR_LIMIT)))

        composeRule.onNodeWithText("$NEAR_LIMIT characters remaining").assertIsDisplayed()
    }

    @Test
    fun shortDraftShowsNoCounterAtAll() {
        render(Draft(messageText = DRAFT_TEXT))

        composeRule
            .onNodeWithText("${MAX_MESSAGE_LENGTH - DRAFT_TEXT.length} characters remaining")
            .assertDoesNotExist()
    }

    @Test
    fun voicePreviewInsideTheComposerRoutesBothOfItsActions() {
        val rec = Recorders()
        render(
            Draft(
                messageText = "",
                hasVoiceAttachment = true,
                voiceDurationMillis = VOICE_DURATION_MILLIS,
            ),
            rec,
        )

        composeRule.onNodeWithText("0:00 of 0:05").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Play voice message").performClick()
        composeRule.churn(churnState) // forced recomposition between interactions (recompositional transparency)
        composeRule.onNodeWithContentDescription("Remove recording").performClick()
        composeRule.churn(churnState) // forced recomposition between interactions (recompositional transparency)

        assertEquals(1, rec.voiceToggles)
        assertEquals(1, rec.voiceRemoves)
    }

    @Test
    fun fileAttachmentRemoveReportsTheRemovedIndex() {
        val rec = Recorders()
        render(
            Draft(
                messageText = "",
                fileAttachments =
                    listOf(
                        attachment("photo.jpg", "image/jpeg"),
                        attachment("log.txt", "text/plain"),
                    ),
                totalAttachmentBytes = 2 * PAYLOAD_BYTES,
            ),
            rec,
        )

        composeRule.onNodeWithContentDescription("Remove log.txt").performClick()
        composeRule.churn(churnState) // forced recomposition between interactions (recompositional transparency)

        assertEquals(
            "The chip must report its own position, not the first one",
            listOf(1),
            rec.removedFileIndexes,
        )
    }

    @Test
    fun enterOnAnEmptyDraftNeitherSendsNorTypesANewline() {
        val rec = Recorders()
        render(Draft(messageText = ""), rec)

        val field = composeRule.onNode(hasSetTextAction())
        field.requestFocus()
        composeRule.churn(churnState) // forced recomposition between interactions (recompositional transparency)
        field.performKeyInput { pressKey(Key.Enter) }
        composeRule.waitForIdle()

        assertEquals("An empty draft must not send, and Enter must not type a newline", 0, rec.sends)
        composeRule.onNodeWithText(DEFAULT_HINT).assertIsDisplayed()
    }

    private fun render(
        draft: Draft,
        rec: Recorders = Recorders(),
    ) {
        composeRule.setContent {
            // Read so a churn bump recomposes the composer with the same
            // arguments — the shape of an ordinary caller recomposition.
            @Suppress("UNUSED_EXPRESSION")
            churnState.tick
            MessageInputBar(
                messageText = draft.messageText,
                onMessageTextChange = { rec.publishedDrafts.add(it) },
                selectedImageData = draft.imageData,
                selectedImageIsAnimated = false,
                onImageContentReceived = { _, _, _ -> },
                onClearImage = { rec.clearedImages++ },
                selectedFileAttachments = draft.fileAttachments,
                totalAttachmentSize = draft.totalAttachmentBytes,
                onRemoveFileAttachment = { rec.removedFileIndexes.add(it) },
                hasVoiceAttachment = draft.hasVoiceAttachment,
                voiceAttachmentDurationMillis = draft.voiceDurationMillis,
                voicePreviewState = VoiceMessagePlayerState(),
                onVoicePreviewToggle = { rec.voiceToggles++ },
                onRemoveVoiceAttachment = { rec.voiceRemoves++ },
                onSendClick = { rec.sends++ },
                isSending = false,
                onAttachmentPanelToggle = { rec.panelToggles++ },
                isAttachmentPanelActive = draft.isAttachmentPanelActive,
                placeholder = draft.placeholder,
            )
        }
        composeRule.waitForIdle()
    }

    private fun attachment(
        filename: String,
        mimeType: String,
    ) = FileAttachment(
        filename = filename,
        data = ByteArray(PAYLOAD_BYTES),
        mimeType = mimeType,
        sizeBytes = PAYLOAD_BYTES,
    )

    private companion object {
        const val SEND_LABEL = "Send message"
        const val DEFAULT_HINT = "Type a message..."
        const val THREAD_PLACEHOLDER = "Reply in this thread"
        const val TYPED_TEXT = "on the ridge"
        const val DRAFT_TEXT = "Copy that"
        const val TAPS = 2
        const val IMAGE_BYTE_SIZE = 2 * 1024
        const val PAYLOAD_BYTES = 128
        const val VOICE_DURATION_MILLIS = 5_000L
        const val MAX_MESSAGE_LENGTH = 10_000
        const val NEAR_LIMIT = 50
    }
}
