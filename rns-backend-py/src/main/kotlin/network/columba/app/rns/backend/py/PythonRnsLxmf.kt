package network.columba.app.rns.backend.py

import android.util.Log
import com.chaquo.python.PyObject
import com.chaquo.python.Python
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import network.columba.app.rns.api.RnsError
import network.columba.app.rns.api.RnsException
import network.columba.app.rns.api.RnsLxmf
import network.columba.app.rns.api.model.DeliveryMethod
import network.columba.app.rns.api.model.DeliveryStatusUpdate
import network.columba.app.rns.api.model.Destination
import network.columba.app.rns.api.model.DestinationType
import network.columba.app.rns.api.model.Direction
import network.columba.app.rns.api.model.IconAppearance
import network.columba.app.rns.api.model.Identity
import network.columba.app.rns.api.model.MessageReceipt
import network.columba.app.rns.api.model.PropagationState
import network.columba.app.rns.api.model.ReceivedMessage
import network.columba.app.rns.api.model.TransferPhase
import network.columba.app.rns.api.model.TransferProgressUpdate
import network.columba.app.rns.api.util.LxmfFields
import network.columba.app.rns.api.util.ReactionWireCodec
import network.columba.app.rns.api.util.hexToBytes
import network.columba.app.rns.api.util.toHex

internal enum class OutgoingTransferPollAction {
    WAIT,
    PUBLISH,
    STOP,
}

internal fun outgoingTransferPollAction(
    representation: Int?,
    state: Int,
): OutgoingTransferPollAction = when {
    representation == PythonRnsLxmf.LXMF_REPRESENTATION_RESOURCE -> OutgoingTransferPollAction.PUBLISH
    representation == PythonRnsLxmf.LXMF_REPRESENTATION_PACKET -> OutgoingTransferPollAction.STOP
    state in setOf(
        PythonRnsLxmf.LXMF_STATE_SENT,
        PythonRnsLxmf.LXMF_STATE_DELIVERED,
        PythonRnsLxmf.LXMF_STATE_REJECTED,
        PythonRnsLxmf.LXMF_STATE_CANCELLED,
        PythonRnsLxmf.LXMF_STATE_FAILED,
    ) -> OutgoingTransferPollAction.STOP
    else -> OutgoingTransferPollAction.WAIT
}

internal fun outgoingTransferPhase(state: Int): TransferPhase =
    if (state == PythonRnsLxmf.LXMF_STATE_SENDING) {
        TransferPhase.TRANSFERRING
    } else {
        TransferPhase.PREPARING
    }

/**
 * `RnsLxmf` over upstream Python LXMF, driven through Chaquopy.
 *
 * Follows the [PythonRnsCore] pattern template: every `suspend` method routes
 * through [pyResult] / [pyCall] so the GIL-holding PyObject calls run on
 * `Dispatchers.IO` and Chaquopy `PyException`s become typed [RnsError]s; the
 * observable flows are sourced from [PythonEventBridge]; where the exact
 * upstream call shape needs on-device iteration the method is an honest
 * best-effort with a `TODO(on-device)` marker — never a silent fake.
 *
 * The send path builds `LXMF.LXMessage(destination, source, ...)` from live
 * `RNS.Destination` PyObjects (recipient reconstructed from a recalled
 * `RNS.Identity`, source = [PythonRnsRuntime.localDestination]) and routes it
 * through `LXMRouter.handle_outbound(...)` — the same shape
 * `NativeRnsBackendImpl` uses against the Kotlin LXMF port.
 */
