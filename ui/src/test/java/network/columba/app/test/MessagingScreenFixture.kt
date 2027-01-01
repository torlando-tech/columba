package network.columba.app.test

import androidx.compose.runtime.Composable
import android.net.Uri
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.paging.PagingData
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import network.columba.app.audio.VoiceMessageFormat
import network.columba.app.audio.VoiceMessageRecordingState
import network.columba.app.domain.model.LinkState
import network.columba.app.rns.api.model.TransferProgressUpdate
import network.columba.app.service.SyncProgress
import network.columba.app.ui.model.CodecProfile
import network.columba.app.ui.model.DecodedImageResult
import network.columba.app.ui.model.ImageCompressionPreset
import network.columba.app.ui.model.LocationSharingState
import network.columba.app.ui.model.MessageUi
import network.columba.app.ui.model.ReplyPreviewUi
import network.columba.app.ui.model.ThreadHookUi
import network.columba.app.ui.model.ThreadPillUi
import network.columba.app.ui.model.ThreadSheetUiState
import network.columba.app.ui.model.ThreadViewUi
import network.columba.app.ui.util.FileAttachment
import network.columba.app.viewmodel.ComposerSendResult
import network.columba.app.viewmodel.ContactToggleResult
import network.columba.app.viewmodel.MessagingScreenActions
import network.columba.app.viewmodel.MessagingScreenFlows
import network.columba.app.viewmodel.MessagingScreenState
import network.columba.app.viewmodel.QualitySelectionState
import network.columba.app.viewmodel.ReactionModeState
import network.columba.app.viewmodel.UiMessage
import network.columba.app.data.db.entity.PeerActivityEntity

/**
 * State the [network.columba.app.ui.screens.MessagingScreen] harness renders
 * with, plus the recorded calls the screen's interaction contract asserts
 * against.
 *
 * The screen takes state + callbacks only (its ViewModels stay in :app and are
 * wired at the navigation call site), so a harness test renders it with the
 * state it wants to characterize instead of a live object graph. The
 * flow-backed fields mirror the MessagingViewModel members the tests used to
 * stub; recorded lists replace `verify { }` blocks.
 */
class MessagingScreenFixture {
    /**
     * Deterministic recomposition trigger the rendered composition reads; see
     * [RecompositionChurn]. Call [churn] between interactions (the default)
     * or suppress with `churn.withoutChurn { }`.
     */
    val churn = RecompositionChurn()

    /** Times `render` ran; a churn must increment it (tests assert this). */
    var renderRuns: Int = 0

    /**
     * Forces one recomposition of the rendered screen and waits for it to
     * settle: the churn contract — recomposition must be observationally
     * silent except for changes the state itself requires. No-op inside
     * `churn.withoutChurn { }`.
     */
    fun churn(rule: ComposeTestRule) = rule.churn(churn)

