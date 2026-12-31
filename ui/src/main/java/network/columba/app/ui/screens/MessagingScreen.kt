@file:Suppress("TooManyFunctions") // Single cohesive messaging surface; chip bar, thread view, and hook-pill helpers live with the screen
package network.columba.app.ui.screens

import androidx.lifecycle.repeatOnLifecycle
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.content.MediaType
import androidx.compose.foundation.content.contentReceiver
import androidx.compose.foundation.content.hasMediaType
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.BrokenImage
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Circle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FormatSize
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.LocationOff
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.paging.LoadState
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemKey
import coil.compose.AsyncImage
import coil.request.ImageRequest
import kotlin.math.min
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.firstOrNull
import androidx.paging.PagingData
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import network.columba.app.ui.model.MessageUi
import network.columba.app.ui.model.ThreadComposerPrefill
import network.columba.app.viewmodel.ComposerSendResult
import network.columba.app.viewmodel.MessagingScreenActions
import network.columba.app.viewmodel.MessagingScreenState
import network.columba.app.viewmodel.QualitySelectionState
import network.columba.app.viewmodel.ReactionModeState
import network.columba.app.viewmodel.UiMessage
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import network.columba.app.ui.R
import network.columba.app.service.SyncProgress
import network.columba.app.service.SyncResult
import network.columba.app.rns.api.BackendCapabilities.Support
import network.columba.app.rns.api.model.Direction
import network.columba.app.rns.api.model.TransferProgressUpdate
import network.columba.app.data.config.InterfaceConfigCodec
import network.columba.app.domain.model.SignatureStatus
import network.columba.app.ui.components.AttachmentPanel
import network.columba.app.ui.components.ScrollableAlertDialog
import network.columba.app.ui.components.ThreadPill
import network.columba.app.ui.components.ThreadRenameDialog
import network.columba.app.ui.components.OVERLAY_MAX_CAPTURE_HEIGHT_PX
import network.columba.app.ui.components.VoiceMessageBubble
import network.columba.app.ui.components.VoiceDraftPreview
import network.columba.app.ui.components.VoiceRecordingControls
import network.columba.app.ui.components.CodecSelectionDialog
import network.columba.app.ui.components.QualityOption
import network.columba.app.ui.components.QualitySelectionDialog
import network.columba.app.ui.components.FileAttachmentCard
import network.columba.app.ui.components.FileAttachmentOptionsSheet
import network.columba.app.ui.components.FileAttachmentPreviewRow
import network.columba.app.ui.components.findActivity
import network.columba.app.ui.components.FullEmojiPickerDialog
import network.columba.app.ui.components.ImageOptionsSheet
import network.columba.app.ui.components.ImageQualitySelectionDialog
import network.columba.app.ui.components.LocationPermissionBottomSheet
import network.columba.app.ui.components.LocalCapabilities
import network.columba.app.ui.components.InterfaceConfigImportDialog
import network.columba.app.ui.components.InterfaceConfigSuggestionCard
import network.columba.app.ui.components.MarkdownMessageText
import network.columba.app.ui.components.MessageTransferProgress
import network.columba.app.ui.components.MessageStatusIndicator
import network.columba.app.util.isPyxisUpdateFilename
import network.columba.app.ui.components.QuickShareLocationBottomSheet
import network.columba.app.ui.components.ReactionDisplayRow
import network.columba.app.ui.components.ReactionModeOverlay
import network.columba.app.ui.components.ReplyInputBar
import network.columba.app.ui.components.ReplyPreviewBubble
import network.columba.app.ui.components.SelectableTextDialog
import network.columba.app.ui.components.StarToggleButton
import network.columba.app.ui.components.SwipeableMessageBubble
import network.columba.app.ui.components.SyncStatusBottomSheet
import network.columba.app.ui.components.ConversationTransferTray
import network.columba.app.ui.components.simpleVerticalScrollbar
import network.columba.app.ui.model.CodecProfile
import network.columba.app.ui.model.LocationSharingState
import network.columba.app.ui.model.MessageRenderer
import network.columba.app.audio.VoiceMessagePlayerState
import network.columba.app.audio.VoiceMessageFormat
import network.columba.app.audio.VoiceMessageMetadata
import network.columba.app.ui.model.AudioAttachmentUi
import network.columba.app.ui.model.AudioAttachmentMode
import network.columba.app.navigation.NEW_THREAD_ARG
import network.columba.app.ui.model.ThreadHeaderUi
import network.columba.app.ui.model.ThreadHookUi
import network.columba.app.ui.theme.MeshConnected
import network.columba.app.ui.theme.MeshOffline
import network.columba.app.ui.util.rememberLifecycleTickerMillis
import network.columba.app.util.AnimatedImageLoader
import network.columba.app.ui.util.FileAttachment
import network.columba.app.util.FileUtils
import network.columba.app.util.ImageUtils
import network.columba.app.util.LocationPermissionManager
import network.columba.app.util.formatTimeSince
import network.columba.app.util.launchSafely
import network.columba.app.util.showNoFileManagerToast
import network.columba.app.ui.util.validation.ValidationConstants
import network.columba.app.viewmodel.ContactToggleResult
import network.columba.app.viewmodel.messageResource
import android.Manifest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import network.columba.app.ui.components.SignatureStatusChip
import network.columba.app.ui.theme.OnWarningContainer
import network.columba.app.ui.theme.WarningContainer

private const val URL_ANNOTATION_TAG = "url"
private const val VOICE_PREVIEW_KEY = "voice-recording-preview"
// Composer image preview is decoded sampled to avoid Canvas size limits (#1209)
private const val IMAGE_PREVIEW_MAX_DIMENSION_PX = 1024

// Upper bound for a single system Photo Picker multi-select.
private const val MAX_PICKER_PHOTOS = 10
private const val ROOT_JUMP_MAX_PAGES = 50

// Chat bubble width cap. 328 dp is the content width of a 360 dp phone,
// i.e. ~85% of a typical 384 dp screen — the comfortable band mainstream
// messengers use. Wider than the old fixed 300 dp cap on phones, but not
// full-bleed (which read as too wide), and bounded on foldables/tablets.
private val BUBBLE_MAX_WIDTH = 328.dp

// How long the thread-prefill collector waits for a lagging state snapshot to
// catch up to the VM's selection before dropping the quote as misrouted.
private const val PREFILL_SNAPSHOT_CATCHUP_TIMEOUT_MS = 500L

