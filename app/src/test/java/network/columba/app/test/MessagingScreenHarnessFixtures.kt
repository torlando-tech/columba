package network.columba.app.test

import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import network.columba.app.audio.VoiceMessageRecordingState
import network.columba.app.service.SyncProgress
import network.columba.app.ui.model.LocationSharingState
import network.columba.app.ui.model.MessageUi
import network.columba.app.ui.model.ThreadPillUi
import network.columba.app.ui.model.ThreadSheetUiState
import network.columba.app.viewmodel.MessagingViewModel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Stand-in for the [MessagingViewModel] [network.columba.app.ui.screens.MessagingScreen] reads.
 *
 * The screen is parameterised on its view model, so the harness classes can render it in the
 * state they want to characterize instead of the live object graph. The stub list mirrors
 * `MessagingScreenTest`'s `setup()`, so both harnesses describe one screen; the four parameters
 * are the states the characterization goldens and reachability tests branch on. Anything a test
 * needs beyond those is re-stubbed on the returned mock.
 */
object MessagingScreenHarnessFixtures {
    @Suppress("NoRelaxedMocks") // MessagingViewModel is a complex Android ViewModel with many internal behaviors
    fun messagingViewModel(
        messages: List<MessageUi> = emptyList(),
        hasContactLocation: Boolean = false,
        isVoiceMessageSupported: Boolean = true,
        voiceRecordingBlockedByCall: Boolean = false,
    ): MessagingViewModel {
        val viewModel = mockk<MessagingViewModel>(relaxed = true)

        every { viewModel.messages } returns MessagingTestFixtures.completedMessagesFlow(messages)
        every { viewModel.peerActivity } returns MutableStateFlow(null)
        every { viewModel.announceInfo } returns MutableStateFlow(null)
        every { viewModel.currentConversationHash } returns
            MutableStateFlow(MessagingTestFixtures.Constants.TEST_DESTINATION_HASH)
        every { viewModel.conversationLinkState } returns MutableStateFlow(null)
        every { viewModel.currentLinkState } returns MutableStateFlow(null)
        every { viewModel.draftText } returns MutableStateFlow(null)

        every { viewModel.selectedImageData } returns MutableStateFlow(null)
        every { viewModel.selectedImageFormat } returns MutableStateFlow(null)
        every { viewModel.selectedImageIsAnimated } returns MutableStateFlow(false)
        every { viewModel.isProcessingImage } returns MutableStateFlow(false)
        every { viewModel.isProcessingFile } returns MutableStateFlow(false)
        every { viewModel.decodedImages } returns MutableStateFlow(emptyMap())
        every { viewModel.qualitySelectionState } returns MutableStateFlow(null)
        every { viewModel.loadedImageIds } returns MutableStateFlow(emptySet())

        every { viewModel.isSyncing } returns MutableStateFlow(false)
        every { viewModel.syncProgress } returns MutableStateFlow(SyncProgress.Idle)
        every { viewModel.transferProgress } returns MutableStateFlow(emptyMap())
        every { viewModel.manualSyncResult } returns MutableSharedFlow()

        every { viewModel.isContactSaved } returns MutableStateFlow(false)
        every { viewModel.isSending } returns MutableStateFlow(false)
        every { viewModel.hasContactLocation } returns MutableStateFlow(hasContactLocation)
        every { viewModel.isTransportEnabled } returns MutableStateFlow(false)
        every { viewModel.messageFontScale } returns MutableStateFlow(1.0f)
        every { viewModel.contactToggleResult } returns MutableSharedFlow()
        every { viewModel.composerSendResult } returns MutableSharedFlow()

        every { viewModel.selectedFileAttachments } returns MutableStateFlow(emptyList())
        every { viewModel.totalAttachmentSize } returns MutableStateFlow(0)
        every { viewModel.fileAttachmentError } returns MutableSharedFlow()

        every { viewModel.contacts } returns MutableStateFlow(emptyList())
        every { viewModel.locationSharingState } returns MutableStateFlow(LocationSharingState.NONE)
        every { viewModel.locationSharingMessage } returns MutableSharedFlow()

        every { viewModel.pendingReplyTo } returns MutableStateFlow(null)
        every { viewModel.replyPreviewCache } returns MutableStateFlow(emptyMap())
        every { viewModel.reactionModeState } returns MutableStateFlow(null)
        every { viewModel.myIdentityHash } returns MutableStateFlow("my-identity-hash")
        every { viewModel.sharedImageError } returns MutableSharedFlow()

        every { viewModel.voiceRecordingState } returns MutableStateFlow(VoiceMessageRecordingState())
        every { viewModel.isVoiceMessageSupported } returns isVoiceMessageSupported
        every { viewModel.isVoiceRecordingBlockedByCall } returns MutableStateFlow(voiceRecordingBlockedByCall)

        every { viewModel.threadsEnabled } returns MutableStateFlow(false)
        every { viewModel.selectedThread } returns MutableStateFlow(null)
        every { viewModel.threadPill } returns MutableStateFlow(ThreadPillUi())
        every { viewModel.threadSheetState } returns MutableStateFlow(ThreadSheetUiState())
        every { viewModel.threadHooks } returns MutableStateFlow(emptyMap())
        every { viewModel.threadView } returns MutableStateFlow(null)
        every { viewModel.threadComposerPrefill } returns MutableSharedFlow()
        every { viewModel.threadsSettingsLoaded } returns MutableStateFlow(true)
        every { viewModel.scrollToMessageId } returns MutableStateFlow(null)

        every { viewModel.loadMessages(any(), any(), any()) } just Runs
        every { viewModel.syncFromPropagationNode() } just Runs
        every { viewModel.toggleContact() } just Runs

        return viewModel
    }
}
