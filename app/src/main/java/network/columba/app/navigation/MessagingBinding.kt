package network.columba.app.navigation

import android.net.Uri
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import network.columba.app.Screen
import network.columba.app.audio.VoiceMessagePlayer
import network.columba.app.ui.components.InterfaceConfigImportDialog
import network.columba.app.ui.screens.MessagingScreen
import network.columba.app.ui.screens.VoicePlaybackHandle
import network.columba.app.viewmodel.InterfaceImportViewModel
import network.columba.app.viewmodel.MapViewModel
import network.columba.app.viewmodel.MessagingScreenActions
import network.columba.app.viewmodel.MessagingScreenFlows
import network.columba.app.viewmodel.MessagingScreenState
import network.columba.app.viewmodel.MessagingViewModel
import network.columba.app.viewmodel.SharedImageViewModel
import network.columba.app.viewmodel.SharedTextViewModel

/**
 * :app-resident binding for the Messaging destination: collects the
 * [MessagingViewModel] (and the activity-scoped share ViewModels) into the
 * hoisted [MessagingScreenState]/[MessagingScreenActions] bundles and wires
 * [MessagingScreen]'s full seam, exposing one bundled call.
 */
@Composable
internal fun MessagingBinding(
    destinationHash: String,
    peerName: String,
    fromNotification: Boolean,
    notificationEventId: Long,
    initialThreadId: String?,
    initialThreadTitle: String?,
    navController: NavHostController,
    mapViewModel: MapViewModel,
) {
    val context = LocalContext.current
    val messagingViewModel: MessagingViewModel = hiltViewModel()
    val ownsComposer by messagingViewModel.ownsComposer.collectAsStateWithLifecycle(initialValue = null)
    if (ownsComposer != true) {
        if (ownsComposer == false) {
            LaunchedEffect(messagingViewModel) { navController.popBackStack() }
        }
        return
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { messagingViewModel.flushPendingDraft() }
    DisposableEffect(messagingViewModel) {
        onDispose { messagingViewModel.flushPendingDraft() }
    }
    val sharedTextViewModel: SharedTextViewModel =
        viewModel(viewModelStoreOwner = context as ComponentActivity)
    val sharedImageViewModel: SharedImageViewModel =
        viewModel(viewModelStoreOwner = context as ComponentActivity)

    val currentConversationHash by messagingViewModel.currentConversationHash.collectAsStateWithLifecycle()
    val peerActivity by messagingViewModel.peerActivity.collectAsStateWithLifecycle()
    val conversationLinkState by messagingViewModel.conversationLinkState.collectAsStateWithLifecycle()
    val currentLinkState by messagingViewModel.currentLinkState.collectAsStateWithLifecycle()
    val threadsEnabled by messagingViewModel.threadsEnabled.collectAsStateWithLifecycle()
    val threadsSettingsLoaded by messagingViewModel.threadsSettingsLoaded.collectAsStateWithLifecycle()
    val selectedThread by messagingViewModel.selectedThread.collectAsStateWithLifecycle()
    val threadPill by messagingViewModel.threadPill.collectAsStateWithLifecycle()
    val threadSheetState by messagingViewModel.threadSheetState.collectAsStateWithLifecycle()
    val threadHooks by messagingViewModel.threadHooks.collectAsStateWithLifecycle()
    val threadView by messagingViewModel.threadView.collectAsStateWithLifecycle()
    val scrollToMessageId by messagingViewModel.scrollToMessageId.collectAsStateWithLifecycle()
    val firstOutboundId by messagingViewModel.firstOutboundId.collectAsStateWithLifecycle(initialValue = null)
    val draftText by messagingViewModel.draftText.collectAsStateWithLifecycle()
    val isSyncing by messagingViewModel.isSyncing.collectAsStateWithLifecycle()
    val syncProgress by messagingViewModel.syncProgress.collectAsStateWithLifecycle()
    val transferProgress by messagingViewModel.transferProgress.collectAsStateWithLifecycle()
    val isContactSaved by messagingViewModel.isContactSaved.collectAsStateWithLifecycle()
    val isSending by messagingViewModel.isSending.collectAsStateWithLifecycle()
    val hasContactLocation by messagingViewModel.hasContactLocation.collectAsStateWithLifecycle()
    val isTransportEnabled by messagingViewModel.isTransportEnabled.collectAsStateWithLifecycle()
    val messageFontScale by messagingViewModel.messageFontScale.collectAsStateWithLifecycle()
    val myIdentityHash by messagingViewModel.myIdentityHash.collectAsStateWithLifecycle()
    val selectedImageData by messagingViewModel.selectedImageData.collectAsStateWithLifecycle()
    val selectedImageFormat by messagingViewModel.selectedImageFormat.collectAsStateWithLifecycle()
    val selectedImageIsAnimated by messagingViewModel.selectedImageIsAnimated.collectAsStateWithLifecycle()
    val isProcessingImage by messagingViewModel.isProcessingImage.collectAsStateWithLifecycle()
    val isProcessingFile by messagingViewModel.isProcessingFile.collectAsStateWithLifecycle()
    val selectedFileAttachments by messagingViewModel.selectedFileAttachments.collectAsStateWithLifecycle()
    val totalAttachmentSize by messagingViewModel.totalAttachmentSize.collectAsStateWithLifecycle()
    val loadedImageIds by messagingViewModel.loadedImageIds.collectAsStateWithLifecycle()
    val decodedImages by messagingViewModel.decodedImages.collectAsStateWithLifecycle()
    val locationSharingState by messagingViewModel.locationSharingState.collectAsStateWithLifecycle()
    val pendingReplyTo by messagingViewModel.pendingReplyTo.collectAsStateWithLifecycle()
    val replyPreviewCache by messagingViewModel.replyPreviewCache.collectAsStateWithLifecycle()
    val reactionModeState by messagingViewModel.reactionModeState.collectAsStateWithLifecycle()
    val qualitySelectionState by messagingViewModel.qualitySelectionState.collectAsStateWithLifecycle()
    val voiceRecordingState = messagingViewModel.voiceRecordingState.collectAsStateWithLifecycle()
    val isVoiceRecordingBlockedByCall by messagingViewModel.isVoiceRecordingBlockedByCall.collectAsStateWithLifecycle()
    val pendingSharedText by sharedTextViewModel.sharedText.collectAsStateWithLifecycle()
    val pendingSharedImages by sharedImageViewModel.sharedImages.collectAsStateWithLifecycle()

    val flows =
        remember(messagingViewModel) {
            MessagingScreenFlows(
                messages = messagingViewModel.messages,
                manualSyncResult = messagingViewModel.manualSyncResult,
                contactToggleResult = messagingViewModel.contactToggleResult,
                composerSendResult = messagingViewModel.composerSendResult,
                fileAttachmentError = messagingViewModel.fileAttachmentError,
                sharedImageError = messagingViewModel.sharedImageError,
                locationSharingMessage = messagingViewModel.locationSharingMessage,
                threadComposerPrefill = messagingViewModel.threadComposerPrefill,
            )
        }

    MessagingScreen(
        destinationHash = destinationHash,
        peerName = peerName,
        fromNotification = fromNotification,
        notificationEventId = notificationEventId,
        initialThreadId = initialThreadId,
        initialThreadTitle = initialThreadTitle,
        state =
            MessagingScreenState(
                currentConversationHash = currentConversationHash,
                peerActivity = peerActivity,
                conversationLinkState = conversationLinkState,
                currentLinkState = currentLinkState,
                threadsEnabled = threadsEnabled,
                threadsSettingsLoaded = threadsSettingsLoaded,
                selectedThread = selectedThread,
                threadPill = threadPill,
                threadSheetState = threadSheetState,
                threadHooks = threadHooks,
                threadView = threadView,
                scrollToMessageId = scrollToMessageId,
                draftText = draftText,
                firstOutboundId = firstOutboundId,
                isSyncing = isSyncing,
                syncProgress = syncProgress,
                transferProgress = transferProgress,
                isContactSaved = isContactSaved,
                isSending = isSending,
                hasContactLocation = hasContactLocation,
                isTransportEnabled = isTransportEnabled,
                messageFontScale = messageFontScale,
                myIdentityHash = myIdentityHash,
                selectedImageData = selectedImageData,
                selectedImageFormat = selectedImageFormat,
                selectedImageIsAnimated = selectedImageIsAnimated,
                isProcessingImage = isProcessingImage,
                isProcessingFile = isProcessingFile,
                selectedFileAttachments = selectedFileAttachments,
                totalAttachmentSize = totalAttachmentSize,
                loadedImageIds = loadedImageIds,
                decodedImages = decodedImages,
                locationSharingState = locationSharingState,
                pendingReplyTo = pendingReplyTo,
                replyPreviewCache = replyPreviewCache,
                reactionModeState = reactionModeState,
                qualitySelectionState = qualitySelectionState,
                voiceRecordingState = voiceRecordingState.value,
                isVoiceRecordingBlockedByCall = isVoiceRecordingBlockedByCall,
                isVoiceMessageSupported = messagingViewModel.isVoiceMessageSupported,
                pendingSharedText = pendingSharedText?.text,
                pendingSharedImages = pendingSharedImages?.uris ?: emptyList(),
            ),
        flows = flows,
        actions =
            MessagingScreenActions(
                onConversationVisible = messagingViewModel::onConversationVisible,
                loadMessages = messagingViewModel::loadMessages,
                selectThread = messagingViewModel::selectThread,
                startNewThread = messagingViewModel::startNewThread,
                startThreadFromMessage = messagingViewModel::startThreadFromMessage,
                renameThread = messagingViewModel::renameThread,
                markThreadRead = messagingViewModel::markThreadRead,
                archiveThreads = messagingViewModel::archiveThreads,
                unarchiveThreads = messagingViewModel::unarchiveThreads,
                deleteThread = messagingViewModel::deleteThread,
                openMainAtMessage = messagingViewModel::openMainAtMessage,
                markAsRead = messagingViewModel::markAsRead,
                clearScrollToMessage = messagingViewModel::clearScrollToMessage,
                saveMessageFontScale = messagingViewModel::saveMessageFontScale,
                enterReactionMode = messagingViewModel::enterReactionMode,
                exitReactionMode = messagingViewModel::exitReactionMode,
                showOriginalMessage = messagingViewModel::showOriginalMessage,
                setReplyTo = messagingViewModel::setReplyTo,
                clearReplyTo = messagingViewModel::clearReplyTo,
                sendReaction = messagingViewModel::sendReaction,
                toggleContact = messagingViewModel::toggleContact,
                blockUser = messagingViewModel::blockUser,
                startSharingWithPeer = messagingViewModel::startSharingWithPeer,
                stopSharingWithPeer = messagingViewModel::stopSharingWithPeer,
                onDraftTextChanged = messagingViewModel::onDraftTextChanged,
                sendMessage = messagingViewModel::sendMessage,
                selectImage = messagingViewModel::selectImage,
                clearSelectedImage = messagingViewModel::clearSelectedImage,
                addFileAttachment = messagingViewModel::addFileAttachment,
                removeFileAttachment = messagingViewModel::removeFileAttachment,
                requestStartVoiceRecording = messagingViewModel::requestStartVoiceRecording,
                requestStopVoiceRecording = messagingViewModel::requestStopVoiceRecording,
                requestCancelVoiceRecording = messagingViewModel::requestCancelVoiceRecording,
                cancelActiveVoiceRecording = messagingViewModel::cancelActiveVoiceRecording,
                requestCancelActiveVoiceRecording = messagingViewModel::requestCancelActiveVoiceRecording,
                requestRemoveVoiceRecording = messagingViewModel::requestRemoveVoiceRecording,
                setProcessingFile = messagingViewModel::setProcessingFile,
                saveReceivedFileAttachment = messagingViewModel::saveReceivedFileAttachment,
                getFileAttachmentUri = messagingViewModel::getFileAttachmentUri,
                saveImage = messagingViewModel::saveImage,
                saveVoice = messagingViewModel::saveVoice,
                isVoicePayloadAvailable = messagingViewModel::isVoicePayloadAvailable,
                getImageShareUri = messagingViewModel::getImageShareUri,
                getImageExtension = messagingViewModel::getImageExtension,
                loadReplyPreviewAsync = messagingViewModel::loadReplyPreviewAsync,
                processImageWithCompression = messagingViewModel::processImageWithCompression,
                selectImageQuality = messagingViewModel::selectImageQuality,
                dismissQualitySelection = messagingViewModel::dismissQualitySelection,
                processSharedImages = messagingViewModel::processSharedImages,
                selectImageQualityForSharedImages = messagingViewModel::selectImageQualityForSharedImages,
                pendingSharedImageCount = messagingViewModel::pendingSharedImageCount,
                loadImageAsync = messagingViewModel::loadImageAsync,
                syncFromPropagationNode = messagingViewModel::syncFromPropagationNode,
                fetchPendingFile = messagingViewModel::fetchPendingFile,
                resendVoiceMessage = messagingViewModel::resendVoiceMessage,
                retryFailedMessage = messagingViewModel::retryFailedMessage,
                deleteMessage = messagingViewModel::deleteMessage,
                getRecommendedCodecProfile = messagingViewModel::getRecommendedCodecProfile,
            ),
        voicePlayerFactory = { scope ->
            val player = VoiceMessagePlayer(context, scope)
            VoicePlaybackHandle(
                state = player.state,
                metadata = player.metadata,
                close = player::close,
                prepareMetadata = player::prepareMetadata,
                cancelMetadata = player::cancelMetadata,
                toggle = player::toggle,
                toggleFile = player::toggleFile,
            )
        },
        consumeSharedText = sharedTextViewModel::consumeForDestination,
        consumeSharedImages = { hash ->
            sharedImageViewModel.consumeForDestination(hash).orEmpty()
        },
        interfaceImportDialog = { configText, onClose ->
            val dialogContext = LocalContext.current
            val interfaceImportViewModel: InterfaceImportViewModel = hiltViewModel()
            val importState by interfaceImportViewModel.state.collectAsStateWithLifecycle()
            // Only consume results after this dialog instance opened, so a stale
            // result from an earlier chat/screen can never close it immediately.
            var dialogReady by remember(configText) { mutableStateOf(false) }

            LaunchedEffect(configText) {
                interfaceImportViewModel.open(configText)
                dialogReady = true
            }
            LaunchedEffect(importState.resultMessage, dialogReady) {
                if (dialogReady) {
                    importState.resultMessage?.let { message ->
                        Toast.makeText(dialogContext, message, Toast.LENGTH_SHORT).show()
                        interfaceImportViewModel.consumeResult()
                        if (message.startsWith("Added ")) onClose()
                    }
                }
            }

            if (importState.isOpen) {
                InterfaceConfigImportDialog(
                    state = importState,
                    onDismiss = {
                        interfaceImportViewModel.close()
                        onClose()
                    },
                    onTextChange = interfaceImportViewModel::updateText,
                    onToggle = interfaceImportViewModel::toggle,
                    onImport = interfaceImportViewModel::importSelected,
                )
            }
        },
        onBackClick = { navController.popBackStack() },
        onPeerClick = {
            val encodedHash = Uri.encode(destinationHash)
            navController.navigate("announce_detail/$encodedHash")
        },
        onViewMessageDetails = { messageId ->
            val encodedId = Uri.encode(messageId)
            navController.navigate("message_detail/$encodedId")
        },
        onVoiceCall = { profileCode ->
            val encodedHash = Uri.encode(destinationHash)
            navController.navigate("voice_call/$encodedHash?profileCode=$profileCode")
        },
        onLocateOnMap = { peerHash ->
            mapViewModel.focusOnContact(peerHash)
            navController.navigate(Screen.Map.route) {
                popUpTo(navController.graph.startDestinationId) {
                    saveState = true
                }
                launchSingleTop = true
                restoreState = true
            }
        },
        onUpdatePyxisPackage = { packageUri ->
            navController.navigate(
                "pyxis_updater?packageUri=${Uri.encode(packageUri.toString())}",
            )
        },
    )
}