@Suppress("TooManyFunctions") // Mirrors the RnsLxmf contract surface 1:1.
class PythonRnsLxmf(
    private val runtime: PythonRnsRuntime,
    private val events: PythonEventBridge,
) : RnsLxmf {
    internal companion object {
        const val TAG = "PythonRnsLxmf"

        // LXMF.LXMessage delivery-method ints (LXMF/LXMessage.py).
        const val LXMF_METHOD_OPPORTUNISTIC = 0x01
        const val LXMF_METHOD_DIRECT = 0x02
        const val LXMF_METHOD_PROPAGATED = 0x03
        const val LXMF_REPRESENTATION_UNKNOWN = 0x00
        const val LXMF_REPRESENTATION_PACKET = 0x01
        const val LXMF_REPRESENTATION_RESOURCE = 0x02
        const val LXMF_STATE_OUTBOUND = 0x01
        const val LXMF_STATE_SENDING = 0x02
        const val LXMF_STATE_SENT = 0x04
        const val LXMF_STATE_DELIVERED = 0x08
        const val LXMF_STATE_REJECTED = 0xFD
        const val LXMF_STATE_CANCELLED = 0xFE
        const val LXMF_STATE_FAILED = 0xFF

        /** Bound on how long to wait for a recipient identity to resolve via a path request. */
        const val PATH_RESOLVE_TIMEOUT_MS = 10_000L
        const val PATH_RESOLVE_POLL_MS = 250L

        /** Live-poll cadence for upstream `propagation_transfer_state`. */
        const val PROPAGATION_POLL_INTERVAL_MS = 500L
        const val TRANSFER_POLL_INTERVAL_MS = 500L
    }

    /**
     * Backend-owned scope for fire-and-forget jobs (propagation poll loop).
     * Cancelled on stop via [PythonRnsRuntime] lifecycle — actually the
     * runtime doesn't expose a hook today, so the job dies naturally when
     * the process restarts. The single in-flight job is tracked in
     * [propagationPollJob] so a re-trigger / cancel can interrupt it.
     */
    private val backgroundScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var propagationPollJob: Job? = null

    /**
     * Propagation transfer-state stream. `replay = 1` so a late UI subscriber
     * immediately sees the current state; emissions are pushed from
     * [requestMessagesFromPropagationNode] / [getPropagationState].
     */
    private val _propagationStateFlow =
        MutableSharedFlow<PropagationState>(replay = 1, extraBufferCapacity = 8)
    override val propagationStateFlow: SharedFlow<PropagationState> =
        _propagationStateFlow.asSharedFlow()

    private val outgoingTransferProgress =
        MutableSharedFlow<TransferProgressUpdate>(replay = 8, extraBufferCapacity = 64)

    /** Mirrors `NativeRnsBackendImpl` — a polling hint with no LXMF-side effect on this backend. */
    @Volatile
    private var conversationActive: Boolean = false

    // ==================== Send ====================

    override suspend fun sendLxmfMessage(
        destinationHash: ByteArray,
        content: String,
        sourceIdentity: Identity,
        imageData: ByteArray?,
        imageFormat: String?,
        fileAttachments: List<Pair<String, ByteArray>>?,
    ): Result<MessageReceipt> =
        pyResult {
            runtime.requireRunning()
            val fields = buildFields(
                imageData = imageData,
                imageFormat = imageFormat,
                fileAttachments = fileAttachments,
            )
            dispatchLxmessage(
                destinationHash = destinationHash,
                content = content,
                fields = fields,
                desiredMethod = LXMF_METHOD_DIRECT,
            )
        }

    @Suppress("LongParameterList") // Mirrors the RnsLxmf.sendLxmfMessageWithMethod contract.
    override suspend fun sendLxmfMessageWithMethod(
        destinationHash: ByteArray,
        content: String,
        sourceIdentity: Identity,
        deliveryMethod: DeliveryMethod,
        tryPropagationOnFail: Boolean,
        imageData: ByteArray?,
        imageFormat: String?,
        fileAttachments: List<Pair<String, ByteArray>>?,
        replyToMessageId: String?,
        replyQuotedContent: String?,
        iconAppearance: IconAppearance?,
        extraFields: Map<Int, Any>?,
        threadId: ByteArray?,
    ): Result<MessageReceipt> =
        pyResult {
            runtime.requireRunning()
            val fields = buildFields(
                imageData = imageData,
                imageFormat = imageFormat,
                fileAttachments = fileAttachments,
                replyToMessageId = replyToMessageId,
                replyQuotedContent = replyQuotedContent,
                iconAppearance = iconAppearance,
                extraFields = extraFields,
                threadId = threadId,
            )
            // tryPropagationOnFail mirrors Sideband's `try_propagation_on_fail`
            // pattern: tag the LXMessage so the failure callback (in
            // `event_bridge.attach_lxmessage_callbacks`) rebuilds it as
            // PROPAGATED and re-routes through `handle_outbound` instead of
            // reporting failure. Upstream LXMF does not do the fallback
            // itself — the retry lives in the Python side of event_bridge so
            // it has direct access to the live LXMessage / LXMRouter.
            dispatchLxmessage(
                destinationHash = destinationHash,
                content = content,
                fields = fields,
                desiredMethod = lxmfMethodInt(deliveryMethod),
                tryPropagationOnFail = tryPropagationOnFail,
            )
        }

    override suspend fun sendReaction(
        destinationHash: ByteArray,
        targetMessageId: String,
        emoji: String,
        sourceIdentity: Identity,
    ): Result<MessageReceipt> =
        pyResult {
            runtime.requireRunning()
            // Canonical LXMF `fields[0x40] = {0x00: hashBytes, 0x01: emojiBytes}`
            // on an otherwise-empty message — the reactor is derived from the
            // message source on receive, so no `sender` is carried. Clean
            // cutover: we no longer write the legacy `0x10` dict. The shared
            // `ReactionWireCodec` produces the field map (ByteArray values);
            // `pyDict` converts it to a Python dict of `bytes`.
            val reactionFields =
                ReactionWireCodec.encodeReactionFields(targetMessageId, emoji)
                    ?: throw IllegalArgumentException(
                        "Invalid reaction target hash: ${targetMessageId.take(16)}",
                    )
            dispatchLxmessage(
                destinationHash = destinationHash,
                content = "",
                fields = pyDict(reactionFields),
                desiredMethod = LXMF_METHOD_OPPORTUNISTIC,
            )
        }

    /**
     * Build the recipient/source `RNS.Destination` PyObjects, construct an
     * `LXMF.LXMessage`, route it through `LXMRouter.handle_outbound`, and read
     * the resulting `.hash` back into a [MessageReceipt].
     *
     * `LXMessage.pack()` (which assigns `.hash`) runs inside `handle_outbound`,
     * so the hash is only valid to read afterwards.
     */
    // Each guard (no recipient identity / no source destination / unknown
    // method) throws a distinct typed RnsException; collapsing them would lose
    // the failure distinction the UI surfaces.
    @Suppress("ThrowsCount", "LongParameterList")
    private fun dispatchLxmessage(
        destinationHash: ByteArray,
        content: String,
        fields: PyObject,
        desiredMethod: Int,
        tryPropagationOnFail: Boolean = false,
    ): MessageReceipt {
        val router = runtime.lxmRouter
            ?: throw RnsException(RnsError.BackendNotReady)
        val recipientDest = resolveRecipientDestination(destinationHash)
        val sourceDest = runtime.localDestination
            ?: throw RnsException(RnsError.BackendNotReady)
        val originatingIdentityHash =
            runtime.localIdentity?.toModelIdentity()?.hash?.toHex()
                ?: throw RnsException(RnsError.BackendNotReady)

        // LXMF.LXMessage(destination, source, content, title, fields, desired_method)
        val lxmessage = runtime.lxmfModule.callAttr(
            "LXMessage",
            recipientDest,
            sourceDest,
            content,
            "",
            fields,
            desiredMethod,
        ) ?: throw RnsException(
            RnsError.Generic("LXMF.LXMessage construction returned None", null),
        )

        // Wire per-LXMessage delivery + failure callbacks BEFORE handle_outbound
        // so the Kotlin side learns when this message is delivered (the
        // OPPORTUNISTIC packet proof / DIRECT link ack) or fails. LXMF tracks
        // this per-LXMessage, not router-wide — without it the delivery-status
        // flow never updates for sent messages.
        //
        // `try_propagation_on_fail` only applies when the caller picked a
        // non-PROPAGATED method AND a propagation node is configured — the
        // event_bridge helper re-checks both before doing the retry dance,
        // but we skip wiring the retry hook for PROPAGATED sends here too so
        // the LXMessage isn't tagged unnecessarily.
        val tryPropagation = tryPropagationOnFail && desiredMethod != LXMF_METHOD_PROPAGATED
        runtime.eventBridge.callAttr(
            "attach_lxmessage_callbacks",
            lxmessage,
            events.onLxmfDelivered,
            events.onLxmfFailure,
            events.onLxmfRetryingPropagated,
            tryPropagation,
            originatingIdentityHash,
        )

        router.callAttr("handle_outbound", lxmessage)

        val hashBytes = lxmessage["hash"]?.toJava(ByteArray::class.java) ?: ByteArray(0)
        // handle_outbound() queues work on a Python thread. The representation is
        // still UNKNOWN here and becomes PACKET or RESOURCE when LXMessage.send() runs.
        startOutgoingTransferPoll(hashBytes.toHex(), lxmessage)
        return MessageReceipt(
            messageHash = hashBytes,
            timestamp = System.currentTimeMillis(),
            destinationHash = recipientDest["hash"]?.toJava(ByteArray::class.java)
                ?: destinationHash,
        )
    }

    override fun observeTransferProgress(): Flow<TransferProgressUpdate> =
        merge(outgoingTransferProgress.asSharedFlow(), incomingTransferProgress())

    private fun startOutgoingTransferPoll(messageHash: String, lxmessage: PyObject) {
        backgroundScope.launch {
            var last: TransferProgressUpdate? = null
            while (isActive) {
                val state = lxmessage.pyInt("state") ?: 0
                when (outgoingTransferPollAction(lxmessage.pyInt("representation"), state)) {
                    OutgoingTransferPollAction.WAIT -> {
                        delay(TRANSFER_POLL_INTERVAL_MS)
                        continue
                    }
                    OutgoingTransferPollAction.STOP -> break
                    OutgoingTransferPollAction.PUBLISH -> Unit
                }
                val update = runCatching { outgoingTransferUpdate(messageHash, lxmessage, state) }
                    .onFailure { Log.w(TAG, "Unable to read outgoing Resource progress", it) }
                    .getOrNull()
                if (update != null && update != last) {
                    outgoingTransferProgress.emit(update)
                    last = update
                }
                if (update?.isTerminal == true) break
                delay(TRANSFER_POLL_INTERVAL_MS)
            }
        }
    }

    private fun outgoingTransferUpdate(
        messageHash: String,
        lxmessage: PyObject,
        state: Int,
    ): TransferProgressUpdate {
        val resource = lxmessage["resource_representation"]?.takeUnless { it.isPythonNone() }
        val phase = when (state) {
            LXMF_STATE_SENT, LXMF_STATE_DELIVERED -> TransferPhase.COMPLETE
            LXMF_STATE_REJECTED, LXMF_STATE_CANCELLED, LXMF_STATE_FAILED -> TransferPhase.FAILED
            else -> outgoingTransferPhase(state)
        }
        val resourceProgress = if (phase == TransferPhase.TRANSFERRING) {
            outgoingResourceProgress(resource)
        } else {
            0.0
        }
        return TransferProgressUpdate(
            transferId = resource?.get("hash")?.toJava(ByteArray::class.java)?.toHex() ?: messageHash,
            messageHash = messageHash,
            direction = Direction.OUT,
            progress = resourceProgress.coerceIn(0.0, 1.0).toFloat(),
            phase = phase,
            totalBytes = resource?.pyLongCall("get_transfer_size"),
            deliveryMethod = lxmfDeliveryMethod(
                lxmessage.pyInt("desired_method") ?: lxmessage.pyInt("method"),
            ),
            currentAttempt = lxmessage.pyInt("delivery_attempts")
                ?.coerceAtMost(runtime.lxmRouter?.pyInt("MAX_DELIVERY_ATTEMPTS") ?: Int.MAX_VALUE),
            maxAttempts = runtime.lxmRouter?.pyInt("MAX_DELIVERY_ATTEMPTS"),
        )
    }

    /**
     * Overall progress of an outgoing (possibly split) RNS resource.
     *
     * Resources larger than RNS's MAX_EFFICIENT_SIZE transfer one segment at a
     * time over a CHAIN of Resource objects linked by `next_segment`. The
     * LXMessage's `resource_representation` stays pinned to the first segment
     * object, whose `get_progress()` freezes at 1/total_segments once segment
     * 1 concludes (e.g. a 6-segment file reports a stuck 16.7% for the whole
     * rest of the transfer). Walk the chain to the current tip and read its
     * progress, which already accounts for the previously completed segments.
     */
    private fun outgoingResourceProgress(resource: PyObject?): Double {
        var chain = resource ?: return 0.0
        var hops = 0
        while (hops < 128) {
            val next = runCatching { chain["next_segment"] }
                .getOrNull()
                ?.takeUnless { it.isPythonNone() } ?: break
            chain = next
            hops++
        }
        return runCatching { chain.pyDoubleCall("get_progress") }.getOrNull() ?: 0.0
    }

    /**
     * None-check that never invokes the object's `__str__`/`__repr__`.
     *
     * Chaquopy's `PyObject.toString()` calls Python's `str()`, and
     * `RNS.Resource.__str__` dereferences `self.link.link_id` - which throws
     * `AttributeError` once the segment's link is gone. That crash used to
     * kill the whole outgoing progress update (see the stuck progress bar),
     * so None checks on Resource objects must go through `repr()`, which is
     * the type default and never throws here.
     */
    private fun PyObject.isPythonNone(): Boolean =
        runCatching { repr() == "None" }.getOrDefault(false)

    private fun PyObject?.hasEntries(): Boolean {
        val value = this?.takeUnless { it.isPythonNone() } ?: return false
        val length =
            Python.getInstance().builtins
                .callAttr("len", value)
                .toJava(Int::class.javaObjectType) ?: 0
        return length > 0
    }

    private fun incomingTransferProgress(): Flow<TransferProgressUpdate> = flow {
        val previous = LinkedHashMap<String, TransferProgressUpdate>()
        while (kotlin.coroutines.coroutineContext.isActive) {
            val current = runCatching { readIncomingTransfers() }
                .onFailure { Log.w(TAG, "Unable to read inbound Resources", it) }
                .getOrNull()
            if (current != null) {
                val currentById = current.associateBy { it.transferId }
                current.forEach { update ->
                    if (previous[update.transferId] != update) emit(update)
                }
                previous.values
                    .filter { it.transferId !in currentById }
                    .forEach { emit(it.copy(progress = 1f, phase = TransferPhase.COMPLETE)) }
                previous.clear()
                previous.putAll(currentById)
            }
            delay(TRANSFER_POLL_INTERVAL_MS)
        }
    }

    private fun readIncomingTransfers(): List<TransferProgressUpdate> {
        val router = runtime.lxmRouter ?: return emptyList()
        val resources = router.callAttr("inbound_resources") ?: return emptyList()
        return resources.asList().mapNotNull { resource ->
            runCatching {
                val transferId = resource["hash"]?.toJava(ByteArray::class.java)?.toHex()
                    ?: return@runCatching null
                TransferProgressUpdate(
                    transferId = transferId,
                    messageHash = null,
                    sourceDestinationHash = resource.incomingSourceDestinationHash(),
                    direction = Direction.IN,
                    progress = resource.pyDoubleCall("get_progress").coerceIn(0.0, 1.0).toFloat(),
                    phase = TransferPhase.TRANSFERRING,
                    totalBytes = resource.pyLongCall("get_transfer_size"),
                    deliveryMethod = DeliveryMethod.DIRECT,
                )
            }.getOrNull()
        }
    }

    private fun PyObject.incomingSourceDestinationHash(): String? {
        val link = callAttr("get_link")?.takeUnless { it.toString() == "None" }
        val remoteIdentity =
            link?.callAttr("get_remote_identity")?.takeUnless { it.toString() == "None" }
        val destinationClass = runtime.rnsModule["Destination"]
        val fullName = "${LxmfFields.APP_NAME}.${LxmfFields.DELIVERY_ASPECT}"
        return if (remoteIdentity == null || destinationClass == null) {
            null
        } else {
            destinationClass.callAttr("hash_from_name_and_identity", fullName, remoteIdentity)
        }
            ?.toJava(ByteArray::class.java)
            ?.toHex()
    }

    private fun PyObject.pyInt(name: String): Int? =
        get(name)?.let { value ->
            runCatching { value.toJava(Int::class.javaObjectType) }.getOrNull()
                ?: runCatching { value.toJava(Long::class.javaObjectType).toInt() }.getOrNull()
        }

    private fun PyObject.pyDoubleCall(name: String): Double =
        callAttr(name)?.let { runCatching { it.toJava(Double::class.javaObjectType) }.getOrNull() } ?: 0.0

    private fun PyObject.pyLongCall(name: String): Long? =
        callAttr(name)?.takeUnless { it.toString() == "None" }?.let { value ->
            runCatching { value.toJava(Long::class.javaObjectType) }.getOrNull()
                ?: runCatching { value.toJava(Int::class.javaObjectType).toLong() }.getOrNull()
        }

    private fun lxmfDeliveryMethod(method: Int?): DeliveryMethod? = when (method) {
        LXMF_METHOD_OPPORTUNISTIC -> DeliveryMethod.OPPORTUNISTIC
        LXMF_METHOD_DIRECT -> DeliveryMethod.DIRECT
        LXMF_METHOD_PROPAGATED -> DeliveryMethod.PROPAGATED
        else -> null
    }

    /**
     * Resolve a recipient hash to a live LXMF-delivery `RNS.Destination`.
     *
     * Prefers the runtime cache, else recalls the `RNS.Identity` from RNS's
     * cache and reconstructs `RNS.Destination(identity, OUT, SINGLE, "lxmf",
     * "delivery")` — the same shape `NativeMessageSender` uses. If the identity
     * is not yet known a path is requested and we poll briefly.
     */
    internal fun resolveRecipientDestination(destinationHash: ByteArray): PyObject {
        val hex = destinationHash.toHex()
        return runtime.resolveDestination(hex) {
            val identityClass = runtime.rnsModule["Identity"] ?: error("RNS.Identity missing")
            val destClass = runtime.rnsModule["Destination"] ?: error("RNS.Destination missing")
            val hashPy = destinationHash.toPyBytes()

            var recipientIdentity = identityClass.callAttr("recall", hashPy)
            if (recipientIdentity == null) {
                Log.d(TAG, "Recipient identity not cached, requesting path for ${hex.take(16)}")
                transport().callAttr("request_path", hashPy)
                val deadline = System.currentTimeMillis() + PATH_RESOLVE_TIMEOUT_MS
                while (recipientIdentity == null && System.currentTimeMillis() < deadline) {
                    Thread.sleep(PATH_RESOLVE_POLL_MS)
                    recipientIdentity = identityClass.callAttr("recall", hashPy)
                }
            }
            recipientIdentity
                ?: throw RnsException(RnsError.IdentityNotFound(hex))

            // RNS.Destination(identity, Destination.OUT, Destination.SINGLE, "lxmf", "delivery")
            runtime.rnsModule.callAttr(
                "Destination",
                recipientIdentity,
                destClass["OUT"] ?: error("RNS.Destination.OUT missing"),
                destClass["SINGLE"] ?: error("RNS.Destination.SINGLE missing"),
                LxmfFields.APP_NAME,
                LxmfFields.DELIVERY_ASPECT,
            ) ?: throw RnsException(
                RnsError.Generic("RNS.Destination construction returned None for $hex", null),
            )
        }
    }

    /**
     * Assemble the LXMF field map as a real Python `dict` — same field shapes
     * as `NativeMessageSender.buildFields`.
     *
     * Chaquopy footgun: the nested image/attachment lists must be real Python
     * `list`s and the field map a real `dict`, or upstream LXMF sees a
     * non-iterable `ArrayList` when it packs `self.fields`.
     */
    @Suppress("LongParameterList") // Internal aggregation of the optional message extras.
    private fun buildFields(
        imageData: ByteArray? = null,
        imageFormat: String? = null,
        fileAttachments: List<Pair<String, ByteArray>>? = null,
        replyToMessageId: String? = null,
        replyQuotedContent: String? = null,
        iconAppearance: IconAppearance? = null,
        extraFields: Map<Int, Any>? = null,
        threadId: ByteArray? = null,
    ): PyObject {
        val fields = LinkedHashMap<Int, Any>()

        if (threadId != null && threadId.isNotEmpty()) {
            // Thread grouping key (threads-spec §4.2): fields[0x08] = raw
            // bytes (16B CSPRNG, reused for the thread's lifetime). Kept in
            // lockstep with NativeMessageSender; absent = Main.
            fields[LxmfFields.FIELD_THREAD] = threadId.toPyBytes()
        }

        if (imageData != null && imageFormat != null) {
            // FIELD_IMAGE: [format_string, image_bytes]
            fields[LxmfFields.FIELD_IMAGE] = listOf(imageFormat, imageData).toPyList()
        }

        if (!fileAttachments.isNullOrEmpty()) {
            // FIELD_FILE_ATTACHMENTS: [[name_str, data_bytes], ...]. The filename is a
            // `str`, matching upstream Sideband's `[basename, bytes]` shape (and the
            // sibling FIELD_IMAGE above, which sends its format as a str). Sideband and
            // older Columba render the name via `str(name)`, so a `bytes` filename
            // surfaces as its `b'...'` repr on the receiver — sending a `str` is the
            // interop-correct encoding. Kept in lockstep with NativeMessageSender.
            val attachments = fileAttachments.map { (name, data) ->
                listOf(name, data).toPyList()
            }
            fields[LxmfFields.FIELD_FILE_ATTACHMENTS] = attachments.toPyList()
        }

        if (replyToMessageId != null) {
            // MeshChatX-compatible reply format (`meshchat.py:16697`):
            //   fields[0x30] = raw 32-byte hash (NOT a hex string)
            //   fields[0x31] = optional UTF-8 quoted content
            // Saves ~32 bytes per reply vs the prior
            // `fields[0x10] = {reply_to: <hex>}` overload and cleanly
            // separates reply-target from the reactions field.
            val hashBytes = replyToMessageId.hexToBytes()
            if (hashBytes != null && hashBytes.isNotEmpty()) {
                fields[LxmfFields.FIELD_REPLY_HASH] = hashBytes.toPyBytes()
                replyQuotedContent?.takeIf { it.isNotEmpty() }?.let {
                    fields[LxmfFields.FIELD_REPLY_QUOTE] = it.toByteArray(Charsets.UTF_8).toPyBytes()
                }
            } else {
                Log.w(TAG, "replyToMessageId could not be hex-decoded: ${replyToMessageId.take(16)}")
            }
        }

        if (extraFields != null) {
            // Caller-supplied fields (telemetry, commands, custom meta). Plain
            // scalars/strings pass through; callers needing nested structures
            // pre-shape them.
            fields.putAll(extraFields)
        }

        if (iconAppearance != null) {
            // FIELD_ICON_APPEARANCE: [icon_name, fg_rgb_bytes, bg_rgb_bytes]
            fields[LxmfFields.FIELD_ICON_APPEARANCE] = listOf(
                iconAppearance.iconName,
                iconAppearance.foregroundColor.hexToBytes(),
                iconAppearance.backgroundColor.hexToBytes(),
            ).toPyList()
        }

        return pyDict(fields)
    }

    // ==================== Receive ====================

    override fun observeMessages(): Flow<ReceivedMessage> = events.messages

    override fun observeDeliveryStatus(): Flow<DeliveryStatusUpdate> = events.deliveryStatus

    // ==================== LXMF identity access ====================

    override suspend fun getLxmfIdentity(): Result<Identity> =
        pyResult {
            val identity = runtime.localIdentity
                ?: throw RnsException(RnsError.BackendNotReady)
            identity.toModelIdentity()
        }

    override suspend fun getLxmfDestination(): Result<Destination> =
        pyResult {
            val pyDest = runtime.localDestination
                ?: throw RnsException(RnsError.BackendNotReady)
            val identity = runtime.localIdentity?.toModelIdentity()
                ?: Identity(hash = ByteArray(0), publicKey = ByteArray(0), privateKey = null)
            val hash = pyDest["hash"]?.toJava(ByteArray::class.java) ?: ByteArray(0)
            Destination(
                hash = hash,
                hexHash = hash.toHex(),
                identity = identity,
                // The LXMF delivery destination is an inbound SINGLE destination
                // under app "lxmf" / aspect "delivery" (LXMRouter.register_delivery_identity).
                direction = Direction.IN,
                type = DestinationType.SINGLE,
                appName = LxmfFields.APP_NAME,
                aspects = listOf(LxmfFields.DELIVERY_ASPECT),
            )
        }

    // ==================== Propagation node ====================

    override suspend fun setOutboundPropagationNode(destHash: ByteArray?): Result<Unit> =
        pyResult {
            val router = runtime.lxmRouter
                ?: throw RnsException(RnsError.BackendNotReady)
            if (destHash != null) {
                // LXMRouter.set_outbound_propagation_node requires a real `bytes`
                // of exactly the truncated-hash length, else it raises ValueError.
                router.callAttr("set_outbound_propagation_node", destHash.toPyBytes())
            } else {
                // Upstream has no clear() — assigning the attribute back to None
                // is the documented way to drop the configured node. `put(k, null)`
                // is rejected by Chaquopy's Map<String, PyObject> view, so go
                // through Python's __setattr__.
                router.callAttr("__setattr__", "outbound_propagation_node", null)
            }
            Unit
        }

    override suspend fun getOutboundPropagationNode(): Result<String?> =
        pyResult {
            val router = runtime.lxmRouter
                ?: throw RnsException(RnsError.BackendNotReady)
            router.callAttr("get_outbound_propagation_node")
                ?.toJava(ByteArray::class.java)
                ?.toHex()
        }

    override suspend fun requestMessagesFromPropagationNode(
        identityPrivateKey: ByteArray?,
        maxMessages: Int,
    ): Result<PropagationState> =
        pyResult {
            val router = runtime.lxmRouter
                ?: throw RnsException(RnsError.BackendNotReady)
            // No external idle-guard. Upstream `LXMRouter.request_messages_from_propagation_node`
            // already handles being called while a previous request is in
            // flight — it re-uses the existing outbound link if alive, or
            // tears down + rebuilds if not. Matches `release/v0.10.x`'s
            // `reticulum_wrapper.request_messages_from_propagation_node`
            // shape, which has shipped without this guard since the
            // propagation feature went GA. An earlier port of Sideband's
            // `request_lxmf_sync` idle check was added here and turned out
            // to be load-bearing in the wrong direction: when upstream's
            // state machine got stuck at `PR_REQUEST_SENT` (propagation
            // node unresponsive, link silently lost), the guard permanently
            // locked out every retry — manual or periodic — until the
            // process restarted.

            // The sync runs as the identity that owns the delivery destination.
            // identityPrivateKey lets a caller sync as a different identity; if
            // supplied we reconstruct it, else use the live local identity.
            val syncIdentity = identityPrivateKey?.let { key ->
                val identityClass = runtime.rnsModule["Identity"] ?: error("RNS.Identity missing")
                identityClass.callAttr("from_bytes", key.toPyBytes())
            } ?: runtime.localIdentity
                ?: throw RnsException(RnsError.BackendNotReady)

            // A request may return before LXMF advances its state. Clear the prior terminal
            // result first so this request cannot inherit a cached count or failure.
            val previous = router["propagation_transfer_state"]?.toJava(Int::class.javaObjectType)
            if (previous != null && previous >= PropagationState.STATE_COMPLETE) {
                router.callAttr("acknowledge_sync_completion", true)
            }

            // LXMRouter.request_messages_from_propagation_node(identity, max_messages).
            // max_messages == 0 (PR_ALL_MESSAGES) means "all"; the contract's
            // default of 256 is passed through verbatim.
            router.callAttr("request_messages_from_propagation_node", syncIdentity, maxMessages)
            startPropagationPoll()
            readPropagationState(router).also { _propagationStateFlow.tryEmit(it) }
        }

    override suspend fun getPropagationState(): Result<PropagationState> =
        pyResult {
            val router = runtime.lxmRouter ?: return@pyResult PropagationState.IDLE
            readPropagationState(router).also { _propagationStateFlow.tryEmit(it) }
        }

    override suspend fun hasActiveTransfers(): Result<Boolean> =
        pyResult {
            val router = runtime.lxmRouter ?: return@pyResult false
            val propagationState = readPropagationState(router).state
            val propagationActive =
                propagationState != PropagationState.STATE_IDLE &&
                    propagationState != PropagationState.STATE_COMPLETE
            val pendingOutbound = router["pending_outbound"].hasEntries()
            val pendingInbound = router["pending_inbound"].hasEntries()
            val pendingDeferred = router["pending_deferred_stamps"].hasEntries()
            val processingInbound =
                router["processing_inbound"]?.toJava(Boolean::class.javaObjectType) == true
            val inboundResources = router.callAttr("inbound_resources").hasEntries()
            propagationActive ||
                pendingOutbound ||
                pendingInbound ||
                pendingDeferred ||
                processingInbound ||
                inboundResources
        }

    /**
     * Cancel an in-flight propagation sync.
     *
     * Calls upstream `LXMRouter.cancel_propagation_node_requests()` which
     * tears down `outbound_propagation_link` + resets the transfer state —
     * the hard cancel Sideband uses in `cancel_lxmf_sync`. Stops the
     * live-poll job and emits IDLE.
     */
    override suspend fun cancelMessageSync(): Result<Unit> =
        pyResult {
            propagationPollJob?.cancel()
            propagationPollJob = null
            val router = runtime.lxmRouter
            if (router != null) {
                router.callAttr("cancel_propagation_node_requests")
            }
            _propagationStateFlow.tryEmit(PropagationState.IDLE)
            Log.i(TAG, "Cancelled propagation sync")
        }

    /**
     * Spawn a coroutine that polls upstream `propagation_transfer_*` while
     * the sync is in transit, emitting each snapshot to
     * [_propagationStateFlow]. Stops when state >= COMPLETE or job cancelled.
     *
     * Upstream LXMF advances state on RNS internal threads (path-request
     * job, link establish/closed callbacks, Resource progress). Chaquopy
     * doesn't surface a state-change observer; polling is the simplest
     * portable bridge — same approach the kotlin backend uses.
     */
    private fun startPropagationPoll() {
        propagationPollJob?.cancel()
        propagationPollJob = backgroundScope.launch {
            try {
                while (isActive) {
                    val router = runtime.lxmRouter ?: break
                    val snap = readPropagationState(router)
                    _propagationStateFlow.tryEmit(snap)
                    if (snap.state >= PropagationState.STATE_COMPLETE) break
                    delay(PROPAGATION_POLL_INTERVAL_MS)
                }
            } finally {
                propagationPollJob = null
            }
        }
    }

    /**
     * Read LXMRouter's `propagation_transfer_*` attributes into a
     * [PropagationState]. The numeric `PR_*` codes 0..7 are mirrored 1:1 in
     * [PropagationState]'s companion; the `PR_*` failure codes (0xf0+) fall
     * through to a "failed" label with the raw code preserved.
     */
    private fun readPropagationState(router: PyObject): PropagationState {
        val stateCode = router["propagation_transfer_state"]
            ?.toJava(Int::class.javaObjectType) ?: PropagationState.STATE_IDLE
        val progress = router["propagation_transfer_progress"]
            ?.toJava(Double::class.javaObjectType)?.toFloat() ?: 0f
        // propagation_transfer_last_result is None until a transfer completes,
        // then it's the received-message count (or 0 on a clean empty sync).
        val lastResult = router["propagation_transfer_last_result"]
            ?.toJava(Int::class.javaObjectType)
        val confirmed = confirmedPropagationState(stateCode, lastResult)
        return PropagationState(
            state = confirmed,
            stateName = propagationStateName(confirmed),
            progress = progress,
            messagesReceived = lastResult ?: 0,
        )
    }

    private fun propagationStateName(stateCode: Int): String =
        when (stateCode) {
            PropagationState.STATE_IDLE -> "idle"
            PropagationState.STATE_PATH_REQUESTED -> "path_requested"
            PropagationState.STATE_LINK_ESTABLISHING -> "link_establishing"
            PropagationState.STATE_LINK_ESTABLISHED -> "link_established"
            PropagationState.STATE_REQUEST_SENT -> "request_sent"
            PropagationState.STATE_RECEIVING -> "receiving"
            PropagationState.STATE_RESPONSE_RECEIVED -> "response_received"
            PropagationState.STATE_COMPLETE -> "complete"
            // PR_NO_PATH / PR_LINK_FAILED / PR_TRANSFER_FAILED / PR_NO_IDENTITY_RCVD
            // / PR_NO_ACCESS / PR_FAILED — all 0xf0+ failure terminals.
            else -> "failed"
        }

    // ==================== Performance & limits ====================

    override fun setConversationActive(active: Boolean) {
        // Mirrors NativeRnsBackendImpl: upstream LXMF is callback-driven (the
        // event bridge pushes deliveries), so there is no polling cadence to
        // tighten. Kept as a light field write for parity / future use.
        conversationActive = active
        Log.d(TAG, "setConversationActive($active)")
    }

    override fun setIncomingMessageSizeLimit(limitKb: Int) {
        // event_bridge.py applies the cap in two places:
        //  - pre-transfer, on link-based (DIRECT) delivery: it mirrors the cap
        //    onto LXMF's own gate (LXMRouter.delivery_per_transfer_limit), so
        //    oversized resources are refused at advertisement time, before any
        //    bytes transfer (columba#1106 — previously this gate stayed at
        //    LXMF's built-in 1000 KB default and rejected every direct
        //    delivery over ~1 MB no matter what the user configured);
        //  - post-reassembly, for all methods (incl. opportunistic, which has
        //    no pre-transfer hook): a drop in the delivery callback, so
        //    oversized messages never reach the UI / storage.
        // `message_storage_limit` is NOT the right knob here — it bounds a
        // propagation *node's* served store, not inbound delivery.
        runCatching {
            runtime.eventBridge.callAttr("set_incoming_message_size_limit", limitKb)
        }.onFailure { Log.w(TAG, "setIncomingMessageSizeLimit($limitKb) failed", it) }
        Log.d(TAG, "setIncomingMessageSizeLimit: ${if (limitKb > 0) "${limitKb}KB" else "unlimited"}")
    }

    // ==================== Internal helpers ====================

    /** `RNS.Transport` — used statically by upstream RNS. */
    private fun transport(): PyObject =
        runtime.rnsModule["Transport"] ?: error("RNS.Transport not resolvable")

    private fun lxmfMethodInt(method: DeliveryMethod): Int =
        when (method) {
            DeliveryMethod.OPPORTUNISTIC -> LXMF_METHOD_OPPORTUNISTIC
            DeliveryMethod.DIRECT -> LXMF_METHOD_DIRECT
            DeliveryMethod.PROPAGATED -> LXMF_METHOD_PROPAGATED
        }

    /**
     * Kotlin `Map` -> real Python `dict`. Chaquopy maps a Java `Map` arg to a
     * Python `dict` on a plain `callAttr`, but LXMF stores `fields` and later
     * iterates/msgpacks it, so build a genuine `dict` up front. Nested values
     * that are themselves Kotlin collections are converted recursively.
     */
    private fun pyDict(map: Map<*, *>): PyObject {
        val builtins = Python.getInstance().builtins
        val dict = builtins.callAttr("dict")
        map.forEach { (key, value) ->
            dict.callAttr("__setitem__", key, toPyValue(value))
        }
        return dict
    }

    /**
     * Recursively convert Kotlin collections to Python list/dict; convert
     * `ByteArray` to Python `bytes`; pass scalars and already-built [PyObject]s
     * through unchanged.
     *
     * Branch order matters:
     *  - `is PyObject` MUST be first: Chaquopy's [PyObject] itself implements
     *    `Map`, so a pre-built PyObject value (e.g. the `.toPyList()` result
     *    `buildFields` stores for `FIELD_IMAGE` / `FIELD_FILE_ATTACHMENTS` /
     *    `FIELD_ICON_APPEARANCE`, or the `pyDict(...)` for `FIELD_REACTION`)
     *    would otherwise match `is Map<*, *>` and `pyDict` ⇄ `toPyValue` recurse
     *    until a StackOverflowError aborts the send.
     *  - `is ByteArray` before the collection branches: a raw `ByteArray` dict
     *    value crosses JNI as a `jarray('B')`, which `umsgpack` can't pack —
     *    convert it to real `bytes` (same fix `toPyList` applies to elements).
     */
    private fun toPyValue(value: Any?): Any? =
        when (value) {
            is PyObject -> value
            is ByteArray -> value.toPyBytes()
            is Map<*, *> -> pyDict(value)
            is List<*> -> value.map { toPyValue(it) }.toPyList()
            else -> value
        }

    /** `RNS.Identity` PyObject -> model. `.hash` is an attribute; keys are getters. */
    private fun PyObject.toModelIdentity(): Identity {
        val hash = this["hash"]?.toJava(ByteArray::class.java) ?: ByteArray(0)
        val pub = runCatching { callAttr("get_public_key")?.toJava(ByteArray::class.java) }
            .getOrNull() ?: ByteArray(0)
        val prv = runCatching { callAttr("get_private_key")?.toJava(ByteArray::class.java) }
            .getOrNull()
        return Identity(hash = hash, publicKey = pub, privateKey = prv)
    }
}

// LXMF writes COMPLETE before the count. Keep polling during that window.
internal fun confirmedPropagationState(stateCode: Int, lastResult: Int?): Int =
    if (stateCode == PropagationState.STATE_COMPLETE && lastResult == null) {
        PropagationState.STATE_RESPONSE_RECEIVED
    } else {
        stateCode
    }