@Composable
private fun LinkifiedMessageText(
    text: String,
    isFromMe: Boolean,
    modifier: Modifier = Modifier,
    fontScale: Float = 1.0f,
) {
    val context = LocalContext.current
    val viewConfiguration = LocalViewConfiguration.current

    val textColor =
        if (isFromMe) {
            MaterialTheme.colorScheme.onPrimaryContainer
        } else {
            MaterialTheme.colorScheme.onSurface
        }
    val linkColor = MaterialTheme.colorScheme.primary

    var annotatedText by remember(text, linkColor) {
        mutableStateOf(buildAnnotatedString { append(text) })
    }

    LaunchedEffect(text, linkColor) {
        val result =
            withContext(Dispatchers.Default) {
                // NomadNet addresses, custom-scheme URIs, and web URLs — sorted, de-overlapped.
                val ranges = detectLinkRanges(text)

                buildAnnotatedString {
                    var currentIndex = 0
                    for ((start, end) in ranges) {
                        if (start < currentIndex) continue // skip overlapping
                        if (start > currentIndex) {
                            append(text.substring(currentIndex, start))
                        }

                        val urlText = text.substring(start, end)
                        val linkStart = length
                        append(urlText)
                        val linkEnd = length
                        addStyle(
                            style =
                                SpanStyle(
                                    color = linkColor,
                                    textDecoration = TextDecoration.Underline,
                                ),
                            start = linkStart,
                            end = linkEnd,
                        )
                        addStringAnnotation(
                            tag = URL_ANNOTATION_TAG,
                            annotation = urlText,
                            start = linkStart,
                            end = linkEnd,
                        )
                        currentIndex = end
                    }

                    if (currentIndex < text.length) {
                        append(text.substring(currentIndex))
                    }
                }
            }
        annotatedText = result
    }

    var layoutResult: TextLayoutResult? by remember { mutableStateOf(null) }

    val scaledFontSize = MaterialTheme.typography.bodyLarge.fontSize * fontScale

    Text(
        text = annotatedText,
        style = MaterialTheme.typography.bodyLarge.copy(fontSize = scaledFontSize),
        color = textColor,
        onTextLayout = { layoutResult = it },
        modifier =
            modifier.pointerInput(annotatedText, viewConfiguration.longPressTimeoutMillis) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val downTime = SystemClock.uptimeMillis()
                    val up = waitForUpOrCancellation() ?: return@awaitEachGesture
                    val upTime = SystemClock.uptimeMillis()

                    if (upTime - downTime >= viewConfiguration.longPressTimeoutMillis) {
                        return@awaitEachGesture
                    }

                    val result = layoutResult ?: return@awaitEachGesture
                    val offset = result.getOffsetForPosition(up.position)
                    val url =
                        annotatedText
                            .getStringAnnotations(URL_ANNOTATION_TAG, offset, offset)
                            .firstOrNull()
                            ?.item
                            ?: return@awaitEachGesture

                    down.consume()
                    up.consume()

                    try {
                        context.startActivity(Intent(Intent.ACTION_VIEW, toBrowsableUri(url)))
                    } catch (e: Exception) {
                        Log.w("MessagingScreen", "Unable to open link: $url", e)
                        Toast.makeText(context, context.getString(R.string.messaging_unable_to_open_link), Toast.LENGTH_SHORT).show()
                    }
                }
            },
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun MessagingScreen(
    destinationHash: String,
    peerName: String,
    onBackClick: () -> Unit,
    onPeerClick: () -> Unit = {},
    onViewMessageDetails: (messageId: String) -> Unit = {},
    onVoiceCall: (profileCode: Int) -> Unit = {},
    onLocateOnMap: (peerHash: String) -> Unit = {},
    onUpdatePyxisPackage: (Uri) -> Unit = {},
    fromNotification: Boolean = false,
    notificationEventId: Long = 0L,
    initialThreadId: String? = null,
    initialThreadTitle: String? = null,
    // ---- state (collected from :app ViewModels at the call site) ----
    state: MessagingScreenState = MessagingScreenState(),
    // ---- event flows (side effects stay in the screen; call site forwards the VM flows) ----
    messages: Flow<PagingData<MessageUi>> = flowOf(PagingData.empty()),
    manualSyncResult: Flow<SyncResult> = emptyFlow(),
    contactToggleResult: Flow<ContactToggleResult> = emptyFlow(),
    composerSendResult: Flow<ComposerSendResult> = emptyFlow(),
    fileAttachmentError: Flow<UiMessage> = emptyFlow(),
    sharedImageError: Flow<UiMessage> = emptyFlow(),
    locationSharingMessage: Flow<UiMessage> = emptyFlow(),
    threadComposerPrefill: Flow<ThreadComposerPrefill> = emptyFlow(),
    // ---- actions (call site forwards to the MessagingViewModel) ----
    actions: MessagingScreenActions = MessagingScreenActions(),
    // Voice playback: VoiceMessagePlayer is :app-resident; the call site wraps
    // it in a handle per screen instance.
    voicePlayerFactory: (kotlinx.coroutines.CoroutineScope) -> VoicePlaybackHandle = { VoicePlaybackHandle.NOOP },
    // Shared-content consumption (SharedText/SharedImageViewModel stay :app-resident)
    consumeSharedText: (destinationHash: String) -> String? = { null },
    consumeSharedImages: (destinationHash: String) -> List<Uri> = { emptyList() },
    // The interface-config import dialog is :app-resident (InterfaceImportViewModel);
    // the screen owns *when* it shows, the call site supplies *what* renders.
    interfaceImportDialog: @Composable (configText: String, onClose: () -> Unit) -> Unit = { _, _ -> },
) {
    val pagingItems = messages.collectAsLazyPagingItems()
    val peerActivity = state.peerActivity
    val currentConversationHash = state.currentConversationHash
    val conversationLinkState = state.conversationLinkState
    // Threads P2 state (every surface is gated by threads_enabled).
    val threadsEnabled = state.threadsEnabled
    val threadsSettingsLoaded = state.threadsSettingsLoaded
    val selectedThread = state.selectedThread
    val threadPill = state.threadPill
    val threadSheetState = state.threadSheetState
    val threadHooks = state.threadHooks
    val threadView = state.threadView
    val scrollTargetMessageId = state.scrollToMessageId
    var showThreadSheet by remember { mutableStateOf(false) }
    // Null when the flag is off: the screen behaves exactly like pre-P2.
    val activeThread = if (threadsEnabled) selectedThread else null

    // Threads P2: one scroll state per target so switching to a thread and
    // back preserves Main's scroll position (spec §6.2).
    val scrollStates = remember { mutableStateMapOf<String, LazyListState>() }
    val listState =
        remember(activeThread) {
            scrollStates.getOrPut(activeThread ?: "main") { LazyListState() }
        }

    var messageText by remember(destinationHash) { mutableStateOf("") }
    // Track whether the initial draft has been restored to avoid overwriting user typing
    // Keyed to destinationHash so it resets when switching between conversations
    var draftRestored by remember(destinationHash) { mutableStateOf(false) }
    // Threads P2: which target the composer currently holds text for; a chip
    // switch retargets it to the new thread's draft (spec §6.7).
    var composerThread by remember(destinationHash) { mutableStateOf<String?>(null) }
    var composerThreadSet by remember(destinationHash) { mutableStateOf(false) }

    val context = androidx.compose.ui.platform.LocalContext.current

    // Interface config text detected in a received message; non-null while the
    // import dialog is available for it.
    var pendingInterfaceConfig by remember { mutableStateOf<String?>(null) }

    // Restore draft text when opening a conversation
    val draftText = state.draftText
    LaunchedEffect(draftText, destinationHash, activeThread) {
        when {
            composerThreadSet && composerThread != activeThread -> {
                // Chip switch: the VM swaps draftText to the new target before
                // announcing the selection, so reading it here is race-free.
                messageText = draftText.orEmpty()
                composerThread = activeThread
            }
            !draftRestored && draftText != null -> {
                messageText = draftText ?: ""
                draftRestored = true
                composerThread = activeThread
                composerThreadSet = true
            }
            !composerThreadSet -> {
                composerThread = activeThread
                composerThreadSet = true
            }
        }
    }

    // Threads P2: "Thread from here" prefills the composer with an editable quote.
    // LaunchedEffect(Unit) captures only the first `state` snapshot, so the live
    // selection must be read through rememberUpdatedState.
    val currentSelectedThread by rememberUpdatedState(state.selectedThread)
    LaunchedEffect(Unit) {
        threadComposerPrefill.collect { prefill ->
            // Bound to the target it was created for: a switch while the root
            // was persisting must not put the quote in another thread's draft.
            // The VM announces the new selection before emitting, so the event
            // can land one recomposition ahead of the state snapshot; wait for
            // the live read to catch up before dropping the quote.
            if (currentSelectedThread != prefill.threadIdHex) {
                withTimeoutOrNull(PREFILL_SNAPSHOT_CATCHUP_TIMEOUT_MS) {
                    snapshotFlow { currentSelectedThread }.firstOrNull { it == prefill.threadIdHex }
                }
                if (currentSelectedThread != prefill.threadIdHex) return@collect
            }
            val merged =
                if (messageText.isBlank()) {
                    prefill.text
                } else {
                    messageText.trimEnd() + "\n" + prefill.text
                }
            messageText = merged
            // Same path as typing: an untouched quoted draft must still be
            // flushed to the thread when the user switches away.
            actions.onDraftTextChanged(merged)
        }
    }

    val sharedTextFromViewModel = state.pendingSharedText

    val sharedImagesFromViewModel = state.pendingSharedImages

    // Threads P2: the target this route asked to open, resolved to a real thread
    // id. "+ New" resolves to the id its effect below saves, and that id is
    // remembered so activity recreation re-selects it instead of starting a
    // second thread.
    var startedThreadHex by rememberSaveable(destinationHash, initialThreadId) {
        mutableStateOf<String?>(null)
    }
    val routeThreadHex: String? =
        when {
            initialThreadId == NEW_THREAD_ARG -> startedThreadHex
            else -> initialThreadId
        }
    // The route may carry the title of the thread it asked to open (see
    // ConversationNavigation.routeFor). Render it on the pill from the very
    // first frame, ahead of the DB-backed projection catching up, so opening a
    // thread-rooted chat never flashes "Main" or "New thread".
    val routeRequestedTitledThread =
        initialThreadId != null &&
            initialThreadId != NEW_THREAD_ARG &&
            initialThreadTitle != null
    // Yield once the projection already has a title, or when the routed thread
    // is no longer the open target (e.g. the user moved to Main).
    val routedThreadIsActive = currentConversationHash == null || selectedThread == initialThreadId
    val pendingThreadTitle =
        if (routeRequestedTitledThread && threadPill.title == null && routedThreadIsActive) {
            initialThreadTitle
        } else {
            null
        }
    // Shared text and image batches latch their destination at consumption time,
    // so neither may be consumed before the route's target is on screen; the rule
    // and its reasons live in [sharedContentMayBeConsumed].
    val sharedContentTargetReady =
        sharedContentMayBeConsumed(
            initialThreadId = initialThreadId,
            threadsSettingsLoaded = threadsSettingsLoaded,
            threadsEnabled = threadsEnabled,
            activeThread = activeThread,
            routeThreadHex = routeThreadHex,
        )

    LaunchedEffect(destinationHash, sharedTextFromViewModel, sharedContentTargetReady) {
        if (!sharedContentTargetReady) return@LaunchedEffect
        val pending = consumeSharedText(destinationHash)
        if (!pending.isNullOrBlank()) {
            val trimmed = pending.trim()
            messageText =
                if (messageText.isBlank()) {
                    trimmed
                } else {
                    val alreadyPresentAsExactLine =
                        messageText
                            .lineSequence()
                            .any { it.trim() == trimmed }

                    if (alreadyPresentAsExactLine) {
                        messageText
                    } else {
                        messageText.trimEnd() + "\n" + trimmed
                    }
                }
        }
    }

    // Consume shared images from external share intent.
    // For a single image, processImageWithCompression reads _currentConversation which may
    // not be set yet from the loadMessages LaunchedEffect — it falls back to the saved
    // compression preset, which is functionally safe (just skips link-based recommendation).
    LaunchedEffect(destinationHash, sharedImagesFromViewModel, sharedContentTargetReady) {
        if (!sharedContentTargetReady) return@LaunchedEffect
        val pendingUris = consumeSharedImages(destinationHash)
        if (!pendingUris.isNullOrEmpty()) {
            if (pendingUris.size == 1) {
                // Single image: use existing flow (preview in composer, user sends manually)
                actions.processImageWithCompression(context, pendingUris.first())
            } else {
                // Multiple images: show one quality dialog, then compress+send each as a message.
                // The batch carries the thread that is on screen, which the wait above
                // guarantees is the target the route asked for.
                actions.processSharedImages(context, pendingUris, destinationHash, activeThread)
            }
        }
    }

    // Image selection state
    val selectedImageData = state.selectedImageData
    val selectedImageFormat = state.selectedImageFormat
    val selectedImageIsAnimated = state.selectedImageIsAnimated
    val isProcessingImage = state.isProcessingImage
    val isSyncing = state.isSyncing
    val syncProgress = state.syncProgress
    val transferProgress = state.transferProgress
    val capabilities = LocalCapabilities.current
    val supportsTransferProgress =
        capabilities.messaging.outgoingResourceProgress == Support.FULL ||
            capabilities.messaging.incomingDirectResourceProgress == Support.FULL
    val activeTransferProgress = if (supportsTransferProgress) transferProgress.values.toList() else emptyList()
    val incomingTransfers = activeTransferProgress.filter { it.isIncomingForConversation(destinationHash) }
    val isContactSaved = state.isContactSaved
    var showSyncStatusSheet by remember { mutableStateOf(false) }
    val syncStatusSheetState = rememberModalBottomSheetState()

    // Message font scale (text size dialog)
    val messageFontScale = state.messageFontScale
    var showTextSizeDialog by remember { mutableStateOf(false) }
    var showBlockDialog by remember { mutableStateOf(false) }
    val isTransportEnabled = state.isTransportEnabled

    // File attachment state
    val selectedFileAttachments = state.selectedFileAttachments
    val totalAttachmentSize = state.totalAttachmentSize
    val isProcessingFile = state.isProcessingFile
    val isSending = state.isSending
    val voiceRecordingState = state.voiceRecordingState
    val isVoiceRecordingBlockedByCall = state.isVoiceRecordingBlockedByCall

    // Observe loaded image IDs to trigger recomposition when images become available
    val loadedImageIds = state.loadedImageIds
    // Map of decoded images (includes raw bytes for animated GIFs)
    val decodedImages = state.decodedImages

    // Location sharing state
    val locationSharingState = state.locationSharingState
    val hasContactLocation = state.hasContactLocation
    var showShareLocationSheet by remember { mutableStateOf(false) }
    val shareLocationSheetState = rememberModalBottomSheetState()
    var showLocationPermissionSheet by remember { mutableStateOf(false) }
    val locationPermissionSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var showStopSharingDialog by remember { mutableStateOf(false) }

    // Codec selection dialog state
    var showCodecSelectionDialog by remember { mutableStateOf(false) }
    var recommendedCodecProfile by remember { mutableStateOf(CodecProfile.DEFAULT) }
    var isProbingLinkSpeed by remember { mutableStateOf(false) }
    var showVoiceMessageQualityDialog by remember { mutableStateOf(false) }
    var voiceMessageFormat by remember(destinationHash) { mutableStateOf(VoiceMessageFormat.DEFAULT) }

    // Threads: app-bar rename of the open thread (threads-spec §6.2). Holds the
    // thread id whose title is being edited; null closes the dialog.
    var renameThreadId by remember { mutableStateOf<String?>(null) }

    // Location permission launcher
    val locationPermissionLauncher =
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.RequestMultiplePermissions(),
        ) { permissions ->
            val granted = permissions.values.all { it }
            if (granted) {
                // Permission granted, now show the share location sheet
                showShareLocationSheet = true
            }
        }

    // Reply state
    val pendingReplyTo = state.pendingReplyTo

    // Reply preview cache - maps message ID to its loaded reply preview
    val replyPreviewCache = state.replyPreviewCache

    // Reaction picker state (myIdentityHash is still used for highlighting own reactions)
    val myIdentityHash = state.myIdentityHash

    // Reaction mode state (for overlay display)
    val reactionModeState = state.reactionModeState

    // Track message positions for jump-to-original functionality
    val messagePositions = remember { mutableStateMapOf<String, Int>() }

    // Lifecycle-aware coroutine scope for image and file processing
    val scope = rememberCoroutineScope()

    // Image quality selection dialog state
    val qualitySelectionState = state.qualitySelectionState

    // Current link state for showing path info in quality dialog
    val currentLinkState = state.currentLinkState

    // Observe manual sync results and show Toast
    LaunchedEffect(Unit) {
        manualSyncResult.collect { result ->
            val message =
                when (result) {
                    is SyncResult.Success ->
                        if (result.messagesReceived > 0) {
                            context.getString(R.string.messaging_sync_complete_count, result.messagesReceived)
                        } else {
                            context.getString(R.string.messaging_sync_complete)
                        }
                    is SyncResult.Error -> context.getString(R.string.messaging_sync_failed, result.message.resolve(context))
                    is SyncResult.NoRelay -> context.getString(R.string.messaging_sync_no_relay)
                    is SyncResult.Timeout -> context.getString(R.string.messaging_sync_timeout)
                }
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }
    }

    // Observe contact toggle results and show Toast
    LaunchedEffect(Unit) {
        contactToggleResult.collect { result ->
            val message =
                when (result) {
                    is ContactToggleResult.Added -> context.getString(R.string.messaging_saved_to_contacts, peerName)
                    is ContactToggleResult.Removed -> context.getString(R.string.messaging_removed_from_contacts, peerName)
                    is ContactToggleResult.Error ->
                        result.detail ?: context.getString(result.reason.messageResource())
                }
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }
    }

    // Observe file attachment errors and show Toast
    LaunchedEffect(Unit) {
        fileAttachmentError.collect { message ->
            Toast.makeText(context, message.resolve(context), Toast.LENGTH_SHORT).show()
        }
    }

    // Observe shared image compression errors and show Toast
    LaunchedEffect(Unit) {
        sharedImageError.collect { message ->
            Toast.makeText(context, message.resolve(context), Toast.LENGTH_SHORT).show()
        }
    }

    // Observe location-sharing refusals (master-gate OFF) and show Toast
    // pointing the user back to Settings. The actual `startSharing` call
    // was already refused inside LocationSharingManager — this is purely
    // user feedback so the tap doesn't feel silently dropped.
    LaunchedEffect(Unit) {
        locationSharingMessage.collect { message ->
            Toast.makeText(context, message.resolve(context), Toast.LENGTH_LONG).show()
        }
    }

    // Compose-level clock for refreshing relative timestamps ("Just now" → "5 min ago").
    // Reading this state in the item composable triggers recomposition of visible items only —
    // unlike the old _messagesRefreshTrigger / actions.refreshTimestamps() approach, this
    // does NOT recreate PagingData, so scroll position is preserved while reading old messages.
    val timestampTick = rememberLifecycleTickerMillis(periodMs = 30_000L)

    // Image picker launcher - uses adaptive compression with warning dialog
    val imageLauncher =
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.GetContent(),
        ) { uri: android.net.Uri? ->
            uri?.let {
                actions.processImageWithCompression(context, it)
            }
        }

    // Capture the send target when the picker opens. Multi-photo picks send
    // straight from the quality dialog without going back through the composer,
    // so the callback must not read the live selection — it uses the thread the
    // user was reading when they tapped "Choose photos" (null = Main).
    var photosPickerThreadHex by remember { mutableStateOf<String?>(null) }

    // System Photo Picker for the attachment panel: multi-select, no storage
    // permission. One pick behaves like the single-image flow (preview in the
    // composer); several picks reuse the shared-image quality dialog and send
    // each image as its own message.
    val photosPickerLauncher =
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.PickMultipleVisualMedia(MAX_PICKER_PHOTOS),
        ) { uris: List<Uri> ->
            when {
                uris.isEmpty() -> Unit
                uris.size == 1 -> actions.processImageWithCompression(context, uris.first())
                else -> actions.processSharedImages(context, uris, destinationHash, photosPickerThreadHex)
            }
        }

    // File picker launcher
    val filePickerLauncher =
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.OpenMultipleDocuments(),
        ) { uris ->
            uris.forEach { uri ->
                actions.setProcessingFile(true)
                scope.launch(Dispatchers.IO) {
                    val result = FileUtils.readFileFromUriWithResult(context, uri)
                    withContext(Dispatchers.Main) {
                        when (result) {
                            is FileUtils.FileReadResult.Success -> {
                                actions.addFileAttachment(result.attachment)
                            }
                            is FileUtils.FileReadResult.FileTooLarge -> {
                                val maxSizeKb = result.maxSize / 1024
                                val actualSizeKb = result.actualSize / 1024
                                Toast
                                    .makeText(
                                        context,
                                        context.getString(R.string.messaging_file_too_large, actualSizeKb, maxSizeKb),
                                        Toast.LENGTH_LONG,
                                    ).show()
                            }
                            is FileUtils.FileReadResult.Error -> {
                                Toast
                                    .makeText(
                                        context,
                                        context.getString(R.string.messaging_attach_failed, result.message.resolve(context)),
                                        Toast.LENGTH_SHORT,
                                    ).show()
                            }
                        }
                        actions.setProcessingFile(false)
                    }
                }
            }
        }

    // State for file attachment options bottom sheet
    var showFileOptionsSheet by remember { mutableStateOf(false) }
    var selectedFileInfo by remember { mutableStateOf<Triple<String, Int, String>?>(null) }

    // State for saving received file attachments
    var pendingFileSave by remember { mutableStateOf<Triple<String, Int, String>?>(null) }

    // File save launcher (CreateDocument)
    val fileSaveLauncher =
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.CreateDocument("*/*"),
        ) { uri ->
            uri?.let { destinationUri ->
                pendingFileSave?.let { (messageId, fileIndex, _) ->
                    scope.launch(Dispatchers.IO) {
                        val success =
                            actions.saveReceivedFileAttachment(
                                context,
                                messageId,
                                fileIndex,
                                destinationUri,
                            )
                        withContext(Dispatchers.Main) {
                            val message = context.getString(if (success) R.string.messaging_file_saved else R.string.messaging_file_save_failed)
                            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
            pendingFileSave = null
        }

    // State for image options bottom sheet
    var showImageOptionsSheet by remember { mutableStateOf(false) }
    var selectedImageMessageId by remember { mutableStateOf<String?>(null) }

    // Text shown in the "Select text" dialog (issue #920). Lives at screen scope so it
    // survives the reaction-mode overlay being dismissed before the dialog opens.
    var selectableText by remember { mutableStateOf<String?>(null) }
    var selectedImageForOptionsIsAnimated by remember { mutableStateOf(false) }

    // State for saving images
    var pendingImageSave by remember { mutableStateOf<Pair<String, String>?>(null) } // messageId, extension

    // Image save launcher (CreateDocument)
    val imageSaveLauncher =
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.CreateDocument("*/*"),
        ) { uri ->
            uri?.let { destinationUri ->
                pendingImageSave?.let { (messageId, _) ->
                    scope.launch(Dispatchers.IO) {
                        val success = actions.saveImage(context, messageId, destinationUri)
                        withContext(Dispatchers.Main) {
                            val message = context.getString(if (success) R.string.messaging_image_saved else R.string.messaging_image_save_failed)
                            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
            pendingImageSave = null
        }

    var pendingVoiceSave by rememberSaveable { mutableStateOf<String?>(null) }
    val voiceSaveLauncher =
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.CreateDocument("audio/*"),
        ) { uri ->
            val messageId = pendingVoiceSave
            pendingVoiceSave = null
            if (uri != null && messageId != null) {
                scope.launch {
                    val saved = actions.saveVoice(context, messageId, uri)
                    val result = if (saved) R.string.messaging_file_saved else R.string.messaging_file_save_failed
                    Toast.makeText(context, context.getString(result), Toast.LENGTH_SHORT).show()
                }
            }
        }

    // Clipboard for copy functionality
    val clipboardManager = LocalClipboardManager.current

    // Keyboard controller for dismissing keyboard when entering reaction mode
    val keyboardController = LocalSoftwareKeyboardController.current

    // Track IME (keyboard) visibility
    val density = LocalDensity.current
    val imeBottomInset = LocalMessagingImeBottomInsetOverride.current ?: WindowInsets.ime.getBottom(density)
    val imeIsVisible = imeBottomInset > 0

    // Attachment panel state machine
    // NONE = no panel or keyboard padding; KEYBOARD = IME visible; PANEL = attachment panel shown
    var inputPanelMode by remember { mutableStateOf(InputPanelMode.NONE) }
    var lastKnownKeyboardHeightPx by remember { mutableStateOf(0) }

    // Remember keyboard height whenever it's visible
    LaunchedEffect(imeBottomInset) {
        if (imeIsVisible && imeBottomInset > lastKnownKeyboardHeightPx) {
            lastKnownKeyboardHeightPx = imeBottomInset
        }
    }

    // Track IME transitions to update panel mode
    LaunchedEffect(imeIsVisible) {
        if (imeIsVisible) {
            inputPanelMode = InputPanelMode.KEYBOARD
        } else if (inputPanelMode == InputPanelMode.KEYBOARD) {
            // Keyboard dismissed without switching to panel — go to NONE
            inputPanelMode = InputPanelMode.NONE
        }
    }

    // Fallback panel height when keyboard was never opened (300dp ~ typical keyboard)
    val fallbackPanelHeightPx = with(density) { 300.dp.roundToPx() }
    // AttachmentPanel applies navigationBarsPadding outside its height, and the
    // NavHost pads the live IME while the keyboard dismisses under the panel, so
    // the panel must shed exactly max(strip, liveIme) to keep the composer at one
    // keyboard height through the whole transition (no jump, no double reserve).
    // Compose-side nav reads are valid here: the bar is hidden on this route, so
    // the root Scaffold's inset consumption is a no-op.
    val navStripPx = WindowInsets.navigationBars.getBottom(density)
    val panelHeightPx =
        if (lastKnownKeyboardHeightPx > 0) {
            (lastKnownKeyboardHeightPx - maxOf(navStripPx, imeBottomInset)).coerceAtLeast(0)
        } else {
            fallbackPanelHeightPx
        }
    val panelHeightDp = with(density) { panelHeightPx.toDp() }

    var showVoiceControls by remember { mutableStateOf(false) }
    var audioPermissionPermanentlyDenied by remember { mutableStateOf(false) }
    // The collect coroutine outlives recompositions; read the live thread so a
    // send completing after a thread switch cannot clear the NEW target's
    // composer when both happen to hold the same text.
    val currentActiveThread by rememberUpdatedState(activeThread)
    LaunchedEffect(destinationHash, composerSendResult) {
        composerSendResult.collect { result ->
            val clearsComposer =
                result.destinationHash == destinationHash &&
                    result.clearComposer &&
                    messageText == result.submittedText &&
                    result.threadId == currentActiveThread
            if (clearsComposer) {
                messageText = ""
                showVoiceControls = false
            }
        }
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    val audioPermissionLauncher =
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.RequestPermission(),
        ) { granted ->
            if (granted) {
                audioPermissionPermanentlyDenied = false
                showVoiceControls = true
                actions.requestStartVoiceRecording(voiceMessageFormat)
            } else {
                val activity = runCatching { context.findActivity() }.getOrNull()
                audioPermissionPermanentlyDenied =
                    activity != null &&
                    !ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.RECORD_AUDIO)
            }
        }
    val voicePlayer = remember { voicePlayerFactory(scope) }
    val voicePlayerState by voicePlayer.state.collectAsStateWithLifecycle()
    val voiceMetadata by voicePlayer.metadata.collectAsStateWithLifecycle()
    // `actions` is rebuilt on every state change (the caller constructs a new
    // MessagingScreenActions inline), so keying the effect on it would run
    // cleanup — closing playback and canceling the active recording — during
    // ordinary screen updates. Keep it out of the key and read the latest
    // callbacks through rememberUpdatedState.
    val currentActions by rememberUpdatedState(actions)
    DisposableEffect(lifecycleOwner) {
        val observer =
            LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_RESUME -> {
                        if (
                            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                            PackageManager.PERMISSION_GRANTED
                        ) {
                            audioPermissionPermanentlyDenied = false
                        }
                    }
                    Lifecycle.Event.ON_STOP -> currentActions.requestCancelActiveVoiceRecording()
                    else -> Unit
                }
            }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            voicePlayer.close()
            currentActions.requestCancelActiveVoiceRecording()
        }
    }

    val cancelActiveVoiceRecording = {
        voicePlayer.close()
        actions.requestCancelVoiceRecording()
        showVoiceControls = false
    }
    BackHandler(enabled = showVoiceControls && voiceRecordingState.selectedRecording == null) {
        cancelActiveVoiceRecording()
    }

    // Back handler: dismiss panel on back press
    BackHandler(enabled = inputPanelMode == InputPanelMode.PANEL) {
        inputPanelMode = InputPanelMode.NONE
    }

    // Dismiss attachment panel when message text blank state changes.
    // This prevents the panel from staying open if a message is sent (text cleared)
    // or if text changes externally while the panel is visible.
    LaunchedEffect(messageText.isBlank()) {
        if (messageText.isBlank() && inputPanelMode == InputPanelMode.PANEL) {
            inputPanelMode = InputPanelMode.NONE
        }
    }

    // Per-target initial-scroll flag: each thread (or Main) scrolls to the
    // bottom once per conversation; returning to a target keeps the reader's
    // position in that target's saved LazyListState.
    val scrolledTargets = remember(destinationHash) { mutableStateMapOf<String, Boolean>() }
    val scrollTargetKey = activeThread ?: "main"

    // Detect if user is at the bottom (index 0 with reverseLayout)
    // Wrapped in derivedStateOf to avoid recomposition on every scroll
    // Note: Use <= 1 instead of == 0 because when a new message arrives, it takes index 0
    // and the previously-newest message shifts to index 1 BEFORE the scroll effect runs
    val isAtBottom by remember(listState) {
        derivedStateOf { listState.firstVisibleItemIndex <= 1 }
    }

    // PERFORMANCE FIX: Track the ID of the newest message (at index 0) instead of itemCount
    // This only changes when a NEW message arrives, NOT when pagination loads old messages
    // Fixes: (1) scroll-to-beginning bug, (2) unnecessary LaunchedEffect triggers during scroll
    val newestMessageId by remember {
        derivedStateOf {
            pagingItems.itemSnapshotList.firstOrNull()?.id
        }
    }

    // Initial scroll to bottom when messages first load for a conversation
    // This ensures opening a conversation always shows the most recent messages
    // Uses newestMessageId instead of itemCount to avoid triggering on pagination
    LaunchedEffect(destinationHash, activeThread, newestMessageId) {
        if (newestMessageId != null && scrolledTargets[scrollTargetKey] != true) {
            listState.scrollToItem(0) // Instant scroll to index 0 (newest message)
            scrolledTargets[scrollTargetKey] = true
        }
    }

    // Notification-entry scroll: when the user taps a message notification, force-scroll
    // to the newest message even if the user was previously reading history. This is a
    // one-shot effect keyed on the notification event so each tap fires once, including
    // repeated taps while the same conversation remains the current destination.
    // The [NotificationScrollCoordinator] encapsulates the one-shot logic so it can be
    // unit-tested without Compose.
    val notifScrollCoordinator = remember(destinationHash, fromNotification, notificationEventId) {
        NotificationScrollCoordinator(fromNotification)
    }
    LaunchedEffect(destinationHash, fromNotification, notificationEventId) {
        // Wait for messages to load.
        // IMPORTANT: newestMessageId is NOT a key above — if it were, the effect would
        // re-run on every new inbound message and yank the user from history, even when
        // fromNotification is still true (it persists as a nav argument for the lifetime
        // of the composable). By reading newestMessageId inside via snapshotFlow instead,
        // we wait for the initial load and then exit; the effect does NOT re-run on
        // subsequent messages.
        snapshotFlow { newestMessageId }.firstOrNull { it != null }
        notifScrollCoordinator.onContentReady()
        if (notifScrollCoordinator.shouldScroll()) {
            Log.d("MessagingScreen", "Notification entry: scrolling to newest message")
            listState.scrollToItem(0)
            scrolledTargets[scrollTargetKey] = true
        }
    }

    // Smart auto-scroll when new messages arrive:
    // - Always scroll when YOU send a message (to show your sent message)
    // - Only scroll on received messages if you're already at bottom (don't interrupt reading)
    // CRITICAL FIX: Uses newestMessageId instead of itemCount
    // - itemCount changes when loading old messages during scroll → caused snap-back bug
    // - newestMessageId only changes when a NEW message arrives → correct behavior
    LaunchedEffect(newestMessageId) {
        if (newestMessageId != null && scrolledTargets[scrollTargetKey] == true) {
            // Check if we should auto-scroll for this new message
            val newestMessage = pagingItems.itemSnapshotList.firstOrNull()
            val shouldScroll =
                if (newestMessage?.isFromMe == true) {
                    // Always scroll to show your own sent messages
                    true
                } else {
                    // Only scroll for received messages if already at bottom
                    isAtBottom
                }

            if (shouldScroll) {
                listState.scrollToItem(0) // Instant scroll to index 0 (newest message)
            }
        }
    }

    // Auto-scroll to bottom when keyboard appears - only if user is at bottom
    // Instant scroll for responsive feel when focusing the input field
    LaunchedEffect(imeBottomInset, newestMessageId) {
        if (imeBottomInset > 0 && newestMessageId != null && isAtBottom) {
            listState.scrollToItem(0) // Instant scroll to index 0 (newest message)
        }
    }

    // A notification can be posted while Columba is backgrounded even when this conversation
    // remains composed. Re-assert visibility on every resume so that notification is dismissed
    // and the newly visible messages are marked read.
    ConversationVisibilityEffect(destinationHash, actions.onConversationVisible)

    // Load messages for this peer, opening straight on the thread the route asked
    // for: the view model takes the target in the same step as the conversation, so
    // the first page shown is the tapped thread rather than Main for a frame.
    LaunchedEffect(destinationHash) {
        actions.loadMessages(destinationHash, peerName, routeThreadHex)
    }

    // Threads P2: apply the thread the route asked for (hook pill, sheet row,
    // expanding-card thread row, "+ New" via NEW_THREAD_ARG, or the thread of
    // the message a notification was tapped for). Keyed on [initialThreadId]
    // too: a notification can reuse the entry that is already showing this
    // conversation, and only its argument changes.
    // Keyed on threadsEnabled too: a notification tap that lands before the
    // setting loads must still reach its thread once the flag says threads are
    // on. With the flag off there is one flat list, so the app shows Main -
    // selecting a thread there would put the composer in a view no surface
    // renders.
    LaunchedEffect(destinationHash, initialThreadId, currentConversationHash, threadsEnabled) {
        if (currentConversationHash != destinationHash) return@LaunchedEffect
        if (!threadsEnabled) return@LaunchedEffect
        when (initialThreadId) {
            null -> Unit
            NEW_THREAD_ARG -> {
                val existing = startedThreadHex
                // selectThread is idempotent, so re-applying after a reload is
                // what restores the thread the user was reading.
                if (existing != null) actions.selectThread(existing) else startedThreadHex = actions.startNewThread()
            }
            else -> actions.selectThread(initialThreadId)
        }
    }

    // Mark conversation as read continuously while viewing
    // Uses newestMessageId to only trigger on new messages, not pagination
    LaunchedEffect(destinationHash, newestMessageId) {
        if (newestMessageId != null) {
            actions.markAsRead(destinationHash)
        }
    }

    // Threads P2: back from a thread view returns to Main, keeping the chat.
    BackHandler(enabled = activeThread != null) {
        actions.selectThread(null)
    }

    // Threads P2: the pinned root banner opens Main at the root message.
    // The root can sit deeper than the loaded page, so page toward older
    // messages until it appears. Only settled pages count against the
    // budget: iterations racing an in-flight load must not consume it, or a
    // slow first page would exhaust the limit before the root arrives.
    // Right after the switch the screen may still hold the thread's pager;
    // Main's messages carry no thread id, so a settled snapshot holding a
    // thread-free (or empty) list is what proves Main's pager is the loaded
    // one - catching LoadState.Loading would race the load. Stops when the
    // root is found or Main's history ends. Guarded on selectedThread: the
    // VM arms the target before the switch lands, and paging the old thread
    // list toward a Main message would find nothing.
    LaunchedEffect(lifecycleOwner, scrollTargetMessageId, selectedThread) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val target = scrollTargetMessageId ?: return@repeatOnLifecycle
            if (selectedThread != null) return@repeatOnLifecycle
            var pages = 0
            var seenCount = -1
            while (pages < ROOT_JUMP_MAX_PAGES) {
                val position = pagingItems.itemSnapshotList.indexOfFirst { it?.id == target }
                if (position >= 0) {
                    listState.animateScrollToItem(position)
                    actions.clearScrollToMessage()
                    return@repeatOnLifecycle
                }
                val settled =
                    pagingItems.loadState.refresh is LoadState.NotLoading &&
                        pagingItems.loadState.append is LoadState.NotLoading
                val hasMainMessage =
                    pagingItems.itemSnapshotList.any { it != null && it.threadIdHex == null }
                val mainPagerLoaded = settled && (hasMainMessage || pagingItems.itemCount == 0)
                if (!mainPagerLoaded) {
                    // Still the thread's pager, or Main's first page in flight.
                    delay(50)
                } else {
                    if (seenCount < 0) seenCount = pagingItems.itemCount
                    // In a reverseLayout list the oldest loaded row is the top of
                    // the viewport; scrolling to it pulls the next page in.
                    val oldestLoaded = pagingItems.itemCount - 1
                    if (oldestLoaded >= 0) listState.scrollToItem(oldestLoaded)
                    delay(50)
                    while (pagingItems.loadState.append is LoadState.Loading) {
                        delay(50)
                    }
                    if (pagingItems.itemCount == seenCount) {
                        // Main's history ends here; drop the request.
                        actions.clearScrollToMessage()
                        return@repeatOnLifecycle
                    }
                    seenCount = pagingItems.itemCount
                    pages++
                }
            }
            actions.clearScrollToMessage()
        }
    }

    // Handle back button when reaction mode is active
    BackHandler(enabled = reactionModeState != null) {
        actions.exitReactionMode()
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.surfaceContainerLowest),
        ) {
            TopAppBar(
                title = {
                    Column(
                        modifier = Modifier.clickable(onClick = onPeerClick),
                    ) {
                        Text(
                            text = peerName,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        // "Online" is live-link state. "Last seen" comes from
                        // the durable, verified inbound-activity record and never
                        // from an outgoing message or a failed probe.
                        val lastActivity =
                            peerActivity
                                ?.takeIf { it.destinationHash.equals(destinationHash, ignoreCase = true) }
                                ?.lastReceivedAt ?: 0L
                        val linkMatchesConversation =
                            currentConversationHash?.equals(destinationHash, ignoreCase = true) == true
                        val hasActiveLink = linkMatchesConversation && conversationLinkState?.isActive == true
                        val isEstablishing = linkMatchesConversation && conversationLinkState?.isEstablishing == true
                        val hasRecentActivity =
                            lastActivity > 0 &&
                                timestampTick - lastActivity in 0 until (5 * 60 * 1000L)

                        // Debug logging
                        android.util.Log.d(
                            "MessagingScreen",
                            "Online indicator: hasActiveLink=$hasActiveLink, isEstablishing=$isEstablishing, " +
                                "hasRecentActivity=$hasRecentActivity, lastActivity=$lastActivity, linkState=$conversationLinkState",
                        )

                        if (lastActivity > 0 || hasActiveLink || isEstablishing) {
                            // Differentiate the dot when the source is a live
                            // link (solid MeshConnected + link icon) vs just a
                            // recent announce / proof (MeshConnected at 60%
                            // alpha + no link icon). Same color family so the
                            // "online" affordance still reads at a glance, but
                            // the alpha + icon split lets a user tell whether
                            // they have a live link or just a recent announce.
                            val dotTint = when {
                                hasActiveLink -> MeshConnected
                                hasRecentActivity -> MeshConnected.copy(alpha = 0.6f)
                                else -> MeshOffline
                            }
                            val dotContentDescription = when {
                                isEstablishing -> stringResource(R.string.messaging_status_connecting)
                                hasActiveLink -> stringResource(R.string.messaging_status_online_link_active)
                                hasRecentActivity -> stringResource(R.string.messaging_status_last_seen_recently)
                                else -> stringResource(R.string.messaging_status_offline)
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                // Status dot - color and animation based on state
                                if (isEstablishing) {
                                    // Pulsing dot when establishing
                                    val infiniteTransition = rememberInfiniteTransition(label = "establishing")
                                    val alpha by infiniteTransition.animateFloat(
                                        initialValue = 0.3f,
                                        targetValue = 1f,
                                        animationSpec =
                                            infiniteRepeatable(
                                                animation = tween(700, easing = LinearEasing),
                                                repeatMode = RepeatMode.Reverse,
                                            ),
                                        label = "pulse",
                                    )
                                    Icon(
                                        imageVector = Icons.Default.Circle,
                                        contentDescription = dotContentDescription,
                                        tint = MeshConnected.copy(alpha = alpha),
                                        modifier = Modifier.size(8.dp),
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Default.Circle,
                                        contentDescription = dotContentDescription,
                                        tint = dotTint,
                                        modifier = Modifier.size(8.dp),
                                    )
                                }

                                // Status text. "Online" is reserved for an
                                // ACTIVE LINK only — that's the one signal
                                // proving the peer is reachable right now.
                                //
                                // Announce-only presence (hasRecentActivity)
                                // is a weaker signal: announces in RNS's
                                // announce_table get re-emitted to newly-
                                // connected interfaces with reception
                                // timestamp = NOW, so a peer who hasn't
                                // launched the app since our last reconnect
                                // can still appear "fresh" via cache
                                // replay. The honest label there is
                                // "Last seen X ago" — the user can read
                                // the relative time and decide whether to
                                // expect a reply.
                                val statusText =
                                    when {
                                        isEstablishing -> stringResource(R.string.messaging_status_connecting_long)
                                        hasActiveLink -> stringResource(R.string.messaging_status_online)
                                        lastActivity > 0 ->
                                            stringResource(
                                                R.string.messaging_status_last_seen,
                                                formatTimeSince(context, lastActivity, timestampTick),
                                            )
                                        else -> ""
                                    }
                                Text(
                                    text = statusText,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )

                                // Link indicator icon when link is active.
                                // Only shown for hasActiveLink (not for
                                // hasRecentActivity) so the icon presence is
                                // the second visual disambiguator on top of
                                // the dot's alpha — a glanceable "live link"
                                // signal vs "recent announce".
                                if (hasActiveLink) {
                                    Icon(
                                        imageVector = Icons.Default.Link,
                                        contentDescription = stringResource(R.string.messaging_active_link),
                                        tint = MeshConnected,
                                        modifier = Modifier.size(12.dp),
                                    )
                                }
                            }
                        }
                    }
                },
                navigationIcon = {
                    IconButton(
                        onClick = {
                            if (showVoiceControls && voiceRecordingState.selectedRecording == null) {
                                cancelActiveVoiceRecording()
                            }
                            onBackClick()
                        },
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.back),
                        )
                    }
                },
                actions = {
                    // Voice call button — opens the codec dialog
                    // immediately, then a LaunchedEffect on the dialog
                    // block (below) fires the link-speed probe. The
                    // dialog's PathInfoSection renders a spinner while
                    // the probe is in flight; the recommendation tier
                    // updates when it completes. No blocking on the
                    // button itself — instant UI feedback.
                    IconButton(
                        onClick = {
                            // Reset to DEFAULT so a stale recommendation
                            // from a prior open doesn't flash before the
                            // fresh probe lands.
                            recommendedCodecProfile = CodecProfile.DEFAULT
                            isProbingLinkSpeed = true
                            showCodecSelectionDialog = true
                        },
                    ) {
                        Icon(
                            imageVector = Icons.Default.Call,
                            contentDescription = stringResource(R.string.messaging_voice_call),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    // Location sharing button
                    IconButton(
                        onClick = {
                            // Check if we're actively sharing with this peer
                            val isSharingWithPeer =
                                locationSharingState == LocationSharingState.SHARING_WITH_THEM ||
                                    locationSharingState == LocationSharingState.MUTUAL

                            if (isSharingWithPeer) {
                                // Show confirmation to stop sharing
                                showStopSharingDialog = true
                            } else if (LocationPermissionManager.hasPermission(context)) {
                                showShareLocationSheet = true
                            } else {
                                showLocationPermissionSheet = true
                            }
                        },
                    ) {
                        Icon(
                            imageVector =
                                if (locationSharingState != LocationSharingState.NONE) {
                                    Icons.Default.LocationOn
                                } else {
                                    Icons.Outlined.LocationOn
                                },
                            contentDescription = stringResource(R.string.messaging_share_location),
                            tint =
                                if (locationSharingState != LocationSharingState.NONE) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                        )
                    }

                    // Locate on map button (only visible when contact has a known location)
                    if (hasContactLocation) {
                        IconButton(
                            onClick = { onLocateOnMap(destinationHash) },
                        ) {
                            Icon(
                                imageVector = Icons.Default.Map,
                                contentDescription = stringResource(R.string.locate_on_map),
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }

                    // Star toggle button for contact status
                    StarToggleButton(
                        isStarred = isContactSaved,
                        onClick = { actions.toggleContact() },
                    )

                    // Overflow menu
                    Box {
                        var showOverflowMenu by remember { mutableStateOf(false) }
                        IconButton(onClick = { showOverflowMenu = true }) {
                            Icon(
                                imageVector = Icons.Default.MoreVert,
                                contentDescription = stringResource(R.string.messaging_more_options),
                                tint =
                                    if (isSyncing) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                            )
                        }
                        DropdownMenu(
                            expanded = showOverflowMenu,
                            onDismissRequest = { showOverflowMenu = false },
                            shape = RoundedCornerShape(12.dp),
                        ) {
                            DropdownMenuItem(
                                leadingIcon = {
                                    if (isSyncing) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(24.dp),
                                            strokeWidth = 2.dp,
                                        )
                                    } else {
                                        Icon(
                                            imageVector = Icons.Default.Refresh,
                                            contentDescription = null,
                                        )
                                    }
                                },
                                text = {
                                    Text(
                                        if (isSyncing) {
                                            stringResource(R.string.messaging_syncing)
                                        } else {
                                            stringResource(R.string.messaging_sync_messages)
                                        },
                                    )
                                },
                                onClick = {
                                    showOverflowMenu = false
                                    if (isSyncing) {
                                        showSyncStatusSheet = true
                                    } else {
                                        actions.syncFromPropagationNode()
                                    }
                                },
                            )
                            DropdownMenuItem(
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Default.FormatSize,
                                        contentDescription = null,
                                    )
                                },
                                text = { Text(stringResource(R.string.messaging_text_size)) },
                                onClick = {
                                    showOverflowMenu = false
                                    showTextSizeDialog = true
                                },
                            )
                            // Threads: rename the open thread from the app bar
                            // (threads-spec §6.2 entry point; the sheet row's
                            // `⋮ → Rename` is the other one). Main has no
                            // `threads` row — its label is the resource default.
                            val openThreadId = activeThread
                            if (threadsEnabled && openThreadId != null) {
                                DropdownMenuItem(
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Default.Edit,
                                            contentDescription = null,
                                        )
                                    },
                                    text = { Text(stringResource(R.string.thread_action_rename)) },
                                    onClick = {
                                        showOverflowMenu = false
                                        renameThreadId = openThreadId
                                    },
                                )
                            }
                            HorizontalDivider()
                            DropdownMenuItem(
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Default.Block,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.error,
                                    )
                                },
                                text = {
                                    Text(
                                        stringResource(R.string.messaging_block_user),
                                        color = MaterialTheme.colorScheme.error,
                                    )
                                },
                                onClick = {
                                    showOverflowMenu = false
                                    showBlockDialog = true
                                },
                            )
                        }
                    }
                },
                colors =
                    TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surface,
                        titleContentColor = MaterialTheme.colorScheme.onSurface,
                    ),
            )

            ConversationTransferTray(
                incomingTransfers = incomingTransfers,
                syncProgress = syncProgress,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )

            // Threads P2: the header pill (threads-spec §5.1) is the single
            // thread control on this screen — it names the open target and
            // opens the sheets switcher. Replaces the old chip bar.
            if (threadsEnabled) {
                ThreadPill(
                    pill = threadPill,
                    onClick = { showThreadSheet = true },
                    modifier = Modifier.padding(start = 16.dp, top = 4.dp, bottom = 4.dp),
                    pendingTitle = pendingThreadTitle,
                )
            }

            // Messages + Input area using Google's official pattern
            Column(
                modifier =
                    Modifier
                        .weight(1f)
                        .fillMaxWidth(),
            ) {
                    // Threads P2: pinned root header for the thread view (spec §6.5).
                    val threadHeader = threadView?.header
                    if (activeThread != null && threadHeader != null) {
                        ThreadPinnedHeader(
                            header = threadHeader,
                            replyCount = threadView?.replyCount ?: 0,
                            onClick =
                                if (threadHeader is ThreadHeaderUi.Root) {
                                    { threadView?.rootMessageId?.let(actions.openMainAtMessage) }
                                } else {
                                    null
                                },
                        )
                    }

                Box(
                    modifier =
                        Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                ) {
                    // `itemCount` is 0 while a freshly opened target's first page
                    // is still in flight - the pager starts in Loading and applies
                    // an empty snapshot before any item lands - so on its own it is
                    // not evidence that there is nothing to read: the empty screen
                    // blinked over every chat and thread open. It is a real state
                    // once a load finished with nothing in it; an errored load
                    // keeps showing it, as before, rather than a bare blank list.
                    val messageLoaded = pagingItems.loadState.refresh !is LoadState.Loading
                    if (pagingItems.itemCount == 0 && messageLoaded) {
                        EmptyMessagesState()
                    } else if (pagingItems.itemCount > 0) {
                        LazyColumn(
                            state = listState,
                            modifier =
                                Modifier
                                    .fillMaxSize()
                                    .simpleVerticalScrollbar(listState, reverseLayout = true),
                            contentPadding =
                                PaddingValues(
                                    start = 16.dp,
                                    end = 16.dp,
                                    top = 16.dp,
                                    // Space for input bar
                                    bottom = 16.dp,
                                ),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            // Messages anchored to bottom (industry standard)
                            reverseLayout = true,
                        ) {
                            // Paging3 infinite scroll: loads 30 messages initially,
                            // then loads more as user scrolls up
                            // DB returns DESC (newest first), reverseLayout shows newest at bottom
                            items(
                                count = pagingItems.itemCount,
                                key = pagingItems.itemKey { message -> message.id },
                                // All items are message bubbles
                                contentType = { "message" },
                            ) { index ->
                                val message = pagingItems[index]
                                if (message != null) {
                                    // Track message position for jump-to-original
                                    messagePositions[message.id] = index

                                    // Async image loading: check if this message has an uncached image
                                    // Using loadedImageIds in the key triggers recomposition when
                                    // the image is decoded and cached
                                    val needsImageLoading =
                                        message.hasImageAttachment &&
                                            message.decodedImage == null &&
                                            !loadedImageIds.contains(message.id)

                                    // Trigger async image loading if needed
                                    LaunchedEffect(message.id, needsImageLoading) {
                                        if (needsImageLoading && message.fieldsJson != null) {
                                            actions.loadImageAsync(message.id, message.fieldsJson)
                                        }
                                    }

                                    // Async reply preview loading: check if this message has a reply
                                    // that needs loading
                                    val needsReplyPreviewLoading =
                                        message.replyToMessageId != null &&
                                            !replyPreviewCache.containsKey(message.id)

                                    // Trigger async loading if needed
                                    LaunchedEffect(message.id, needsReplyPreviewLoading) {
                                        if (needsReplyPreviewLoading) {
                                            message.replyToMessageId?.let { replyToId ->
                                                actions.loadReplyPreviewAsync(message.id, replyToId)
                                            }
                                        }
                                    }

                                    // Get decoded image result (includes animated GIF data)
                                    val decodedResult = decodedImages[message.id]
                                    val cachedImage =
                                        decodedResult?.bitmap
                                            ?: if (message.decodedImage == null && loadedImageIds.contains(message.id)) {
                                                network.columba.app.ui.model.ImageCache
                                                    .get(message.id)
                                            } else {
                                                message.decodedImage
                                            }

                                    // Get cached reply preview if it was loaded after initial render
                                    val cachedReplyPreview = replyPreviewCache[message.id]

                                    // Create updated message with cached image, animated data, and reply preview
                                    val displayMessage =
                                        message.copy(
                                            decodedImage = cachedImage ?: message.decodedImage,
                                            imageData = decodedResult?.rawBytes,
                                            isAnimatedImage = decodedResult?.isAnimated ?: false,
                                            replyPreview = cachedReplyPreview ?: message.replyPreview,
                                        )

                                    // Wrap in SwipeableMessageBubble for swipe-to-reply
                                    SwipeableMessageBubble(
                                        isFromMe = displayMessage.isFromMe,
                                        onReply = { actions.setReplyTo(message.id) },
                                        modifier =
                                            Modifier
                                                // Hide message when it's being shown in reaction overlay
                                                // isMessageHidden controls visibility separately from overlay lifecycle
                                                .alpha(
                                                    if (reactionModeState?.messageId == message.id && reactionModeState?.isMessageHidden == true) 0f else 1f,
                                                ),
                                    ) {
                                        MessageBubble(
                                            message = displayMessage,
                                            isFromMe = displayMessage.isFromMe,
                                            clipboardManager = clipboardManager,
                                            threadHook = threadHooks[message.id],
                                            onThreadHookClick = { actions.selectThread(it) },
                                            myIdentityHash = myIdentityHash,
                                            peerName = peerName,
                                            syncProgress = syncProgress,
                                            transferProgress =
                                                activeTransferProgress.firstOrNull {
                                                    it.direction == Direction.OUT &&
                                                        it.messageHash?.equals(message.id, ignoreCase = true) == true
                                                },
                                            isImageLoading = needsImageLoading,
                                            fontScale = messageFontScale,
                                            timestampTick = timestampTick,
                                            voicePlayerState =
                                                voicePlayerState.takeIf { it.messageKey == displayMessage.id }
                                                    ?: VoiceMessagePlayerState(),
                                            voiceMetadata = voiceMetadata[displayMessage.id],
                                            onVoiceMetadataNeeded = { attachment ->
                                                voicePlayer.prepareMetadata(displayMessage.id, attachment)
                                            },
                                            onVoiceMetadataCancelled = voicePlayer.cancelMetadata,
                                            onVoiceToggle = {
                                                displayMessage.audioAttachment?.let { attachment ->
                                                    voicePlayer.toggle(displayMessage.id, attachment)
                                                }
                                            },
                                            onViewDetails = onViewMessageDetails,
                                            onRetry = { actions.retryFailedMessage(message.id) },
                                            onAddInterfaceConfig = { configText ->
                                                pendingInterfaceConfig = configText
                                            },
                                            onFileAttachmentTap = { messageId, fileIndex, filename ->
                                                selectedFileInfo = Triple(messageId, fileIndex, filename)
                                                showFileOptionsSheet = true
                                            },
                                            onReply = { actions.setReplyTo(message.id) },
                                            onReplyPreviewClick = { replyToId ->
                                                // Jump to original message
                                                messagePositions[replyToId]?.let { position ->
                                                    scope.launch {
                                                        listState.animateScrollToItem(position)
                                                    }
                                                }
                                            },
                                            onReact = { emoji -> actions.sendReaction(message.id, emoji) },
                                            onFetchPendingFile = { fileSizeBytes ->
                                                actions.fetchPendingFile(fileSizeBytes)
                                            },
                                            onImageOptionsTap = { messageId, isAnimated ->
                                                selectedImageMessageId = messageId
                                                selectedImageForOptionsIsAnimated = isAnimated
                                                showImageOptionsSheet = true
                                            },
                                            onLongPress = { msgId, fromMe, failed, bitmap, x, y, width, height ->
                                                // Dismiss keyboard before entering reaction mode
                                                keyboardController?.hide()
                                                actions.enterReactionMode(msgId, index, fromMe, failed, bitmap, x, y, width, height)
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                val latest = pagingItems.itemSnapshotList.firstOrNull()
                val emptyChat = latest == null && currentConversationHash == destinationHash
                val firstOutbound = latest?.takeIf { it.isFromMe && it.id == state.firstOutboundId }
                if (firstOutbound != null && messageText.isBlank()) {
                    FirstDeliveryHint(firstOutbound.status)
                } else if (emptyChat && messageText.isNotBlank() && !isSending) {
                    DraftHint(waitingForIdentity = state.myIdentityHash == null, connecting = conversationLinkState?.isEstablishing == true)
                }

                // Reply input bar (shown when replying to a message)
                pendingReplyTo?.let { replyPreview ->
                    ReplyInputBar(
                        replyPreview = replyPreview,
                        onCancelReply = { actions.clearReplyTo() },
                    )
                }

                if (showVoiceControls && voiceRecordingState.selectedRecording == null) {
                    VoiceRecordingControls(
                        state = voiceRecordingState,
                        hasPermission =
                            androidx.core.content.ContextCompat.checkSelfPermission(
                                context,
                                Manifest.permission.RECORD_AUDIO,
                            ) == android.content.pm.PackageManager.PERMISSION_GRANTED,
                        permissionPermanentlyDenied = audioPermissionPermanentlyDenied,
                        isSupported = state.isVoiceMessageSupported,
                        isBlockedByCall = isVoiceRecordingBlockedByCall,
                        onRequestPermission = {
                            audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        },
                        onOpenPermissionSettings = {
                            context.startActivity(
                                Intent(
                                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    Uri.fromParts("package", context.packageName, null),
                                ),
                            )
                        },
                        onStart = {
                            voicePlayer.close()
                            actions.requestStartVoiceRecording(voiceMessageFormat)
                        },
                        onStop = { actions.requestStopVoiceRecording() },
                        onCancel = {
                            voicePlayer.close()
                            actions.requestCancelVoiceRecording()
                            showVoiceControls = false
                        },
                    )
                } else {
                    // Message Input Bar - at bottom of Column
                    MessageInputBar(
                    placeholder =
                        if (activeThread != null) {
                            stringResource(R.string.thread_reply_placeholder)
                        } else {
                            null
                        },
                    modifier =
                        Modifier
                            .fillMaxWidth(),
                    messageText = messageText,
                    onMessageTextChange = {
                        draftRestored = true
                        messageText = it
                        actions.onDraftTextChanged(it)
                    },
                    selectedImageData = selectedImageData,
                    selectedImageIsAnimated = selectedImageIsAnimated,
                    onImageContentReceived = { data, format, isAnimated ->
                        actions.selectImage(data, format, isAnimated)
                    },
                    onClearImage = { actions.clearSelectedImage() },
                    selectedFileAttachments = selectedFileAttachments,
                    totalAttachmentSize = totalAttachmentSize,
                    onRemoveFileAttachment = { index -> actions.removeFileAttachment(index) },
                    hasVoiceAttachment = voiceRecordingState.selectedRecording != null,
                    voiceAttachmentDurationMillis = voiceRecordingState.selectedRecording?.durationMillis,
                    voicePreviewState =
                        voicePlayerState.takeIf { it.messageKey == VOICE_PREVIEW_KEY }
                            ?: VoiceMessagePlayerState(),
                    onVoicePreviewToggle = {
                        voiceRecordingState.selectedRecording?.file?.let { file ->
                            voicePlayer.toggleFile(
                                VOICE_PREVIEW_KEY,
                                file,
                                voiceRecordingState.selectedFormat ?: VoiceMessageFormat.DEFAULT,
                            )
                        }
                    },
                    onRemoveVoiceAttachment = {
                        voicePlayer.close()
                        actions.requestRemoveVoiceRecording()
                        showVoiceControls = false
                    },
                    onSendClick = {
                        val hasComposerContent =
                            listOf(
                                messageText.isNotBlank(),
                                selectedImageData != null,
                                selectedFileAttachments.isNotEmpty(),
                                voiceRecordingState.selectedRecording != null,
                            ).any { it }
                        if (hasComposerContent) {
                            voicePlayer.close()
                            val wasVoiceMessage = voiceRecordingState.selectedRecording != null
                            actions.sendMessage(destinationHash, messageText)
                            inputPanelMode =
                                inputPanelModeAfterSend(
                                    currentMode = inputPanelMode,
                                    wasVoiceMessage = wasVoiceMessage,
                                    imeIsVisible = imeIsVisible,
                                )
                        }
                    },
                    isSending = isSending,
                    onAttachmentPanelToggle = {
                        if (inputPanelMode == InputPanelMode.PANEL) {
                            inputPanelMode = InputPanelMode.NONE
                        } else {
                            inputPanelMode = InputPanelMode.PANEL
                            keyboardController?.hide()
                        }
                    },
                    isAttachmentPanelActive = inputPanelMode == InputPanelMode.PANEL,
                    )
                }

                // Bottom space: attachment panel, keyboard spacer, or nothing
                when (inputPanelMode) {
                    InputPanelMode.PANEL -> {
                        AttachmentPanel(
                            panelHeight = panelHeightDp,
                            onPhotosClick = {
                                photosPickerThreadHex = state.selectedThread
                                val request =
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                if (!photosPickerLauncher.launchSafely(request)) {
                                    context.showNoFileManagerToast()
                                }
                                inputPanelMode = InputPanelMode.NONE
                            },
                            onGalleryClick = {
                                if (!imageLauncher.launchSafely("image/*")) {
                                    context.showNoFileManagerToast()
                                }
                                inputPanelMode = InputPanelMode.NONE
                            },
                            onFileClick = {
                                if (!filePickerLauncher.launchSafely(arrayOf("*/*"))) {
                                    Log.w("MessagingScreen", "No file manager found")
                                    context.showNoFileManagerToast()
                                }
                                inputPanelMode = InputPanelMode.NONE
                            },
                            onVoiceClick = {
                                showVoiceMessageQualityDialog = true
                                inputPanelMode = InputPanelMode.NONE
                            },
                            modifier = Modifier.navigationBarsPadding(),
                        )
                }
                    InputPanelMode.KEYBOARD -> {
                        // No spacer here: MainActivity's NavHost owns the IME
                        // inset (max(ime, navClearance) padding), so the composer
                        // already sits flush above the keyboard. A manual spacer
                        // would double-pad and paint a dead band over the page.
                    }
                    InputPanelMode.NONE -> {
                        // Nav bar padding only when nothing else is showing
                        Spacer(modifier = Modifier.navigationBarsPadding())
                    }
                }
            }
        }

        // Reaction mode overlay - appears above entire screen with dimmed background
        // key() ensures each overlay is a unique composition - when instanceId changes,
        // the old composition is disposed (cancelling its coroutines) and a new one starts
        reactionModeState?.let { state ->
            key(state.instanceId) {
                var showFullEmojiPicker by remember { mutableStateOf(false) }
                var showDeleteConfirmation by remember { mutableStateOf(false) }
                var showResendConfirmation by remember { mutableStateOf(false) }

                // Delete confirmation dialog
                if (showDeleteConfirmation) {
                    ScrollableAlertDialog(
                        onDismissRequest = {
                            showDeleteConfirmation = false
                            actions.exitReactionMode()
                        },
                        title = { Text(stringResource(R.string.messaging_delete_message)) },
                        text = { Text(stringResource(R.string.messaging_delete_message_body)) },
                        confirmButton = {
                            androidx.compose.material3.TextButton(
                                onClick = {
                                    showDeleteConfirmation = false
                                    actions.deleteMessage(state.messageId)
                                    actions.exitReactionMode()
                                },
                            ) {
                                Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error)
                            }
                        },
                        dismissButton = {
                            androidx.compose.material3.TextButton(
                                onClick = {
                                    showDeleteConfirmation = false
                                    actions.exitReactionMode()
                                },
                            ) {
                                Text(stringResource(R.string.cancel))
                            }
                        },
                    )
                }

                // Full emoji picker dialog (shown when "+" is tapped in inline bar)
                if (showFullEmojiPicker) {
                    FullEmojiPickerDialog(
                        onEmojiSelected = { emoji ->
                            actions.sendReaction(state.messageId, emoji)
                            showFullEmojiPicker = false
                            // Direct exit, no animation needed for full picker
                            actions.exitReactionMode()
                        },
                        onDismiss = { showFullEmojiPicker = false },
                    )
                }

                // Re-send confirmation dialog (sent voice messages only)
                if (showResendConfirmation) {
                    ScrollableAlertDialog(
                        onDismissRequest = {
                            showResendConfirmation = false
                            actions.exitReactionMode()
                        },
                        title = { Text(stringResource(R.string.message_voice_resend)) },
                        text = { Text(stringResource(R.string.message_voice_resend_confirm_body)) },
                        confirmButton = {
                            androidx.compose.material3.TextButton(
                                onClick = {
                                    showResendConfirmation = false
                                    actions.resendVoiceMessage(state.messageId)
                                    actions.exitReactionMode()
                                },
                            ) {
                                Text(stringResource(R.string.message_voice_resend))
                            }
                        },
                        dismissButton = {
                            androidx.compose.material3.TextButton(
                                onClick = {
                                    showResendConfirmation = false
                                    actions.exitReactionMode()
                                },
                            ) {
                                Text(stringResource(R.string.cancel))
                            }
                        },
                    )
                }

                // Capture the selected message's text once when the overlay opens. Keyed on
                // messageId so a later paging refresh that momentarily drops the row from the
                // snapshot window can't make the "Select text" button vanish mid-overlay.
                val selectableMessageContent =
                    remember(state.messageId) {
                        pagingItems.itemSnapshotList
                            .find { it?.id == state.messageId }
                            ?.content
                            ?.takeIf { it.isNotBlank() }
                    }

                // Voice actions for the long-press menu: sent voice messages only.
                // Re-send additionally requires an idle sender and a settled status;
                // unavailable actions are hidden, not disabled.
                val overlayVoiceMessage =
                    remember(state.messageId) {
                        pagingItems.itemSnapshotList.find { it?.id == state.messageId }
                    }
                val overlayVoiceAttachment =
                    overlayVoiceMessage
                        ?.takeIf { it.isFromMe }
                        ?.audioAttachment
                        ?.takeIf { it.mode != AudioAttachmentMode.UNSUPPORTED && it.payloadRef != null }
                // A payload reference can outlive its file or be empty/malformed, so
                // confirm the recording actually loads before offering actions that
                // would fail. Hidden until the probe answers.
                var voicePayloadAvailable by remember(state.messageId) {
                    mutableStateOf<Boolean?>(null)
                }
                LaunchedEffect(state.messageId, overlayVoiceAttachment) {
                    voicePayloadAvailable =
                        overlayVoiceAttachment != null &&
                            actions.isVoicePayloadAvailable(state.messageId)
                }
                val voiceDownloadAction: (() -> Unit)? =
                    overlayVoiceAttachment
                        ?.takeIf { voicePayloadAvailable == true }
                        ?.let { audio ->
                            {
                                pendingVoiceSave = state.messageId
                                val extension = if (audio.mode.isCodec2) "wav" else "ogg"
                                if (!voiceSaveLauncher.launchSafely("voice_${state.messageId.take(8)}.$extension")) {
                                    pendingVoiceSave = null
                                    context.showNoFileManagerToast()
                                }
                            }
                        }
                val voiceResendAction: (() -> Unit)? =
                    overlayVoiceMessage
                        ?.takeIf { voicePayloadAvailable == true }
                        ?.takeIf { it.isFromMe }
                        ?.takeIf { !isSending }
                        ?.takeIf {
                            it.status == "sent" || it.status == "delivered" || it.status == "failed"
                        }
                        ?.audioAttachment
                        ?.let { { showResendConfirmation = true } }

                ReactionModeOverlay(
                    messageId = state.messageId,
                    isFromMe = state.isFromMe,
                    isFailed = state.isFailed,
                    messageBitmap = state.messageBitmap,
                    messageX = state.messageX,
                    messageY = state.messageY,
                    messageWidth = state.messageWidth,
                    messageHeight = state.messageHeight,
                    messageContent = selectableMessageContent,
                    onReactionSelected = { emoji ->
                        actions.sendReaction(state.messageId, emoji)
                    },
                    onShowFullPicker = { showFullEmojiPicker = true },
                    onReply = {
                        actions.setReplyTo(state.messageId)
                    },
                    onCopy = {
                        val message =
                            pagingItems.itemSnapshotList
                                .find { it?.id == state.messageId }
                        message?.let {
                            clipboardManager.setText(
                                androidx.compose.ui.text
                                    .AnnotatedString(it.content),
                            )
                        }
                    },
                    onSelectText =
                        selectableMessageContent?.let { content -> { selectableText = content } },
                    onViewDetails = { onViewMessageDetails(state.messageId) },
                    onRetry =
                        if (state.isFailed) {
                            { actions.retryFailedMessage(state.messageId) }
                        } else {
                            null
                        },
                    onVoiceDownload = voiceDownloadAction,
                    onVoiceResend = voiceResendAction,
                    onDelete = { showDeleteConfirmation = true },
                    onThreadFromHere =
                        if (threadsEnabled && activeThread == null) {
                            {
                                val rootContent =
                                    pagingItems.itemSnapshotList
                                        .find { it?.id == state.messageId }?.content.orEmpty()
                                actions.startThreadFromMessage(state.messageId, rootContent)
                            }
                        } else {
                            null
                        },
                    onDismissStarted = {
                        // Show original message immediately when dismiss animation starts
                        actions.showOriginalMessage()
                    },
                    onDismiss = {
                        // Clean up after animation completes
                        // key() handles race condition - if user long-pressed another message,
                        // this composition was disposed and this callback never runs
                        actions.exitReactionMode()
                    },
                )
            }
        }
    }

    // Select-text dialog (issue #920): lets the user highlight and copy substrings of a
    // message, which the chat bubble can't offer because long-press is reserved for reactions.
    selectableText?.let { text ->
        SelectableTextDialog(
            text = text,
            onDismiss = { selectableText = null },
        )
    }

    // File attachment options bottom sheet
    if (showFileOptionsSheet && selectedFileInfo != null) {
        val (messageId, fileIndex, filename) = selectedFileInfo!!
        FileAttachmentOptionsSheet(
            filename = filename,
            onOpenWith = {
                showFileOptionsSheet = false
                scope.launch {
                    val result = actions.getFileAttachmentUri(context, messageId, fileIndex)
                    if (result != null) {
                        val (uri, mimeType) = result
                        val intent =
                            Intent(Intent.ACTION_VIEW).apply {
                                setDataAndType(uri, mimeType)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                        @Suppress("SwallowedException") // User is notified via Toast
                        try {
                            context.startActivity(Intent.createChooser(intent, null))
                        } catch (e: Exception) {
                            withContext(Dispatchers.Main) {
                                Toast.makeText(context, context.getString(R.string.messaging_no_app_open_file), Toast.LENGTH_SHORT).show()
                            }
                        }
                    } else {
                        withContext(Dispatchers.Main) {
                            Toast.makeText(context, context.getString(R.string.messaging_failed_to_load_file), Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            },
            onSaveToDevice = {
                showFileOptionsSheet = false
                pendingFileSave = Triple(messageId, fileIndex, filename)
                if (!fileSaveLauncher.launchSafely(filename)) {
                    context.showNoFileManagerToast()
                }
            },
            onUpdatePyxis =
                if (isPyxisUpdateFilename(filename)) {
                    {
                        showFileOptionsSheet = false
                        scope.launch {
                            val result = actions.getFileAttachmentUri(context, messageId, fileIndex)
                            if (result != null) {
                                onUpdatePyxisPackage(result.first)
                            } else {
                                withContext(Dispatchers.Main) {
                                    Toast.makeText(
                                        context,
                                        context.getString(R.string.pyxis_update_attachment_load_failed),
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                }
                            }
                        }
                    }
                } else {
                    null
                },
            onDismiss = {
                showFileOptionsSheet = false
                selectedFileInfo = null
            },
        )
    }

    // Image options bottom sheet
    if (showImageOptionsSheet && selectedImageMessageId != null) {
        val messageId = selectedImageMessageId!!
        ImageOptionsSheet(
            onSaveToDevice = {
                showImageOptionsSheet = false
                scope.launch {
                    val extension = actions.getImageExtension(messageId)
                    pendingImageSave = Pair(messageId, extension)
                    if (!imageSaveLauncher.launchSafely("image.$extension")) {
                        context.showNoFileManagerToast()
                    }
                }
            },
            onShare = {
                showImageOptionsSheet = false
                scope.launch {
                    val result = actions.getImageShareUri(context, messageId)
                    if (result != null) {
                        val (uri, mimeType) = result
                        val intent =
                            Intent(Intent.ACTION_SEND).apply {
                                type = mimeType
                                putExtra(Intent.EXTRA_STREAM, uri)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                        @Suppress("SwallowedException") // User is notified via Toast
                        try {
                            context.startActivity(Intent.createChooser(intent, context.getString(R.string.messaging_share_image)))
                        } catch (e: Exception) {
                            withContext(Dispatchers.Main) {
                                Toast.makeText(context, context.getString(R.string.messaging_no_app_to_share), Toast.LENGTH_SHORT).show()
                            }
                        }
                    } else {
                        withContext(Dispatchers.Main) {
                            Toast.makeText(context, context.getString(R.string.messaging_failed_to_load_image), Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            },
            onDismiss = {
                showImageOptionsSheet = false
                selectedImageMessageId = null
            },
        )
    }

    // Threads P2: threads sheet (header pill entry point; chat-card "View all"
    // opens the same sheet from the chat list).
    if (showThreadSheet) {
        ThreadSheet(
            state = threadSheetState,
            onDismiss = { showThreadSheet = false },
            onThreadClick = { threadIdHex ->
                showThreadSheet = false
                actions.selectThread(threadIdHex)
            },
            onMainClick = { actions.selectThread(null) },
            onCreateThread = {
                showThreadSheet = false
                actions.startNewThread()
            },
            onRename = actions.renameThread,
            onMarkRead = actions.markThreadRead,
            onArchive = actions.archiveThreads,
            onUnarchive = actions.unarchiveThreads,
            onReopenThread = actions.selectThread,
            onDelete = actions.deleteThread,
        )
    }

    // Rename the open thread from the chat app bar (threads-spec §6.2). Seeded
    // with the stored local title, so "Reset to automatic" appears only when
    // one exists — the same rules as the sheet's dialog.
    val renameTarget = renameThreadId
    if (renameTarget != null) {
        val localTitle =
            threadSheetState.allRows.firstOrNull { it.threadIdHex == renameTarget }?.title.orEmpty()
        ThreadRenameDialog(
            initialTitle = localTitle,
            onConfirm = { newTitle ->
                actions.renameThread(renameTarget, newTitle)
                renameThreadId = null
            },
            onResetToAutomatic = {
                actions.renameThread(renameTarget, null)
                renameThreadId = null
            },
            onDismiss = { renameThreadId = null },
        )
    }

    // Location permission bottom sheet
    if (showLocationPermissionSheet) {
        LocationPermissionBottomSheet(
            onDismiss = { showLocationPermissionSheet = false },
            onRequestPermissions = {
                showLocationPermissionSheet = false
                locationPermissionLauncher.launch(
                    LocationPermissionManager.getRequiredPermissions().toTypedArray(),
                )
            },
            sheetState = locationPermissionSheetState,
            primaryActionLabel = stringResource(R.string.messaging_allow_location),
        )
    }

    // Share location bottom sheet
    if (showShareLocationSheet) {
        QuickShareLocationBottomSheet(
            contactName = peerName,
            onDismiss = { showShareLocationSheet = false },
            onStartSharing = { duration ->
                actions.startSharingWithPeer(destinationHash, peerName, duration)
                showShareLocationSheet = false
            },
            sheetState = shareLocationSheetState,
        )
    }

    // Stop sharing confirmation dialog
    if (showStopSharingDialog) {
        ScrollableAlertDialog(
            onDismissRequest = { showStopSharingDialog = false },
            icon = {
                Icon(
                    Icons.Default.LocationOff,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                )
            },
            title = { Text(stringResource(R.string.messaging_stop_sharing_title)) },
            text = { Text(stringResource(R.string.messaging_stop_sharing_body, peerName)) },
            confirmButton = {
                Button(
                    onClick = {
                        actions.stopSharingWithPeer(destinationHash)
                        showStopSharingDialog = false
                    },
                    colors =
                        ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                        ),
                ) {
                    Text(stringResource(R.string.messaging_stop_sharing))
                }
            },
            dismissButton = {
                TextButton(onClick = { showStopSharingDialog = false }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }

    // Sync status bottom sheet - shows real-time propagation sync progress
    if (showSyncStatusSheet) {
        SyncStatusBottomSheet(
            syncProgress = syncProgress,
            onDismiss = { showSyncStatusSheet = false },
            sheetState = syncStatusSheetState,
        )
    }

    // Image quality selection dialog
    qualitySelectionState?.let { state ->
        val sharedImageCount = actions.pendingSharedImageCount()
        ImageQualitySelectionDialog(
            recommendedPreset = state.recommendedPreset,
            linkState = currentLinkState,
            transferTimeEstimates = state.transferTimeEstimates,
            onSelect = { preset ->
                if (sharedImageCount > 1) {
                    actions.selectImageQualityForSharedImages(preset)
                } else {
                    actions.selectImageQuality(preset)
                }
            },
            onDismiss = { actions.dismissQualitySelection() },
            imageCount = sharedImageCount,
        )
    }

    if (showVoiceMessageQualityDialog) {
        QualitySelectionDialog(
            title = stringResource(R.string.voice_message_quality_dialog_title),
            subtitle = stringResource(R.string.voice_message_quality_dialog_subtitle),
            options =
                VoiceMessageFormat.OUTBOUND_OPTIONS.map { format ->
                    QualityOption(
                        format,
                        stringResource(format.displayNameRes),
                        stringResource(format.descriptionRes),
                    )
                },
            initialSelection = voiceMessageFormat,
            recommendedOption = VoiceMessageFormat.DEFAULT,
            linkState = conversationLinkState,
            confirmButtonText = stringResource(R.string.voice_message_quality_dialog_record),
            onDismiss = { showVoiceMessageQualityDialog = false },
            onConfirm = { format ->
                showVoiceMessageQualityDialog = false
                voiceMessageFormat = format
                showVoiceControls = true
                when {
                    !state.isVoiceMessageSupported -> Unit
                    isVoiceRecordingBlockedByCall -> Unit
                    androidx.core.content.ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.RECORD_AUDIO,
                    ) == android.content.pm.PackageManager.PERMISSION_GRANTED ->
                        actions.requestStartVoiceRecording(format)
                    audioPermissionPermanentlyDenied -> Unit
                    else -> audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                }
            },
        )
    }

    // Codec selection dialog for voice calls. Fires the link-speed
    // probe via LaunchedEffect when the dialog enters composition (and
    // re-fires on re-open). isProbingLinkSpeed flips to false when the
    // probe completes; PathInfoSection swaps its spinner for the
    // recommendation tier at the same moment.
    if (showCodecSelectionDialog) {
        LaunchedEffect(Unit) {
            recommendedCodecProfile = actions.getRecommendedCodecProfile()
            isProbingLinkSpeed = false
        }
        CodecSelectionDialog(
            recommendedProfile = recommendedCodecProfile,
            linkState = conversationLinkState,
            isProbing = isProbingLinkSpeed,
            onDismiss = { showCodecSelectionDialog = false },
            onProfileSelected = { profile ->
                showCodecSelectionDialog = false
                scope.launch {
                    withContext(Dispatchers.IO) { actions.cancelActiveVoiceRecording() }
                    onVoiceCall(profile.code)
                }
            },
        )
    }

    // Text size dialog
    if (showTextSizeDialog) {
        TextSizeDialog(
            currentScale = messageFontScale,
            onScaleChange = { actions.saveMessageFontScale(it) },
            onDismiss = { showTextSizeDialog = false },
        )
    }

    // Block user dialog
    if (showBlockDialog) {
        BlockUserDialog(
            peerName = peerName,
            isTransportEnabled = isTransportEnabled,
            onConfirm = { deleteMessages, blackholeEnabled ->
                actions.blockUser(deleteMessages, blackholeEnabled)
                showBlockDialog = false
                onBackClick()
                android.widget.Toast
                    .makeText(context, context.getString(R.string.messaging_blocked_user, peerName), android.widget.Toast.LENGTH_SHORT)
                    .show()
            },
            onDismiss = { showBlockDialog = false },
        )
    }

    pendingInterfaceConfig?.let { configText ->
        interfaceImportDialog(configText) { pendingInterfaceConfig = null }
    }
}

/**
 * Best-effort snapshot of a message bubble for the reaction overlay (COLUMBA-20).
 * The recorded layer can be empty in headless rendering; when capture fails the
 * overlay falls back to rendering the message text, so return null instead of
 * letting the failure escape the long-press handler.
 */
private suspend fun captureBubbleSnapshot(graphicsLayer: GraphicsLayer): ImageBitmap? =
    try {
        graphicsLayer.toImageBitmap()
    } catch (_: IllegalArgumentException) {
        null
    }

@Suppress("UnusedParameter") // Params kept for API consistency; actions handled by overlay
@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
fun MessageBubble(
    message: network.columba.app.ui.model.MessageUi,
    isFromMe: Boolean,
    clipboardManager: androidx.compose.ui.platform.ClipboardManager,
    myIdentityHash: String? = null,
    peerName: String = "",
    syncProgress: SyncProgress = SyncProgress.Idle,
    transferProgress: TransferProgressUpdate? = null,
    isImageLoading: Boolean = false,
    fontScale: Float = 1.0f,
    timestampTick: Long = System.currentTimeMillis(),
    voicePlayerState: VoiceMessagePlayerState = VoiceMessagePlayerState(),
    voiceMetadata: VoiceMessageMetadata? = null,
    onVoiceMetadataNeeded: (AudioAttachmentUi) -> Unit = {},
    onVoiceMetadataCancelled: (String) -> Unit = {},
    onVoiceToggle: () -> Unit = {},
    onViewDetails: (messageId: String) -> Unit = {},
    onRetry: () -> Unit = {},
    onFileAttachmentTap: (messageId: String, fileIndex: Int, filename: String) -> Unit = { _, _, _ -> },
    onAddInterfaceConfig: (configText: String) -> Unit = {},
    onReply: () -> Unit = {},
    onReplyPreviewClick: (replyToMessageId: String) -> Unit = {},
    onReact: (emoji: String) -> Unit = {},
    onFetchPendingFile: (fileSizeBytes: Long) -> Unit = {},
    onImageOptionsTap: (messageId: String, isAnimated: Boolean) -> Unit = { _, _ -> },
    onLongPress: (
        messageId: String,
        isFromMe: Boolean,
        isFailed: Boolean,
        bitmap: androidx.compose.ui.graphics.ImageBitmap?,
        x: Float,
        y: Float,
        width: Int,
        height: Int,
    ) -> Unit = { _, _, _, _, _, _, _, _ -> },
    /** Threads P2: "N replies" hook under this bubble (Main roots only). */
    threadHook: ThreadHookUi? = null,
    onThreadHookClick: (threadIdHex: String) -> Unit = {},
) {
    val hapticFeedback = LocalHapticFeedback.current
    val graphicsLayer = rememberGraphicsLayer()
    val scope = rememberCoroutineScope()
    var bubbleX by remember { mutableStateOf(0f) }
    var bubbleY by remember { mutableStateOf(0f) }
    var bubbleWidth by remember { mutableStateOf(0) }
    var bubbleHeight by remember { mutableStateOf(0) }

    // Signal-style press feedback: scale down to 0.95f after 100ms
    val interactionSource = remember { MutableInteractionSource() }
    var isPressed by remember { mutableStateOf(false) }
    var shouldScale by remember { mutableStateOf(false) }

    // Monitor press state
    LaunchedEffect(interactionSource) {
        interactionSource.interactions.collect { interaction ->
            when (interaction) {
                is PressInteraction.Press -> {
                    isPressed = true
                    // Delay before scaling (Signal uses 100ms)
                    kotlinx.coroutines.delay(100)
                    if (isPressed) {
                        shouldScale = true
                    }
                }
                is PressInteraction.Release,
                is PressInteraction.Cancel,
                -> {
                    isPressed = false
                    shouldScale = false
                }
            }
        }
    }

    // Animate scale
    val scale by animateFloatAsState(
        targetValue = if (shouldScale) 0.95f else 1f,
        animationSpec =
            tween(
                durationMillis = 200,
                easing = FastOutSlowInEasing,
            ),
        label = "bubble_scale",
    )

    val context = LocalContext.current
    var showFullscreenImage by remember { mutableStateOf(false) }
    var showMissingImageInfo by remember { mutableStateOf(false) }

    // Lightweight prefilters keep the parser off unrelated messages. Parsing
    // is pure and bounded (MAX_CONFIG_FILE_SIZE) so it is safe on the UI thread.
    val detectedInterfaceConfigs =
        remember(message.content, message.isFromMe) {
            if (!message.isFromMe &&
                message.content.contains("[[") &&
                message.content.contains('=')
            ) {
                InterfaceConfigCodec.parseSnippet(message.content)
                    .interfaces.map { it.config }
            } else {
                emptyList()
            }
        }

    BoxWithConstraints(
        modifier = Modifier.fillMaxWidth(),
    ) {
        val bubbleMaxWidth = minOf(maxWidth, BUBBLE_MAX_WIDTH)
        val imageMaxWidth = bubbleMaxWidth - 32.dp
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = if (isFromMe) Alignment.End else Alignment.Start,
        ) {
            // Keep signature status above every payload shape, including media,
            // attachments, and pending-file notifications.
            SignatureStatusChip(
                status = message.signatureStatus,
                modifier = Modifier.padding(bottom = 4.dp),
            )

            // Handle pending file notifications (system messages for files arriving via relay).
            // Structured as if/else rather than early returns: this body lives inside the
            // BoxWithConstraints lambda below, where non-local returns are prohibited.
            if (message.isPendingFileNotification) {
                // Superseded by actual file arrival - render nothing beyond the chip above
                if (!message.isSuperseded) {
                    message.pendingFileInfo?.let { info ->
                        PendingFileNotificationBubble(
                            pendingFileInfo = info,
                            peerName = peerName,
                            syncProgress = syncProgress,
                            onClick = { onFetchPendingFile(info.totalSize) },
                        )
                    }
                }
            } else {
                if (message.isMediaOnlyMessage) {
                    // GIF-only message: render large GIF without bubble, like Signal
                    Box(
                        modifier =
                            Modifier
                                .widthIn(max = bubbleMaxWidth)
                                .drawWithCache {
                                    val width = this.size.width.toInt()
                                    // Cap the recorded snapshot at the GPU-safe height (see the
                                    // text bubble path). A full-height capture of a very tall
                                    // bubble can exceed the hardware texture limit and fail.
                                    val captureHeight =
                                        min(
                                            this.size.height.toInt(),
                                            OVERLAY_MAX_CAPTURE_HEIGHT_PX,
                                        )
                                    onDrawWithContent {
                                        graphicsLayer.record(
                                            size =
                                                androidx.compose.ui.unit
                                                    .IntSize(width, captureHeight),
                                        ) {
                                            this@onDrawWithContent.drawContent()
                                        }
                                        drawContent()
                                    }
                                }.onGloballyPositioned { coordinates ->
                                    bubbleX = coordinates.positionInRoot().x
                                    bubbleY = coordinates.positionInRoot().y
                                    bubbleWidth = coordinates.size.width
                                    bubbleHeight = coordinates.size.height
                                }.scale(scale)
                                .combinedClickable(
                                    onClick = { showFullscreenImage = true },
                                    onLongClick = {
                                        hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
                                        scope.launch {
                                            val bitmap = captureBubbleSnapshot(graphicsLayer)
                                            val capturedHeight =
                                                min(bubbleHeight, OVERLAY_MAX_CAPTURE_HEIGHT_PX)
                                            onLongPress(message.id, isFromMe, message.status == "failed", bitmap, bubbleX, bubbleY, bubbleWidth, capturedHeight)
                                        }
                                    },
                                    indication = null,
                                    interactionSource = interactionSource,
                                ),
                    ) {
                        // Large GIF without bubble background
                        AsyncImage(
                            model =
                                ImageRequest
                                    .Builder(context)
                                    .data(message.imageData)
                                    .crossfade(true)
                                    .build(),
                            imageLoader = AnimatedImageLoader.getInstance(context),
                            contentDescription = stringResource(R.string.messaging_animated_gif),
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(16.dp)),
                            contentScale = ContentScale.FillWidth,
                        )

                        // Timestamp overlay at bottom-right corner
                        Box(
                            modifier =
                                Modifier
                                    .align(Alignment.BottomEnd)
                                    .padding(8.dp)
                                    .background(
                                        color = Color.Black.copy(alpha = 0.5f),
                                        shape = RoundedCornerShape(8.dp),
                                    ).padding(horizontal = 6.dp, vertical = 2.dp),
                        ) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = formatTimestamp(context, message.receivedAt ?: message.timestamp, timestampTick),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color.White,
                                )
                                if (isFromMe) {
                                    MessageStatusIndicator(
                                        status = message.status,
                                        color = Color.White,
                                    )
                                }
                            }
                        }
                    }

                    transferProgress?.let { progress ->
                        MessageTransferProgress(
                            update = progress,
                            modifier = Modifier.widthIn(max = bubbleMaxWidth).padding(top = 8.dp),
                        )
                    }

                    // Fullscreen dialog for GIF-only messages
                    val fullscreenImageData = message.imageData
                    if (showFullscreenImage && fullscreenImageData != null) {
                        FullscreenAnimatedImageDialog(
                            imageData = fullscreenImageData,
                            onDismiss = { showFullscreenImage = false },
                            onShowOptions = {
                                showFullscreenImage = false
                                onImageOptionsTap(message.id, true)
                            },
                        )
                    }
                } else {
                    // Regular message with bubble
                    Box {
                        Surface(
                            shape =
                                RoundedCornerShape(
                                    topStart = 20.dp,
                                    topEnd = 20.dp,
                                    bottomStart = if (isFromMe) 20.dp else 4.dp,
                                    bottomEnd = if (isFromMe) 4.dp else 20.dp,
                                ),
                            color =
                                if (isFromMe) {
                                    MaterialTheme.colorScheme.primaryContainer
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainerHigh
                                },
                            shadowElevation = 1.dp,
                            modifier =
                                Modifier
                                    .widthIn(max = bubbleMaxWidth)
                                    .drawWithCache {
                                        val width = this.size.width.toInt()
                                        // Cap the recorded snapshot at the GPU-safe height. A full-height
                                        // capture of a very tall bubble can exceed the hardware texture
                                        // limit and fail silently, leaving the reaction overlay blank.
                                        val captureHeight =
                                            min(
                                                this.size.height.toInt(),
                                                OVERLAY_MAX_CAPTURE_HEIGHT_PX,
                                            )
                                        onDrawWithContent {
                                            graphicsLayer.record(
                                                size =
                                                    androidx.compose.ui.unit
                                                        .IntSize(width, captureHeight),
                                            ) {
                                                this@onDrawWithContent.drawContent()
                                            }
                                            drawContent()
                                        }
                                    }.onGloballyPositioned { coordinates ->
                                        bubbleX = coordinates.positionInRoot().x
                                        bubbleY = coordinates.positionInRoot().y
                                        bubbleWidth = coordinates.size.width
                                        bubbleHeight = coordinates.size.height
                                    }.scale(scale) // Apply scale animation after bitmap capture
                                    .combinedClickable(
                                        onClick = {},
                                        onLongClick = {
                                            hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
                                            scope.launch {
                                                val bitmap = captureBubbleSnapshot(graphicsLayer)
                                                val capturedHeight =
                                                    min(bubbleHeight, OVERLAY_MAX_CAPTURE_HEIGHT_PX)
                                                onLongPress(message.id, isFromMe, message.status == "failed", bitmap, bubbleX, bubbleY, bubbleWidth, capturedHeight)
                                            }
                                        },
                                        // Disable ripple - we use scale animation instead
                                        indication = null,
                                        interactionSource = interactionSource,
                                    ),
                        ) {
                            // PERFORMANCE: Use pre-decoded image from MessageUi to avoid expensive
                            // decoding during composition (critical for smooth scrolling)
                            val imageBitmap = message.decodedImage
                            val imageData = message.imageData
                            val isAnimated = message.isAnimatedImage

                            Column(
                                modifier =
                                    Modifier.padding(
                                        horizontal = 16.dp,
                                        vertical = 10.dp,
                                    ),
                            ) {
                                // Display reply preview if this message is a reply
                                message.replyPreview?.let { replyPreview ->
                                    ReplyPreviewBubble(
                                        replyPreview = replyPreview,
                                        isFromMe = isFromMe,
                                        onClick = { onReplyPreviewClick(replyPreview.messageId) },
                                    )
                                    Spacer(modifier = Modifier.height(8.dp))
                                }

                                // Display image attachment if present (LXMF field 6 = IMAGE)
                                // Use Coil AsyncImage for animated GIFs, static Image for regular images
                                if (isAnimated && imageData != null) {
                                    // Animated GIF - use Coil for animated rendering
                                    AsyncImage(
                                        model =
                                            ImageRequest
                                                .Builder(context)
                                                .data(imageData)
                                                .crossfade(true)
                                                .build(),
                                        imageLoader = AnimatedImageLoader.getInstance(context),
                                        contentDescription = stringResource(R.string.messaging_animated_image_attachment),
                                        modifier =
                                            Modifier
                                                .widthIn(max = imageMaxWidth)
                                                .clip(RoundedCornerShape(12.dp))
                                                .clickable { showFullscreenImage = true },
                                        contentScale = ContentScale.FillWidth,
                                    )
                                    Spacer(modifier = Modifier.height(8.dp))
                                } else if (imageBitmap != null) {
                                    // Static image - use pre-decoded bitmap for efficiency
                                    Image(
                                        bitmap = imageBitmap,
                                        contentDescription = stringResource(R.string.messaging_image_attachment),
                                        modifier =
                                            Modifier
                                                .widthIn(max = imageMaxWidth)
                                                .clip(RoundedCornerShape(12.dp))
                                                .clickable { showFullscreenImage = true },
                                        contentScale = ContentScale.FillWidth,
                                    )
                                    Spacer(modifier = Modifier.height(8.dp))
                                } else if (isImageLoading) {
                                    // Image is loading - show placeholder
                                    Box(
                                        modifier =
                                            Modifier
                                                .size(100.dp)
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(MaterialTheme.colorScheme.surfaceVariant),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(24.dp),
                                            strokeWidth = 2.dp,
                                        )
                                    }
                                    Spacer(modifier = Modifier.height(8.dp))
                                } else if (message.hasImageAttachment) {
                                    // Image was expected but not available (file missing)
                                    Box(
                                        modifier =
                                            Modifier
                                                .size(100.dp)
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                                                .clickable { showMissingImageInfo = true },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                            Icon(
                                                imageVector = Icons.Default.BrokenImage,
                                                contentDescription = stringResource(R.string.messaging_image_unavailable),
                                                modifier = Modifier.size(32.dp),
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                                            )
                                            Spacer(modifier = Modifier.height(4.dp))
                                            Text(
                                                stringResource(R.string.messaging_not_available),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                                            )
                                        }
                                    }
                                    Spacer(modifier = Modifier.height(8.dp))
                                }

                                // Missing image info dialog
                                if (showMissingImageInfo) {
                                    ScrollableAlertDialog(
                                        onDismissRequest = { showMissingImageInfo = false },
                                        icon = {
                                            Icon(
                                                imageVector = Icons.Default.BrokenImage,
                                                contentDescription = null,
                                            )
                                        },
                                        title = { Text(stringResource(R.string.messaging_image_not_available_title)) },
                                        text = {
                                            Text(
                                                stringResource(R.string.messaging_image_not_available_body),
                                            )
                                        },
                                        confirmButton = {
                                            TextButton(onClick = { showMissingImageInfo = false }) {
                                                Text(stringResource(R.string.messaging_ok))
                                            }
                                        },
                                    )
                                }

                                // Fullscreen image dialog - show when clicked and image is available
                                val hasDisplayableImage = imageBitmap != null || (isAnimated && imageData != null)
                                if (showFullscreenImage && hasDisplayableImage) {
                                    if (isAnimated && imageData != null) {
                                        // For animated GIFs, show fullscreen with Coil
                                        FullscreenAnimatedImageDialog(
                                            imageData = imageData,
                                            onDismiss = { showFullscreenImage = false },
                                            onShowOptions = {
                                                showFullscreenImage = false
                                                onImageOptionsTap(message.id, true)
                                            },
                                        )
                                    } else if (imageBitmap != null) {
                                        FullscreenImageDialog(
                                            bitmap = imageBitmap,
                                            onDismiss = { showFullscreenImage = false },
                                            onShowOptions = {
                                                showFullscreenImage = false
                                                onImageOptionsTap(message.id, false)
                                            },
                                        )
                                    }
                                }

                                message.audioAttachment?.let { audio ->
                                    DisposableEffect(message.id, audio) {
                                        if (audio.isPlayable) onVoiceMetadataNeeded(audio)
                                        onDispose { onVoiceMetadataCancelled(message.id) }
                                    }
                                    VoiceMessageBubble(
                                        title = stringResource(R.string.message_voice_bubble_title),
                                        state =
                                            if (audio.isPlayable) {
                                                voicePlayerState
                                            } else {
                                                VoiceMessagePlayerState(error = "unsupported")
                                            },
                                        onToggle = onVoiceToggle,
                                        durationMillis = audio.durationMs?.toInt() ?: voiceMetadata?.durationMs,
                                        waveformLevels = voiceMetadata?.waveformLevels.orEmpty(),
                                    )
                                    Spacer(
                                        modifier =
                                            Modifier.height(
                                                if (message.hasFileAttachments || message.content.isNotBlank()) 8.dp else 4.dp,
                                            ),
                                    )
                                }

                                // Display file attachments if present (LXMF field 5 = FILE_ATTACHMENTS)
                                if (message.hasFileAttachments) {
                                    message.fileAttachments.forEach { fileAttachment ->
                                        FileAttachmentCard(
                                            attachment = fileAttachment,
                                            onTap = {
                                                onFileAttachmentTap(
                                                    message.id,
                                                    fileAttachment.index,
                                                    fileAttachment.filename,
                                                )
                                            },
                                            maxWidth = imageMaxWidth,
                                        )
                                        Spacer(modifier = Modifier.height(8.dp))
                                    }
                                }

                                if (message.content.isNotBlank()) {
                                    if (message.renderer == MessageRenderer.MARKDOWN) {
                                        MarkdownMessageText(
                                            markdown = message.content,
                                            isFromMe = isFromMe,
                                            fontScale = fontScale,
                                        )
                                    } else {
                                        LinkifiedMessageText(
                                            text = message.content,
                                            isFromMe = isFromMe,
                                            fontScale = fontScale,
                                        )
                                    }
                                    Spacer(modifier = Modifier.height(4.dp))
                                }
                                transferProgress?.let { progress ->
                                    Spacer(modifier = Modifier.height(8.dp))
                                    MessageTransferProgress(update = progress)
                                }
                                Spacer(modifier = Modifier.height(4.dp))
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = formatTimestamp(context, message.receivedAt ?: message.timestamp, timestampTick),
                                        style = MaterialTheme.typography.labelSmall,
                                        color =
                                            if (isFromMe) {
                                                MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.7f)
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            },
                                    )
                                    if (isFromMe) {
                                        MessageStatusIndicator(
                                            status = message.status,
                                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.7f),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Received messages that contain a Reticulum config section get an
                // inline "Add to interfaces" affordance.
                if (detectedInterfaceConfigs.isNotEmpty()) {
                    InterfaceConfigSuggestionCard(
                        configs = detectedInterfaceConfigs,
                        onAdd = { onAddInterfaceConfig(message.content) },
                    )
                }

                // Display reaction chips overlapping the bottom of message bubble
                // Negative offset pulls reactions up to overlap the message (per Material Design 3)
                if (message.reactions.isNotEmpty()) {
                    ReactionDisplayRow(
                        reactions = message.reactions,
                        isFromMe = isFromMe,
                        myIdentityHash = myIdentityHash,
                        modifier = Modifier.offset(y = (-8).dp),
                    )
                }

                // Threads P2: replies hook under the root bubble (spec §6.6).
                threadHook?.let { hook ->
                    ThreadHookPill(
                        hook = hook,
                        onClick = { onThreadHookClick(hook.threadIdHex) },
                    )
                }
            }
        }
    }
}

@Composable
@OptIn(ExperimentalFoundationApi::class)
fun MessageInputBar(
    modifier: Modifier = Modifier,
    messageText: String,
    onMessageTextChange: (String) -> Unit,
    selectedImageData: ByteArray? = null,
    selectedImageIsAnimated: Boolean = false,
    onImageContentReceived: (ByteArray, String, Boolean) -> Unit = { _, _, _ -> },
    onClearImage: () -> Unit = {},
    selectedFileAttachments: List<FileAttachment> = emptyList(),
    totalAttachmentSize: Int = 0,
    onRemoveFileAttachment: (Int) -> Unit = {},
    hasVoiceAttachment: Boolean = false,
    voiceAttachmentDurationMillis: Long? = null,
    voicePreviewState: VoiceMessagePlayerState = VoiceMessagePlayerState(),
    onVoicePreviewToggle: () -> Unit = {},
    onRemoveVoiceAttachment: () -> Unit = {},
    onSendClick: () -> Unit,
    isSending: Boolean = false,
    onAttachmentPanelToggle: () -> Unit = {},
    isAttachmentPanelActive: Boolean = false,
    /** Threads P2: composer hint override when replying inside a thread. */
    placeholder: String? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val textFieldState = rememberTextFieldState(messageText)

    // Sync external messageText changes to textFieldState
    LaunchedEffect(messageText) {
        if (textFieldState.text.toString() != messageText) {
            textFieldState.edit {
                replace(0, length, messageText)
            }
        }
    }

    // Sync textFieldState changes to external onMessageTextChange
    LaunchedEffect(textFieldState.text) {
        val newText = textFieldState.text.toString()
        if (newText != messageText && newText.length <= ValidationConstants.MAX_MESSAGE_LENGTH) {
            onMessageTextChange(newText)
        }
    }
    Surface(
        modifier = modifier,
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 8.dp,
    ) {
        Column {
            // File attachment preview row (if files are selected)
            if (selectedFileAttachments.isNotEmpty()) {
                FileAttachmentPreviewRow(
                    attachments = selectedFileAttachments,
                    totalSizeBytes = totalAttachmentSize,
                    onRemove = onRemoveFileAttachment,
                )
            }

            // Image preview (if image is selected)
            if (selectedImageData != null) {
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (selectedImageIsAnimated) {
                        // Animated GIF - use Coil for preview
                        AsyncImage(
                            model =
                                ImageRequest
                                    .Builder(context)
                                    .data(selectedImageData)
                                    .crossfade(true)
                                    .build(),
                            imageLoader = AnimatedImageLoader.getInstance(context),
                            contentDescription = stringResource(R.string.messaging_selected_animated_image),
                            modifier =
                                Modifier
                                    .size(80.dp)
                                    .clip(RoundedCornerShape(8.dp)),
                            contentScale = ContentScale.Crop,
                        )
                    } else {
                        // Static image - use decoded bitmap
                        val bitmap =
                            remember(selectedImageData) {
                                ImageUtils
                                    .decodeSampledBitmap(selectedImageData, IMAGE_PREVIEW_MAX_DIMENSION_PX)
                                    ?.asImageBitmap()
                            }
                        bitmap?.let { imageBitmap ->
                            Image(
                                bitmap = imageBitmap,
                                contentDescription = stringResource(R.string.messaging_selected_image),
                                modifier =
                                    Modifier
                                        .size(80.dp)
                                        .clip(RoundedCornerShape(8.dp)),
                                contentScale = ContentScale.Crop,
                            )
                        }
                    }

                    Text(
                        text =
                            if (selectedImageIsAnimated) {
                                stringResource(R.string.messaging_gif_attached, selectedImageData.size / 1024)
                            } else {
                                stringResource(R.string.messaging_image_attached, selectedImageData.size / 1024)
                            },
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f),
                    )

                    IconButton(onClick = onClearImage) {
                        Icon(
                            imageVector = androidx.compose.material.icons.Icons.Default.Close,
                            contentDescription = stringResource(R.string.messaging_remove_image),
                        )
                    }
                }
            }

            voiceAttachmentDurationMillis?.let { durationMillis ->
                VoiceDraftPreview(
                    durationMillis = durationMillis,
                    state = voicePreviewState,
                    onToggle = onVoicePreviewToggle,
                    onRemove = onRemoveVoiceAttachment,
                )
            }

            // Character count display
            val remaining = ValidationConstants.MAX_MESSAGE_LENGTH - messageText.length
            if (remaining < 100) {
                Text(
                    text = stringResource(R.string.messaging_characters_remaining, remaining),
                    style = MaterialTheme.typography.bodySmall,
                    color =
                        if (remaining < 20) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }

            // Single source of truth for "is there something to send right now",
            // shared by the send button and the bare-Enter key handler below.
            val canSend =
                !isSending &&
                    (
                        messageText.isNotBlank() || selectedImageData != null ||
                            selectedFileAttachments.isNotEmpty() || hasVoiceAttachment
                    )
            val sendContentDescription = stringResource(R.string.messaging_send_message)
            val sendingStateDescription = stringResource(R.string.messaging_sending_message)

            // The gray pill holds the text field and the attachment toggle at its
            // trailing edge; the send button sits outside the pill so the gray input
            // area stops at the button's left edge. Both stay bottom-aligned as the
            // field grows to multiple lines.
            val isError = messageText.length >= ValidationConstants.MAX_MESSAGE_LENGTH - 20
            val borderColor =
                when {
                    isError -> MaterialTheme.colorScheme.error
                    else -> Color.Transparent
                }

            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                Box(
                    modifier =
                        Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp, max = 120.dp)
                            .background(
                                MaterialTheme.colorScheme.surfaceContainerHighest,
                                RoundedCornerShape(24.dp),
                            ).border(1.dp, borderColor, RoundedCornerShape(24.dp)),
                    contentAlignment = Alignment.BottomEnd,
                ) {
                    // BasicTextField with contentReceiver for keyboard GIFs and clipboard paste
                    BasicTextField(
                        state = textFieldState,
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                // Keep text clear of the in-field attachment toggle.
                                .padding(start = 16.dp, end = 56.dp, top = 12.dp, bottom = 12.dp)
                                .contentReceiver { transferableContent ->
                                    // Check if content contains images
                                    if (!transferableContent.hasMediaType(MediaType.Image)) {
                                        return@contentReceiver transferableContent
                                    }

                                    // Process image content from keyboard or clipboard
                                    val clipData = transferableContent.clipEntry.clipData
                                    for (i in 0 until clipData.itemCount) {
                                        val item = clipData.getItemAt(i)
                                        val uri = item.uri
                                        if (uri != null) {
                                            scope.launch(Dispatchers.IO) {
                                                val result =
                                                    ImageUtils.compressImagePreservingAnimation(
                                                        context,
                                                        uri,
                                                    )
                                                result?.let { compressed ->
                                                    withContext(Dispatchers.Main) {
                                                        onImageContentReceived(
                                                            compressed.data,
                                                            compressed.format,
                                                            compressed.isAnimated,
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                    null // Content consumed
                                }
                                // Bare Enter sends; Shift+Enter falls through to
                                // insert a newline. Hardware/desktop keyboards
                                // (e.g. Waydroid, attached BT keyboards) emit a
                                // real Enter key here; soft keyboards usually
                                // surface a newline button instead, which still
                                // works. Require a *bare* Enter — Ctrl/Alt/Meta+
                                // Enter are common OS/WM shortcuts, so leave those
                                // un-consumed rather than stealing them. Consume
                                // only the bare-Enter KeyDown so the newline isn't
                                // also inserted, and so the matching KeyUp doesn't
                                // fire a second send.
                                .onPreviewKeyEvent { event ->
                                    val isEnter = event.key == Key.Enter || event.key == Key.NumPadEnter
                                    val isBareEnter =
                                        isEnter && !event.isShiftPressed &&
                                            !event.isCtrlPressed && !event.isAltPressed &&
                                            !event.isMetaPressed
                                    if (isBareEnter) {
                                        if (event.type == KeyEventType.KeyDown && canSend) onSendClick()
                                        true
                                    } else {
                                        false
                                    }
                                },
                        textStyle =
                            MaterialTheme.typography.bodyLarge.copy(
                                color = MaterialTheme.colorScheme.onSurface,
                            ),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        keyboardOptions =
                            KeyboardOptions(
                                capitalization = KeyboardCapitalization.Sentences,
                            ),
                        lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = 5),
                        decorator = { innerTextField ->
                            Box {
                                if (textFieldState.text.isEmpty()) {
                                    Text(
                                        text = placeholder ?: stringResource(R.string.messaging_type_a_message),
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                innerTextField()
                            }
                        },
                    )

                    // Attachment toggle rides the pill's trailing edge, bottom-anchored
                    // so it stays put as the field grows to multiple lines.
                    IconButton(
                        onClick = onAttachmentPanelToggle,
                        modifier =
                            Modifier
                                .size(48.dp)
                                .padding(0.dp),
                    ) {
                        Icon(
                            imageVector = if (isAttachmentPanelActive) Icons.Default.Close else Icons.Default.Add,
                            contentDescription =
                                if (isAttachmentPanelActive) {
                                    stringResource(R.string.messaging_close_attachments)
                                } else {
                                    stringResource(R.string.messaging_attach)
                                },
                            modifier = Modifier.size(24.dp),
                        )
                    }
                }

                Spacer(Modifier.width(8.dp))

                // Send button sits outside the pill on the bar's surface, bottom-aligned
                // with the field so the gray input area stops at its left edge.
                FilledIconButton(
                    onClick = onSendClick,
                    enabled = canSend,
                    modifier =
                        Modifier
                            .size(48.dp)
                            .semantics {
                                contentDescription = sendContentDescription
                                if (isSending) stateDescription = sendingStateDescription
                            },
                    shape = CircleShape,
                    colors =
                        IconButtonDefaults.filledIconButtonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                            disabledContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                            disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        ),
                ) {
                    if (isSending) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(24.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                    } else {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Send,
                            contentDescription = null,
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun EmptyMessagesState() {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.Send,
                contentDescription = null,
                modifier = Modifier.size(64.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
            )
            Text(
                text = stringResource(R.string.messaging_no_messages_yet),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = stringResource(R.string.messaging_start_conversation),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
            )
        }
    }
}

private fun formatTimestamp(
    context: Context,
    timestamp: Long,
    now: Long,
): String {
    val diff = now - timestamp

    return when {
        diff < 60_000 -> context.getString(R.string.time_relative_just_now)
        diff < 3600_000 -> {
            val minutes = (diff / 60_000).toInt()
            context.getString(R.string.messaging_minutes_ago, minutes)
        }
        diff < 86400_000 -> {
            SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(timestamp))
        }
        else -> {
            SimpleDateFormat("MMM dd, HH:mm", Locale.getDefault()).format(Date(timestamp))
        }
    }
}

@Composable
private fun FullscreenImageDialog(
    bitmap: androidx.compose.ui.graphics.ImageBitmap,
    onDismiss: () -> Unit,
    onShowOptions: () -> Unit,
) {
    var scale by remember { mutableStateOf(1f) }
    var offsetX by remember { mutableStateOf(0f) }
    var offsetY by remember { mutableStateOf(0f) }

    androidx.compose.ui.window.Dialog(
        onDismissRequest = onDismiss,
        properties =
            androidx.compose.ui.window
                .DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .background(Color.Black)
                    .clickable { onDismiss() }
                    .pointerInput(Unit) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            scale = (scale * zoom).coerceIn(1f, 5f)
                            if (scale > 1f) {
                                offsetX += pan.x
                                offsetY += pan.y
                            } else {
                                offsetX = 0f
                                offsetY = 0f
                            }
                        }
                    },
            contentAlignment = Alignment.Center,
        ) {
            Image(
                bitmap = bitmap,
                contentDescription = stringResource(R.string.messaging_fullscreen_image),
                modifier =
                    Modifier
                        .fillMaxSize()
                        .graphicsLayer(
                            scaleX = scale,
                            scaleY = scale,
                            translationX = offsetX,
                            translationY = offsetY,
                        ),
                contentScale = ContentScale.Fit,
            )

            // Top right action button with save/share options
            IconButton(
                onClick = { onShowOptions() },
                modifier =
                    Modifier
                        .align(Alignment.TopEnd)
                        .statusBarsPadding()
                        .padding(8.dp),
                colors =
                    IconButtonDefaults.iconButtonColors(
                        contentColor = Color.White,
                    ),
            ) {
                Icon(
                    imageVector = Icons.Default.MoreVert,
                    contentDescription = stringResource(R.string.messaging_more_options),
                )
            }
        }
    }
}

@Composable
private fun FullscreenAnimatedImageDialog(
    imageData: ByteArray,
    onDismiss: () -> Unit,
    onShowOptions: () -> Unit,
) {
    var scale by remember { mutableStateOf(1f) }
    var offsetX by remember { mutableStateOf(0f) }
    var offsetY by remember { mutableStateOf(0f) }
    val context = LocalContext.current

    androidx.compose.ui.window.Dialog(
        onDismissRequest = onDismiss,
        properties =
            androidx.compose.ui.window
                .DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .background(Color.Black)
                    .clickable { onDismiss() }
                    .pointerInput(Unit) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            scale = (scale * zoom).coerceIn(1f, 5f)
                            if (scale > 1f) {
                                offsetX += pan.x
                                offsetY += pan.y
                            } else {
                                offsetX = 0f
                                offsetY = 0f
                            }
                        }
                    },
            contentAlignment = Alignment.Center,
        ) {
            AsyncImage(
                model =
                    ImageRequest
                        .Builder(context)
                        .data(imageData)
                        .crossfade(true)
                        .build(),
                imageLoader = AnimatedImageLoader.getInstance(context),
                contentDescription = stringResource(R.string.messaging_fullscreen_animated_image),
                modifier =
                    Modifier
                        .fillMaxSize()
                        .graphicsLayer(
                            scaleX = scale,
                            scaleY = scale,
                            translationX = offsetX,
                            translationY = offsetY,
                        ),
                contentScale = ContentScale.Fit,
            )

            // Top right action button with save/share options
            IconButton(
                onClick = { onShowOptions() },
                modifier =
                    Modifier
                        .align(Alignment.TopEnd)
                        .statusBarsPadding()
                        .padding(8.dp),
                colors =
                    IconButtonDefaults.iconButtonColors(
                        contentColor = Color.White,
                    ),
            ) {
                Icon(
                    imageVector = Icons.Default.MoreVert,
                    contentDescription = stringResource(R.string.messaging_more_options),
                )
            }
        }
    }
}

/**
 * System message bubble for pending file notifications.
 *
 * Displayed when a sender's file message fell back to propagation,
 * notifying the recipient that a file is arriving via relay.
 *
 * This is styled as a centered, muted system message rather than a
 * regular chat bubble.
 *
 * @param pendingFileInfo Info about the pending file(s)
 */
@Suppress("FunctionNaming")
@Composable
fun PendingFileNotificationBubble(
    pendingFileInfo: network.columba.app.ui.model.PendingFileInfo,
    peerName: String,
    syncProgress: SyncProgress,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isSyncing = syncProgress !is SyncProgress.Idle
    val context = LocalContext.current

    Box(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.7f),
            modifier =
                Modifier
                    .widthIn(max = 300.dp)
                    .then(if (!isSyncing) Modifier.clickable(onClick = onClick) else Modifier),
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (isSyncing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(24.dp),
                            strokeWidth = 2.dp,
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Default.CloudDownload,
                            contentDescription = null,
                            modifier = Modifier.size(24.dp),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                    Column {
                        Text(
                            text =
                                if (isSyncing) {
                                    stringResource(R.string.messaging_fetching_file)
                                } else {
                                    stringResource(R.string.messaging_peer_sent_large_file, peerName)
                                },
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Medium,
                        )
                        Text(
                            text = "${pendingFileInfo.filename} (${formatFileSize(pendingFileInfo.totalSize)})",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (!isSyncing && pendingFileInfo.fileCount > 1) {
                            Text(
                                text = pluralStringResource(R.plurals.messaging_more_files, pendingFileInfo.fileCount - 1, pendingFileInfo.fileCount - 1),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = getSyncStatusText(context, syncProgress),
                            style = MaterialTheme.typography.labelSmall,
                            color =
                                if (isSyncing) {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                } else {
                                    MaterialTheme.colorScheme.primary
                                },
                        )
                    }
                }
                // Show progress bar when downloading
                if (syncProgress is SyncProgress.InProgress && syncProgress.progress > 0f) {
                    Spacer(modifier = Modifier.height(8.dp))
                    LinearProgressIndicator(
                        progress = { syncProgress.progress },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

/**
 * Get status text for pending file notification based on sync progress.
 */
private fun getSyncStatusText(context: Context, syncProgress: SyncProgress): String =
    when (syncProgress) {
        is SyncProgress.Idle -> context.getString(R.string.messaging_sync_tap_to_fetch)
        is SyncProgress.Starting -> context.getString(R.string.messaging_sync_connecting_relay)
        is SyncProgress.InProgress ->
            when (syncProgress.stateName.lowercase()) {
                "path_requested" -> context.getString(R.string.messaging_sync_discovering_path)
                "link_establishing" -> context.getString(R.string.messaging_sync_establishing)
                "link_established" -> context.getString(R.string.messaging_sync_connected)
                "request_sent" -> context.getString(R.string.messaging_sync_requesting)
                "receiving", "downloading" ->
                    if (syncProgress.progress > 0f) {
                        context.getString(R.string.messaging_sync_downloading_pct, (syncProgress.progress * 100).toInt())
                    } else {
                        context.getString(R.string.messaging_sync_downloading)
                    }
                else -> context.getString(R.string.messaging_sync_processing)
            }
        is SyncProgress.Complete -> context.getString(R.string.messaging_sync_download_complete)
    }

/**
 * Format file size in human-readable format.
 */
private fun formatFileSize(bytes: Long): String =
    when {
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> "${bytes / 1024} KB"
        bytes < 1024 * 1024 * 1024 -> String.format(java.util.Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
        else -> String.format(java.util.Locale.US, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
    }

@Composable
private fun TextSizeDialog(
    currentScale: Float,
    onScaleChange: (Float) -> Unit,
    onDismiss: () -> Unit,
) {
    var sliderValue by remember(currentScale) { mutableStateOf(currentScale) }

    ScrollableAlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Default.FormatSize,
                contentDescription = null,
            )
        },
        title = { Text(stringResource(R.string.messaging_text_size)) },
        text = {
            Column {
                // Preview text
                Text(
                    text = stringResource(R.string.messaging_preview_message_text),
                    style =
                        MaterialTheme.typography.bodyLarge.copy(
                            fontSize = MaterialTheme.typography.bodyLarge.fontSize * sliderValue,
                        ),
                    modifier = Modifier.padding(bottom = 16.dp),
                )

                // Scale label
                Text(
                    text = "${(sliderValue * 100).toInt()}%",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                // Slider
                Slider(
                    value = sliderValue,
                    onValueChange = { sliderValue = it },
                    valueRange = 0.7f..2.0f,
                    steps = 12,
                )

                // Min/Max labels
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "A",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = "A",
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onScaleChange(sliderValue)
                onDismiss()
            }) {
                Text(stringResource(R.string.messaging_ok))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

/**
 * Threads P2 pinned root header of the thread view (spec §6.5, mockup D2):
 * the root message stays pinned above the replies, always as one line — root
 * text (or the off-screen placeholder) plus the reply count. The card form
 * cost ~90dp of viewport; one line keeps the root identifiable while the
 * message list gets the space. Signature warnings stay as a compact inline
 * icon, with the same unknown/inconclusive versus invalid distinction as the bubble.
 * Tapping a resolved root opens Main at that message (the mirror of the
 * "N replies" hook); the off-screen placeholder has nothing to open.
 */
@Composable
internal fun ThreadPinnedHeader(
    header: ThreadHeaderUi,
    replyCount: Int,
    onClick: (() -> Unit)? = null,
) {
    val text =
        when (header) {
            is ThreadHeaderUi.Root -> header.content
            ThreadHeaderUi.OffScreen -> stringResource(R.string.thread_offscreen_placeholder)
        }

    Column(modifier = Modifier.fillMaxWidth()) {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (header is ThreadHeaderUi.Root && !header.isFromMe) {
                val warningLabel =
                    when (header.signatureStatus) {
                        SignatureStatus.SOURCE_UNKNOWN -> stringResource(R.string.message_detail_signature_unknown)
                        SignatureStatus.INVALID -> stringResource(R.string.message_detail_signature_invalid)
                        SignatureStatus.UNVERIFIED -> stringResource(R.string.message_detail_signature_unverified)
                        SignatureStatus.VERIFIED, null -> null
                    }
                if (warningLabel != null) {
                    val invalid = header.signatureStatus == SignatureStatus.INVALID
                    val verificationError = stringResource(R.string.signature_verification_failed)
                    Icon(
                        imageVector = Icons.Default.Warning,
                        contentDescription = warningLabel,
                        tint = if (invalid) MaterialTheme.colorScheme.onErrorContainer else OnWarningContainer,
                        modifier =
                            Modifier
                                .padding(start = 8.dp)
                                .background(
                                    if (invalid) MaterialTheme.colorScheme.errorContainer else WarningContainer,
                                    RoundedCornerShape(4.dp),
                                ).padding(2.dp)
                                .size(14.dp)
                                .semantics {
                                    if (invalid) error(verificationError)
                                },
                    )
                }
            }
            Text(
                text = pluralStringResource(R.plurals.thread_replies_count, replyCount, replyCount),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 12.dp),
            )
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
}

/**
 * Threads P2 "N replies" hook pill under Main root bubbles (spec §6.6):
 * accent-colored, unread dot when the thread has unread replies, tap opens
 * the thread.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ThreadHookPill(
    hook: ThreadHookUi,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.padding(top = 4.dp),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.Reply,
                contentDescription = stringResource(R.string.thread_open_thread),
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(14.dp),
            )
            Text(
                text = pluralStringResource(R.plurals.thread_replies_count, hook.replyCount, hook.replyCount),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
            )
            if (hook.unreadCount > 0) {
                Icon(
                    imageVector = Icons.Default.Circle,
                    contentDescription = stringResource(R.string.thread_unread_indicator),
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(8.dp),
                )
            }
        }
    }
}

@Composable
private fun DraftHint(waitingForIdentity: Boolean, connecting: Boolean) {
    val label =
        when {
            waitingForIdentity -> R.string.first_delivery_waiting_identity
            connecting -> R.string.first_delivery_connecting
            else -> R.string.first_delivery_draft
        }
    DeliveryHintText(stringResource(label))
}

@Composable
internal fun FirstDeliveryHint(status: String) {
    val label =
        when (status) {
            "pending" -> R.string.first_delivery_queued
            "sent" -> R.string.first_delivery_sent
            "retrying_propagated" -> R.string.message_status_sending_to_relay
            "propagated" -> R.string.first_delivery_relay
            "delivered" -> R.string.message_detail_status_delivered
            "failed" -> R.string.first_delivery_failed
            else -> return
        }
    DeliveryHintText(stringResource(label))
}

@Composable
private fun DeliveryHintText(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
    )
}
