package network.columba.app.viewmodel

import android.content.Context
import android.net.Uri
import android.util.Log
import org.json.JSONObject
import androidx.annotation.StringRes
import androidx.annotation.VisibleForTesting
import androidx.core.content.FileProvider
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.PagingData
import androidx.paging.cachedIn
import androidx.paging.map
import network.columba.app.R
import network.columba.app.data.model.EnrichedContact
import network.columba.app.ui.model.ImageCompressionPreset
import network.columba.app.data.repository.ReceivedLocationRepository
import network.columba.app.repository.SettingsRepository
import network.columba.app.rns.api.model.DeliveryMethod
import network.columba.app.rns.api.model.DeliveryStatus
import network.columba.app.rns.api.model.Identity
import network.columba.app.rns.api.model.PropagationState
import network.columba.app.rns.api.RnsCore
import network.columba.app.rns.api.RnsLxmf
import network.columba.app.rns.api.RnsTelephony
import network.columba.app.rns.api.RnsTransportAdmin
import network.columba.app.rns.api.model.CallState
import network.columba.app.service.ConversationLinkManager
import network.columba.app.service.LocationSharingManager
import network.columba.app.service.PropagationNodeManager
import network.columba.app.service.SyncProgress
import network.columba.app.service.SyncResult
import network.columba.app.ui.model.CodecProfile
import network.columba.app.audio.Codec2RawAudioCodec
import network.columba.app.audio.codec2Bitrate
import network.columba.app.audio.VoiceMessageRecorder
import network.columba.app.audio.VoiceMessageFormat
import network.columba.app.audio.MicrophoneAdmissionArbiter
import network.columba.app.ui.model.AudioAttachmentMode
import network.columba.app.ui.model.AudioAttachmentLoader
import network.columba.app.ui.model.DecodedImageResult
import network.columba.app.ui.model.ImageCache
import network.columba.app.ui.model.LocationSharingState
import network.columba.app.ui.model.MessageUi
import network.columba.app.ui.model.SharingDuration
import network.columba.app.ui.model.decodeImageWithAnimation
import network.columba.app.ui.model.getImageMetadata
import network.columba.app.ui.model.loadFileAttachmentData
import network.columba.app.ui.model.loadFileAttachmentMetadata
import network.columba.app.ui.model.loadImageBytes
import network.columba.app.ui.model.loadImageData
import network.columba.app.ui.model.parseAudioAttachment
import network.columba.app.ui.model.toMessageUi
import network.columba.app.data.db.dao.ThreadFirstMessage
import network.columba.app.data.db.dao.ThreadLastMessage
import network.columba.app.data.db.dao.ThreadMessageCount
import network.columba.app.data.db.dao.ThreadUnreadCount
import network.columba.app.data.db.entity.ThreadEntity
import network.columba.app.data.repository.toDomainMessage
import network.columba.app.data.util.ThreadPolicy
import network.columba.app.rns.api.util.hexToBytes
import network.columba.app.rns.api.util.toHex
import network.columba.app.ui.model.ThreadComposerPrefill
import network.columba.app.ui.model.ThreadHeaderUi
import network.columba.app.ui.model.ThreadHookUi
import network.columba.app.ui.model.ThreadMainRowUi
import network.columba.app.ui.model.ThreadRowSource
import network.columba.app.ui.model.ThreadPillUi
import network.columba.app.ui.model.ThreadSheetUiState
import network.columba.app.ui.model.ThreadUiDerivation
import network.columba.app.ui.model.ThreadViewUi
import kotlinx.coroutines.flow.emitAll
import network.columba.app.ui.util.FileAttachment
import network.columba.app.util.FileUtils
import network.columba.app.util.ImageUtils
import network.columba.app.util.streamHexToFile
import network.columba.app.util.validation.InputValidator
import network.columba.app.util.validation.ValidationResult
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import network.columba.app.data.repository.Message as DataMessage
import network.columba.app.rns.api.model.Message as ReticulumMessage

