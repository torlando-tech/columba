package network.columba.app.viewmodel

import android.content.Context
import android.net.Uri
import androidx.compose.ui.graphics.ImageBitmap
import androidx.paging.PagingData
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import network.columba.app.audio.VoiceMessageFormat
import network.columba.app.audio.VoiceMessageRecordingState
import network.columba.app.data.db.entity.PeerActivityEntity
import network.columba.app.domain.model.LinkState
import network.columba.app.rns.api.model.TransferProgressUpdate
import network.columba.app.service.SyncProgress
import network.columba.app.service.SyncResult
import network.columba.app.ui.model.CodecProfile
import network.columba.app.ui.model.DecodedImageResult
import network.columba.app.ui.model.ImageCompressionPreset
import network.columba.app.ui.model.LocationSharingState
import network.columba.app.ui.model.MessageUi
import network.columba.app.ui.model.ReplyPreviewUi
import network.columba.app.ui.model.SharingDuration
import network.columba.app.ui.model.ThreadComposerPrefill
import network.columba.app.ui.model.ThreadHookUi
import network.columba.app.ui.model.ThreadPillUi
import network.columba.app.ui.model.ThreadSheetUiState
import network.columba.app.ui.model.ThreadViewUi
import network.columba.app.ui.util.FileAttachment

/**
 * Precomputed UI state for [network.columba.app.ui.screens.MessagingScreen].
 *
 * The screen takes state + callbacks only (its ViewModels stay in :app and are
 * wired at the navigation call site), so the call site collects the VM flows
 * and constructs this snapshot. Field names mirror the MessagingViewModel
 * members they were collected from.
 */
@Suppress("LongParameterList") // mirrors the VM surface the state+callbacks seam hoisted
data class MessagingScreenState(
    val currentConversationHash: String? = null,
    val peerActivity: PeerActivityEntity? = null,
    val conversationLinkState: LinkState? = null,
    val currentLinkState: LinkState? = null,
    val threadsEnabled: Boolean = false,
    val threadsSettingsLoaded: Boolean = true,
    val selectedThread: String? = null,
    val threadPill: ThreadPillUi = ThreadPillUi(),
    val threadSheetState: ThreadSheetUiState = ThreadSheetUiState(),
    val threadHooks: Map<String, ThreadHookUi> = emptyMap(),
    val threadView: ThreadViewUi? = null,
    val scrollToMessageId: String? = null,
    val draftText: String? = null,
    val firstOutboundId: String? = null,
    val isSyncing: Boolean = false,
    val syncProgress: SyncProgress = SyncProgress.Idle,
    val transferProgress: Map<String, TransferProgressUpdate> = emptyMap(),
    val isContactSaved: Boolean = false,
    val isSending: Boolean = false,
    val hasContactLocation: Boolean = false,
    val isTransportEnabled: Boolean = false,
    val messageFontScale: Float = 1f,
    val myIdentityHash: String? = null,
    val selectedImageData: ByteArray? = null,
    val selectedImageFormat: String? = null,
    val selectedImageIsAnimated: Boolean = false,
    val isProcessingImage: Boolean = false,
    val isProcessingFile: Boolean = false,
    val selectedFileAttachments: List<FileAttachment> = emptyList(),
    val totalAttachmentSize: Int = 0,
    val loadedImageIds: Set<String> = emptySet(),
    val decodedImages: Map<String, DecodedImageResult> = emptyMap(),
    val locationSharingState: LocationSharingState = LocationSharingState.NONE,
    val pendingReplyTo: ReplyPreviewUi? = null,
    val replyPreviewCache: Map<String, ReplyPreviewUi> = emptyMap(),
    val reactionModeState: ReactionModeState? = null,
    val qualitySelectionState: QualitySelectionState? = null,
    val voiceRecordingState: VoiceMessageRecordingState = VoiceMessageRecordingState(),
    val isVoiceRecordingBlockedByCall: Boolean = false,
    val isVoiceMessageSupported: Boolean = true,
    val pendingSharedText: String? = null,
    val pendingSharedImages: List<Uri> = emptyList(),
) 


/**
 * The event flows [network.columba.app.ui.screens.MessagingScreen] collects.
 *
 * One object rather than eight parameters: the screen's compiled method needed
 * more than 256 registers, where R8 miscompiled it and ART refused to load the
 * class. Add new flows here, not to the screen's signature. Call sites should
 * `remember` the instance so the screen can still skip recomposition.
 */
class MessagingScreenFlows(
    val messages: Flow<PagingData<MessageUi>> = flowOf(PagingData.empty()),
    val manualSyncResult: Flow<SyncResult> = emptyFlow(),
    val contactToggleResult: Flow<ContactToggleResult> = emptyFlow(),
    val composerSendResult: Flow<ComposerSendResult> = emptyFlow(),
    val fileAttachmentError: Flow<UiMessage> = emptyFlow(),
    val sharedImageError: Flow<UiMessage> = emptyFlow(),
    val locationSharingMessage: Flow<UiMessage> = emptyFlow(),
    val threadComposerPrefill: Flow<ThreadComposerPrefill> = emptyFlow(),
)

/**
 * Action callbacks for [network.columba.app.ui.screens.MessagingScreen]; the
 * call site forwards each to the MessagingViewModel. Defaults are no-ops so
 * previews and harness fixtures can render the screen without a live VM.
 */