    // ---- flow-backed state (mutate `.value`, also mid-test) ----
    val peerActivity = MutableStateFlow<PeerActivityEntity?>(null)
    val currentConversationHash = MutableStateFlow<String?>(MessagingTestFixtures.Constants.TEST_DESTINATION_HASH)
    val conversationLinkState = MutableStateFlow<LinkState?>(null)
    val currentLinkState = MutableStateFlow<LinkState?>(null)
    val threadsEnabled = MutableStateFlow(false)
    val threadsSettingsLoaded = MutableStateFlow(true)
    val selectedThread = MutableStateFlow<String?>(null)
    val threadPill = MutableStateFlow(ThreadPillUi())
    val threadSheetState = MutableStateFlow(ThreadSheetUiState())
    val threadHooks = MutableStateFlow<Map<String, ThreadHookUi>>(emptyMap())
    val threadView = MutableStateFlow<ThreadViewUi?>(null)
    val scrollToMessageId = MutableStateFlow<String?>(null)
    val firstOutboundId = MutableStateFlow<String?>(null)
    val draftText = MutableStateFlow<String?>(null)
    val isSyncing = MutableStateFlow(false)
    val syncProgress = MutableStateFlow(SyncProgress.Idle)
    val transferProgress = MutableStateFlow<Map<String, TransferProgressUpdate>>(emptyMap())
    val isContactSaved = MutableStateFlow(false)
    val isSending = MutableStateFlow(false)
    val hasContactLocation = MutableStateFlow(false)
    val isTransportEnabled = MutableStateFlow(false)
    val messageFontScale = MutableStateFlow(1.0f)
    val myIdentityHash = MutableStateFlow<String?>("my-identity-hash")
    val selectedImageData = MutableStateFlow<ByteArray?>(null)
    val selectedImageFormat = MutableStateFlow<String?>(null)
    val selectedImageIsAnimated = MutableStateFlow(false)
    val isProcessingImage = MutableStateFlow(false)
    val isProcessingFile = MutableStateFlow(false)
    val selectedFileAttachments = MutableStateFlow<List<FileAttachment>>(emptyList())
    val totalAttachmentSize = MutableStateFlow(0)
    val loadedImageIds = MutableStateFlow<Set<String>>(emptySet())
    val decodedImages = MutableStateFlow<Map<String, DecodedImageResult>>(emptyMap())
    val locationSharingState = MutableStateFlow(LocationSharingState.NONE)
    val pendingReplyTo = MutableStateFlow<ReplyPreviewUi?>(null)
    var replyPreviewCache = MutableStateFlow<Map<String, ReplyPreviewUi>>(emptyMap())
    val reactionModeState = MutableStateFlow<ReactionModeState?>(null)
    val qualitySelectionState = MutableStateFlow<QualitySelectionState?>(null)
    val voiceRecordingState = MutableStateFlow(VoiceMessageRecordingState())
    val isVoiceRecordingBlockedByCall = MutableStateFlow(false)
    /** Stand-in for the boolean VM property; set before rendering. */
    var isVoiceMessageSupported: Boolean = true

    // ---- event flows (tests may emit into these mid-test) ----
    var manualSyncResult = MutableSharedFlow<network.columba.app.service.SyncResult>()
    var contactToggleResult = MutableSharedFlow<ContactToggleResult>()
    var composerSendResult = MutableSharedFlow<ComposerSendResult>()
    var fileAttachmentError = MutableSharedFlow<UiMessage>()
    var sharedImageError = MutableSharedFlow<UiMessage>()
    var locationSharingMessage = MutableSharedFlow<UiMessage>()
    var threadComposerPrefill =
        MutableSharedFlow<network.columba.app.ui.model.ThreadComposerPrefill>()

    /** Paging flow the screen renders; set before rendering (matches the old VM stubs). */
    var messages: Flow<PagingData<MessageUi>> = flowOf(PagingData.empty())

    // ---- behavior hooks (replace coEvery stubs) ----
    var saveVoiceResult: Boolean = false
    var isVoicePayloadAvailableResult: Boolean = false
    var getRecommendedCodecProfileResult: CodecProfile = CodecProfile.DEFAULT

    // ---- behavior hooks (replace answers-block stubs) ----
    var enterReactionModeBehavior: (
        (
            messageId: String,
            scrollIndex: Int,
            isFromMe: Boolean,
            isFailed: Boolean,
            messageBitmap: androidx.compose.ui.graphics.ImageBitmap?,
            messageX: Float,
            messageY: Float,
            messageWidth: Int,
            messageHeight: Int,
        ) -> Unit
    )? = null
    var exitReactionModeBehavior: (() -> Unit)? = null