data class ComposerSendResult(
    val destinationHash: String,
    val submittedText: String,
    val clearComposer: Boolean,
    /** Hex id of the thread the send targeted (null = Main / threads off). */
    val threadId: String? = null,
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
@Suppress("TooManyFunctions", "LargeClass", "LongParameterList") // ViewModel handles multiple UI operations
class MessagingViewModel
    @Inject
    constructor(
        @param:dagger.hilt.android.qualifiers.ApplicationContext private val applicationContext: Context,
        private val rnsCore: RnsCore,
        private val rnsLxmf: RnsLxmf,
        private val rnsTransportAdmin: RnsTransportAdmin,
        private val conversationRepository: network.columba.app.data.repository.ConversationRepository,
        private val announceRepository: network.columba.app.data.repository.AnnounceRepository,
        private val contactRepository: network.columba.app.data.repository.ContactRepository,
        private val activeConversationManager: network.columba.app.service.ActiveConversationManager,
        private val settingsRepository: SettingsRepository,
        private val propagationNodeManager: PropagationNodeManager,
        private val locationSharingManager: LocationSharingManager,
        private val identityRepository: network.columba.app.data.repository.IdentityRepository,
        private val conversationLinkManager: ConversationLinkManager,
        private val receivedLocationRepository: ReceivedLocationRepository,
        private val blockedPeerRepository: network.columba.app.data.repository.BlockedPeerRepository,
        private val identityResolutionManager: network.columba.app.service.IdentityResolutionManager,
        private val notificationHelper: network.columba.app.notifications.NotificationHelper,
        private val rnsTelephony: RnsTelephony,
        private val microphoneArbiter: MicrophoneAdmissionArbiter = MicrophoneAdmissionArbiter(),
        private val savedState: SavedStateHandle = SavedStateHandle(),
    ) : ViewModel() {
        companion object {
            private const val TAG = "MessagingViewModel"
            private const val DRAFT_SAVE_DEBOUNCE_MS = 500L

            /**
             * Composer target across process death (D11): a target with no
             * thread row exists only while it is selected, so a recreation
             * must restore the selection instead of dropping its draft.
             */
            private const val SAVED_CONVERSATION = "messaging.target.conversation"
            private const val SAVED_THREAD = "messaging.target.thread"
            private const val SAVED_ROOT = "messaging.target.root"

            /**
             * Sanitize a filename to prevent path traversal attacks.
             * Removes path separators and invalid characters, limits length.
             */
            private fun sanitizeFilename(filename: String): String =
                filename
                    .replace(Regex("[/\\\\]"), "_") // Remove path separators
                    .replace(Regex("[<>:\"|?*]"), "_") // Remove invalid chars
                    .take(255) // Limit length for filesystem compatibility
                    .ifEmpty { "attachment" } // Fallback if empty after sanitization
        }

        // Whether Reticulum transport mode is enabled (for blackhole option in block dialog)
        private val _isTransportEnabled = MutableStateFlow(false)
        val isTransportEnabled: StateFlow<Boolean> = _isTransportEnabled

        // Track the currently active conversation - drives reactive message loading
        private val _currentConversation = MutableStateFlow<String?>(null)
        val currentConversationHash: StateFlow<String?> = _currentConversation.asStateFlow()
        // Display name of the open conversation; null until a caller supplies one.
        // The "unknown peer" fallback is resolved at the render site, never stored.
        private var currentPeerName: String? = null

        // ── Threads P2 (threads-spec §6.2/§6.4/§6.5/§6.6) ──────────────────

        /** Selected chip: null = Main, otherwise lowercase-hex thread id. */
        private val _selectedThread = MutableStateFlow<String?>(null)
        val selectedThread: StateFlow<String?> = _selectedThread.asStateFlow()

        // Archive moved the list away from the thread the user was reading:
        // (displaced thread, the target it switched to). Cleared by the undo.
        private var threadDisplacedByArchive: String? = null
        private var threadDisplacementTarget: String? = null

        /** `threads_enabled` feature flag (default off; gates all P2 surfaces). */
        val threadsEnabled: StateFlow<Boolean> =
            settingsRepository
                .threadsEnabledFlow
                .stateIn(
                    scope = viewModelScope,
                    started = SharingStarted.WhileSubscribed(5000L),
                    initialValue = false,
                )

        /**
         * `threads_enabled` has emitted its stored value. [threadsEnabled] reads
         * `false` until its flow is subscribed, so that value alone cannot tell
         * "threads are off" from "the setting has not loaded yet" - and the
         * difference decides whether a route that asked for a thread may consume
         * shared content on Main. Collected from the raw setting, whose first
         * emission is the stored value.
         */
        private val _threadsSettingsLoaded = MutableStateFlow(false)
        val threadsSettingsLoaded: StateFlow<Boolean> = _threadsSettingsLoaded.asStateFlow()
        /**
         * `threads_enabled` as stored, so a non-suspending call site can make the
         * same "known off" vs "not loaded yet" split as [threadsSettingsLoaded].
         * [threadsEnabled] cannot answer it: its `stateIn` copy reads `false`
         * until subscribed, and the observer that drops a stored selection only
         * reacts to an emission, so a value already stored there never re-runs it.
         */
        private var threadsSettingStored = false

        /**
         * The thread the screen shows and the composer targets. A stored
         * selection counts only while threads are enabled: with the flag off the
         * app has one flat list, so display, draft, and send all read Main
         * (threads-spec §6.2). Eager so `.value` is current for the
         * non-compose call sites below.
         */
        private val activeThreadHex: StateFlow<String?> =
            combine(_selectedThread, threadsEnabled) { selected, enabled -> selected.takeIf { enabled } }
                .stateIn(viewModelScope, SharingStarted.Eagerly, initialValue = null)

        /** One-shot composer prefill for "Thread from here" (editable quote of the root). */
        private val _threadComposerPrefill = MutableSharedFlow<ThreadComposerPrefill>(extraBufferCapacity = 1)
        val threadComposerPrefill: SharedFlow<ThreadComposerPrefill> = _threadComposerPrefill.asSharedFlow()

        /** Case-2 root for a not-yet-sent thread: attached as `0x30` on the first send only. */
        private val _pendingThreadRoot = MutableStateFlow<String?>(null)

        // Thread rows / unread / previews / reply counts for the current
        // conversation (archived included — the sheet partitions them).
        // Gated on `threads_enabled`: with the flag off the thread DAO is never queried.
        private fun <T> gatedThreadQuery(query: suspend (String) -> Flow<List<T>>): Flow<List<T>> =
            combine(_currentConversation, threadsEnabled) { peerHash, enabled -> peerHash to enabled }
                .flatMapLatest { (peerHash, enabled) ->
                    if (peerHash == null || !enabled) {
                        flowOf(emptyList())
                    } else {
                        flow { emitAll(query(peerHash)) }
                    }
                }

        private val threadRowsFlow: Flow<List<ThreadEntity>> =
            gatedThreadQuery { conversationRepository.threadsForConversation(it, includeArchived = true) }

        private val threadUnreadFlow: Flow<List<ThreadUnreadCount>> =
            gatedThreadQuery { conversationRepository.observeUnreadCountsPerThread(it) }

        private val threadLastFlow: Flow<List<ThreadLastMessage>> =
            gatedThreadQuery { conversationRepository.observeLastMessagesPerThread(it) }

        private val threadCountsFlow: Flow<List<ThreadMessageCount>> =
            gatedThreadQuery { conversationRepository.observeMessageCountsPerThread(it) }

        private val threadFirstFlow: Flow<List<ThreadFirstMessage>> =
            gatedThreadQuery { conversationRepository.observeFirstMessagesPerThread(it) }

        /** Main's own last message and unread count — the sheet's pinned Main row. */
        private val threadMainFlow: Flow<ThreadLastMessage?> =
            combine(_currentConversation, threadsEnabled) { peerHash, enabled -> peerHash to enabled }
                .flatMapLatest { (peerHash, enabled) ->
                    if (peerHash == null || !enabled) {
                        flowOf(null)
                    } else {
                        flow { emitAll(conversationRepository.observeMainLastMessage(peerHash)) }
                    }
                }

        /**
         * Thread sheet contents (Active / Dormant / Archived + pinned Main and
         * the open target). One projection drives both sheet presentations and
         * the pill (threads-spec D10).
         */
        val threadSheetState: StateFlow<ThreadSheetUiState> =
            combine(
                combine(threadRowsFlow, threadUnreadFlow, threadLastFlow, threadFirstFlow) { rows, unread, last, first ->
                    ThreadSheetInputs(
                        rows = rows,
                        unreadByHex = ThreadUiDerivation.unreadByThread(unread),
                        lastByHex = ThreadUiDerivation.lastMessageByThread(last),
                        firstByHex = ThreadUiDerivation.firstMessageByThread(first),
                        mainUnreadCount = ThreadUiDerivation.mainUnreadCount(unread),
                    )
                },
                threadMainFlow,
                _selectedThread,
            ) { inputs, main, selected ->
                ThreadUiDerivation.buildSheetState(
                    threads = inputs.rows,
                    source =
                        ThreadRowSource(
                            unreadByHex = inputs.unreadByHex,
                            lastByHex = inputs.lastByHex,
                            firstByHex = inputs.firstByHex,
                        ),
                    now = System.currentTimeMillis(),
                    currentThreadIdHex = selected,
                    main = ThreadMainRowUi(
                        preview = main?.content.orEmpty(),
                        timestamp = main?.timestamp ?: 0L,
                        unreadCount = inputs.mainUnreadCount,
                    ),
                )
            }.stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5000L),
                initialValue = ThreadSheetUiState(),
            )

        /** Header pill: the open target's title + unread (spec §5.1). */
        val threadPill: StateFlow<ThreadPillUi> =
            combine(threadSheetState, _selectedThread) { sheet, selected ->
                ThreadUiDerivation.buildPill(sheet, selected)
            }.stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5000L),
                initialValue = ThreadPillUi(),
            )

        /** Intermediate projection for [threadSheetState] (kept typed instead of indexing a flow array). */
        private data class ThreadSheetInputs(
            val rows: List<ThreadEntity>,
            val unreadByHex: Map<String, Int>,
            val lastByHex: Map<String, ThreadLastMessage>,
            val firstByHex: Map<String, ThreadFirstMessage>,
            val mainUnreadCount: Int,
        )

        /** "N replies" hooks for Main root bubbles, keyed by root message id. */
        val threadHooks: StateFlow<Map<String, ThreadHookUi>> =
            combine(threadRowsFlow, threadCountsFlow, threadUnreadFlow) { rows, counts, unread ->
                ThreadUiDerivation.buildHookMap(
                    rows,
                    ThreadUiDerivation.countsByThread(counts),
                    ThreadUiDerivation.unreadByThread(unread),
                )
            }.stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5000L),
                initialValue = emptyMap(),
            )

        /** Pinned root header + reply count for the selected thread. */
        private val _threadView = MutableStateFlow<ThreadViewUi?>(null)
        val threadView: StateFlow<ThreadViewUi?> = _threadView.asStateFlow()

        /** The message a pinned-root tap asked to jump to (null = none pending). */
        private val _scrollToMessageId = MutableStateFlow<String?>(null)
        val scrollToMessageId: StateFlow<String?> = _scrollToMessageId.asStateFlow()

        init {
            // The raw flow (not the stateIn placeholder) answers "is the setting
            // known yet"; see [threadsSettingsLoaded].
            viewModelScope.launch {
                settingsRepository.threadsEnabledFlow.collect { enabled ->
                    threadsSettingStored = enabled
                    _threadsSettingsLoaded.value = true
                }
            }

            // Turning the flag off collapses the app to Main. Switch through the
            // normal path so the composer's text is saved to the thread it was
            // typed for and Main's own draft comes back; otherwise the composer
            // would keep thread text while the list - and the send target - are
            // Main, and the next keystroke would overwrite Main's saved draft.
            viewModelScope.launch {
                threadsEnabled.collect { enabled ->
                    if (!enabled && _selectedThread.value != null) {
                        switchThread(null)
                    }
                }
            }

            // The notification gate suppresses per displayed target, not per
            // peer: a message landing in Main must still notify while the user
            // reads one of the peer's threads. Mirror what is on screen.
            viewModelScope.launch {
                combine(_currentConversation, activeThreadHex) { peerHash, thread -> peerHash to thread }
                    .distinctUntilChanged()
                    .collect { (peerHash, thread) ->
                        if (peerHash != null) activeConversationManager.setActive(peerHash, thread)
                    }
            }

            // Re-derive the thread-view header whenever the selection changes
            // or the thread row updates (e.g. a late announce resolves the
            // case-2 root -> placeholder swaps for the pinned root card).
            viewModelScope.launch {
                combine(threadRowsFlow, threadCountsFlow, _selectedThread) { rows, counts, selected ->
                    Triple(rows, counts, selected)
                }.collect { (rows, counts, selected) ->
                    val peerHash = _currentConversation.value
                    if (selected == null || peerHash == null) {
                        _threadView.value = null
                        return@collect
                    }
                    val bytes = selected.hexToBytesOrNull()
                    if (bytes == null) {
                        _threadView.value = null
                        return@collect
                    }
                    val thread =
                        rows.firstOrNull { it.threadId.toHex() == selected }
                            ?: conversationRepository.getThread(peerHash, bytes)
                    // LIMIT 1 read: the header shows only the oldest reply; a
                    // full-history Flow would grow with the thread.
                    val firstMessage = conversationRepository.firstMessageInThread(peerHash, bytes)
                    val rootMessage = thread?.rootMessageId?.let { conversationRepository.getMessageById(it) }
                    _threadView.value =
                        ThreadViewUi(
                            header = ThreadUiDerivation.deriveHeader(thread, firstMessage, rootMessage),
                            replyCount = ThreadUiDerivation.countsByThread(counts)[selected] ?: 0,
                            rootMessageId = thread?.rootMessageId,
                        )
                }
            }
        }

        /**
         * Snapshot the composer target for process death. `SavedStateHandle`
         * survives recreation of the ViewModel; an explicit switch away is a
         * cancel and clears the snapshot via the same call.
         */
        private fun rememberTarget() {
            savedState[SAVED_CONVERSATION] = _currentConversation.value
            savedState[SAVED_THREAD] = _selectedThread.value
            savedState[SAVED_ROOT] = _pendingThreadRoot.value
        }

        /** Switch the message list + composer to a thread (null = Main), in place. */
        fun selectThread(threadIdHex: String?) {
            if (_selectedThread.value == threadIdHex) return
            viewModelScope.launch { switchThread(threadIdHex) }
        }

        /**
         * Threads P2: the pinned root banner opens Main at the root message —
         * the mirror of the "N replies" hook. The screen pages toward
         * [messageId] and clears the request once found.
         */
        fun openMainAtMessage(messageId: String) {
            _scrollToMessageId.value = messageId
            selectThread(null)
        }

        fun clearScrollToMessage() {
            _scrollToMessageId.value = null
        }

        private suspend fun switchThread(threadIdHex: String?) {
            val peerHash = _currentConversation.value ?: return
            threadSwitchMutex.withLock {
                // Read the starting target inside the lock: on two quick chip
                // taps the second switch must flush what the FIRST switch
                // left in the composer, not the stale pre-first target (that
                // saved an empty lastDraftText over Main's real draft).
                val fromThreadHex = _selectedThread.value
                _pendingThreadRoot.value = null
                // The pending reply belongs to the target being left; carrying
                // it across would attach the old thread message's quote and
                // hash to the next send.
                _pendingReplyTo.value = null
                try {
                    // A thread can be selected immediately after loadMessages
                    // (opening from a chat card); wait for that Main-draft
                    // restore to finish, otherwise the flush below would save
                    // the still-empty lastDraftText over the real Main draft.
                    draftRestoreJob?.join()
                    // Flush the composer draft to the thread being left
                    // (empty text deletes the draft row).
                    draftSaveJob?.cancel()
                    val fromThreadBytes = fromThreadHex.hexToBytesOrNull()
                    conversationRepository.saveDraft(peerHash, lastDraftText, fromThreadBytes)
                    // Leaving a target that never became a thread is a
                    // cancel: it has no row, so its draft goes with it rather
                    // than lingering unreachable (spec §5).
                    conversationRepository.discardDraftIfUnsent(peerHash, fromThreadBytes)
                    lastDraftText = ""
                    // Swap the draft BEFORE announcing the new selection: the
                    // screen retargets its composer when `selectedThread`
                    // changes, so the new target's draft must already be
                    // visible at that point.
                    val draft = conversationRepository.getDraft(peerHash, threadIdHex.hexToBytesOrNull())
                    lastDraftText = draft.orEmpty()
                    _draftText.value = draft
                    _selectedThread.value = threadIdHex
                    // Thread-aware read path: opening a target clears only its unread.
                    val threadBytes = threadIdHex.hexToBytesOrNull()
                    if (threadBytes != null) {
                        conversationRepository.markThreadAsRead(peerHash, threadBytes)
                    } else {
                        conversationRepository.markMainAsRead(peerHash)
                    }
                    rememberTarget()
                } catch (e: Exception) {
                    Log.e(TAG, "Error switching thread", e)
                }
            }
        }

        /**
         * Case 1: "+ New" — unnamed thread from scratch, selected immediately.
         *
         * @return the new thread's id, so a caller can re-select it after an
         *   activity/process restore instead of creating a second thread.
         */
        fun startNewThread(): String {
            val newThreadHex = ThreadPolicy.newThreadId().toHex()
            selectThread(newThreadHex)
            return newThreadHex
        }

        /**
         * Case 2: "Thread from here" — Slack-style thread off a Main message.
         * The root stays in Main; the first reply carries `0x30` = root id
         * (threads-spec §4.2). Composer gets an editable quote of the root.
         */
        fun startThreadFromMessage(
            rootMessageId: String,
            rootContent: String,
        ) {
            viewModelScope.launch {
                val newThreadHex = ThreadPolicy.newThreadId().toHex()
                switchThread(newThreadHex)
                // No row yet: a "thread from here" becomes a thread on its
                // first send (ThreadGrouping then creates the row and attaches
                // the root), so canceling it leaves no hook behind. Until that
                // send the root lives only while this target stays selected.
                val stillTargeted = threadSwitchMutex.withLock { _selectedThread.value == newThreadHex }
                if (stillTargeted) {
                    _pendingThreadRoot.value = rootMessageId
                    rememberTarget()
                    // Emit the quote only after the switch completed: the
                    // switch swaps the composer draft, so a prefill emitted
                    // before it can be replaced by the new target's (empty)
                    // draft.
                    _threadComposerPrefill.tryEmit(
                        ThreadComposerPrefill(
                            threadIdHex = newThreadHex,
                            text = "> ${ThreadPolicy.quoteExcerpt(rootContent)}\n",
                        ),
                    )
                }
            }
        }

        // Thread sheet management (spec §6.3) — local-only, never wire traffic.

        /**
         * Rename / reset the open or a listed thread. A null [title] writes
         * SQL NULL, which is the "automatic excerpt" state (threads-spec D8);
         * sanitizing happens in the repository so every caller gets the same
         * cap/flatten rules.
         */
        fun renameThread(
            threadIdHex: String,
            title: String?,
        ) {
            val peerHash = _currentConversation.value ?: return
            val bytes = threadIdHex.hexToBytesOrNull() ?: return
            viewModelScope.launch {
                try {
                    conversationRepository.renameThread(peerHash, bytes, title, peerName = currentPeerName)
                } catch (e: Exception) {
                    Log.e(TAG, "Error renaming thread", e)
                }
            }
        }

        /**
         * Archive a batch (swipe on one row, or the selection bar's `Archive`).
         *
         * The open thread is switched away *before* the archive is written:
         * the message list then moves to the most recent unarchived thread (or
         * Main) while the thread is still present, so it never renders an
         * archived target or flashes Main (threads-spec §5.3). One repository
         * call = one atomic UPDATE, so a batch cannot half-archive.
         */
        fun archiveThreads(threadIdHexes: List<String>) {
            if (threadIdHexes.isEmpty()) return
            val peerHash = _currentConversation.value ?: return
            viewModelScope.launch {
                try {
                    val archivedIds = threadIdHexes.mapNotNull { it.hexToBytesOrNull() }.toSet()
                    val open = _selectedThread.value
                    if (open != null && threadIdHexes.contains(open)) {
                        val next =
                            threadRowsFlow.first()
                                .firstOrNull {
                                    it.archivedAt == null && it.threadId.toHex() !in threadIdHexes
                                }
                        val nextHex = next?.threadId?.toHex()
                        // Remember where the archive moved the user from, so the
                        // immediate Undo can put them back (spec §5.3).
                        threadDisplacedByArchive = open
                        threadDisplacementTarget = nextHex
                        switchThread(nextHex)
                    }
                    conversationRepository.setThreadsArchived(peerHash, archivedIds.toList(), archived = true)
                } catch (e: Exception) {
                    Log.e(TAG, "Error archiving threads", e)
                }
            }
        }

        /** Un-archive a batch — the sheet's `Undo` and the Archived section's swipe. */
        fun unarchiveThreads(threadIdHexes: List<String>) {
            if (threadIdHexes.isEmpty()) return
            val peerHash = _currentConversation.value ?: return
            viewModelScope.launch {
                try {
                    val ids = threadIdHexes.mapNotNull { it.hexToBytesOrNull() }
                    conversationRepository.setThreadsArchived(peerHash, ids, archived = false)
                    // Undo of the archive that moved the list away returns to the
                    // thread the user was reading, unless they moved on since.
                    val displaced = threadDisplacedByArchive
                    if (displaced != null &&
                        threadIdHexes.contains(displaced) &&
                        _selectedThread.value == threadDisplacementTarget
                    ) {
                        switchThread(displaced)
                    }
                    threadDisplacedByArchive = null
                    threadDisplacementTarget = null
                } catch (e: Exception) {
                    Log.e(TAG, "Error un-archiving threads", e)
                }
            }
        }

        /** Clear one thread's unread (sheet `⋮ → Mark read`); received rows only. */
        fun markThreadRead(threadIdHex: String) {
            val peerHash = _currentConversation.value ?: return
            val bytes = threadIdHex.hexToBytesOrNull() ?: return
            viewModelScope.launch {
                try {
                    conversationRepository.markThreadAsRead(peerHash, bytes)
                } catch (e: Exception) {
                    Log.e(TAG, "Error marking thread read", e)
                }
            }
        }

        fun deleteThread(threadIdHex: String) {
            val peerHash = _currentConversation.value ?: return
            viewModelScope.launch {
                try {
                    conversationRepository.deleteThread(peerHash, threadIdHex.hexToBytes())
                    // Decide INSIDE the switch mutex: a queued switch may
                    // complete while deletion waits, and its freshly loaded
                    // draft must not be cleared as if it were the deleted
                    // thread's (that saved an empty text over the other
                    // thread's real draft). Clearing the deleted thread's own
                    // composer keeps the later Main-flush harmless (empty
                    // flush cannot recreate the deleted rows).
                    val wasOpen = threadSwitchMutex.withLock {
                        if (_selectedThread.value == threadIdHex) {
                            draftSaveJob?.cancel()
                            lastDraftText = ""
                            _draftText.value = null
                            true
                        } else {
                            false
                        }
                    }
                    if (wasOpen) selectThread(null)
                } catch (e: Exception) {
                    Log.e(TAG, "Error deleting thread", e)
                }
            }
        }

        /** Hex -> bytes, null on malformed input (thread ids come from navigation args). */
        private fun String?.hexToBytesOrNull(): ByteArray? =
            this?.let { runCatching { it.hexToBytes() }.getOrNull() }

        // Messages automatically update when conversation changes OR database changes
        // Uses Paging3 for efficient infinite scroll: loads 30 messages initially,
        // then loads more in background as user scrolls up
        // PERFORMANCE: toMessageUi() is now fast (cache lookup only, no disk I/O)
        // Image decoding happens asynchronously via loadImageAsync()
        // Room's PagingSource auto-invalidates on DB writes (delivery status, new messages)
        // so no manual refresh trigger is needed — and adding one destroys all loaded pages,
        // causing scroll position to jump when the user is reading old messages.
        val messages: Flow<PagingData<MessageUi>> =
            kotlinx.coroutines.flow
                .combine(
                    _currentConversation,
                    settingsRepository.sortMessagesBySentTime,
                    _selectedThread,
                    settingsRepository.threadsEnabledFlow,
                ) { peerHash, sortBySent, selectedThread, threadsOn ->
                    MessageFlowKey(peerHash, sortBySent, selectedThread, threadsOn)
                }.flatMapLatest { key ->
                    Log.d(
                        TAG,
                        "Flow: Switching to conversation ${key.peerHash} " +
                            "(sortBySent=${key.sortBySent}, threads=${key.threadsEnabled}, " +
                            "thread=${key.selectedThread?.take(8)})",
                    )
                    when {
                        key.peerHash == null -> flowOf(PagingData.empty())
                        // Thread chip: thread-scoped list, oldest-first view
                        // assembled by the screen (pinned root on top).
                        key.threadsEnabled && key.selectedThread != null -> {
                            val bytes = key.selectedThread.hexToBytesOrNull()
                            if (bytes == null) {
                                flowOf(PagingData.empty())
                            } else {
                                conversationRepository
                                    .getThreadMessagesPaged(key.peerHash, bytes, key.sortBySent)
                                    .map { pagingData ->
                                        pagingData.map { entity -> entity.toDomainMessage().toMessageUi() }
                                    }
                            }
                        }
                        // Main chip with threads on: Main rows only.
                        key.threadsEnabled ->
                            conversationRepository
                                .getMainMessagesPaged(key.peerHash, key.sortBySent)
                                .map { pagingData -> pagingData.map { it.toMessageUi() } }
                        // Flag off: legacy flat list (unchanged behavior).
                        else -> {
                            val pagedFlow =
                                if (key.sortBySent) {
                                    conversationRepository.getMessagesPagedBySentTime(key.peerHash)
                                } else {
                                    conversationRepository.getMessagesPaged(key.peerHash)
                                }
                            pagedFlow.map { pagingData ->
                                pagingData.map { it.toMessageUi() }
                            }
                        }
                    }
                }.cachedIn(viewModelScope)

        /** Combine key for the paged message flow. */
        private data class MessageFlowKey(
            val peerHash: String?,
            val sortBySent: Boolean,
            val selectedThread: String?,
            val threadsEnabled: Boolean,
        )

        // Announce info for online status - updates in real-time when new announces arrive
        val announceInfo: StateFlow<network.columba.app.data.repository.Announce?> =
            _currentConversation
                .flatMapLatest { peerHash ->
                    if (peerHash != null) {
                        announceRepository.getAnnounceFlow(peerHash)
                    } else {
                        flowOf(null)
                    }
                }.stateIn(
                    scope = viewModelScope,
                    started = SharingStarted.WhileSubscribed(5000L),
                    initialValue = null,
                )

        // Durable last verified packet received from the current peer.
        val peerActivity: StateFlow<network.columba.app.data.db.entity.PeerActivityEntity?> =
            _currentConversation
                .flatMapLatest { peerHash ->
                    if (peerHash != null) {
                        flow<network.columba.app.data.db.entity.PeerActivityEntity?> {
                            emit(null)
                            conversationLinkManager.observePeerActivity(peerHash).collect { emit(it) }
                        }
                    } else {
                        flowOf(null)
                    }
                }.stateIn(
                    scope = viewModelScope,
                    started = SharingStarted.WhileSubscribed(5000L),
                    initialValue = null,
                )

        // Link state for current conversation - provides real-time connectivity status
        val conversationLinkState: StateFlow<network.columba.app.service.ConversationLinkManager.LinkState?> =
            _currentConversation
                .flatMapLatest { peerHash ->
                    if (peerHash != null) {
                        flow<network.columba.app.service.ConversationLinkManager.LinkState?> {
                            emit(null)
                            conversationLinkManager.linkStates
                                .map { states -> states[peerHash] }
                                .collect { emit(it) }
                        }
                    } else {
                        flowOf(null)
                    }
                }.stateIn(
                    scope = viewModelScope,
                    started = SharingStarted.WhileSubscribed(5000L),
                    initialValue = null,
                )

        // Source identity for sending messages (reuse the same one from DebugViewModel concept)
        private var sourceIdentity: Identity? = null

        // Image attachment state
        private val _selectedImageData = MutableStateFlow<ByteArray?>(null)
        val selectedImageData: StateFlow<ByteArray?> = _selectedImageData

        private val _selectedImageFormat = MutableStateFlow<String?>(null)
        val selectedImageFormat: StateFlow<String?> = _selectedImageFormat

        private val _isProcessingImage = MutableStateFlow(false)
        val isProcessingImage: StateFlow<Boolean> = _isProcessingImage

        private val _selectedImageIsAnimated = MutableStateFlow(false)
        val selectedImageIsAnimated: StateFlow<Boolean> = _selectedImageIsAnimated.asStateFlow()

        private val voiceMessageRecorder = VoiceMessageRecorder(applicationContext, viewModelScope)
        private val audioAttachmentLoader by lazy { AudioAttachmentLoader(applicationContext) }
        val voiceRecordingState = voiceMessageRecorder.state
        val isVoiceMessageSupported: Boolean get() = voiceMessageRecorder.isSupported
        val isVoiceRecordingBlockedByCall: StateFlow<Boolean> =
            rnsTelephony.callState
                .map(::callUsesMicrophone)
                .stateIn(viewModelScope, SharingStarted.Eagerly, false)

        // File attachment state (LXMF Field 5)
        private val _selectedFileAttachments = MutableStateFlow<List<FileAttachment>>(emptyList())
        val selectedFileAttachments: StateFlow<List<FileAttachment>> = _selectedFileAttachments.asStateFlow()

        private val _isProcessingFile = MutableStateFlow(false)
        val isProcessingFile: StateFlow<Boolean> = _isProcessingFile.asStateFlow()

        // Track when a message is being sent to prevent double-sends
        private val _isSending = MutableStateFlow(false)
        val isSending: StateFlow<Boolean> = _isSending.asStateFlow()

        // Computed total size of all attachments (images + files)
        val totalAttachmentSize: StateFlow<Int> =
            _selectedFileAttachments
                .map { files -> files.sumOf { it.sizeBytes } }
                .stateIn(
                    scope = viewModelScope,
                    started = SharingStarted.WhileSubscribed(5000L),
                    initialValue = 0,
                )

        // File attachment error events for UI feedback
        private val _fileAttachmentError = MutableSharedFlow<UiMessage>()
        val fileAttachmentError: SharedFlow<UiMessage> = _fileAttachmentError.asSharedFlow()

        private val composerSendResults = Channel<ComposerSendResult>(Channel.BUFFERED)
        val composerSendResult: Flow<ComposerSendResult> = composerSendResults.receiveAsFlow()
        private val sendInProgress = AtomicBoolean(false)
        private val voiceRecorderOperationLock = Any()
        internal var attachmentIoDispatcher: CoroutineDispatcher = Dispatchers.IO
        internal var voiceExportCodec: Codec2RawAudioCodec = Codec2RawAudioCodec()
        private var voiceRecordingLease: MicrophoneAdmissionArbiter.Lease? = null
        private var voiceRecordingStartJob: Job? = null
        @Volatile private var voiceRecorderCleanupThread: Thread? = null
        private val retriesInProgress = ConcurrentHashMap.newKeySet<String>()

        // Shared image compression error events for UI feedback
        private val _sharedImageError = MutableSharedFlow<UiMessage>()
        val sharedImageError: SharedFlow<UiMessage> = _sharedImageError.asSharedFlow()

        // User-facing feedback from location-sharing actions. Fires when
        // `LocationSharingManager` refuses an outbound share (master-gate
        // off, currently the only Blocked source). MessagingScreen
        // collects this and shows a Snackbar pointing back to Settings.
        private val _locationSharingMessage = MutableSharedFlow<UiMessage>(extraBufferCapacity = 4)
        val locationSharingMessage: SharedFlow<UiMessage> = _locationSharingMessage.asSharedFlow()

        // Image quality selection dialog state
        private val _qualitySelectionState = MutableStateFlow<QualitySelectionState?>(null)
        val qualitySelectionState: StateFlow<QualitySelectionState?> = _qualitySelectionState.asStateFlow()

        // Multi-image share state: URIs pending compression+send after quality selection.
        // These are plain vars (not StateFlows) because they are always written before
        // _qualitySelectionState triggers recomposition, so no reactive subscription is needed.
        private var pendingSharedImageUris: List<Uri> = emptyList()
        private var pendingSharedImageDestHash: String? = null

        // Thread the picker was opened from. Multi-image picks send outside the
        // composer, so this is the only thing that keeps them in the thread the
        // user was reading instead of dropping them into Main (threads-spec §6.2).
        private var pendingSharedImageThreadHex: String? = null

        // Pending "Thread from here" root (0x30) captured with the batch. The
        // composer carries it on the first send of a new thread; these sends skip
        // the composer, so the first image has to pin the root itself
        // (threads-spec §4.2) — otherwise the thread starts with no quoted root
        // and Main shows no replies hook.
        private var pendingSharedImageThreadRootHex: String? = null

        // Expose current conversation's link state for UI
        val currentLinkState: StateFlow<ConversationLinkManager.LinkState?> =
            combine(
                _currentConversation,
                conversationLinkManager.linkStates,
            ) { peerHash, linkStates ->
                peerHash?.let { linkStates[it] }
            }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

        // Message font scale (text size dialog in conversation view)
        val messageFontScale: StateFlow<Float> =
            settingsRepository.messageFontScaleFlow
                .stateIn(
                    scope = viewModelScope,
                    started = SharingStarted.WhileSubscribed(5000L),
                    initialValue = 1.0f,
                )

        fun saveMessageFontScale(scale: Float) {
            viewModelScope.launch {
                settingsRepository.saveMessageFontScale(scale)
            }
        }

        // Sync state from PropagationNodeManager
        val isSyncing: StateFlow<Boolean> = propagationNodeManager.isSyncing
        val currentRelay = propagationNodeManager.currentRelay

        // Manual sync result events for Snackbar notifications
        val manualSyncResult: SharedFlow<SyncResult> = propagationNodeManager.manualSyncResult

        // Real-time sync progress for status UI
        val syncProgress: StateFlow<SyncProgress> = propagationNodeManager.syncProgress

        /**
         * In-flight **propagation-method** sends awaiting a terminal delivery-status event.
         *
         * Keyed by the (lowercased) message hash returned in the send receipt. The value is the
         * *captured* payload + the [PropagationRetry] closure that re-drives this exact send
         * against whichever relay is active when it is fired. Tracked here (not re-read from the
         * composer at fail time) because the user may have changed the composer contents between
         * the original send and the async delivery failure.
         *
         * Only propagation-method sends are tracked: a propagated send's `FAILED` delivery status
         * means the relay never stored the deferred message (deferred-delivery model — "propagated"
         * = relay accepted, "failed" = relay unreachable), so a failure is attributed to the relay
         * and the writer fails over to the next in the priority list, after which the captured
         * send is re-driven. Direct / opportunistic sends are not relay-routed and never register
         * here. Entries are removed on any terminal status (delivered / propagated / failed) so
         * the map can't grow without bound.
         */
        private val inFlightPropagationSends =
            java.util.concurrent.ConcurrentHashMap<String, PropagationSendRecord>()

        /**
         * A propagated send awaiting delivery, captured at send time so the failover retry can
         * re-drive the *exact* payload (not whatever is in the composer now).
         *
         * @property relayed true once the send is known to be in its propagation (relay) phase,
         *   so a `FAILED` should be attributed to the relay. Set at send time for a PROPAGATED
         *   send (relayed at submit) and *latched* for a sideband (tryPropOnFail) send the moment
         *   its fallback re-routes it (the `RETRYING_PROPAGATED` update). The latch — not a
         *   one-shot flag — matters because the re-drive on the next relay emits no new
         *   `RETRYING_PROPAGATED` (it re-sends straight as PROPAGATED, no direct→prop fallback),
         *   so a later failure on relay B, C, … must still blame the relay. A sideband `FAILED`
         *   that arrives *before* the latch (the bridge's fallback queue was full and it rejected
         *   the message before submitting) stays `relayed=false`, so a healthy relay is not
         *   wrongly excluded for the 10-minute cooldown.
         * @property retry the self-referential closure that re-drives this same message on the
         *   next relay and re-registers this same record (carrying the latched `relayed`).
         */
        private class PropagationSendRecord(
            @Volatile
            var relayed: Boolean,
            val retry: suspend () -> Unit,
        )

        /**
         * A synthesized unreachable-relay [PropagationState] for a propagated send whose delivery
         * status flipped to `FAILED`. The delivery-status callback carries no reason code, so this
         * is the generic "relay never received the deferred message" terminal — mapped by
         * [PropagationFailureReason] to a "No path to relay" style explanation. Native-backend
         * ordinals are used (FAILED = 8) since the send path is backend-agnostic here.
         */
        private val propagationSendFailedState =
            PropagationState(state = 8, stateName = "failed", progress = 0f, messagesReceived = 0)

        private val _transferProgress =
            MutableStateFlow<Map<String, network.columba.app.rns.api.model.TransferProgressUpdate>>(emptyMap())
        val transferProgress: StateFlow<Map<String, network.columba.app.rns.api.model.TransferProgressUpdate>> =
            _transferProgress.asStateFlow()

        // Message hashes whose transfer was settled by an authoritative
        // terminal delivery status. Progress cleanup is monotonic through
        // this set: once a transfer is terminal, a delayed non-terminal
        // progress event for the same message cannot resurrect its bar
        // (the delivery-status and progress collectors run independently,
        // so that out-of-order delivery is possible). Insertion-ordered
        // and capped so long-lived processes don't accumulate state;
        // accessed only from Main-dispatcher coroutines.
        private val terminalTransferHashes = LinkedHashSet<String>()

        // Track which images have been decoded - used to trigger recomposition
        // when images become available. The UI observes this to know when to re-check the cache.
        private val _loadedImageIds = MutableStateFlow<Set<String>>(emptySet())
        val loadedImageIds: StateFlow<Set<String>> = _loadedImageIds.asStateFlow()

        // Map of messageId -> decoded image result (for animated GIFs and raw bytes)
        private val _decodedImages = MutableStateFlow<Map<String, DecodedImageResult>>(emptyMap())
        val decodedImages: StateFlow<Map<String, DecodedImageResult>> = _decodedImages.asStateFlow()

        // Cache for loaded reply previews - maps message ID to its reply preview
        private val _replyPreviewCache = MutableStateFlow<Map<String, network.columba.app.ui.model.ReplyPreviewUi>>(emptyMap())
        val replyPreviewCache: StateFlow<Map<String, network.columba.app.ui.model.ReplyPreviewUi>> = _replyPreviewCache.asStateFlow()

        // Contact status for current conversation - updates reactively
        val isContactSaved: StateFlow<Boolean> =
            _currentConversation
                .flatMapLatest { peerHash ->
                    if (peerHash != null) {
                        contactRepository.hasContactFlow(peerHash)
                    } else {
                        flowOf(false)
                    }
                }.stateIn(
                    scope = viewModelScope,
                    started = SharingStarted.WhileSubscribed(5000L),
                    initialValue = false,
                )

        // Contacts list for ShareLocationBottomSheet
        val contacts: StateFlow<List<EnrichedContact>> =
            contactRepository
                .getEnrichedContacts()
                .stateIn(
                    scope = viewModelScope,
                    started = SharingStarted.Lazily,
                    initialValue = emptyList(),
                )

        // Location sharing state with current peer - for TopAppBar icon state
        val locationSharingState: StateFlow<LocationSharingState> =
            combine(
                locationSharingManager.activeSessions,
                _currentConversation,
                contactRepository.getEnrichedContacts(),
            ) { sessions, currentHash, allContacts ->
                if (currentHash == null) return@combine LocationSharingState.NONE

                val sharingWithThem = sessions.any { it.destinationHash == currentHash }
                val theyShareWithUs =
                    allContacts
                        .find { it.destinationHash == currentHash }
                        ?.isReceivingLocationFrom == true

                when {
                    sharingWithThem && theyShareWithUs -> LocationSharingState.MUTUAL
                    sharingWithThem -> LocationSharingState.SHARING_WITH_THEM
                    theyShareWithUs -> LocationSharingState.THEY_SHARE_WITH_ME
                    else -> LocationSharingState.NONE
                }
            }.stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5000L),
                initialValue = LocationSharingState.NONE,
            )

        // Whether the current peer has a known location (for "Locate on Map" button)
        val hasContactLocation: StateFlow<Boolean> =
            _currentConversation
                .flatMapLatest { hash ->
                    if (hash == null) {
                        flowOf(false)
                    } else {
                        receivedLocationRepository.observeHasLocation(hash)
                    }
                }.stateIn(
                    scope = viewModelScope,
                    started = SharingStarted.WhileSubscribed(5000L),
                    initialValue = false,
                )

        // Contact toggle result events for toast notifications
        private val _contactToggleResult = MutableSharedFlow<ContactToggleResult>()
        val contactToggleResult: SharedFlow<ContactToggleResult> = _contactToggleResult.asSharedFlow()

        // Draft state - auto-saves typed message text to database
        private val _draftText = MutableStateFlow<String?>(null)
        val draftText: StateFlow<String?> = _draftText.asStateFlow()

        // Debounce job for draft saving - cancels previous save when new text arrives
        private var draftSaveJob: kotlinx.coroutines.Job? = null
        // Serializes thread switches so quick taps cannot interleave draft
        // flush/restore (see switchThread).
        private val threadSwitchMutex = kotlinx.coroutines.sync.Mutex()
        // Draft-restore coroutine of loadMessages; selectThread joins it
        // before flushing so a fast thread-open cannot erase the Main draft.
        private var draftRestoreJob: kotlinx.coroutines.Job? = null

        // Tracks the latest text from onDraftTextChanged so loadMessages can flush it on switch
        private var lastDraftText: String = ""

        // Reply state - tracks which message is being replied to
        private val _pendingReplyTo = MutableStateFlow<network.columba.app.ui.model.ReplyPreviewUi?>(null)
        val pendingReplyTo: StateFlow<network.columba.app.ui.model.ReplyPreviewUi?> = _pendingReplyTo.asStateFlow()

        // Reaction state - tracks which message is selected for adding a reaction
        private val _pendingReactionMessageId = MutableStateFlow<String?>(null)
        val pendingReactionMessageId: StateFlow<String?> = _pendingReactionMessageId.asStateFlow()

        private val _showReactionPicker = MutableStateFlow(false)
        val showReactionPicker: StateFlow<Boolean> = _showReactionPicker.asStateFlow()

        // Current user's identity hash - used to identify own reactions
        private val _myIdentityHash = MutableStateFlow<String?>(null)
        val myIdentityHash: StateFlow<String?> = _myIdentityHash.asStateFlow()

        // Reaction mode state - for overlay display with scroll positioning
        data class ReactionModeState(
            val messageId: String,
            val targetScrollIndex: Int,
            val isFromMe: Boolean,
            val isFailed: Boolean = false,
            val messageBitmap: androidx.compose.ui.graphics.ImageBitmap? = null,
            val messageX: Float = 0f,
            val messageY: Float = 0f,
            val messageWidth: Int = 0,
            val messageHeight: Int = 0,
            // Unique ID for each overlay instance
            val instanceId: Long = System.currentTimeMillis(),
            // Controls message visibility during overlay animation
            val isMessageHidden: Boolean = true,
        )

        private val _reactionModeState = MutableStateFlow<ReactionModeState?>(null)
        val reactionModeState: StateFlow<ReactionModeState?> = _reactionModeState.asStateFlow()

        /**
         * Enter reaction mode for a message. Shows overlay with emoji bar and action buttons.
         * Triggers smooth scroll animation to position the message in view.
         * Signal-style: captures a bitmap snapshot of the message to display in the overlay.
         *
         * @param messageId The ID of the message to react to
         * @param scrollIndex The current scroll position index of the message
         * @param isFromMe Whether the message was sent by the current user
         * @param isFailed Whether the message delivery failed
         * @param messageBitmap Bitmap snapshot of the message bubble
         * @param messageX X position of the message on screen
         * @param messageY Y position of the message on screen
         * @param messageWidth Width of the message bubble
         * @param messageHeight Height of the message bubble
         */
        @Suppress("LongParameterList") // All params needed for overlay animation state
        fun enterReactionMode(
            messageId: String,
            scrollIndex: Int,
            isFromMe: Boolean,
            isFailed: Boolean = false,
            messageBitmap: androidx.compose.ui.graphics.ImageBitmap? = null,
            messageX: Float = 0f,
            messageY: Float = 0f,
            messageWidth: Int = 0,
            messageHeight: Int = 0,
        ) {
            _reactionModeState.value =
                ReactionModeState(
                    messageId,
                    scrollIndex,
                    isFromMe,
                    isFailed,
                    messageBitmap,
                    messageX,
                    messageY,
                    messageWidth,
                    messageHeight,
                )
            Log.d(TAG, "Entered reaction mode for message: ${messageId.take(16)}... at ($messageX, $messageY)")
        }

        /**
         * Exit reaction mode. Dismisses the overlay and clears the state.
         */
        fun exitReactionMode() {
            _reactionModeState.value = null
            Log.d(TAG, "Exited reaction mode")
        }

        /**
         * Show the original message immediately when dismiss animation starts.
         * The overlay animation continues independently.
         */
        fun showOriginalMessage() {
            _reactionModeState.value = _reactionModeState.value?.copy(isMessageHidden = false)
            Log.d(TAG, "Showing original message during dismiss animation")
        }

        /**
         * Set a message to reply to. Called when user swipes on a message or selects "Reply".
         * Loads the reply preview data from the database asynchronously.
         *
         * @param messageId The ID of the message to reply to
         */
        fun setReplyTo(messageId: String) {
            viewModelScope.launch {
                try {
                    val replyPreview = conversationRepository.getReplyPreview(messageId, currentPeerName ?: "")
                    if (replyPreview != null) {
                        _pendingReplyTo.value =
                            network.columba.app.ui.model.ReplyPreviewUi(
                                messageId = replyPreview.messageId,
                                senderName = replyPreview.senderName,
                                contentPreview = replyPreview.contentPreview,
                                hasImage = replyPreview.hasImage,
                                hasFileAttachment = replyPreview.hasFileAttachment,
                                firstFileName = replyPreview.firstFileName,
                            )
                        Log.d(TAG, "Set pending reply to message ${messageId.take(16)}")
                    } else {
                        Log.w(TAG, "Could not find message $messageId for reply preview")
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Error loading reply preview for $messageId", e)
                }
            }
        }

        /**
         * Clear the pending reply. Called when user cancels reply or after message is sent.
         */
        fun clearReplyTo() {
            _pendingReplyTo.value = null
            Log.d(TAG, "Cleared pending reply")
        }

        /**
         * Set a message as the target for adding a reaction.
         * Shows the reaction picker UI for the user to select an emoji.
         *
         * @param messageId The ID of the message to react to
         */
        fun setReactionTarget(messageId: String) {
            _pendingReactionMessageId.value = messageId
            _showReactionPicker.value = true
            Log.d(TAG, "Set reaction target: ${messageId.take(16)}...")
        }

        /**
         * Clear the pending reaction and hide the reaction picker.
         * Called when user cancels or after reaction is sent.
         */
        fun clearReactionTarget() {
            _pendingReactionMessageId.value = null
            _showReactionPicker.value = false
            Log.d(TAG, "Cleared reaction target")
        }

        /**
         * Dismiss the reaction picker without clearing the target.
         * Used when user taps outside the picker or presses back.
         */
        fun dismissReactionPicker() {
            _showReactionPicker.value = false
            Log.d(TAG, "Dismissed reaction picker")
        }

        /**
         * Send a reaction to a message.
         *
         * Updates the local database with the reaction (optimistic update) and
         * sends the reaction to the peer via LXMF protocol.
         *
         * @param messageId The ID of the message to react to
         * @param emoji The emoji reaction to send
         */
        fun sendReaction(
            messageId: String,
            emoji: String,
        ) {
            viewModelScope.launch {
                try {
                    Log.d(TAG, "Sending reaction $emoji to message ${messageId.take(16)}...")

                    // Get the message to find the conversation hash
                    val message = conversationRepository.getMessageById(messageId)
                    if (message == null) {
                        Log.e(TAG, "Cannot send reaction: message not found")
                        clearReactionTarget()
                        return@launch
                    }

                    // Get source identity for sender hash
                    val identity = loadIdentityIfNeeded()
                    if (identity == null) {
                        Log.e(TAG, "Cannot send reaction: failed to load identity")
                        clearReactionTarget()
                        return@launch
                    }

                    // Validate destination hash
                    val destHashBytes = validateDestinationHash(message.conversationHash)
                    if (destHashBytes == null) {
                        Log.e(TAG, "Cannot send reaction: invalid destination hash")
                        clearReactionTarget()
                        return@launch
                    }

                    // Get the current user's hash as the sender
                    val senderHash = identity.hash.joinToString("") { "%02x".format(it) }

                    // Update local database with the reaction (optimistic update)
                    val updatedReactionsJson =
                        mergeReactionIntoJson(
                            message.reactionsJson,
                            emoji,
                            senderHash,
                        )

                    // Save the updated reactions blob to the dedicated column
                    conversationRepository.updateMessageReactions(messageId, updatedReactionsJson)

                    Log.d(
                        TAG,
                        "Reaction $emoji added locally to message ${messageId.take(16)} from $senderHash",
                    )

                    // Send reaction via LXMF protocol
                    val result =
                        rnsLxmf.sendReaction(
                            destinationHash = destHashBytes,
                            targetMessageId = messageId,
                            emoji = emoji,
                            sourceIdentity = identity,
                        )

                    result.onSuccess { receipt ->
                        Log.d(TAG, "😀 Reaction $emoji sent successfully, hash: ${receipt.messageHash.take(8).joinToString("") { "%02x".format(it) }}")
                    }

                    result.onFailure { error ->
                        Log.e(TAG, "Failed to send reaction: ${error.message}")
                        // Note: We don't rollback local update - reaction still shows locally
                        // This is optimistic UI pattern - worst case the recipient doesn't see it
                    }

                    // Clear the reaction picker
                    clearReactionTarget()
                } catch (e: Exception) {
                    Log.e(TAG, "Error sending reaction", e)
                    clearReactionTarget()
                }
            }
        }

        /**
         * Toggle contact status for the current conversation.
         * If the peer is already a contact, removes them. Otherwise, adds them.
         * Emits result via [contactToggleResult] for UI feedback.
         */
        fun toggleContact() {
            val peerHash = _currentConversation.value ?: return
            viewModelScope.launch {
                try {
                    val wasContact = contactRepository.hasContact(peerHash)
                    if (wasContact) {
                        contactRepository.deleteContact(peerHash)
                        Log.d(TAG, "Removed $peerHash from contacts")
                        _contactToggleResult.emit(ContactToggleResult.Removed)
                    } else {
                        val publicKey = resolvePeerPublicKey(peerHash)
                        if (publicKey != null) {
                            contactRepository.addContactFromConversation(peerHash, publicKey)
                            Log.d(TAG, "Added $peerHash to contacts from messaging")
                            viewModelScope.launch(Dispatchers.IO) {
                                identityResolutionManager.requestPathForContact(peerHash)
                            }
                            _contactToggleResult.emit(ContactToggleResult.Added)
                        } else {
                            Log.e(TAG, "Cannot add contact: public key not available for $peerHash")
                            _contactToggleResult.emit(
                                ContactToggleResult.Error(ContactToggleErrorReason.IDENTITY_NOT_AVAILABLE),
                            )
                        }
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Error toggling contact status", e)
                    _contactToggleResult.emit(
                        ContactToggleResult.Error(ContactToggleErrorReason.UPDATE_FAILED, e.message),
                    )
                }
            }
        }

        /**
         * Block the current conversation peer.
         */
        fun blockUser(
            deleteConversation: Boolean,
            blackholeEnabled: Boolean,
        ) {
            val peerHash = _currentConversation.value ?: return
            viewModelScope.launch {
                try {
                    val publicKey = resolvePeerPublicKey(peerHash)
                    val peerIdentityHash =
                        publicKey?.let {
                            network.columba.app.data.util.HashUtils
                                .computeIdentityHash(it)
                        }
                    blockedPeerRepository.blockPeer(peerHash, peerIdentityHash, currentPeerName, blackholeEnabled)
                    rnsCore.blockDestination(peerHash)
                    if (blackholeEnabled && peerIdentityHash != null) {
                        rnsCore.blackholeIdentity(peerIdentityHash)
                    }
                    if (deleteConversation) {
                        conversationRepository.deleteConversation(peerHash)
                    }
                    Log.d(TAG, "Blocked user ${peerHash.take(16)} (blackhole=$blackholeEnabled, delete=$deleteConversation)")
                } catch (e: Exception) {
                    Log.e(TAG, "Error blocking user", e)
                }
            }
        }

        /**
         * Start sharing location with a single peer.
         * Used from the conversation screen where the target is already known.
         *
         * @param peerHash The destination hash of the peer to share with
         * @param peerName The display name of the peer
         * @param duration How long to share location
         */
        fun startSharingWithPeer(
            peerHash: String,
            peerName: String,
            duration: SharingDuration,
        ) {
            Log.d(TAG, "Starting location sharing with $peerName for $duration")
            locationSharingManager.startSharing(
                contactHashes = listOf(peerHash),
                displayNames = mapOf(peerHash to peerName),
                duration = duration,
            )
        }

        /**
         * Stop sharing location with a specific peer.
         *
         * @param peerHash The destination hash of the peer to stop sharing with
         */
        fun stopSharingWithPeer(peerHash: String) {
            Log.d(TAG, "Stopping location sharing with $peerHash")
            locationSharingManager.stopSharing(peerHash)
        }

        init {
            viewModelScope.launch {
                rnsTelephony.callState.collect { state ->
                    if (callUsesMicrophone(state)) {
                        voiceRecordingStartJob?.cancel()
                        withContext(Dispatchers.IO) { cancelActiveVoiceRecording() }
                    }
                }
            }

            viewModelScope.launch {
                voiceMessageRecorder.state.collect {
                    synchronized(voiceRecorderOperationLock) {
                        val current = voiceMessageRecorder.state.value
                        val active =
                            current.activeRecordingFile != null ||
                                current.recorderState is tech.torlando.lxst.recording.RecorderState.Recording
                        if (!active) releaseVoiceRecordingLeaseLocked()
                    }
                }
            }

            viewModelScope.launch {
                try {
                    _isTransportEnabled.value = rnsCore.isTransportEnabled()
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to check transport status", e)
                }
            }

            // Translate LocationSharingManager events into user-visible
            // messages. `Blocked` is the only one MessagingScreen needs
            // today (master-gate refused a share); other events
            // (Started/Stopped/Error/SessionsExpired) are surfaced
            // elsewhere or don't need explicit UI in this context.
            viewModelScope.launch {
                locationSharingManager.sharingEvents.collect { event ->
                    when (event) {
                        is network.columba.app.service.SharingEvent.Blocked ->
                            _locationSharingMessage.emit(
                                UiMessage.Text(R.string.location_sharing_off_settings_hint),
                            )
                        else -> Unit
                    }
                }
            }

            // NOTE: Message collection has been moved to MessageCollector service
            // which runs at application level to ensure messages are collected
            // even when no conversations are open.
            // See: network.columba.app.service.MessageCollector

            // NOTE: Identity loading moved to loadIdentityIfNeeded() and called lazily
            // when sending messages, to avoid crashes during init when LXMF router
            // may not be ready yet.

            // Collect delivery status updates and update database
            // Safe to enable now that identity loading is lazy (doesn't crash init)
            viewModelScope.launch {
                try {
                    rnsLxmf.observeDeliveryStatus().collect { update ->
                        try {
                            Log.d(TAG, "Delivery status update: ${update.messageHash.take(16)}... -> ${update.status}")
                            handleDeliveryStatusUpdate(update)
                        } catch (e: Exception) {
                            Log.e(TAG, "Error handling delivery status update", e)
                        }
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(TAG, "Error collecting delivery status updates", e)
                }
            }

            viewModelScope.launch {
                try {
                    rnsLxmf.observeTransferProgress().collect { update ->
                        val key = (update.messageHash ?: update.transferId).lowercase()
                        // Monotonic cleanup: skip delayed non-terminal
                        // updates for transfers already settled by a
                        // terminal delivery status, so the bar can't
                        // reappear after delivery finished.
                        if (!update.isTerminal && key in terminalTransferHashes) return@collect
                        _transferProgress.value = if (update.isTerminal) {
                            _transferProgress.value - key
                        } else {
                            _transferProgress.value + (key to update)
                        }
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(TAG, "Error collecting Resource transfer progress", e)
                }
            }

            // Collect incoming reactions and update target messages
            viewModelScope.launch {
                try {
                    rnsTransportAdmin.reactionReceivedFlow.collect { reactionJson ->
                        try {
                            handleIncomingReaction(reactionJson)
                        } catch (e: Exception) {
                            Log.e(TAG, "Error handling incoming reaction", e)
                        }
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(TAG, "Error collecting reactions", e)
                }
            }

            // Pre-load identity hash for reaction ownership checks
            viewModelScope.launch {
                try {
                    loadIdentityIfNeeded()
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(TAG, "Error pre-loading identity in init", e)
                }
            }
        }

        /**
         * Load LXMF identity lazily when needed for sending messages.
         * This avoids crashes during init when LXMF router may not be ready.
         */
        private suspend fun loadIdentityIfNeeded(): Identity? {
            // Return cached identity if already loaded
            if (sourceIdentity != null) {
                return sourceIdentity
            }

            // Try to load identity
            return try {
                val identity = rnsLxmf.getLxmfIdentity().getOrThrow()
                sourceIdentity = identity
                // Cache the identity hash for reaction ownership checks
                val hashHex = identity.hash.joinToString("") { "%02x".format(it) }
                _myIdentityHash.value = hashHex
                Log.d(TAG, "Loaded LXMF identity for messaging: ${hashHex.take(16)}...")
                identity
            } catch (e: Exception) {
                Log.e(TAG, "Error loading identity for messaging", e)
                null
            }
        }

        private suspend fun handleDeliveryStatusUpdate(update: network.columba.app.rns.api.model.DeliveryStatusUpdate) {
            try {
                val originatingIdentityHash = update.originatingIdentityHash?.takeIf { it.isNotBlank() }
                if (originatingIdentityHash == null) {
                    Log.w(TAG, "Ignoring delivery status without trustworthy attempt identity")
                    return
                }

                // The terminal transfer-progress update is a one-shot emission;
                // if it was missed (app in background, IPC gap, service
                // restart), the in-memory progress entry would linger and the
                // progress bar would never go away even though the delivery
                // status already shows the final state. The delivery status is
                // the authoritative terminal event for the same transfer, so
                // reconcile the progress map on any terminal status - before
                // the DB bookkeeping, so a failure there can't strand the bar.
                if (update.status == DeliveryStatus.DELIVERED
                    || update.status == DeliveryStatus.PROPAGATED
                    || update.status == DeliveryStatus.FAILED
                ) {
                    val progressKey = update.messageHash.lowercase()
                    _transferProgress.value = _transferProgress.value - progressKey
                    terminalTransferHashes.add(progressKey)
                    while (terminalTransferHashes.size > 256) {
                        terminalTransferHashes.remove(terminalTransferHashes.first())
                    }
                }
                // Retry mechanism to handle race condition where delivery proof arrives
                // before database transaction completes
                val maxRetries = 3
                val retryDelays = listOf(50L, 100L, 200L) // ms

                var message =
                    conversationRepository.applyDeliveryStatus(
                        update.messageHash,
                        update.status.wireValue,
                        originatingIdentityHash,
                    )
                var attempt = 0

                while (message == null && attempt < maxRetries) {
                    Log.d(
                        TAG,
                        "Message ${update.messageHash.take(
                            16,
                        )}... not found, retrying in ${retryDelays[attempt]}ms (attempt ${attempt + 1}/$maxRetries)",
                    )
                    kotlinx.coroutines.delay(retryDelays[attempt])
                    message =
                        conversationRepository.applyDeliveryStatus(
                            update.messageHash,
                            update.status.wireValue,
                            originatingIdentityHash,
                        )
                    attempt++
                }

                if (message != null) {
                    // Record peer activity when delivery proof is received
                    // This proves the peer was recently online and received our message
                    if (update.status == DeliveryStatus.DELIVERED) {
                        conversationLinkManager.recordPeerActivity(message.conversationHash, update.timestamp)
                    }

                    // Enrich sentInterface on a terminal-success state — the
                    // routing table still reflects the actual send path. For
                    // DIRECT/OPPORTUNISTIC this fires on "delivered"; for
                    // PROPAGATED on "propagated" (the propagation-node-accepted
                    // analogue). Failed / retrying paths carry too much routing
                    // ambiguity to produce accurate interface data.
                    if (update.status == DeliveryStatus.DELIVERED || update.status == DeliveryStatus.PROPAGATED) {
                        enrichSentInterfaceOnDelivery(message)
                    }

                    Log.d(TAG, "Updated message ${update.messageHash.take(16)}... status to ${update.status.wireValue}")
                } else {
                    Log.w(TAG, "Delivery status update for unknown message after $maxRetries retries: ${update.messageHash.take(16)}...")
                }

                // Propagation-method send failover. A propagated send whose terminal delivery
                // status is FAILED means the relay never stored the deferred message (no path
                // to the relay) — so mark *that* relay unreachable, which drives the writer to
                // fail over to the next in the user's priority list, and register the captured
                // payload to be re-driven once the new relay is active (the manager fires it
                // from observeRelayChanges). Only propagation-method sends are tracked in
                // inFlightPropagationSends, so direct/opportunistic sends never trigger this.
                handlePropagationSendFailover(update)

            } catch (e: Exception) {
                Log.e(TAG, "Error updating message status", e)
            }
        }

        /**
         * Terminal-status hook for propagation-method send failover.
         *
         * The entry is removed only on a *terminal* status (delivered/propagated/failed)
         * so the map is bounded. Non-terminal updates (pending, retrying_propagated) must
         * NOT remove the entry — a propagated send emits retrying_propagated before it
         * fails, and removing on that update would drop the record before the FAILED
         * terminal arrives, silently skipping the failover (and leaking the entry).
         */
        private suspend fun handlePropagationSendFailover(
            update: network.columba.app.rns.api.model.DeliveryStatusUpdate,
        ) {
            // A sideband (tryPropOnFail) send enters its relay phase only when the Python
            // fallback re-routes it, which the bridge announces with RETRYING_PROPAGATED.
            // Latch that on the record so the send's later re-drives (relays B, C, …) keep
            // blaming the relay — the re-drive on the next relay emits no new
            // RETRYING_PROPAGATED (it re-sends straight as PROPAGATED), so the flag must
            // persist across the re-drive rather than be one-shot. A sideband FAILED that
            // arrives *before* any RETRYING_PROPAGATED (the bridge's fallback queue was full
            // and it rejected the message before submitting) never latches, so a healthy
            // relay is not wrongly excluded. Pure PROPAGATED sends are relay-routed at submit
            // (relayed=true from the start), so this latch is irrelevant to them.
            if (update.status == DeliveryStatus.RETRYING_PROPAGATED) {
                inFlightPropagationSends[update.messageHash]?.relayed = true
                return
            }

            val isTerminalStatus =
                update.status == DeliveryStatus.DELIVERED ||
                    update.status == DeliveryStatus.PROPAGATED ||
                    update.status == DeliveryStatus.FAILED
            if (!isTerminalStatus) {
                return
            }
            inFlightPropagationSends.remove(update.messageHash)?.let { record ->
                if (update.status == DeliveryStatus.FAILED) {
                    // Only blame the relay once the send is known to be in its propagation
                    // phase (relayed latched). Until then a sideband FAILED died upstream of
                    // the relay and must not exclude a healthy relay.
                    if (record.relayed) {
                        Log.i(
                            TAG,
                            "Propagated send ${update.messageHash.take(16)}... failed — relay " +
                                "unreachable; failing over to next relay and retrying the send",
                        )
                        propagationNodeManager.reportRelayUnreachable(
                            state = propagationSendFailedState,
                            retryAction = record.retry,
                        )
                    } else {
                        Log.i(
                            TAG,
                            "Sideband send ${update.messageHash.take(16)}... failed before " +
                                "reaching the relay (no RETRYING_PROPAGATED); not blaming the " +
                                "active relay",
                        )
                    }
                }
            }
        }

        /**
         * Enrich sentInterface on a terminal-success status if it wasn't
         * captured at send time. For PROPAGATED messages the recipient hash
         * has no direct next-hop — the message physically went over the
         * interface reaching the propagation node — so we query the
         * configured outbound propagation node hash instead. Other delivery
         * methods query the recipient (conversationHash) as usual.
         */
        private suspend fun enrichSentInterfaceOnDelivery(
            message: network.columba.app.data.db.entity.MessageEntity,
        ) {
            if (!message.isFromMe || message.sentInterface != null) return
            try {
                val lookupHash =
                    if (message.deliveryMethod == "propagated") {
                        runCatching { rnsLxmf.getOutboundPropagationNode().getOrNull() }
                            .getOrNull()
                            ?.chunked(2)
                            ?.map { it.toInt(16).toByte() }
                            ?.toByteArray()
                            ?: return // no propagation node configured → nothing useful to query
                    } else {
                        message.conversationHash
                            .chunked(2)
                            .map { it.toInt(16).toByte() }
                            .toByteArray()
                    }
                val sentInterface = rnsCore.getNextHopInterfaceName(lookupHash)
                if (sentInterface != null) {
                    conversationRepository.updateMessageSentInterface(
                        message.id,
                        sentInterface,
                        message.identityHash,
                    )
                }
            } catch (e: Exception) {
                Log.w(TAG, "Failed to enrich sent interface on delivery: ${e.message}")
            }
        }

        /**
         * Handle an incoming reaction from another user.
         * Parses the reaction JSON and updates the target message's reactions in the database.
         *
         * Expected JSON format:
         * {"reaction_to": "msg_id", "emoji": "👍", "sender": "sender_hash", "source_hash": "...", "timestamp": ...}
         */
        private suspend fun handleIncomingReaction(reactionJson: String) {
            try {
                val json = org.json.JSONObject(reactionJson)
                val targetMessageId = json.optString("reaction_to")
                val emoji = json.optString("emoji")
                val senderHash = json.optString("sender")

                if (targetMessageId.isEmpty() || emoji.isEmpty() || senderHash.isEmpty()) {
                    Log.w(TAG, "Invalid reaction JSON, missing required fields: $reactionJson")
                    return
                }

                Log.d(TAG, "😀 Incoming reaction: $emoji to message ${targetMessageId.take(16)}... from ${senderHash.take(16)}...")

                // Find the target message
                val targetMessage = conversationRepository.getMessageById(targetMessageId)
                if (targetMessage == null) {
                    Log.w(TAG, "Reaction received for unknown message: ${targetMessageId.take(16)}...")
                    return
                }

                // Aggregate the reaction into the dedicated DB column on
                // the target message (NOT the carrier message; reactions
                // attach to the message being reacted *to*).
                val updatedReactionsJson =
                    mergeReactionIntoJson(
                        targetMessage.reactionsJson,
                        emoji,
                        senderHash,
                    )

                conversationRepository.updateMessageReactions(targetMessageId, updatedReactionsJson)

                Log.d(TAG, "😀 Reaction $emoji added to message ${targetMessageId.take(16)}... from ${senderHash.take(16)}...")
            } catch (e: Exception) {
                Log.e(TAG, "Error handling incoming reaction: ${e.message}", e)
            }
        }

        private suspend fun saveMessageToDatabase(
            peerHash: String,
            peerName: String?,
            message: DataMessage,
        ): Boolean =
            try {
                // Look up public key before calling saveMessage to avoid nested transaction issues.
                // Prefer the conversation row, then peer_identities keyed by destination hash,
                // then the announce row for this destination.
                val publicKey = resolvePeerPublicKey(peerHash)

                conversationRepository.saveMessage(peerHash, peerName.orEmpty(), message, publicKey)
                Log.d(TAG, "Saved message to database for conversation $peerHash")
                true
            } catch (e: Exception) {
                Log.e(TAG, "Error saving message to database", e)
                false
            }

        private suspend fun resolvePeerPublicKey(peerHash: String): ByteArray? =
            conversationRepository.getConversation(peerHash)?.peerPublicKey
                ?: conversationRepository.getPeerPublicKey(peerHash)
                ?: announceRepository.getAnnounce(peerHash)?.publicKey

        private fun DataMessage.toReticulumMessage() =
            ReticulumMessage(
                id = id,
                destinationHash = destinationHash,
                content = content,
                timestamp = timestamp,
                isFromMe = isFromMe,
                status = status,
                fieldsJson = fieldsJson,
            )

        /**
         * Open [destinationHash]. [entryThreadId] is the thread the route asked to
         * open - a chat card whose preview came from a thread, a hook pill, a sheet
         * row. Announcing it in the same synchronous step as the conversation is
         * what keeps the first message page on that thread; selecting it later from
         * a side effect renders Main (or the flat list) under the tapped thread
         * first.
         */
        fun loadMessages(
            destinationHash: String,
            peerName: String? = null,
            entryThreadId: String? = null,
        ) {
            // Flush any pending draft save for the previous conversation
            // (keyed to the thread that composer was targeting).
            val previousHash = _currentConversation.value
            val previousThreadHex = activeThreadHex.value
            draftSaveJob?.cancel()
            draftSaveJob = null
            if (previousHash != null && previousHash != destinationHash) {
                viewModelScope.launch {
                    // lastDraftText holds the most recent text from onDraftTextChanged
                    saveDraftNow(previousHash, lastDraftText, previousThreadHex.hexToBytesOrNull())
                }
                // Leaving the chat ends its composing target: the snapshot is
                // for recreation, not for a later open, which starts on Main.
                savedState[SAVED_THREAD] = null
                savedState[SAVED_ROOT] = null
                savedState[SAVED_CONVERSATION] = null
            }

            // Set current conversation - this triggers the reactive Flow to load messages
            currentPeerName = peerName
            _currentConversation.value = destinationHash
            lastDraftText = ""
            // Threads P2: a conversation opens on Main (spec §6.2), except when the
            // route named a thread or the process restored a target the user was
            // composing in: a recreation is not a cancel, so that target (and its
            // draft) comes back. The snapshot stays valid for this chat (a second
            // death restores again) and is dropped when the chat is left, so a later
            // open still starts on Main. Naming the target here - in the same
            // synchronous step as the conversation - is what keeps the first page on
            // the tapped thread instead of flashing Main until an effect selects it.
            val restoredThreadHex =
                savedState.get<String>(SAVED_THREAD)
                    ?.takeIf { savedState.get<String>(SAVED_CONVERSATION) == destinationHash }
            val restoredRoot = restoredThreadHex?.let { savedState.get<String>(SAVED_ROOT) }
            val entryThreadHex = restoredThreadHex ?: entryThreadId
            // Threads off is one flat list, so the stored selection may not name a
            // thread either: display, draft, and send all read Main, and a thread
            // left here would have the composer target a list the screen never
            // shows - nothing clears it, since the flag's stored false has already
            // been emitted and the observer above reacts only to an emission. Not
            // loaded yet still names the target (a cold open keeps the thread the
            // route asked for) and that observer drops it if it turns out off.
            _selectedThread.value =
                if (threadsSettingsLoaded.value && !threadsSettingStored) null else entryThreadHex
            _pendingThreadRoot.value = restoredRoot
            _threadView.value = null
            rememberTarget()

            // Enable fast polling (1s) for active conversation
            rnsLxmf.setConversationActive(true)

            // Request path for this conversation peer if we don't have one
            viewModelScope.launch(Dispatchers.IO) {
                identityResolutionManager.requestPathForContact(destinationHash)
            }

            // Restore draft for this conversation
            draftRestoreJob = viewModelScope.launch {
                try {
                    // Gate the restore target exactly like the list gates the
                    // display: with the flag off the list is Main, so the draft
                    // must be Main's too (or the composer would show the hidden
                    // thread's text under a Main list). Read the setting itself,
                    // not the stateIn copy: the entry thread is named before that
                    // copy has answered, and a cold false would restore Main's
                    // draft under the thread the route opened.
                    val threadsOn = settingsRepository.threadsEnabledFlow.first()
                    val draft =
                        conversationRepository.getDraft(
                            destinationHash,
                            entryThreadHex.takeIf { threadsOn }?.hexToBytesOrNull(),
                        )
                    _draftText.value = draft
                    lastDraftText = draft.orEmpty()
                    Log.d(TAG, "Restored draft for $destinationHash: ${draft?.take(30) ?: "none"}")
                } catch (e: Exception) {
                    Log.e(TAG, "Error restoring draft", e)
                }
            }

            // Intentionally NOT opening a conversation link here.
            //
            // Reticulum metadata-protection rule: a private user action
            // (opening a chat) MUST NOT generate network traffic. Link
            // establishment is gated on intent-to-transmit — codec dialog
            // open (probeLinkSpeed in getRecommendedCodecProfile), image
            // attachment (processImageWithCompression /
            // processSharedImages), and file attachment (addFileAttachment).
            //
            // The TopAppBar dot still reflects real link state because
            // ConversationLinkManager observes peer-initiated incoming
            // links + announce activity passively; we just don't poke the
            // network ourselves on chat-open.

            Log.d(TAG, "Switched to conversation $destinationHash ($peerName)")
        }

        /**
         * Called when the user types in the message input field.
         * Debounces saves at 500ms to avoid excessive database writes.
         * Re-checks the active conversation after the delay to prevent saving to the wrong chat.
         */
        fun onDraftTextChanged(text: String) {
            val peerHash = _currentConversation.value ?: return
            val threadIdHex = activeThreadHex.value
            lastDraftText = text
            draftSaveJob?.cancel()
            draftSaveJob =
                viewModelScope.launch {
                    kotlinx.coroutines.delay(DRAFT_SAVE_DEBOUNCE_MS)
                    // Re-check: only save if still in the same conversation AND
                    // chip (per-thread drafts, spec §6.7).
                    if (_currentConversation.value == peerHash && _selectedThread.value == threadIdHex) {
                        try {
                            conversationRepository.saveDraft(peerHash, text, threadIdHex.hexToBytesOrNull())
                        } catch (e: Exception) {
                            Log.e(TAG, "Error saving draft", e)
                        }
                    }
                }
        }

        /**
         * Save draft immediately without debounce.
         * Used when navigating away from a conversation (or switching chips).
         */
        private suspend fun saveDraftNow(
            peerHash: String,
            text: String,
            threadId: ByteArray? = null,
        ) {
            try {
                conversationRepository.saveDraft(peerHash, text, threadId)
            } catch (e: Exception) {
                Log.e(TAG, "Error saving draft immediately", e)
            }
        }

        /** Re-asserts user-visible conversation state on initial display and foreground return. */
        fun onConversationVisible(destinationHash: String) {
            activeConversationManager.setActive(destinationHash, activeThreadHex.value)
            notificationHelper.cancelNotificationForConversation(destinationHash)
            markAsRead(destinationHash)
        }

        fun markAsRead(destinationHash: String) {
            viewModelScope.launch {
                try {
                    if (threadsEnabled.value) {
                        // Mark the DISPLAYED target: while a thread is open,
                        // replies arriving there must clear their unread flag;
                        // marking Main instead leaves the thread unread while
                        // silently reading messages the user never saw.
                        val threadHex = _selectedThread.value
                        if (threadHex != null) {
                            conversationRepository.markThreadAsRead(destinationHash, threadHex.hexToBytes())
                        } else {
                            conversationRepository.markMainAsRead(destinationHash)
                        }
                    } else {
                        conversationRepository.markConversationAsRead(destinationHash)
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Error marking conversation as read", e)
                }
            }
        }

        @Suppress("LongMethod", "ComplexCondition", "CyclomaticComplexMethod")
        fun sendMessage(
            destinationHash: String,
            content: String,
        ) {
            if (!sendInProgress.compareAndSet(false, true)) return
            _isSending.value = true
            viewModelScope.launch {
                try {
                    val imageData = _selectedImageData.value
                    val imageFormat = _selectedImageFormat.value
                    val fileAttachments = _selectedFileAttachments.value
                    val voiceState = voiceMessageRecorder.state.value
                    val voiceRecording = voiceState.selectedRecording
                    val voiceMode = voiceState.selectedFormat?.wireMode
                    // Threads P2: capture the send target NOW, before the first
                    // suspension point (the voice-file read below). A chip tap
                    // during that IO must not re-route this send to the newly
                    // selected thread. The composer sends to the selected thread
                    // (null = Main). The first message of a case-2 thread carries
                    // the thread root as `0x30` structurally (threads-spec §4.2),
                    // taking precedence over any pending reply chip.
                    val threadIdBytes = activeThreadHex.value.hexToBytesOrNull()
                    val pendingThreadRoot = _pendingThreadRoot.value.takeIf { threadIdBytes != null }
                    val replyToId = pendingThreadRoot ?: _pendingReplyTo.value?.messageId
                    val voiceBytes =
                        voiceRecording?.let {
                            withContext(Dispatchers.IO) { it.file.readBytes() }
                        }

                    // Reject pathologically large attachments before sending.
                    // Attachment bytes now cross to :reticulum out-of-band (a
                    // ParcelFileDescriptor, so no Binder ~1 MB limit), but they
                    // still live fully in memory in both processes plus
                    // Reticulum's Resource buffers — an unbounded file OOMs
                    // instead of sending. Surface a friendly message rather than
                    // a buried failure.
                    val totalAttachmentBytes =
                        (imageData?.size?.toLong() ?: 0L) +
                            fileAttachments.sumOf { it.sizeBytes.toLong() } +
                            (voiceBytes?.size?.toLong() ?: 0L)
                    if (totalAttachmentBytes > MAX_ATTACHMENT_TOTAL_BYTES) {
                        Log.w(
                            TAG,
                            "Attachment payload too large to send: $totalAttachmentBytes bytes " +
                                "(max $MAX_ATTACHMENT_TOTAL_BYTES)",
                        )
                        _fileAttachmentError.emit(
                            UiMessage.Text(
                                R.string.attachment_too_large_to_send,
                                listOf(
                                    formatBytesHelper(totalAttachmentBytes),
                                    formatBytesHelper(MAX_ATTACHMENT_TOTAL_BYTES),
                                ),
                            ),
                        )
                        return@launch
                    }

                    val sanitized = validateAndSanitizeContent(content, imageData, fileAttachments, voiceBytes) ?: return@launch

                    executeLxmfSend(
                        destinationHash = destinationHash,
                        content = sanitized,
                        submittedText = content,
                        imageData = imageData,
                        imageFormat = imageFormat,
                        fileAttachments = fileAttachments,
                        replyToId = replyToId,
                        voiceBytes = voiceBytes,
                        voiceMode = voiceMode,
                        voiceRecording = voiceRecording,
                        threadId = threadIdBytes,
                        threadRootSend = pendingThreadRoot != null,
                        threadRootHex = pendingThreadRoot,
                    )
                } catch (e: Exception) {
                    Log.e(TAG, "Error sending message", e)
                } finally {
                    _isSending.value = false
                    sendInProgress.set(false)
                }
            }
        }

        /**
         * The send + bookkeeping core for composer sends and fresh voice-message copies.
         * Every payload element is passed explicitly; only composer sends clear drafts
         * and selected attachments on completion.
         */
        @Suppress("LongMethod", "LongParameterList")
        private suspend fun executeLxmfSend(
            destinationHash: String,
            content: String,
            submittedText: String,
            imageData: ByteArray?,
            imageFormat: String?,
            fileAttachments: List<FileAttachment>,
            replyToId: String?,
            voiceBytes: ByteArray?,
            voiceMode: Int?,
            voiceRecording: tech.torlando.lxst.recording.RecordedAudio?,
            threadId: ByteArray? = null,
            threadRootSend: Boolean = false,
            threadRootHex: String? = null,
            clearComposer: Boolean = true,
        ): Boolean {
            val sanitized = validateAndSanitizeContent(content, imageData, fileAttachments, voiceBytes)
            val destHashBytes = validateDestinationHash(destinationHash)
            if (sanitized == null || destHashBytes == null) return false
            val identity =
                loadIdentityIfNeeded() ?: run {
                    Log.e(TAG, "Failed to load source identity")
                    return false
                }

            val tryPropOnFail = settingsRepository.getTryPropagationOnFail()
            val defaultMethod = settingsRepository.getDefaultDeliveryMethod()
            val deliveryMethod =
                determineDeliveryMethod(
                    sanitized = sanitized,
                    imageData = imageData,
                    fileAttachments = fileAttachments,
                    voiceBytes = voiceBytes,
                    defaultMethod = defaultMethod,
                )
            val deliveryMethodString = deliveryMethod.toStorageString()

            // Convert file attachments to protocol format: List<Pair<String, ByteArray>>
            val fileAttachmentPairs = fileAttachments.map { it.filename to it.data }

            Log.d(
                TAG,
                "Sending LXMF message to $destinationHash " +
                    "(${sanitized.length} chars, hasImage=${imageData != null}, " +
                    "files=${fileAttachments.size}, method=$deliveryMethod, tryPropOnFail=$tryPropOnFail)...",
            )

            // Get user's icon appearance for Sideband/MeshChat interoperability
            val iconAppearance =
                identityRepository.getActiveIdentitySync()?.let { activeId ->
                    val name = activeId.iconName
                    val fg = activeId.iconForegroundColor
                    val bg = activeId.iconBackgroundColor
                    if (name != null && fg != null && bg != null) {
                        network.columba.app.rns.api.model.IconAppearance(
                            iconName = name,
                            foregroundColor = fg,
                            backgroundColor = bg,
                        )
                    } else {
                        null
                    }
                }

            val result =
                rnsLxmf.sendLxmfMessageWithMethod(
                    destinationHash = destHashBytes,
                    content = sanitized,
                    sourceIdentity = identity,
                    deliveryMethod = deliveryMethod,
                    tryPropagationOnFail = tryPropOnFail,
                    imageData = imageData,
                    imageFormat = imageFormat,
                    fileAttachments = fileAttachmentPairs.ifEmpty { null },
                    extraFields =
                        voiceBytes?.let {
                            mapOf(
                                network.columba.app.rns.api.util.LxmfFields.FIELD_AUDIO to
                                    listOf(checkNotNull(voiceMode), it),
                            )
                        },
                    replyToMessageId = replyToId,
                    threadId = threadId,
                    // MeshChatX-interop reply format ships the quoted
                    // content inline (fields[0x31]); thread sends excerpt it.
                    replyQuotedContent = wireReplyQuote(replyToId, threadId),
                    iconAppearance = iconAppearance,
                )

            return result.fold(
                onSuccess = { receipt ->
                    // Track any send that has a propagation phase that can fail, awaiting its
                    // terminal delivery status so a `FAILED` (relay never stored the deferred
                    // message) can mark the relay unreachable and re-drive this exact payload on
                    // the next relay. Two cases register:
                    //   1. deliveryMethod == PROPAGATED — the send went to the relay directly.
                    //   2. tryPropOnFail && a relay is configured — a direct/opportunistic send
                    //      that will *fall back* to the relay via the Python sideband when direct
                    //      fails (emits RETRYING_PROPAGATED then FAILED). The sideband is the
                    //      only relay-touching phase, so it is what fails over.
                    // A direct send with tryPropOnFail=false never touches a relay, so it is
                    // not tracked.
                    val hasRelay = propagationNodeManager.currentRelay.value != null
                    val willUseRelay =
                        deliveryMethod == DeliveryMethod.PROPAGATED ||
                            (tryPropOnFail && hasRelay)
                    // The retry re-drives the send against the next relay by *re-key re-send*:
                    // it reconstructs the message from the persisted row, re-sends it as
                    // PROPAGATED through the (newly-failed-over) relay, and — on success —
                    // re-keys the row to the new hash (delete old, insert one under the new
                    // hash). One bubble, never a second row. A re-send (not a same-hash
                    // re-submit) is what keeps the bubble single: the row's id IS the hash and
                    // the bubble is keyed by it, so re-keying in place is invisible to the UI.
                    //
                    // The record re-registers under the *new* hash after a successful re-drive
                    // (the row id changes), so the re-drive's own FAILED terminal re-arms the
                    // next failover and its relayed flag carries across the hop. Cycles through
                    // the relays until delivered or the list is exhausted.
                    val propagatedHashHex = receipt.messageHash.joinToString("") { "%02x".format(it) }
                    if (willUseRelay) {
                        inFlightPropagationSends[propagatedHashHex] =
                            registerPropagationSendRecord(propagatedHashHex, deliveryMethod == DeliveryMethod.PROPAGATED)
                    }
                    val persisted =
                        handleSendSuccess(
                            receipt,
                            sanitized,
                            destinationHash,
                            imageData,
                            imageFormat,
                            fileAttachments,
                            deliveryMethodString,
                            replyToId,
                            voiceRecording,
                            voiceBytes,
                            voiceMode,
                            threadId = threadId,
                            clearComposer = clearComposer,
                        )
                    finalizeComposerSend(
                        clearComposer = clearComposer,
                        persisted = persisted,
                        destinationHash = destinationHash,
                        submittedText = submittedText,
                        replyToId = replyToId,
                        threadId = threadId,
                        threadRootSend = threadRootSend,
                        threadRootHex = threadRootHex,
                    )
                    persisted
                },
                onFailure = { error ->
                    val persisted =
                        handleSendFailure(
                            error = error,
                            sanitized = sanitized,
                            destinationHash = destinationHash,
                            deliveryMethodString = deliveryMethodString,
                            imageData = imageData,
                            imageFormat = imageFormat,
                            fileAttachments = fileAttachments,
                            replyToMessageId = replyToId,
                            voiceBytes = voiceBytes,
                            voiceMode = voiceMode,
                            voiceRecording = voiceRecording,
                            threadId = threadId,
                            clearComposer = clearComposer,
                        )
                    // Failed sends keep a carried thread root pending: the composer
                    // draft survives (when persisted), so a retry from the composer
                    // still needs it.
                    finalizeComposerSend(
                        clearComposer = clearComposer,
                        persisted = persisted,
                        destinationHash = destinationHash,
                        submittedText = submittedText,
                        replyToId = replyToId,
                        threadId = threadId,
                        threadRootSend = false,
                        threadRootHex = null,
                    )
                    false
                },
            )
        }

        /**
         * Finish a composer send: clear the submitted draft (and a carried thread
         * root) and emit the completion result. Voice re-sends pass
         * [clearComposer] = false and keep all composer state untouched.
         */
        private suspend fun finalizeComposerSend(
            clearComposer: Boolean,
            persisted: Boolean,
            destinationHash: String,
            submittedText: String,
            replyToId: String?,
            threadId: ByteArray?,
            threadRootSend: Boolean,
            threadRootHex: String?,
        ) {
            if (!clearComposer) return
            if (persisted) {
                clearSubmittedDraft(destinationHash, submittedText, replyToId, threadId)
                if (threadRootSend) {
                    // Clear only the root this send carried: a concurrent
                    // "Thread from here" (or a thread switch) owns the
                    // pending root now, and wiping it would strip the root
                    // off that thread's first message.
                    if (ownsPendingRoot(threadId, threadRootHex)) {
                        _pendingThreadRoot.value = null
                        rememberTarget()
                    }
                }
            }
            composerSendResults.send(
                ComposerSendResult(destinationHash, submittedText, persisted, threadId?.toHex()),
            )
        }

        @Suppress("LongParameterList") // Refactoring to data class would add unnecessary complexity
        private suspend fun handleSendSuccess(
            receipt: network.columba.app.rns.api.model.MessageReceipt,
            sanitized: String,
            destinationHash: String,
            imageData: ByteArray?,
            imageFormat: String?,
            fileAttachments: List<FileAttachment>,
            deliveryMethodString: String,
            replyToMessageId: String? = null,
            voiceRecording: tech.torlando.lxst.recording.RecordedAudio? = null,
            voiceBytes: ByteArray? = null,
            voiceMode: Int? = null,
            threadId: ByteArray? = null,
            clearComposer: Boolean = true,
        ): Boolean {
            Log.d(TAG, "Message sent successfully${if (replyToMessageId != null) " (reply to ${replyToMessageId.take(16)})" else ""}")
            var attachmentFieldsPersisted = true
            val fieldsJson =
                try {
                    val buildFields: suspend () -> String? = {
                        buildFieldsJson(
                            imageData = imageData,
                            imageFormat = imageFormat,
                            fileAttachments = fileAttachments,
                            voiceBytes = voiceBytes,
                            voiceMode = voiceMode,
                            replyToMessageId = replyToMessageId,
                            cacheDir = applicationContext.cacheDir,
                            ioDispatcher = attachmentIoDispatcher,
                        )
                    }
                    buildFields()
                } catch (e: java.io.IOException) {
                    attachmentFieldsPersisted = imageData == null && fileAttachments.isEmpty() && voiceBytes == null
                    Log.e(TAG, "Failed to build fieldsJson (attachment I/O error), saving message without attachments", e)
                    // Keep the delivered text in conversation history, but report incomplete local
                    // persistence so the composer retains the original attachment for recovery.
                    buildFieldsJson(null, null, emptyList(), null, null, replyToMessageId, ioDispatcher = attachmentIoDispatcher)
                }
            val actualDestHash = resolveActualDestHash(receipt, destinationHash)
            Log.d(TAG, "Original dest hash: $destinationHash, Actual LXMF dest hash: $actualDestHash")

            // Query outbound interface immediately after send (best-effort).
            // For PROPAGATED sends the recipient hash has no direct next-hop
            // — the message physically went over whatever interface reaches
            // the propagation node. Query that hash instead so the detail
            // screen shows a meaningful "Sent Via" for propagation messages
            // too. Falls back to the recipient hash for direct/opportunistic.
            val lookupHashForInterface =
                if (deliveryMethodString == "propagated") {
                    val propHash = runCatching { rnsLxmf.getOutboundPropagationNode().getOrNull() }
                        .getOrNull()
                    Log.i(TAG, "sendSuccess: propagated path, outboundPropagationNode=$propHash")
                    propHash
                        ?.chunked(2)
                        ?.map { it.toInt(16).toByte() }
                        ?.toByteArray()
                        ?: receipt.destinationHash
                } else {
                    receipt.destinationHash
                }
            val sentInterface =
                try {
                    val r = rnsCore.getNextHopInterfaceName(lookupHashForInterface)
                    Log.i(
                        TAG,
                        "sendSuccess: getNextHopInterfaceName(${lookupHashForInterface.joinToString("") { "%02x".format(it) }.take(16)}) = $r (method=$deliveryMethodString)",
                    )
                    r
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to query sent interface: ${e.message}")
                    null
                }

            val message =
                DataMessage(
                    id = receipt.messageHash.joinToString("") { "%02x".format(it) },
                    destinationHash = actualDestHash,
                    content = sanitized,
                    timestamp = receipt.timestamp,
                    isFromMe = true,
                    status = "pending",
                    fieldsJson = fieldsJson,
                    deliveryMethod = deliveryMethodString,
                    replyToMessageId = replyToMessageId,
                    receivedAt = receipt.timestamp, // For sent messages, receivedAt = our timestamp
                    sentInterface = sentInterface,
                    threadId = threadId,
                )
            val persisted = saveMessageToDatabase(actualDestHash, currentPeerName, message)
            val composerCanClear = persisted && attachmentFieldsPersisted
            if (composerCanClear && clearComposer) {
                clearSubmittedAttachments(imageData, fileAttachments, voiceRecording)
            }
            return composerCanClear
        }

        @Suppress("LongParameterList")
        private suspend fun handleSendFailure(
            error: Throwable,
            sanitized: String,
            destinationHash: String,
            deliveryMethodString: String,
            imageData: ByteArray?,
            imageFormat: String?,
            fileAttachments: List<FileAttachment>,
            replyToMessageId: String?,
            voiceBytes: ByteArray?,
            voiceMode: Int? = null,
            voiceRecording: tech.torlando.lxst.recording.RecordedAudio? = null,
            threadId: ByteArray? = null,
            clearComposer: Boolean = true,
        ): Boolean {
            Log.e(TAG, "Failed to send message: ${error.message}", error)
            val now = System.currentTimeMillis()
            val fieldsJson =
                runCatching {
                    val buildFields: suspend () -> String? = {
                        buildFieldsJson(
                            imageData = imageData,
                            imageFormat = imageFormat,
                            fileAttachments = fileAttachments,
                            voiceBytes = voiceBytes,
                            voiceMode = voiceMode,
                            replyToMessageId = replyToMessageId,
                            cacheDir = applicationContext.cacheDir,
                            ioDispatcher = attachmentIoDispatcher,
                        )
                    }
                    buildFields()
                }.getOrNull()
            val requiresFields =
                imageData != null ||
                    fileAttachments.isNotEmpty() ||
                    voiceBytes != null ||
                    replyToMessageId != null
            if (requiresFields && fieldsJson == null) {
                Log.e(TAG, "Failed to serialize required fields for retry; retaining composer")
                return false
            }
            val message =
                DataMessage(
                    id = UUID.randomUUID().toString(),
                    destinationHash = destinationHash,
                    content = sanitized,
                    timestamp = now,
                    isFromMe = true,
                    status = "failed",
                    fieldsJson = fieldsJson,
                    deliveryMethod = deliveryMethodString,
                    errorMessage = friendlyOutboundError(error.message),
                    receivedAt = now,
                    threadId = threadId,
                    // Persist the reply target too: a failed first message of a
                    // case-2 thread must re-drive WITH its 0x30 root (reDrive
                    // reads this field; the fieldsJson copy alone is not read
                    // back on retry), or the thread loses its pinned root and
                    // Main its replies hook.
                    replyToMessageId = replyToMessageId,
                )
            val persisted = saveMessageToDatabase(destinationHash, currentPeerName, message)
            val hasRetryableVoicePayload =
                voiceBytes == null || parseAudioAttachment(fieldsJson) != null
            val hasRetryableAttachmentPayload =
                (imageData == null && fileAttachments.isEmpty() && voiceBytes == null) || fieldsJson != null
            val composerCanClear = persisted && hasRetryableVoicePayload && hasRetryableAttachmentPayload
            if (composerCanClear && clearComposer) {
                clearSubmittedAttachments(imageData, fileAttachments, voiceRecording)
            }
            return composerCanClear
        }

        /**
         * True while the send's target is still the displayed thread and the
         * pending root is still the one that send carried. Only then may its
         * completion clear the root - otherwise a newer "Thread from here" or a
         * thread switch owns it.
         */
        private suspend fun ownsPendingRoot(
            threadId: ByteArray?,
            threadRootHex: String?,
        ): Boolean =
            threadSwitchMutex.withLock {
                _selectedThread.value == threadId?.toHex() &&
                    _pendingThreadRoot.value == threadRootHex
            }

        private suspend fun clearSubmittedDraft(
            destinationHash: String,
            submittedText: String,
            replyToMessageId: String?,
            threadId: ByteArray? = null,
        ) {
            threadSwitchMutex.withLock {
                // Read the target inside the lock: a switch waiting on this
                // mutex may restore another thread's draft first, and a stale
                // comparison here would then clear that thread's draft.
                val onSubmittedTarget =
                    _currentConversation.value == destinationHash &&
                        _selectedThread.value == threadId?.toHex() &&
                        lastDraftText == submittedText
                if (onSubmittedTarget) {
                    draftSaveJob?.cancel()
                    lastDraftText = ""
                    conversationRepository.clearDraft(destinationHash, threadId)
                    _draftText.value = null
                } else if (
                    threadId != null &&
                    conversationRepository.getDraft(destinationHash, threadId) == submittedText
                ) {
                    // The user left the submitted target while the send was in
                    // flight; the switch flushed the composer to that target's
                    // draft row. Drop the row only when it still holds exactly
                    // the submitted text — never touch the newly displayed
                    // target's draft or text typed after the send button.
                    conversationRepository.clearDraft(destinationHash, threadId)
                }
            }
            if (_pendingReplyTo.value?.messageId == replyToMessageId) clearReplyTo()
        }

        /**
         * Inline quoted content (0x31) for a send: the quoted message's
         * local content so recipients without the original still render the
         * preview (MeshChatX interop). Thread sends carry the spec's bounded
         * 120-char excerpt, never the full root.
         */
        private suspend fun wireReplyQuote(
            replyToId: String?,
            threadId: ByteArray?,
        ): String? =
            replyToId?.let { id ->
                runCatching {
                    conversationRepository.getMessageById(id)?.content?.takeIf { it.isNotEmpty() }
                }.getOrNull()?.let {
                    if (threadId != null) ThreadPolicy.quoteExcerpt(it) else it
                }
            }

        private suspend fun clearSubmittedAttachments(
            imageData: ByteArray?,
            fileAttachments: List<FileAttachment>,
            voiceRecording: tech.torlando.lxst.recording.RecordedAudio?,
        ) {
            if (imageData != null && _selectedImageData.value === imageData) clearSelectedImage()
            if (_selectedFileAttachments.value === fileAttachments) clearFileAttachments()
            voiceRecording?.let { recording ->
                withContext(attachmentIoDispatcher) { voiceMessageRecorder.removeSelected(recording) }
            }
        }

        fun selectImage(
            imageData: ByteArray,
            imageFormat: String,
            isAnimated: Boolean = false,
        ) {
            Log.d(
                TAG,
                "Selected image: ${imageData.size} bytes, format=$imageFormat, animated=$isAnimated",
            )
            _selectedImageData.value = imageData
            _selectedImageFormat.value = imageFormat
            _selectedImageIsAnimated.value = isAnimated
        }

        fun clearSelectedImage() {
            Log.d(TAG, "Clearing selected image")
            _selectedImageData.value = null
            _selectedImageFormat.value = null
            _selectedImageIsAnimated.value = false
        }

        fun setProcessingImage(processing: Boolean) {
            _isProcessingImage.value = processing
        }

        /**
         * Add a file attachment from its data.
         *
         * File attachments have no size limit - they are sent uncompressed.
         * Large files may be slow or unreliable over mesh networks.
         *
         * @param attachment The file attachment to add
         */
        fun addFileAttachment(attachment: FileAttachment) {
            viewModelScope.launch {
                val currentFiles = _selectedFileAttachments.value
                _selectedFileAttachments.value = currentFiles + attachment
                Log.d(TAG, "Added file attachment: ${attachment.filename} (${attachment.sizeBytes} bytes)")

                // Intent-to-transmit: the user has selected a file to send, so a
                // link will be needed momentarily. Triggering establishment here
                // is the earliest point where the network broadcast is justified
                // by an explicit user action (and matches the image-attach
                // pattern in processImageWithCompression).
                _currentConversation.value?.let { destHash ->
                    conversationLinkManager.openConversationLink(destHash)
                }
            }
        }

        /**
         * Remove a file attachment by index.
         *
         * @param index The index of the file to remove
         */
        fun removeFileAttachment(index: Int) {
            val currentFiles = _selectedFileAttachments.value
            if (index in currentFiles.indices) {
                val removed = currentFiles[index]
                _selectedFileAttachments.value = currentFiles.toMutableList().apply { removeAt(index) }
                Log.d(TAG, "Removed file attachment: ${removed.filename}")
            }
        }

        /**
         * Clear all selected file attachments.
         */
        fun clearFileAttachments() {
            Log.d(TAG, "Clearing all file attachments")
            _selectedFileAttachments.value = emptyList()
        }

        @Suppress("TooGenericExceptionCaught") // Release the microphone lease before rethrowing any start failure.
        fun startVoiceRecording(
            format: VoiceMessageFormat = VoiceMessageFormat.DEFAULT,
            maxDurationMillis: Long = VoiceMessageRecorder.MAX_DURATION_MILLIS,
        ): File {
            return synchronized(voiceRecorderOperationLock) {
                check(!callUsesMicrophone(rnsTelephony.callState.value)) {
                    "Voice recording is unavailable during a call"
                }
                check(voiceRecordingLease == null) { "Voice recording is already active" }
                voiceRecordingLease =
                    microphoneArbiter.tryAcquire(MicrophoneAdmissionArbiter.Owner.VOICE_RECORDING)
                        ?: error("Microphone is already in use")
                try {
                    val output =
                        voiceMessageRecorder.start(
                            maxDurationMillis = maxDurationMillis,
                            format = format,
                        )
                    if (callUsesMicrophone(rnsTelephony.callState.value)) {
                        voiceMessageRecorder.cancel()
                        error("Voice recording is unavailable during a call")
                    }
                    output
                } catch (error: Throwable) {
                    releaseVoiceRecordingLeaseLocked()
                    throw error
                }
            }
        }
        fun stopVoiceRecording() =
            synchronized(voiceRecorderOperationLock) {
                try {
                    voiceMessageRecorder.stop()
                } finally {
                    releaseVoiceRecordingLeaseLocked()
                }
            }
        fun requestStartVoiceRecording(
            format: VoiceMessageFormat = VoiceMessageFormat.DEFAULT,
            maxDurationMillis: Long = VoiceMessageRecorder.MAX_DURATION_MILLIS,
        ) {
            voiceRecordingStartJob?.cancel()
            voiceRecordingStartJob =
                viewModelScope.launch(Dispatchers.IO) {
                    try {
                        startVoiceRecording(format, maxDurationMillis)
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        Log.e(TAG, "Unable to start voice recording", error)
                    } catch (error: LinkageError) {
                        Log.e(TAG, "Unable to initialize voice recording codec", error)
                    }
                }
        }
        fun requestStopVoiceRecording() {
            viewModelScope.launch(Dispatchers.IO) {
                runCatching { stopVoiceRecording() }
                    .onFailure { Log.e(TAG, "Unable to finalize voice recording", it) }
            }
        }
        fun cancelVoiceRecording() =
            synchronized(voiceRecorderOperationLock) {
                try {
                    voiceMessageRecorder.cancel()
                } finally {
                    releaseVoiceRecordingLeaseLocked()
                }
            }
        fun requestCancelVoiceRecording() {
            voiceRecordingStartJob?.cancel()
            viewModelScope.launch(Dispatchers.IO) {
                runCatching { cancelVoiceRecording() }
                    .onFailure { Log.e(TAG, "Unable to cancel voice recording", it) }
            }
        }
        fun cancelActiveVoiceRecording() {
            synchronized(voiceRecorderOperationLock) {
                val state = voiceMessageRecorder.state.value
                if (
                    state.activeRecordingFile != null ||
                    state.recorderState is tech.torlando.lxst.recording.RecorderState.Recording
                ) {
                    try {
                        voiceMessageRecorder.cancel()
                    } finally {
                        releaseVoiceRecordingLeaseLocked()
                    }
                }
            }
        }
        fun requestCancelActiveVoiceRecording() {
            voiceRecordingStartJob?.cancel()
            viewModelScope.launch(Dispatchers.IO) {
                runCatching { cancelActiveVoiceRecording() }
                    .onFailure { Log.e(TAG, "Unable to cancel active voice recording", it) }
            }
        }

        private fun releaseVoiceRecordingLeaseLocked() {
            voiceRecordingLease?.let(microphoneArbiter::release)
            voiceRecordingLease = null
        }
        fun requestRemoveVoiceRecording() {
            val expectedRecording = voiceMessageRecorder.state.value.selectedRecording ?: return
            viewModelScope.launch(attachmentIoDispatcher) {
                voiceMessageRecorder.removeSelected(expectedRecording)
            }
        }

        /**
         * Set the file processing state.
         */
        fun setProcessingFile(processing: Boolean) {
            _isProcessingFile.value = processing
        }

        /**
         * Save a received file attachment to the user's chosen location.
         *
         * @param context Android context for content resolver
         * @param messageId The message ID containing the file attachment
         * @param fileIndex The index of the file attachment in the message's field 5
         * @param destinationUri The Uri where the user wants to save the file
         * @return true if save was successful, false otherwise
         */
        suspend fun saveReceivedFileAttachment(
            context: Context,
            messageId: String,
            fileIndex: Int,
            destinationUri: Uri,
        ): Boolean {
            return try {
                // Get the message from the database
                val messageEntity = conversationRepository.getMessageById(messageId)
                if (messageEntity == null) {
                    Log.e(TAG, "Message not found: $messageId")
                    return false
                }

                // Load the file data from the message's fieldsJson
                val fileData = loadFileAttachmentData(messageEntity.fieldsJson, fileIndex)
                if (fileData == null) {
                    Log.e(TAG, "Could not load file attachment data for message $messageId index $fileIndex")
                    return false
                }

                // Write to the destination Uri
                context.contentResolver.openOutputStream(destinationUri)?.use { outputStream ->
                    outputStream.write(fileData)
                    Log.d(TAG, "Saved file attachment (${fileData.size} bytes) to $destinationUri")
                    true
                } ?: run {
                    Log.e(TAG, "Could not open output stream for $destinationUri")
                    false
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to save file attachment", e)
                false
            }
        }

        /**
         * Get a FileProvider URI for a received file attachment.
         *
         * Creates a temporary file in the attachments directory and returns a content URI
         * that can be shared with external apps via Intent.ACTION_VIEW.
         *
         * @param context Android context for file operations
         * @param messageId The message ID containing the file attachment
         * @param fileIndex The index of the file attachment in the message's field 5
         * @return Pair of (Uri, mimeType) or null if the file cannot be accessed
         */
        suspend fun getFileAttachmentUri(
            context: Context,
            messageId: String,
            fileIndex: Int,
        ): Pair<Uri, String>? {
            return withContext(Dispatchers.IO) {
                try {
                    // Get the message from the database
                    val messageEntity = conversationRepository.getMessageById(messageId)
                    if (messageEntity == null) {
                        Log.e(TAG, "Message not found: $messageId")
                        return@withContext null
                    }

                    // Get file metadata (filename, MIME type)
                    val metadata = loadFileAttachmentMetadata(messageEntity.fieldsJson, fileIndex)
                    if (metadata == null) {
                        Log.e(TAG, "Could not load file metadata for message $messageId index $fileIndex")
                        return@withContext null
                    }

                    // Load the file data
                    val fileData = loadFileAttachmentData(messageEntity.fieldsJson, fileIndex)
                    if (fileData == null) {
                        Log.e(TAG, "Could not load file data for message $messageId index $fileIndex")
                        return@withContext null
                    }

                    // Create attachments cache directory if needed (auto-cleaned by Android)
                    val attachmentsDir = File(context.cacheDir, "attachments")
                    if (!attachmentsDir.exists()) {
                        attachmentsDir.mkdirs()
                    }

                    // Sanitize filename to prevent path traversal attacks
                    val safeFilename = sanitizeFilename(metadata.filename)
                    val tempFile = File(attachmentsDir, safeFilename)
                    tempFile.writeBytes(fileData)
                    Log.d(TAG, "Created cache file for sharing: ${tempFile.absolutePath}")

                    // Get FileProvider URI
                    val uri =
                        FileProvider.getUriForFile(
                            context,
                            "${context.packageName}.fileprovider",
                            tempFile,
                        )

                    Pair(uri, metadata.mimeType)
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to get file attachment URI", e)
                    null
                }
            }
        }

        /**
         * Save an image attachment to a user-selected destination.
         *
         * @param context Android context for content resolver
         * @param messageId The message ID containing the image attachment
         * @param destinationUri The Uri where the user wants to save the image
         * @return true if save was successful, false otherwise
         */
        suspend fun saveImage(
            context: Context,
            messageId: String,
            destinationUri: Uri,
        ): Boolean {
            return try {
                // Get the message from the database
                val messageEntity = conversationRepository.getMessageById(messageId)
                if (messageEntity == null) {
                    Log.e(TAG, "Message not found: $messageId")
                    return false
                }

                // Load the image data from the message's fieldsJson
                val imageData = loadImageData(messageEntity.fieldsJson)
                if (imageData == null) {
                    Log.e(TAG, "Could not load image data for message $messageId")
                    return false
                }

                // Write to the destination Uri
                context.contentResolver.openOutputStream(destinationUri)?.use { outputStream ->
                    outputStream.write(imageData)
                    Log.d(TAG, "Saved image (${imageData.size} bytes) to $destinationUri")
                    true
                } ?: run {
                    Log.e(TAG, "Could not open output stream for $destinationUri")
                    false
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to save image", e)
                false
            }
        }

        suspend fun saveVoice(
            context: Context,
            messageId: String,
            destinationUri: Uri,
        ): Boolean =
            withContext(attachmentIoDispatcher) {
                try {
                    val message = conversationRepository.getMessageById(messageId)
                    if (message == null) {
                        Log.e(TAG, "Message not found: $messageId")
                        return@withContext false
                    }
                    val audio = parseAudioAttachment(message.fieldsJson)
                    if (audio == null || audio.mode == AudioAttachmentMode.UNSUPPORTED) {
                        Log.e(TAG, "Missing or unsupported voice attachment for message $messageId")
                        return@withContext false
                    }
                    val bytes = audioAttachmentLoader.loadBytes(audio)
                    if (bytes == null || bytes.isEmpty()) {
                        Log.e(TAG, "Could not load voice data for message $messageId")
                        return@withContext false
                    }
                    // Decode before opening the document so malformed audio cannot truncate it.
                    val decoded =
                        if (audio.mode == AudioAttachmentMode.AM_OPUS_OGG) {
                            null
                        } else {
                            val bitrate = audio.mode.codec2Bitrate()
                            if (bitrate == null) {
                                Log.e(TAG, "Unsupported voice mode for message $messageId")
                                return@withContext false
                            }
                            voiceExportCodec.decode(bytes, bitrate)
                        }
                    val output = context.contentResolver.openOutputStream(destinationUri)
                    if (output == null) {
                        Log.e(TAG, "Could not open voice output stream for $destinationUri")
                        return@withContext false
                    }
                    output.buffered().use { stream ->
                        if (decoded == null) {
                            stream.write(bytes)
                        } else {
                            voiceExportCodec.writeWave(decoded, stream)
                        }
                    }
                    Log.d(TAG, "Saved voice attachment for message $messageId to $destinationUri")
                    true
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to save voice attachment for message $messageId", e)
                    false
                } catch (e: LinkageError) {
                    Log.e(TAG, "Voice decoder is unavailable for message $messageId", e)
                    false
                }
            }

        /**
         * True when the stored voice payload for [messageId] can actually be loaded.
         * A payload reference can outlive its file or be empty/malformed, so the
         * message menu must not offer voice actions it cannot complete.
         */
        suspend fun isVoicePayloadAvailable(messageId: String): Boolean =
            withContext(attachmentIoDispatcher) {
                try {
                    val audio =
                        conversationRepository
                            .getMessageById(messageId)
                            ?.let { parseAudioAttachment(it.fieldsJson) }
                            ?.takeIf { it.mode != AudioAttachmentMode.UNSUPPORTED }
                    val bytes = audio?.let { audioAttachmentLoader.loadBytes(it) }
                    bytes != null && bytes.isNotEmpty()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to probe voice payload for message $messageId", e)
                    false
                }
            }

        /**
         * Get a FileProvider URI for an image attachment.
         *
         * Creates a temporary file in the attachments directory and returns a content URI
         * that can be shared with external apps via Intent.ACTION_SEND.
         *
         * @param context Android context for file operations
         * @param messageId The message ID containing the image attachment
         * @return Pair of (Uri, mimeType) or null if the image cannot be accessed
         */
        suspend fun getImageShareUri(
            context: Context,
            messageId: String,
        ): Pair<Uri, String>? {
            return withContext(Dispatchers.IO) {
                try {
                    // Get the message from the database
                    val messageEntity = conversationRepository.getMessageById(messageId)
                    if (messageEntity == null) {
                        Log.e(TAG, "Message not found: $messageId")
                        return@withContext null
                    }

                    // Get image metadata (MIME type and extension)
                    val metadata = getImageMetadata(messageEntity.fieldsJson)
                    if (metadata == null) {
                        Log.e(TAG, "Could not get image metadata for message $messageId")
                        return@withContext null
                    }

                    val (mimeType, extension) = metadata

                    // Load the image data
                    val imageData = loadImageData(messageEntity.fieldsJson)
                    if (imageData == null) {
                        Log.e(TAG, "Could not load image data for message $messageId")
                        return@withContext null
                    }

                    // Create attachments cache directory if needed (auto-cleaned by Android)
                    val attachmentsDir = File(context.cacheDir, "attachments")
                    if (!attachmentsDir.exists()) {
                        attachmentsDir.mkdirs()
                    }

                    // Generate filename with timestamp
                    val timestamp = System.currentTimeMillis()
                    val filename = "image_$timestamp.$extension"

                    // Write to cache file
                    val tempFile = File(attachmentsDir, filename)
                    tempFile.writeBytes(imageData)
                    Log.d(TAG, "Created cache file for sharing: ${tempFile.absolutePath}")

                    // Get FileProvider URI
                    val uri =
                        FileProvider.getUriForFile(
                            context,
                            "${context.packageName}.fileprovider",
                            tempFile,
                        )

                    Pair(uri, mimeType)
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to get image share URI", e)
                    null
                }
            }
        }

        /**
         * Get the file extension for an image attachment.
         *
         * Detects the actual image format from magic bytes and returns the appropriate extension.
         * Falls back to "bin" if format cannot be detected.
         */
        suspend fun getImageExtension(messageId: String): String =
            withContext(Dispatchers.IO) {
                try {
                    val messageEntity = conversationRepository.getMessageById(messageId) ?: return@withContext "bin"
                    val metadata = getImageMetadata(messageEntity.fieldsJson) ?: return@withContext "bin"
                    metadata.second // extension
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to get image extension", e)
                    "bin"
                }
            }

        /**
         * Load a reply preview asynchronously.
         *
         * Called by the UI when a message has replyToMessageId but no cached replyPreview.
         * Loads the preview data on IO thread, caches it, and updates replyPreviewCache to
         * trigger recomposition so the UI can display the reply preview.
         *
         * @param messageId The message ID that has a reply (used as cache key)
         * @param replyToMessageId The ID of the message being replied to
         */
        fun loadReplyPreviewAsync(
            messageId: String,
            replyToMessageId: String,
        ) {
            // Skip if already loaded/loading
            if (_replyPreviewCache.value.containsKey(messageId)) {
                return
            }

            viewModelScope.launch {
                try {
                    val replyPreview = conversationRepository.getReplyPreview(replyToMessageId, currentPeerName ?: "")
                    if (replyPreview != null) {
                        val uiPreview =
                            network.columba.app.ui.model.ReplyPreviewUi(
                                messageId = replyPreview.messageId,
                                senderName = replyPreview.senderName,
                                contentPreview = replyPreview.contentPreview,
                                hasImage = replyPreview.hasImage,
                                hasFileAttachment = replyPreview.hasFileAttachment,
                                firstFileName = replyPreview.firstFileName,
                            )
                        _replyPreviewCache.update { it + (messageId to uiPreview) }
                        Log.d(TAG, "Loaded reply preview for message ${messageId.take(16)}")
                    } else {
                        // Local DB doesn't have the original — try the
                        // MeshChatX-style inline quote (fields[0x31])
                        // attached to the replying message. That field
                        // carries the original sender's content bytes
                        // verbatim, so cross-app interop / aged-out
                        // peer-history cases still render a preview
                        // instead of "Message deleted".
                        val replyingMessage = conversationRepository.getMessageById(messageId)
                        val inlineQuote =
                            network.columba.app.ui.model.parseReplyQuoteFromFields(
                                replyingMessage?.fieldsJson,
                            )
                        val fallbackPreview =
                            if (inlineQuote != null && inlineQuote.isNotEmpty()) {
                                network.columba.app.ui.model.ReplyPreviewUi(
                                    messageId = replyToMessageId,
                                    senderName = "",
                                    contentPreview = inlineQuote,
                                )
                            } else {
                                network.columba.app.ui.model.ReplyPreviewUi(
                                    messageId = replyToMessageId,
                                    senderName = "",
                                    contentPreview = "",
                                    isDeletedPlaceholder = true,
                                )
                            }
                        _replyPreviewCache.update { it + (messageId to fallbackPreview) }
                        Log.d(
                            TAG,
                            "Reply target ${replyToMessageId.take(16)} not in local store; " +
                                "using ${if (inlineQuote != null) "inline quote (${inlineQuote.length} chars)" else "deleted placeholder"}",
                        )
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Error loading reply preview for $messageId", e)
                }
            }
        }

        /**
         * Process an image by showing the quality selection dialog.
         * The dialog shows recommended quality based on link state.
         *
         * @param context Android context for image processing
         * @param uri URI of the image to process
         */
        fun processImageWithCompression(
            context: android.content.Context,
            uri: android.net.Uri,
        ) {
            viewModelScope.launch {
                Log.d(TAG, "Opening quality selection for image")

                // Trigger link establishment for speed probing when user attaches an image
                _currentConversation.value?.let { destHash ->
                    conversationLinkManager.openConversationLink(destHash)
                }

                // Get the current link state for recommendations
                val linkState = currentLinkState.value

                // Determine recommended preset
                val recommendedPreset =
                    if (linkState != null && linkState.isActive) {
                        linkState.recommendPreset()
                    } else {
                        // No active link - use saved preset or default to MEDIUM
                        val savedPreset = settingsRepository.getImageCompressionPreset()
                        if (savedPreset == ImageCompressionPreset.AUTO) {
                            ImageCompressionPreset.MEDIUM
                        } else {
                            savedPreset
                        }
                    }

                // Calculate transfer time estimates for each preset
                val transferTimeEstimates = calculateTransferTimeEstimates(linkState, context, uri)

                // Show the quality selection dialog
                _qualitySelectionState.value =
                    QualitySelectionState(
                        imageUri = uri,
                        context = context,
                        recommendedPreset = recommendedPreset,
                        transferTimeEstimates = transferTimeEstimates,
                    )
            }
        }

        /**
         * Calculate transfer time estimates for each preset based on link state.
         *
         * For ORIGINAL preset, uses actual file size since it applies minimal compression.
         * For other presets, uses the target size (worst-case estimate).
         */
        private fun calculateTransferTimeEstimates(
            linkState: ConversationLinkManager.LinkState?,
            context: Context,
            imageUri: Uri,
        ): Map<ImageCompressionPreset, String?> {
            // Get actual file size for ORIGINAL preset (minimal compression)
            val actualFileSize = FileUtils.getFileSize(context, imageUri)

            return listOf(
                ImageCompressionPreset.LOW,
                ImageCompressionPreset.MEDIUM,
                ImageCompressionPreset.HIGH,
                ImageCompressionPreset.ORIGINAL,
            ).associateWith { preset ->
                val sizeBytes =
                    if (preset == ImageCompressionPreset.ORIGINAL && actualFileSize > 0) {
                        actualFileSize
                    } else {
                        preset.targetSizeBytes
                    }
                linkState?.estimateTransferTimeFormatted(sizeBytes)
            }
        }

        /**
         * User selected a quality preset - compress and attach the image.
         */
        fun selectImageQuality(preset: ImageCompressionPreset) {
            val state = _qualitySelectionState.value ?: return
            _qualitySelectionState.value = null

            viewModelScope.launch {
                _isProcessingImage.value = true
                try {
                    Log.d(TAG, "User selected quality: ${preset.name}")

                    val result =
                        withContext(Dispatchers.IO) {
                            ImageUtils.compressImageWithPreset(state.context, state.imageUri, preset)
                        }

                    if (result == null) {
                        Log.e(TAG, "Failed to compress image")
                        return@launch
                    }

                    Log.d(TAG, "Image compressed to ${result.compressedImage.data.size} bytes")
                    selectImage(result.compressedImage.data, result.compressedImage.format)
                } catch (e: Exception) {
                    Log.e(TAG, "Error compressing image with selected quality", e)
                } finally {
                    _isProcessingImage.value = false
                }
            }
        }

        /**
         * Dismiss the quality selection dialog without selecting.
         */
        fun dismissQualitySelection() {
            Log.d(TAG, "Dismissing quality selection dialog")
            _qualitySelectionState.value = null
            pendingSharedImageUris = emptyList()
            pendingSharedImageDestHash = null
            pendingSharedImageThreadHex = null
            pendingSharedImageThreadRootHex = null
        }

        /**
         * Show quality selection dialog for externally shared images or a
         * multi-photo picker result.
         * When the user picks a preset, all images are compressed and sent
         * as individual messages via [selectImageQualityForSharedImages].
         *
         * @param threadIdHex thread the user was composing in (null = Main).
         *   These sends bypass the composer, so the thread has to travel with
         *   the pending batch or every image lands in Main.
         */
        fun processSharedImages(
            context: Context,
            uris: List<Uri>,
            destinationHash: String,
            threadIdHex: String? = null,
        ) {
            if (uris.isEmpty()) return

            // Dismiss any in-progress quality dialog to avoid sending the wrong images
            if (_qualitySelectionState.value != null) {
                dismissQualitySelection()
            }

            pendingSharedImageUris = uris
            pendingSharedImageDestHash = destinationHash
            pendingSharedImageThreadHex = threadIdHex
            // Capture the root before the quality dialog suspends: a switch to
            // another thread owns the pending root by then and must keep it.
            pendingSharedImageThreadRootHex = threadIdHex?.let { _pendingThreadRoot.value }

            // Show quality dialog using the explicit destinationHash for link probing.
            // We await the probe result (up to 5s) so transfer-time estimates are accurate.
            viewModelScope.launch {
                conversationLinkManager.openConversationLink(destinationHash)

                // Wait for the link probe to finish (active or failed), reading directly
                // from linkStates with the explicit destinationHash
                val linkState =
                    withTimeoutOrNull(5_000L) {
                        conversationLinkManager.linkStates
                            .map { it[destinationHash] }
                            .first { state -> state != null && !state.isEstablishing }
                    }

                val recommendedPreset =
                    if (linkState != null && linkState.isActive) {
                        linkState.recommendPreset()
                    } else {
                        val savedPreset = settingsRepository.getImageCompressionPreset()
                        if (savedPreset == ImageCompressionPreset.AUTO) {
                            ImageCompressionPreset.MEDIUM
                        } else {
                            savedPreset
                        }
                    }

                val transferTimeEstimates = calculateTransferTimeEstimates(linkState, context, uris.first())

                _qualitySelectionState.value =
                    QualitySelectionState(
                        imageUri = uris.first(),
                        context = context,
                        recommendedPreset = recommendedPreset,
                        transferTimeEstimates = transferTimeEstimates,
                    )
            }
        }

        /**
         * User selected a quality preset for shared images.
         * Compresses each image with the chosen preset and sends each as a separate message.
         * Bypasses the single-image StateFlows to avoid race conditions.
         */
        fun selectImageQualityForSharedImages(preset: ImageCompressionPreset) {
            val state = _qualitySelectionState.value ?: return
            val uris = pendingSharedImageUris.toList()
            val destHash = pendingSharedImageDestHash ?: return
            val threadHex = pendingSharedImageThreadHex
            // Root rides the first image that actually lands, then is cleared,
            // mirroring the composer's first-send-only semantics (threads-spec §4.2).
            var rootHex = pendingSharedImageThreadRootHex

            _qualitySelectionState.value = null
            pendingSharedImageUris = emptyList()
            pendingSharedImageDestHash = null
            pendingSharedImageThreadHex = null
            pendingSharedImageThreadRootHex = null

            viewModelScope.launch {
                _isProcessingImage.value = true
                _isSending.value = true
                var failedCount = 0
                try {
                    for (uri in uris) {
                        val result =
                            withContext(Dispatchers.IO) {
                                ImageUtils.compressImageWithPreset(state.context, uri, preset)
                            }
                        if (result == null) {
                            Log.e(TAG, "Failed to compress shared image: $uri")
                            failedCount++
                            continue
                        }
                        Log.d(TAG, "Shared image compressed to ${result.compressedImage.data.size} bytes")
                        val rootForThisImage = rootHex
                        val persisted =
                            sendImageMessageDirect(
                                destHash,
                                threadHex,
                                rootForThisImage,
                                result.compressedImage.data,
                                result.compressedImage.format,
                            )
                        if (persisted && rootForThisImage != null) {
                            rootHex = null
                            // Clear only the root this send carried: a concurrent
                            // switch (or a new "Thread from here") owns it now.
                            if (ownsPendingRoot(threadHex?.hexToBytesOrNull(), rootForThisImage)) {
                                _pendingThreadRoot.value = null
                                rememberTarget()
                            }
                        }
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Error processing shared images", e)
                } finally {
                    _isSending.value = false
                    _isProcessingImage.value = false
                    if (failedCount > 0) {
                        val message =
                            if (failedCount == uris.size) {
                                UiMessage.Plural(
                                    R.plurals.images_all_failed_to_compress,
                                    failedCount,
                                    listOf(failedCount),
                                )
                            } else {
                                UiMessage.Plural(
                                    R.plurals.images_some_failed_to_compress,
                                    failedCount,
                                    listOf(failedCount, uris.size),
                                )
                            }
                        _sharedImageError.emit(message)
                    }
                }
            }
        }

        /**
         * Send a message with an image directly, bypassing the single-image StateFlows.
         * Used by multi-image share to send each image as a separate message.
         *
         * @param threadIdHex thread the batch was started from (null = Main); these
         *   sends skip the composer, so it must be carried explicitly.
         * @param threadRootHex pending "Thread from here" root to pin on this send
         *   (null = none); only the first image of a new thread carries it.
         * @return true when the message was stored locally (the send can be
         *   considered landed, so a carried root may be cleared).
         */
        private suspend fun sendImageMessageDirect(
            destinationHash: String,
            threadIdHex: String?,
            threadRootHex: String?,
            imageData: ByteArray,
            imageFormat: String,
        ): Boolean =
            try {
                dispatchSharedImage(destinationHash, threadIdHex, threadRootHex, imageData, imageFormat)
            } catch (e: Exception) {
                Log.e(TAG, "Error sending shared image message", e)
                false
            }

        /** Resolved inputs for a shared-image send; null when one cannot be resolved. */
        private data class SharedImageSendRequest(
            val sanitized: String,
            val destinationBytes: ByteArray,
            val identity: Identity,
        )

        private suspend fun prepareSharedImageSend(
            destinationHash: String,
            imageData: ByteArray,
        ): SharedImageSendRequest? {
            val sanitized = validateAndSanitizeContent("", imageData, emptyList())
            val destinationBytes = validateDestinationHash(destinationHash)
            val identity = loadIdentityIfNeeded()
            if (sanitized == null || destinationBytes == null || identity == null) {
                Log.e(
                    TAG,
                    "Cannot prepare shared image send to $destinationHash " +
                        "(missing content, destination, or identity)",
                )
                return null
            }
            return SharedImageSendRequest(sanitized, destinationBytes, identity)
        }

        private suspend fun dispatchSharedImage(
            destinationHash: String,
            threadIdHex: String?,
            threadRootHex: String?,
            imageData: ByteArray,
            imageFormat: String,
        ): Boolean {
            val request =
                prepareSharedImageSend(destinationHash, imageData) ?: run {
                    Log.e(TAG, "Cannot send shared image to $destinationHash: unresolved request")
                    return false
                }
            val threadIdBytes = threadIdHex?.hexToBytesOrNull()
            val tryPropOnFail = settingsRepository.getTryPropagationOnFail()
            val deliveryMethod =
                determineDeliveryMethod(
                    sanitized = request.sanitized,
                    imageData = imageData,
                    fileAttachments = emptyList(),
                    defaultMethod = settingsRepository.getDefaultDeliveryMethod(),
                )
            val deliveryMethodString = deliveryMethod.toStorageString()
            val iconAppearance = activeIconAppearance()

            Log.d(
                TAG,
                "Sending shared image to $destinationHash (${imageData.size} bytes, format=$imageFormat, " +
                    "thread=${threadIdHex ?: "main"}, replyTo=${threadRootHex ?: "none"})",
            )

            val result =
                rnsLxmf.sendLxmfMessageWithMethod(
                    destinationHash = request.destinationBytes,
                    content = request.sanitized,
                    sourceIdentity = request.identity,
                    deliveryMethod = deliveryMethod,
                    tryPropagationOnFail = tryPropOnFail,
                    imageData = imageData,
                    imageFormat = imageFormat,
                    fileAttachments = null,
                    replyToMessageId = threadRootHex,
                    // Thread sends ship the quoted root inline as 0x31 so the
                    // receiving client can pin it without the original message.
                    replyQuotedContent = wireReplyQuote(threadRootHex, threadIdBytes),
                    iconAppearance = iconAppearance,
                    threadId = threadIdBytes,
                )

            return result.fold(
                onSuccess = { receipt ->
                    handleSendSuccess(
                        receipt,
                        request.sanitized,
                        destinationHash,
                        imageData,
                        imageFormat,
                        emptyList(),
                        deliveryMethodString,
                        replyToMessageId = threadRootHex,
                        threadId = threadIdBytes,
                    )
                },
                onFailure = { error ->
                    handleSendFailure(
                        error = error,
                        sanitized = request.sanitized,
                        destinationHash = destinationHash,
                        deliveryMethodString = deliveryMethodString,
                        imageData = imageData,
                        imageFormat = imageFormat,
                        fileAttachments = emptyList(),
                        replyToMessageId = threadRootHex,
                        voiceBytes = null,
                        threadId = threadIdBytes,
                    )
                },
            )
        }

        /** Icon appearance of the active identity, for Sideband/MeshChat interoperability. */
        private suspend fun activeIconAppearance(): network.columba.app.rns.api.model.IconAppearance? =
            identityRepository.getActiveIdentitySync()?.let { activeId ->
                val name = activeId.iconName
                val fg = activeId.iconForegroundColor
                val bg = activeId.iconBackgroundColor
                if (name != null && fg != null && bg != null) {
                    network.columba.app.rns.api.model.IconAppearance(
                        iconName = name,
                        foregroundColor = fg,
                        backgroundColor = bg,
                    )
                } else {
                    null
                }
            }

        /**
         * Number of pending shared images (0 if not in multi-image share mode).
         */
        fun pendingSharedImageCount(): Int = pendingSharedImageUris.size

        /**
         * Load an image attachment asynchronously.
         *
         * Called by the UI when a message has hasImageAttachment=true but decodedImage=null.
         * Decodes the image on IO thread, caches it, and updates loadedImageIds to trigger
         * recomposition so the UI can display the decoded image.
         *
         * @param messageId The message ID (used as cache key)
         * @param fieldsJson The message's fields JSON containing image data
         */
        fun loadImageAsync(
            messageId: String,
            fieldsJson: String?,
        ) {
            // Skip if already loaded/loading or already in cache
            if (_loadedImageIds.value.contains(messageId) ||
                _decodedImages.value.containsKey(messageId) ||
                ImageCache.contains(messageId)
            ) {
                return
            }

            viewModelScope.launch {
                try {
                    // Decode on IO thread with animation detection
                    val result =
                        withContext(Dispatchers.IO) {
                            decodeImageWithAnimation(messageId, fieldsJson)
                        }

                    if (result != null) {
                        // Store the decoded result for animated images
                        _decodedImages.update { it + (messageId to result) }
                        Log.d(
                            TAG,
                            "Image loaded async: ${messageId.take(8)}... " +
                                "(animated=${result.isAnimated}, ${result.rawBytes.size} bytes)",
                        )
                        // Mark as loaded (success)
                        _loadedImageIds.update { it + messageId }
                    } else if (hasImageField(fieldsJson)) {
                        // Image field exists but loading failed (file missing or corrupt)
                        // Mark as loaded to stop spinner, even though there's no image
                        Log.w(TAG, "Image not found for message: ${messageId.take(8)}...")
                        _loadedImageIds.update { it + messageId }
                    }
                    // If no image field exists, don't update loadedImageIds
                } catch (e: Exception) {
                    Log.e(TAG, "Error loading image async: ${messageId.take(8)}...", e)
                    // Mark as loaded to stop spinner on error (if there was an image field)
                    if (hasImageField(fieldsJson)) {
                        _loadedImageIds.update { it + messageId }
                    }
                }
            }
        }

        /**
         * Check if fieldsJson contains an image field (field 6).
         * Used to determine if we should mark loading as complete on failure.
         */
        private fun hasImageField(fieldsJson: String?): Boolean {
            if (fieldsJson == null) return false
            return try {
                val fields = org.json.JSONObject(fieldsJson)
                val field6 = fields.opt("6")
                when {
                    field6 is org.json.JSONObject && field6.has("_file_ref") -> true
                    field6 is String && field6.isNotEmpty() -> true
                    field6 is org.json.JSONArray && field6.length() >= 2 &&
                        (
                            (field6.opt(1) as? String)?.isNotEmpty() == true ||
                                (field6.opt(1) as? org.json.JSONObject)?.has("_file_ref") == true
                        ) -> true
                    else -> false
                }
            } catch (e: Exception) {
                Log.w(TAG, "Error parsing fieldsJson for image field check: ${e.message}")
                false
            }
        }

        /**
         * Trigger a manual sync with the propagation node.
         */
        fun syncFromPropagationNode() {
            viewModelScope.launch {
                try {
                    propagationNodeManager.triggerSync()
                    Log.d(TAG, "Manual sync triggered from MessagingScreen")
                } catch (e: Exception) {
                    Log.e(TAG, "Error triggering manual sync", e)
                }
            }
        }

        /**
         * Fetch a pending file by temporarily increasing the size limit and triggering a sync.
         *
         * Called when user taps a pending file notification bubble.
         * Temporarily increases the incoming message size limit to accommodate the file,
         * triggers a sync to fetch it from the relay, then reverts to the original limit
         * when sync completes (success or failure) or times out.
         *
         * @param fileSizeBytes The size of the pending file in bytes
         */
        fun fetchPendingFile(fileSizeBytes: Long) {
            viewModelScope.launch {
                var originalLimitKb: Int? = null
                try {
                    // Get the current (original) limit to restore after sync completes
                    originalLimitKb = settingsRepository.getIncomingMessageSizeLimitKb()

                    // Calculate new limit: file size + 10% buffer, rounded up to nearest 512KB
                    val fileSizeKb = (fileSizeBytes / 1024).toInt()
                    val withBuffer = (fileSizeKb * 1.1).toInt()
                    val roundedUp = ((withBuffer + 511) / 512) * 512 // Round up to nearest 512KB
                    val newLimitKb = roundedUp.coerceAtLeast(fileSizeKb + 512) // At least 512KB more than file

                    Log.d(TAG, "Temporarily increasing incoming size limit from ${originalLimitKb}KB to ${newLimitKb}KB for ${fileSizeKb}KB file")

                    // Update Python layer temporarily (don't persist to DataStore)
                    rnsLxmf.setIncomingMessageSizeLimit(newLimitKb)
                    Log.d(TAG, "Python layer updated with temporary size limit")

                    // Trigger sync to fetch the file (silent = no toast). isSyncing reflects the
                    // sync completion/failure (reset by the shared sync engine on completion).
                    propagationNodeManager.triggerSync(silent = true)
                    Log.d(TAG, "Sync triggered to fetch pending file")

                    // Wait for sync to complete (isSyncing goes false) or timeout
                    // Timeout based on file size: ~100KB/s transfer rate + 60s buffer, clamped to 60-300s
                    val timeoutMs = ((fileSizeKb / 100) + 60).coerceIn(60, 300) * 1000L
                    Log.d(TAG, "Waiting up to ${timeoutMs / 1000}s for sync to complete")

                    // Wait for isSyncing to become false (sync complete or failed).
                    // triggerSync now finishes synchronously on an instant-complete response, so
                    // isSyncing can already be false by the time we get here. Waiting for it to
                    // flip true first would hang until the timeout fires. StateFlow.first
                    // matches the current value immediately when the predicate already holds.
                    val syncCompleted =
                        withTimeoutOrNull(timeoutMs) {
                            propagationNodeManager.isSyncing.first { !it }
                            true
                        }

                    if (syncCompleted == true) {
                        Log.d(TAG, "Sync completed, reverting size limit to ${originalLimitKb}KB")
                    } else {
                        Log.d(TAG, "Sync timed out, reverting size limit to ${originalLimitKb}KB")
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Error fetching pending file", e)
                } finally {
                    // Always revert the size limit when done
                    if (originalLimitKb != null) {
                        rnsLxmf.setIncomingMessageSizeLimit(originalLimitKb)
                        Log.d(TAG, "Size limit reverted to ${originalLimitKb}KB")
                    }
                }
            }
        }

        @Suppress("ReturnCount")
        private fun reconstructFileAttachments(fieldsJson: String?): List<FileAttachment>? {
            if (fieldsJson == null) return emptyList()
            val fields = runCatching { JSONObject(fieldsJson) }.getOrNull() ?: return null
            if (!fields.has("5")) return emptyList()
            val attachments = fields.optJSONArray("5") ?: return null
            return buildList {
                for (index in 0 until attachments.length()) {
                    val metadata = loadFileAttachmentMetadata(fieldsJson, index) ?: return null
                    val data = loadFileAttachmentData(fieldsJson, index) ?: return null
                    add(
                        FileAttachment(
                            filename = metadata.filename,
                            data = data,
                            mimeType = metadata.mimeType,
                            sizeBytes = data.size,
                        ),
                    )
                }
            }
        }

        private suspend fun reconstructImageForRetry(fieldsJson: String?): Pair<Boolean, ByteArray?> {
            val hasImage = fieldsJson?.let { runCatching { JSONObject(it).has("6") }.getOrDefault(false) } == true
            if (!hasImage) return false to null
            return true to withContext(attachmentIoDispatcher) { loadImageBytes(fieldsJson) }
        }

        /**
         * Sniff the image format tag from raw image bytes so a re-drive preserves the original
         * format (an animated GIF or a PNG must not be re-sent as "jpg"). The format tag is what
         * the sender stamps in LXMF field 6 (see [NativeMessageSender]: `listOf(imageFormat, data)`),
         * and the wire only carries a short tag, so the value must match the set the backends
         * accept ("jpg", "png", "gif", "webp"). Falls back to "jpg" for anything unrecognised.
         */
        private fun sniffImageFormat(bytes: ByteArray): String {
            fun hasPrefix(prefix: ByteArray, offset: Int = 0): Boolean =
                bytes.size >= offset + prefix.size && prefix.indices.all { i -> bytes[offset + i] == prefix[i] }
            return when {
                hasPrefix(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte())) -> "jpg"
                hasPrefix(byteArrayOf(0x89.toByte(), 0x50.toByte(), 0x4E.toByte(), 0x47.toByte())) -> "png"
                hasPrefix(byteArrayOf(0x47.toByte(), 0x49.toByte(), 0x46.toByte(), 0x38.toByte())) -> "gif"
                // RIFF container with a WEBP payload at offset 8.
                hasPrefix(byteArrayOf(0x52.toByte(), 0x49.toByte(), 0x46.toByte(), 0x46.toByte())) &&
                    hasPrefix(byteArrayOf(0x57.toByte(), 0x45.toByte(), 0x42.toByte(), 0x50.toByte()), offset = 8) -> "webp"
                else -> "jpg"
            }
        }

        /**
         * Build and register the [PropagationSendRecord] for a send that has a propagation
         * phase to fail over, returning the record (the caller stores it under the send's
         * hash in [inFlightPropagationSends]).
         *
         * The record's `retry` closure is the re-key re-drive: it re-sends the *current* row
         * as PROPAGATED via [reDriveMessage] and, on a successful re-key (the row id becomes
         * the new hash), re-registers the SAME record under the new hash so the re-drive's own
         * FAILED terminal re-arms the next failover and its latched `relayed` flag carries
         * across the hop. [rowHash] tracks the current row id so a second hop re-drives the
         * already re-keyed row, not the stale first one.
         */
        private fun registerPropagationSendRecord(
            propagatedHashHex: String,
            relayedAtSubmit: Boolean,
        ): PropagationSendRecord {
            val rowHash = java.util.concurrent.atomic.AtomicReference(propagatedHashHex)
            var record: PropagationSendRecord? = null
            record =
                PropagationSendRecord(
                    relayed = relayedAtSubmit,
                    retry = {
                        // Re-drive re-keys the row (old id -> new id) and re-sends as
                        // PROPAGATED. The re-key happens *inside* reDriveMessage, so a fast
                        // FAILED on the new hash can reach handlePropagationSendFailover
                        // before the record is re-registered under the new hash, and the
                        // failover would be silently lost. reDriveMessage therefore invokes
                        // [onRekey] just BEFORE the re-key (while the old-hash record is
                        // still present) so we can register the record under the new hash
                        // ahead of the row swap; the stale old-hash entry is dropped after.
                        val currentHash = rowHash.get()
                        val rec = record
                        val newHash =
                            reDriveMessage(
                                messageId = currentHash,
                                forcedMethod = DeliveryMethod.PROPAGATED,
                                onRekey = { nextHash ->
                                    if (rec != null) {
                                        inFlightPropagationSends[nextHash] = rec
                                    }
                                },
                            )
                        if (newHash != null) {
                            rowHash.set(newHash)
                            // Drop the stale old-hash entry — but only when the re-key actually
                            // moved to a new hash (the normal case, a new hash per hop). A
                            // no-op re-key (same hash returned) keeps the record under that
                            // hash, so removing it here would drop the live record.
                            if (newHash != currentHash) {
                                inFlightPropagationSends.remove(currentHash)
                            }
                        }
                        // newHash == null: the re-drive failed (attachment lost / send failed),
                        // the row kept its old id, and the old-hash record (still present)
                        // handles its own terminal. Nothing to re-register.
                    },
                )
            return record
        }

        /** Reconstructed outbound payload for a re-drive, as loaded from the persisted row. */
        private data class ReDrivePayload(
            val imageData: ByteArray?,
            val imageFormat: String?,
            val fileAttachments: List<FileAttachment>,
            val voiceBytes: ByteArray?,
            val voiceMode: Int?,
        )

        /**
         * Rebuild every persisted attachment (image / voice / file) from a row's `fieldsJson`
         * so [reDriveMessage] can re-send it. Returns null — after writing an
         * [updateMessageDeliveryDetails] explaining which attachment was lost — if any
         * attachment the row claims to carry can no longer be read, so a re-drive never sends a
         * half-rebuilt payload.
         */
        @Suppress("ReturnCount")
        private suspend fun reconstructForReDrive(messageId: String, fieldsJson: String?): ReDrivePayload? {
            val (hasPersistedImage, imageData) = reconstructImageForRetry(fieldsJson)
            if (hasPersistedImage && imageData == null) {
                Log.e(TAG, "Stored image attachment is unavailable for re-drive")
                conversationRepository.updateMessageDeliveryDetails(
                    messageId,
                    deliveryMethod = null,
                    errorMessage = "Image attachment is no longer available",
                )
                return null
            }
            // The real format is not persisted (only the byte payload is); sniff it from the
            // stored bytes so a re-driven animated GIF / PNG is not mis-labelled as "jpg".
            val imageFormat = imageData?.let { sniffImageFormat(it) }
            val audioAttachment = parseAudioAttachment(fieldsJson)
            val voiceMode = audioAttachment?.mode?.wireValue
            val voiceBytes =
                audioAttachment?.let { attachment ->
                    audioAttachmentLoader.loadBytes(attachment)
                }
            if (audioAttachment != null && voiceBytes == null) {
                Log.e(TAG, "Stored voice attachment is unavailable for re-drive")
                conversationRepository.updateMessageDeliveryDetails(
                    messageId,
                    deliveryMethod = null,
                    errorMessage = "Voice recording is no longer available",
                )
                return null
            }
            val fileAttachments = reconstructFileAttachments(fieldsJson)
            if (fileAttachments == null) {
                Log.e(TAG, "Stored file attachment is unavailable for re-drive")
                conversationRepository.updateMessageDeliveryDetails(
                    messageId,
                    deliveryMethod = null,
                    errorMessage = "A file attachment is no longer available",
                )
                return null
            }
            return ReDrivePayload(imageData, imageFormat, fileAttachments, voiceBytes, voiceMode)
        }

        /**
         * Re-drive an already-persisted message by reconstructing it from its stored row and
         * re-sending it as a fresh message, then re-keying the row to the new hash on success.
         *
         * This is the single "re-send" primitive shared by:
         *  - the manual long-press retry ([retryFailedMessage], [forcedMethod] == null so the
         *    delivery method is re-derived as before), and
         *  - the automatic propagation-failover retry (the relay-failover `retry` closure in
         *    [executeLxmfSend]), which forces [DeliveryMethod.PROPAGATED] so the re-send goes
         *    straight to the (newly-failed-over) relay instead of re-deriving and skipping it.
         *
         * Re-keying keeps the bubble single: the row's id is the message hash and the chat row
         * is keyed by it, so deleting the old row and inserting one under the new hash is
         * invisible to the UI (no duplicate bubble, no visible hash).
         *
         * @param messageId the current row id (== the current message hash) to re-drive.
         * @param forcedMethod if non-null, force this delivery method instead of deriving; the
         *   automatic failover passes [DeliveryMethod.PROPAGATED]. A forced PROPAGATED send also
         *   passes `tryPropagationOnFail = false` — it is already at the relay, no second fallback.
         * @return the new message hash on success (the row is re-keyed to it), or null if the
         *   re-drive could not run (row missing / not failed / attachment lost) or the send
         *   failed (the row keeps its id and is marked failed again).
         */
        @Suppress("LongMethod", "ReturnCount")
        private suspend fun reDriveMessage(
            messageId: String,
            forcedMethod: DeliveryMethod? = null,
            onRekey: ((newHash: String) -> Unit)? = null,
        ): String? {
            Log.d(TAG, "Re-driving message: $messageId (forcedMethod=$forcedMethod)")

            // Load the message from database
            val message = conversationRepository.getMessageById(messageId) ?: run {
                Log.e(TAG, "Message not found for re-drive: $messageId")
                return null
            }

            // Only re-drive failed messages (the failover retry fires on a FAILED terminal; the
            // manual retry is only reachable for failed rows).
            if (message.status != "failed") {
                Log.w(TAG, "Message $messageId is not failed (status: ${message.status}), skipping re-drive")
                return null
            }

            // Destination hash bytes (MessageEntity uses conversationHash).
            val destHashBytes = validateDestinationHash(message.conversationHash) ?: run {
                Log.e(TAG, "Invalid destination hash in re-driven message")
                return null
            }

            // Source identity for sending.
            val identity = loadIdentityIfNeeded() ?: run {
                Log.e(TAG, "Failed to load source identity for re-drive")
                return null
            }

            // Reconstruct the persisted attachment payloads from fieldsJson (image / voice / file);
            // null means an attachment was lost (details written) and the re-drive must not run.
            val payload = reconstructForReDrive(messageId, message.fieldsJson) ?: return null

            // Resolve the delivery method: a forced method (the automatic failover's PROPAGATED)
            // wins; otherwise derive from the payload as the manual retry always did. A forced
            // PROPAGATED send is already at the relay, so it must not fall back again.
            val deliveryMethod =
                forcedMethod
                    ?: determineDeliveryMethod(
                        sanitized = message.content,
                        imageData = payload.imageData,
                        fileAttachments = payload.fileAttachments,
                        voiceBytes = payload.voiceBytes,
                        defaultMethod = settingsRepository.getDefaultDeliveryMethod(),
                    )
            val tryPropagationOnFail = forcedMethod != DeliveryMethod.PROPAGATED && settingsRepository.getTryPropagationOnFail()

            Log.d(TAG, "Re-driving message via $deliveryMethod delivery")

            // Mark message as pending before sending
            conversationRepository.updateMessageStatus(messageId, "pending")

            // Send the message
            val result =
                rnsLxmf.sendLxmfMessageWithMethod(
                    destinationHash = destHashBytes,
                    content = message.content,
                    sourceIdentity = identity,
                    deliveryMethod = deliveryMethod,
                    tryPropagationOnFail = tryPropagationOnFail,
                    imageData = payload.imageData,
                    imageFormat = payload.imageFormat,
                    fileAttachments = payload.fileAttachments.map { it.filename to it.data }.ifEmpty { null },
                    extraFields =
                        payload.voiceBytes?.let {
                            mapOf(
                                network.columba.app.rns.api.util.LxmfFields.FIELD_AUDIO to
                                    listOf(checkNotNull(payload.voiceMode), it),
                            )
                        },
                    // Preserve reply + thread membership on re-drive
                    replyToMessageId = message.replyToMessageId,
                    threadId = message.threadId?.takeIf { it.isNotEmpty() },
                    // Preserve the quoted reply preview too: a recipient without the quoted
                    // message in their local store (cross-app, or their history aged out) would
                    // otherwise lose its preview when the re-send ships.
                    replyQuotedContent = wireReplyQuote(
                        message.replyToMessageId,
                        message.threadId?.takeIf { it.isNotEmpty() },
                    ),
                )

            return result.fold(
                onSuccess = { receipt ->
                    val newMessageHash = receipt.messageHash.joinToString("") { "%02x".format(it) }
                    Log.d(TAG, "Re-drive successful, new hash: ${newMessageHash.take(16)}...")
                    // Register the record under the new hash BEFORE the row re-keys (fast-FAILED
                    // race): the old-hash record is still present, so a FAILED on newHash that
                    // lands before or during the re-key still finds the record under newHash and
                    // drives the next failover instead of being silently dropped. The re-key itself
                    // is atomic (Room @Transaction), so the row swap can't drop the only copy.
                    onRekey?.invoke(newMessageHash)
                    // Re-key the row to the new hash (delete old, insert one under the new id).
                    conversationRepository.updateMessageId(messageId, newMessageHash)
                    newMessageHash
                },
                onFailure = { error ->
                    Log.e(TAG, "Re-drive failed: ${error.message}", error)
                    // Mark as failed again with the error message
                    conversationRepository.updateMessageStatus(messageId, "failed")
                    conversationRepository.updateMessageDeliveryDetails(
                        messageId,
                        deliveryMethod = null,
                        errorMessage = error.message,
                    )
                    null
                },
            )
        }

        fun resendVoiceMessage(messageId: String) {
            if (!sendInProgress.compareAndSet(false, true)) return
            _isSending.value = true
            viewModelScope.launch {
                try {
                    val message = checkNotNull(conversationRepository.getMessageById(messageId)) {
                        "Voice message not found"
                    }
                    require(message.isFromMe) { "Cannot re-send a received voice message" }
                    require(message.status == "sent" || message.status == "delivered" || message.status == "failed") {
                        "Voice message is still in flight"
                    }
                    val replyToId = message.replyToMessageId
                    val threadId = message.threadId?.takeIf { it.isNotEmpty() }
                    val audio = checkNotNull(parseAudioAttachment(message.fieldsJson)) { "Voice attachment is missing" }
                    require(audio.mode != AudioAttachmentMode.UNSUPPORTED) { "Unsupported voice attachment" }
                    val voiceBytes = checkNotNull(audioAttachmentLoader.loadBytes(audio)) { "Voice payload is unavailable" }
                    require(voiceBytes.isNotEmpty()) { "Voice payload is empty" }
                    val (hasImage, imageData) = reconstructImageForRetry(message.fieldsJson)
                    require(!hasImage || imageData != null) { "Image payload is unavailable" }
                    val files = checkNotNull(
                        withContext(attachmentIoDispatcher) { reconstructFileAttachments(message.fieldsJson) },
                    ) { "File payload is unavailable" }
                    val totalBytes = voiceBytes.size.toLong() + (imageData?.size?.toLong() ?: 0L) +
                        files.sumOf { it.sizeBytes.toLong() }
                    require(totalBytes <= MAX_ATTACHMENT_TOTAL_BYTES) { "Attachment payload is too large" }
                    require(identityRepository.getActiveIdentitySync()?.identityHash == message.identityHash) {
                        "The voice message belongs to another identity"
                    }
                    val sent = executeLxmfSend(
                        destinationHash = message.conversationHash,
                        content = message.content,
                        submittedText = message.content,
                        imageData = imageData,
                        imageFormat = imageData?.let(::sniffImageFormat),
                        fileAttachments = files,
                        replyToId = replyToId,
                        voiceBytes = voiceBytes,
                        voiceMode = audio.mode.wireValue,
                        voiceRecording = null,
                        threadId = threadId,
                        clearComposer = false,
                    )
                    if (!sent) _fileAttachmentError.emit(UiMessage.Text(R.string.message_voice_resend_failed))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to re-send voice message $messageId", e)
                    _fileAttachmentError.emit(UiMessage.Text(R.string.message_voice_resend_failed))
                } finally {
                    _isSending.value = false
                    sendInProgress.set(false)
                }
            }
        }

        /**
         * Retry sending a failed message.
         * Re-sends the message with the same content and destination,
         * updating the database with the new message hash.
         *
         * @param messageId The ID (hash) of the failed message to retry
         */
        fun retryFailedMessage(messageId: String) {
            if (!retriesInProgress.add(messageId)) return
            viewModelScope.launch {
                try {
                    reDriveMessage(messageId)
                } catch (e: Exception) {
                    Log.e(TAG, "Error retrying message", e)
                    // Restore failed status
                    try {
                        conversationRepository.updateMessageStatus(messageId, "failed")
                    } catch (e2: Exception) {
                        Log.e(TAG, "Error restoring failed status", e2)
                    }
                } finally {
                    retriesInProgress.remove(messageId)
                }
            }
        }

        /**
         * Delete a message from the local database.
         * This is a local-only deletion — the message is not recalled from the recipient.
         *
         * @param messageId The ID (hash) of the message to delete
         */
        fun deleteMessage(messageId: String) {
            val conversationHash = _currentConversation.value
            if (conversationHash == null) {
                Log.e(TAG, "Cannot delete message: no active conversation")
                return
            }
            viewModelScope.launch {
                try {
                    Log.d(TAG, "Deleting message: $messageId")
                    conversationRepository.deleteMessage(messageId, conversationHash)

                    // Invalidate reply preview cache entries that reference the deleted message
                    val deletedPlaceholder =
                        network.columba.app.ui.model.ReplyPreviewUi(
                            messageId = messageId,
                            senderName = "",
                            contentPreview = "",
                            isDeletedPlaceholder = true,
                        )
                    _replyPreviewCache.update { cache ->
                        cache.mapValues { (_, preview) ->
                            if (preview.messageId == messageId) deletedPlaceholder else preview
                        }
                    }

                    Log.d(TAG, "Message deleted successfully: $messageId")
                } catch (e: Exception) {
                    Log.e(TAG, "Error deleting message: $messageId", e)
                }
            }
        }

        /**
         * Get the recommended codec profile based on link speed probing.
         *
         * Probes the link to the current conversation peer and returns a
         * codec profile recommendation based on the measured bandwidth.
         *
         * @return Recommended codec profile, or DEFAULT if probing fails
         */
        suspend fun getRecommendedCodecProfile(): CodecProfile {
            val destHash = _currentConversation.value
            val destHashBytes = destHash?.let { validateDestinationHash(it) }

            return if (destHashBytes != null) {
                // Intent-to-transmit: user opened the voice-call quality
                // picker, so link establishment is justified. Driving
                // ConversationLinkManager here keeps the TopAppBar dot's
                // "link active" indicator consistent with what
                // probeLinkSpeed will reuse (or establish) under the hood.
                conversationLinkManager.openConversationLink(destHash)
                probeAndRecommendCodec(destHashBytes)
            } else {
                CodecProfile.DEFAULT
            }
        }

        private suspend fun probeAndRecommendCodec(destHashBytes: ByteArray): CodecProfile =
            try {
                val probe = rnsCore.probeLinkSpeed(destHashBytes, 5.0f, "direct")
                if (probe.isSuccess) CodecProfile.recommendFromProbe(probe) else CodecProfile.DEFAULT
            } catch (e: Exception) {
                Log.e(TAG, "Error probing link speed for codec recommendation", e)
                CodecProfile.DEFAULT
            }

        override fun onCleared() {
            voiceRecordingStartJob?.cancel()
            voiceRecorderCleanupThread =
                thread(name = "voice-recorder-cleanup", isDaemon = true) {
                    synchronized(voiceRecorderOperationLock) {
                        try {
                            voiceMessageRecorder.close()
                        } catch (error: Exception) {
                            Log.e(TAG, "Failed to close voice message recorder", error)
                        } finally {
                            releaseVoiceRecordingLeaseLocked()
                        }
                    }
                }
            super.onCleared()

            // Note: Conversation marking as read happens via loadMessages() when opening
            // and via UI layer's LaunchedEffect. Cleanup here was redundant and violated
            // Phase 1 threading policy (zero runBlocking in production code).
            // See THREADING_REDESIGN_PLAN.md Phase 1.2

            // Draft saving: the 500ms debounce will have already saved the draft in nearly
            // all cases. Any unsaved text from the final <500ms window is at most a few
            // characters. This avoids runBlocking per the threading policy.
            draftSaveJob?.cancel()

            // Links are left open to naturally close via Reticulum's stale timeout (~12 min)
            // rather than explicitly closing - this allows link reuse if user returns quickly

            // Clear active conversation (re-enables notifications)
            activeConversationManager.setActive(null)

            // Disable fast polling when conversation screen is closed
            rnsLxmf.setConversationActive(false)
            Log.d(TAG, "ViewModel cleared - disabled fast polling")
        }
    }

// Top-level helper functions to keep class function count under threshold

private const val HELPER_TAG = "MessagingViewModel"

internal fun callUsesMicrophone(state: CallState): Boolean =
    state is CallState.Connecting ||
        state is CallState.Ringing ||
        state is CallState.Incoming ||
        state is CallState.Active

/**
 * Validates and sanitizes message content for sending.
 *
 * Important: When sending attachments (images or files) without text content,
 * returns a single space " " instead of empty string. This is required for
 * Sideband compatibility - Sideband's database save logic skips messages with
 * empty content AND empty title, which would cause attachment-only messages
 * to be silently dropped.
 *
 * @param content The raw message content
 * @param imageData Optional image attachment data
 * @param fileAttachments Optional file attachments
 * @return Sanitized content string, or null if validation fails
 */
internal fun validateAndSanitizeContent(
    content: String,
    imageData: ByteArray?,
    fileAttachments: List<FileAttachment> = emptyList(),
    voiceBytes: ByteArray? = null,
): String? {
    // Sideband requires non-empty content to save messages to its database.
    // When sending attachments without text, use a single space (matching Sideband's behavior).
    val hasAttachment = listOf(imageData != null, fileAttachments.isNotEmpty(), voiceBytes != null).any { it }
    if (content.trim().isEmpty() && hasAttachment) {
        return " "
    }
    val validationResult = InputValidator.validateMessageContent(content)
    if (validationResult is ValidationResult.Error) {
        Log.w(HELPER_TAG, "Invalid message content: ${validationResult.reason}")
        return null
    }
    return validationResult.getOrThrow()
}

private fun validateDestinationHash(destinationHash: String): ByteArray? =
    when (val result = InputValidator.validateDestinationHash(destinationHash)) {
        is ValidationResult.Success -> result.value
        is ValidationResult.Error -> {
            Log.e(HELPER_TAG, "Invalid destination hash: ${result.reason}")
            null
        }
    }

private fun DeliveryMethod.toStorageString(): String =
    when (this) {
        DeliveryMethod.OPPORTUNISTIC -> "opportunistic"
        DeliveryMethod.DIRECT -> "direct"
        DeliveryMethod.PROPAGATED -> "propagated"
    }

private const val OPPORTUNISTIC_MAX_BYTES_HELPER = 295
private const val OUTGOING_HEX_DIR = "outgoing_hex"
private const val STREAM_HEX_THRESHOLD = 512 * 1024 // Stream to disk above 512KB to avoid OOM

/**
 * Defense-in-depth ceiling on the total outbound attachment payload (image +
 * files). Attachment bytes cross to the `:reticulum` process out-of-band via a
 * ParcelFileDescriptor, so the Binder ~1 MB transaction limit no longer applies
 * — but the bytes are still held fully in memory in both processes plus
 * Reticulum's Resource buffers, so an unbounded file would OOM rather than
 * send. 32 MB is generous for the mesh use case (large files are slow but
 * allowed) while staying clear of that cliff. Tune here if needed.
 */
internal const val MAX_ATTACHMENT_TOTAL_BYTES = 32L * 1024 * 1024

/** Human-readable byte size for user-facing attachment messages (MB / KB / B). */
private fun formatBytesHelper(bytes: Long): String =
    when {
        bytes >= 1024L * 1024L -> "%.1f MB".format(bytes / (1024.0 * 1024.0))
        bytes >= 1024L -> "%.0f KB".format(bytes / 1024.0)
        else -> "$bytes B"
    }

/**
 * Map a raw send-failure message to something a user can act on. The Binder
 * over-size failure mode (`TransactionTooLargeException`) should no longer
 * reach here now that attachments transfer out-of-band, but if any residual
 * inline payload ever overflows the transaction we show "attachment too large"
 * instead of leaking the raw exception text into the conversation.
 */
private fun friendlyOutboundError(raw: String?): String? =
    when {
        raw == null -> null
        raw.contains("TransactionTooLarge", ignoreCase = true) ->
            "Attachment too large to send. Try a smaller file."
        else -> raw
    }

private fun determineDeliveryMethod(
    sanitized: String,
    imageData: ByteArray?,
    fileAttachments: List<FileAttachment> = emptyList(),
    voiceBytes: ByteArray? = null,
    defaultMethod: String,
): DeliveryMethod {
    val contentSize = sanitized.toByteArray().size
    val hasAttachments = imageData != null || fileAttachments.isNotEmpty() || voiceBytes != null
    val configuredMethod =
        DeliveryMethod.entries.firstOrNull { method ->
            method.name.equals(defaultMethod, ignoreCase = true)
        } ?: DeliveryMethod.DIRECT
    return if (configuredMethod != DeliveryMethod.PROPAGATED &&
        !hasAttachments &&
        contentSize <= OPPORTUNISTIC_MAX_BYTES_HELPER
    ) {
        Log.d(HELPER_TAG, "Using OPPORTUNISTIC delivery (content: $contentSize bytes)")
        DeliveryMethod.OPPORTUNISTIC
    } else if (configuredMethod == DeliveryMethod.PROPAGATED) {
        DeliveryMethod.PROPAGATED
    } else {
        DeliveryMethod.DIRECT
    }
}

@Suppress("LongParameterList", "CyclomaticComplexMethod")
internal suspend fun buildFieldsJson(
    imageData: ByteArray?,
    imageFormat: String?,
    fileAttachments: List<FileAttachment> = emptyList(),
    voiceBytes: ByteArray? = null,
    voiceMode: Int? = network.columba.app.rns.api.util.LxmfFields.AM_OPUS_OGG,
    replyToMessageId: String? = null,
    reactions: Map<String, List<String>>? = null,
    cacheDir: java.io.File? = null,
    ioDispatcher: kotlinx.coroutines.CoroutineDispatcher = kotlinx.coroutines.Dispatchers.IO,
): String? {
    val hasImage = imageData != null && imageFormat != null
    val hasFiles = fileAttachments.isNotEmpty()
    val hasVoice = voiceBytes != null
    val hasReply = replyToMessageId != null
    val hasReactions = !reactions.isNullOrEmpty()
    val hasAnyContent = hasImage || hasFiles || hasVoice || hasReply || hasReactions

    if (!hasAnyContent) return null

    // Move hex encoding + file I/O (streamHexToFile) to background thread
    return kotlinx.coroutines.withContext(ioDispatcher) {
        val json = org.json.JSONObject()

        // Add image field (Field 6)
        if (hasImage && imageData != null) {
            if (cacheDir != null && imageData.size > STREAM_HEX_THRESHOLD) {
                val hexDir = java.io.File(cacheDir, OUTGOING_HEX_DIR).apply { mkdirs() }
                val hexFile = java.io.File(hexDir, "outgoing_img_${System.nanoTime()}.hex")
                imageData.streamHexToFile(hexFile)
                json.put("6", org.json.JSONObject().put("_file_ref", hexFile.absolutePath))
            } else {
                json.put("6", imageData.toHexString())
            }
        }

        // Add file attachments field (Field 5)
        if (hasFiles) {
            json.put("5", buildFileAttachmentsArray(fileAttachments, cacheDir))
        }

        if (hasVoice && voiceBytes != null) {
            json.put("7", org.json.JSONArray().put(checkNotNull(voiceMode)).put(voiceBytes.toHexString()))
        }

        // Add app extensions field (Field 16) for replies, reactions, and future features
        if (hasReply || hasReactions) {
            json.put("16", buildAppExtensions(replyToMessageId, reactions))
        }

        json.toString()
    }
}

private fun buildFileAttachmentsArray(
    fileAttachments: List<FileAttachment>,
    cacheDir: java.io.File?,
): org.json.JSONArray {
    val array = org.json.JSONArray()
    for ((i, attachment) in fileAttachments.withIndex()) {
        val obj = org.json.JSONObject()
        obj.put("filename", attachment.filename)
        obj.put("size", attachment.sizeBytes)
        if (cacheDir != null) {
            // Stream hex to disk to avoid OOM on large files
            val hexDir = java.io.File(cacheDir, OUTGOING_HEX_DIR).apply { mkdirs() }
            val hexFile = java.io.File(hexDir, "outgoing_${System.nanoTime()}_$i.hex")
            attachment.data.streamHexToFile(hexFile)
            obj.put("_data_ref", hexFile.absolutePath)
        } else {
            obj.put("data", attachment.data.toHexString())
        }
        array.put(obj)
    }
    return array
}

private fun buildAppExtensions(
    replyToMessageId: String?,
    reactions: Map<String, List<String>>?,
): org.json.JSONObject {
    val appExtensions = org.json.JSONObject()

    if (replyToMessageId != null) {
        appExtensions.put("reply_to", replyToMessageId)
    }

    if (!reactions.isNullOrEmpty()) {
        val reactionsObj = org.json.JSONObject()
        for ((emoji, senderHashes) in reactions) {
            val sendersArray = org.json.JSONArray()
            for (hash in senderHashes) {
                sendersArray.put(hash)
            }
            reactionsObj.put(emoji, sendersArray)
        }
        appExtensions.put("reactions", reactionsObj)
    }

    return appExtensions
}

/**
 * Efficient hex string conversion for ByteArray.
 * Uses a lookup table for O(n) performance instead of O(n * string allocation).
 */
private fun ByteArray.toHexString(): String {
    val hexChars = CharArray(size * 2)
    for (i in indices) {
        val v = this[i].toInt() and 0xFF
        hexChars[i * 2] = HEX_CHARS[v ushr 4]
        hexChars[i * 2 + 1] = HEX_CHARS[v and 0x0F]
    }
    return String(hexChars)
}

private val HEX_CHARS = "0123456789abcdef".toCharArray()

private fun resolveActualDestHash(
    receipt: network.columba.app.rns.api.model.MessageReceipt,
    fallbackHash: String,
): String =
    if (receipt.destinationHash.isNotEmpty()) {
        receipt.destinationHash.joinToString("") { "%02x".format(it) }
    } else {
        Log.w(HELPER_TAG, "Received empty destination hash from Python, falling back to original: $fallbackHash")
        fallbackHash
    }

/**
 * Merge an `(emoji, sender)` event into a target message's
 * `reactionsJson` aggregation blob.
 *
 * Shape: flat `{emoji: [senderHex, ...]}` — no field-16 wrapper since
 * the column is a dedicated DB surface, not an overload of the LXMF
 * fields map.
 *
 * Idempotent for the same `(emoji, sender)` pair (won't duplicate the
 * sender hash). Tolerant of malformed input — a JSON-unparseable
 * existing blob is reset to a fresh single-entry blob.
 */
@VisibleForTesting
internal fun mergeReactionIntoJson(
    reactionsJson: String?,
    emoji: String,
    senderHash: String,
): String {
    val json =
        if (reactionsJson.isNullOrEmpty()) {
            org.json.JSONObject()
        } else {
            try {
                org.json.JSONObject(reactionsJson)
            } catch (e: Exception) {
                Log.w(HELPER_TAG, "Failed to parse reactionsJson, creating new: ${e.message}")
                org.json.JSONObject()
            }
        }

    val senderList =
        if (json.has(emoji)) {
            json.getJSONArray(emoji)
        } else {
            org.json.JSONArray().also { json.put(emoji, it) }
        }

    var alreadyReacted = false
    for (i in 0 until senderList.length()) {
        if (senderList.optString(i) == senderHash) {
            alreadyReacted = true
            break
        }
    }
    if (!alreadyReacted) {
        senderList.put(senderHash)
    }

    return json.toString()
}

/**
 * Why a contact add/remove failed; the UI resolves the reason to a string
 * resource. [ContactToggleResult.Error.detail] (raw exception text) takes
 * precedence when present.
 */
enum class ContactToggleErrorReason {
    IDENTITY_NOT_AVAILABLE,
    UPDATE_FAILED,
    SAVE_FAILED,
    REMOVE_FAILED,
}

@StringRes
fun ContactToggleErrorReason.messageResource(): Int =
    when (this) {
        ContactToggleErrorReason.IDENTITY_NOT_AVAILABLE -> R.string.contact_toggle_identity_not_available
        ContactToggleErrorReason.UPDATE_FAILED -> R.string.contact_toggle_update_failed
        ContactToggleErrorReason.SAVE_FAILED -> R.string.contact_toggle_save_failed
        ContactToggleErrorReason.REMOVE_FAILED -> R.string.contact_toggle_remove_failed
    }

/**
 * Result of a contact toggle operation.
 */
sealed class ContactToggleResult {
    /** Contact was successfully added */
    data object Added : ContactToggleResult()

    /** Contact was successfully removed */
    data object Removed : ContactToggleResult()

    /**
     * Operation failed. The UI shows [detail] verbatim when present, otherwise
     * the localized string for [reason].
     */
    data class Error(
        val reason: ContactToggleErrorReason,
        val detail: String? = null,
    ) : ContactToggleResult()
}

/**
 * State for the image quality selection dialog.
 *
 * @property imageUri The URI of the image to be compressed
 * @property context The Android context for image processing
 * @property recommendedPreset The preset recommended based on link speed probe
 * @property transferTimeEstimates Map of preset to estimated transfer time string
 */
data class QualitySelectionState(
    val imageUri: Uri,
    val context: Context,
    val recommendedPreset: ImageCompressionPreset,
    val transferTimeEstimates: Map<ImageCompressionPreset, String?>,
)