@Suppress("LongParameterList") // mirrors the VM surface the state+callbacks seam hoisted
class MessagingScreenActions(
    val onConversationVisible: (destinationHash: String) -> Unit = {},
    val loadMessages: (destinationHash: String, peerName: String?, entryThreadId: String?) -> Unit = { _, _, _ -> },
    val selectThread: (threadIdHex: String?) -> Unit = {},
    val startNewThread: () -> String = { "" },
    val startThreadFromMessage: (rootMessageId: String, rootContent: String) -> Unit = { _, _ -> },
    val renameThread: (threadIdHex: String, title: String?) -> Unit = { _, _ -> },
    val markThreadRead: (threadIdHex: String) -> Unit = {},
    val archiveThreads: (threadIdHexes: List<String>) -> Unit = {},
    val unarchiveThreads: (threadIdHexes: List<String>) -> Unit = {},
    val deleteThread: (threadIdHex: String) -> Unit = {},
    val openMainAtMessage: (messageId: String) -> Unit = {},
    val markAsRead: (destinationHash: String) -> Unit = {},
    val clearScrollToMessage: () -> Unit = {},
    val saveMessageFontScale: (scale: Float) -> Unit = {},
    val enterReactionMode: (
        messageId: String,
        scrollIndex: Int,
        isFromMe: Boolean,
        isFailed: Boolean,
        messageBitmap: ImageBitmap?,
        messageX: Float,
        messageY: Float,
        messageWidth: Int,
        messageHeight: Int,
    ) -> Unit = { _, _, _, _, _, _, _, _, _ -> },
    val exitReactionMode: () -> Unit = {},
    val showOriginalMessage: () -> Unit = {},
    val setReplyTo: (messageId: String) -> Unit = {},
    val clearReplyTo: () -> Unit = {},
    val sendReaction: (messageId: String, emoji: String) -> Unit = { _, _ -> },
    val toggleContact: () -> Unit = {},
    val blockUser: (deleteConversation: Boolean, blackholeEnabled: Boolean) -> Unit = { _, _ -> },
    val startSharingWithPeer: (peerHash: String, peerName: String, duration: SharingDuration) -> Unit = { _, _, _ -> },
    val stopSharingWithPeer: (peerHash: String) -> Unit = {},
    val onDraftTextChanged: (text: String) -> Unit = {},
    val sendMessage: (destinationHash: String, content: String) -> Unit = { _, _ -> },
    val selectImage: (imageData: ByteArray, imageFormat: String, isAnimated: Boolean) -> Unit = { _, _, _ -> },
    val clearSelectedImage: () -> Unit = {},
    val addFileAttachment: (attachment: FileAttachment) -> Unit = {},
    val removeFileAttachment: (index: Int) -> Unit = {},
    val requestStartVoiceRecording: (format: VoiceMessageFormat) -> Unit = {},
    val requestStopVoiceRecording: () -> Unit = {},
    val requestCancelVoiceRecording: () -> Unit = {},
    val cancelActiveVoiceRecording: () -> Unit = {},
    val requestCancelActiveVoiceRecording: () -> Unit = {},
    val requestRemoveVoiceRecording: () -> Unit = {},
    val setProcessingFile: (processing: Boolean) -> Unit = {},
    val saveReceivedFileAttachment: suspend (context: Context, messageId: String, fileIndex: Int, destinationUri: Uri) -> Boolean =
        { _, _, _, _ -> false },
    val getFileAttachmentUri: suspend (context: Context, messageId: String, fileIndex: Int) -> Pair<Uri, String>? =
        { _, _, _ -> null },
    val saveImage: suspend (context: Context, messageId: String, destinationUri: Uri) -> Boolean = { _, _, _ -> false },
    val saveVoice: suspend (context: Context, messageId: String, destinationUri: Uri) -> Boolean = { _, _, _ -> false },
    val isVoicePayloadAvailable: suspend (messageId: String) -> Boolean = { false },
    val getImageShareUri: suspend (context: Context, messageId: String) -> Pair<Uri, String>? = { _, _ -> null },
    val getImageExtension: suspend (messageId: String) -> String = { "" },
    val loadReplyPreviewAsync: (messageId: String, replyToMessageId: String) -> Unit = { _, _ -> },
    val processImageWithCompression: (context: Context, uri: Uri) -> Unit = { _, _ -> },
    val selectImageQuality: (preset: ImageCompressionPreset) -> Unit = {},
    val dismissQualitySelection: () -> Unit = {},
    val processSharedImages: (context: Context, uris: List<Uri>, destinationHash: String, threadIdHex: String?) -> Unit =
        { _, _, _, _ -> },
    val selectImageQualityForSharedImages: (preset: ImageCompressionPreset) -> Unit = {},
    val pendingSharedImageCount: () -> Int = { 0 },
    val loadImageAsync: (messageId: String, fieldsJson: String?) -> Unit = { _, _ -> },
    val syncFromPropagationNode: () -> Unit = {},
    val fetchPendingFile: (fileSizeBytes: Long) -> Unit = {},
    val resendVoiceMessage: (messageId: String) -> Unit = {},
    val retryFailedMessage: (messageId: String) -> Unit = {},
    val deleteMessage: (messageId: String) -> Unit = {},
    val getRecommendedCodecProfile: suspend () -> CodecProfile = { CodecProfile.DEFAULT },
)