    // ---- recorded calls (replace verify blocks) ----
    val requestCancelVoiceRecordingCalls = mutableListOf<Unit>()
    val requestCancelActiveVoiceRecordingCalls = mutableListOf<Unit>()
    val onDraftTextChangedCalls = mutableListOf<String>()
    val requestStartVoiceRecordingCalls = mutableListOf<VoiceMessageFormat>()
    val syncFromPropagationNodeCalls = mutableListOf<Unit>()
    val toggleContactCalls = mutableListOf<Unit>()
    val sendMessageCalls = mutableListOf<Pair<String, String>>()
    val clearSelectedImageCalls = mutableListOf<Unit>()
    val loadMessagesCalls = mutableListOf<Triple<String, String?, String?>>()
    val loadImageAsyncCalls = mutableListOf<Pair<String, String?>>()
    val clearReplyToCalls = mutableListOf<Unit>()
    val loadReplyPreviewAsyncCalls = mutableListOf<Pair<String, String>>()
    val selectThreadCalls = mutableListOf<String?>()
    val setReplyToCalls = mutableListOf<String>()
    val openMainAtMessageCalls = mutableListOf<String>()
    val resendVoiceMessageCalls = mutableListOf<String>()
    val retryFailedMessageCalls = mutableListOf<String>()
    val saveVoiceCalls = mutableListOf<Triple<android.content.Context?, String, android.net.Uri>>()

    @Composable
    fun render(
        destinationHash: String,
        peerName: String,
        onBackClick: () -> Unit = {},
        onPeerClick: () -> Unit = {},
        onViewMessageDetails: (messageId: String) -> Unit = {},
        onVoiceCall: (profileCode: Int) -> Unit = {},
        onLocateOnMap: (peerHash: String) -> Unit = {},
        onUpdatePyxisPackage: (Uri) -> Unit = {},
        fromNotification: Boolean = false,
        notificationEventId: Long = 0L,
        initialThreadId: String? = null,
        initialThreadTitle: String? = null,
    ) {
        // Read so a churn bump recomposes the whole render body, rebuilding
        // every parameter object the screen receives — the shape of the
        // ordinary state change a real caller's recomposition produces.
        @Suppress("UNUSED_EXPRESSION")
        churn.tick
        renderRuns++
        val state =
            MessagingScreenState(
                currentConversationHash = currentConversationHash.collectAsState().value,
                peerActivity = peerActivity.collectAsState().value,
                conversationLinkState = conversationLinkState.collectAsState().value,
                currentLinkState = currentLinkState.collectAsState().value,
                threadsEnabled = threadsEnabled.collectAsState().value,
                threadsSettingsLoaded = threadsSettingsLoaded.collectAsState().value,
                selectedThread = selectedThread.collectAsState().value,
                threadPill = threadPill.collectAsState().value,
                threadSheetState = threadSheetState.collectAsState().value,
                threadHooks = threadHooks.collectAsState().value,
                threadView = threadView.collectAsState().value,
                scrollToMessageId = scrollToMessageId.collectAsState().value,
                draftText = draftText.collectAsState().value,
                firstOutboundId = firstOutboundId.collectAsState().value,
                isSyncing = isSyncing.collectAsState().value,
                syncProgress = syncProgress.collectAsState().value,
                transferProgress = transferProgress.collectAsState().value,
                isContactSaved = isContactSaved.collectAsState().value,
                isSending = isSending.collectAsState().value,
                hasContactLocation = hasContactLocation.collectAsState().value,
                isTransportEnabled = isTransportEnabled.collectAsState().value,
                messageFontScale = messageFontScale.collectAsState().value,
                myIdentityHash = myIdentityHash.collectAsState().value,
                selectedImageData = selectedImageData.collectAsState().value,
                selectedImageFormat = selectedImageFormat.collectAsState().value,
                selectedImageIsAnimated = selectedImageIsAnimated.collectAsState().value,
                isProcessingImage = isProcessingImage.collectAsState().value,
                isProcessingFile = isProcessingFile.collectAsState().value,
                selectedFileAttachments = selectedFileAttachments.collectAsState().value,
                totalAttachmentSize = totalAttachmentSize.collectAsState().value,
                loadedImageIds = loadedImageIds.collectAsState().value,
                decodedImages = decodedImages.collectAsState().value,
                locationSharingState = locationSharingState.collectAsState().value,
                pendingReplyTo = pendingReplyTo.collectAsState().value,
                replyPreviewCache = replyPreviewCache.collectAsState().value,
                reactionModeState = reactionModeState.collectAsState().value,
                qualitySelectionState = qualitySelectionState.collectAsState().value,
                voiceRecordingState = voiceRecordingState.collectAsState().value,
                isVoiceRecordingBlockedByCall = isVoiceRecordingBlockedByCall.collectAsState().value,
                isVoiceMessageSupported = isVoiceMessageSupported,
            )
        network.columba.app.ui.screens.MessagingScreen(
            destinationHash = destinationHash,
            peerName = peerName,
            onBackClick = onBackClick,
            onPeerClick = onPeerClick,
            onViewMessageDetails = onViewMessageDetails,
            onVoiceCall = onVoiceCall,
            onLocateOnMap = onLocateOnMap,
            onUpdatePyxisPackage = onUpdatePyxisPackage,
            fromNotification = fromNotification,
            notificationEventId = notificationEventId,
            initialThreadId = initialThreadId,
            initialThreadTitle = initialThreadTitle,
            state = state,
            flows =
                MessagingScreenFlows(
                    messages = messages,
                    manualSyncResult = manualSyncResult,
                    contactToggleResult = contactToggleResult,
                    composerSendResult = composerSendResult,
                    fileAttachmentError = fileAttachmentError,
                    sharedImageError = sharedImageError,
                    locationSharingMessage = locationSharingMessage,
                    threadComposerPrefill = threadComposerPrefill,
                ),
            actions =
                MessagingScreenActions(
                    onConversationVisible = { destinationHash ->
                        onConversationVisibleCalls += destinationHash
                    },
                    loadMessages = { hash, name, thread ->
                        loadMessagesCalls += Triple(hash, name, thread)
                    },
                    selectThread = { thread -> selectThreadCalls += thread },
                    openMainAtMessage = { id -> openMainAtMessageCalls += id },
                    startNewThread = {
                        startNewThreadCalls += Unit
                        startNewThreadResult
                    },
                    markAsRead = { hash -> markAsReadCalls += hash },
                    clearScrollToMessage = { clearScrollToMessageCalls += Unit },
                    toggleContact = { toggleContactCalls += Unit },
                    syncFromPropagationNode = { syncFromPropagationNodeCalls += Unit },
                    loadImageAsync = { id, json -> loadImageAsyncCalls += Pair(id, json) },
                    loadReplyPreviewAsync = { id, reply -> loadReplyPreviewAsyncCalls += Pair(id, reply) },
                    setReplyTo = { id -> setReplyToCalls += id },
                    clearReplyTo = { clearReplyToCalls += Unit },
                    sendMessage = { hash, text -> sendMessageCalls += Pair(hash, text) },
                    clearSelectedImage = { clearSelectedImageCalls += Unit },
                    requestStartVoiceRecording = { format -> requestStartVoiceRecordingCalls += format },
                    requestCancelVoiceRecording = { requestCancelVoiceRecordingCalls += Unit },
                    requestCancelActiveVoiceRecording = { requestCancelActiveVoiceRecordingCalls += Unit },
                    onDraftTextChanged = { onDraftTextChangedCalls += it },
                    saveVoice = { context, messageId, uri ->
                        saveVoiceCalls += Triple(context, messageId, uri)
                        saveVoiceResult
                    },
                    isVoicePayloadAvailable = { _ -> isVoicePayloadAvailableResult },
                    resendVoiceMessage = { id -> resendVoiceMessageCalls += id },
                    retryFailedMessage = { id -> retryFailedMessageCalls += id },
                    enterReactionMode = { id, idx, fromMe, failed, bitmap, x, y, w, h ->
                        enterReactionModeBehavior?.invoke(id, idx, fromMe, failed, bitmap, x, y, w, h)
                    },
                    exitReactionMode = {
                        exitReactionModeCalls += Unit
                        exitReactionModeBehavior?.invoke()
                    },
                    getRecommendedCodecProfile = { getRecommendedCodecProfileResult },
                ),
        )
    }

    val onConversationVisibleCalls = mutableListOf<String>()
    val startNewThreadCalls = mutableListOf<Unit>()
    val markAsReadCalls = mutableListOf<String>()
    val clearScrollToMessageCalls = mutableListOf<Unit>()
    val exitReactionModeCalls = mutableListOf<Unit>()
    var startNewThreadResult: String = "new-thread-hex"

}
