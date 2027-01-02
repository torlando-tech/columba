package network.columba.app.rns.backend.py

import android.util.Log
import com.chaquo.python.PyObject
import network.columba.app.rns.api.util.hexToBytes
import network.columba.app.rns.api.util.toHex
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import network.columba.app.rns.api.RnsCore
import network.columba.app.rns.api.RnsError
import network.columba.app.rns.api.RnsException
import network.columba.app.rns.api.model.AnnounceEvent
import network.columba.app.rns.api.model.ConversationLinkResult
import network.columba.app.rns.api.model.Destination
import network.columba.app.rns.api.model.DestinationType
import network.columba.app.rns.api.model.Direction
import network.columba.app.rns.api.model.Identity
import network.columba.app.rns.api.model.Link
import network.columba.app.rns.api.model.LinkEvent
import network.columba.app.rns.api.model.LinkSpeedProbeResult
import network.columba.app.rns.api.model.LinkStatus
import network.columba.app.rns.api.model.NetworkStatus
import network.columba.app.rns.api.model.PacketReceipt
import network.columba.app.rns.api.model.PacketType
import network.columba.app.rns.api.model.ReceivedPacket
import network.columba.app.rns.api.model.ReticulumConfig
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * `RnsCore` over upstream Python RNS, driven through Chaquopy.
 *
 * This is the **pattern template** for the other `PythonRns*` sub-impls:
 *  - every `suspend` method routes through [pyResult] / [pyCall] so PyObject
 *    calls run on `Dispatchers.IO` and Chaquopy `PyException`s become typed
 *    [RnsError]s;
 *  - live upstream objects (`RNS.Identity` / `RNS.Destination` / `RNS.Link`)
 *    live in [PythonRnsRuntime]'s registries, keyed by the hash/handle that
 *    crosses the AIDL seam;
 *  - observable flows are sourced from [PythonEventBridge];
 *  - where the upstream call shape needs on-device iteration the method is an
 *    honest stub with a `TODO(on-device)` marker — never a silent fake.
 */
@Suppress("TooManyFunctions") // Mirrors the RnsCore contract surface 1:1.
class PythonRnsCore(
    private val runtime: PythonRnsRuntime,
    private val events: PythonEventBridge,
    /**
     * Returns the durable `blocked_peers` destination hashes for the active
     * identity. Injected by the host (`HostBackendModule`) so this backend
     * module keeps no compile-time dependency on the database: the durable
     * block authority lives in host/app, while the router mutation lock lives
     * here. [initialize] applies the saved ignores inside that lock, before
     * delivery callbacks are wired.
     */
    private val blockedDestinationsProvider: suspend () -> Set<String> = { emptySet() },
) : RnsCore {
    private companion object {
        const val TAG = "PythonRnsCore"
        // Conversation-link + probe timing knobs (mirrors v0.10.x
        // `establish_link` / `probe_link_speed`).

        /** Max time we wait for a path to appear during a probe (ms). */
        const val PATH_WAIT_MS = 5_000L

        /** Poll interval while waiting for a path (ms). */
        const val PATH_POLL_MS = 100L

        /** Poll interval while waiting for link establishment (ms). */
        const val LINK_POLL_MS = 100L

        /** Lower bound on the link-establishment wait — guards against
         *  tiny caller timeouts that would race the link setup. */
        const val MIN_LINK_WAIT_MS = 1_000L
    }

    private val _networkStatus = MutableStateFlow<NetworkStatus>(NetworkStatus.SHUTDOWN)
    override val networkStatus: StateFlow<NetworkStatus> = _networkStatus.asStateFlow()

    private val _networkChangeAnnounceEvents = MutableSharedFlow<Long>(extraBufferCapacity = 1)
    override val networkChangeAnnounceEvents: SharedFlow<Long> = _networkChangeAnnounceEvents.asSharedFlow()

    /** Monotonic handle ids for live `RNS.Link` objects (mirrors `:rns-ipc` HandleRegistry). */
    private val linkHandleSeq = AtomicLong(1)

    /**
     * Local identity/blackhole sets. Destination blocks are NOT kept here:
     * they are enforced by the LXMF router's own in-memory `ignored_list`
     * (see [blockDestination]). [initialize] rebuilds it from the durable
     * `blocked_peers` table via [blockedDestinationsProvider] — inside
     * [blockStateLock], before delivery callbacks are wired.
     */
    private val blockedIdentities = ConcurrentHashMap.newKeySet<String>()
    private val blackholedIdentities = ConcurrentHashMap.newKeySet<String>()

    // Serializes ignore-list mutations: the dedupe check + append in
    // blockDestination, the guarded removal in unblockDestination, and the
    // initialize-time rebuild must not interleave — pyResult hops to
    // Dispatchers.IO, so two concurrent block callers of the same peer could
    // otherwise both observe count 0 and double-append (upstream
    // `unignore_destination` removes only one occurrence).
    private val blockStateLock = Mutex()

    // ==================== Initialization & lifecycle ====================

    // catch(Throwable) is intentional: any failure crossing the Python/Chaquopy
    // boundary must flip networkStatus to ERROR before re-throwing.
    @Suppress("TooGenericExceptionCaught")
    override suspend fun initialize(config: ReticulumConfig): Result<Unit> =
        pyResult {
            if (runtime.isRunning) {
                if (!runtime.hasAppliedEquivalentTo(config)) {
                    Log.w(TAG, "initialize() called while already running with different interfaces — rejecting")
                    throw RnsException(RnsError.RunningConfigConflict)
                }
                Log.i(TAG, "initialize() called while already running with matching interfaces — ignoring")
                applySavedBlockedDestinations()
                wireRunningStack()
                return@pyResult Unit
            }
            _networkStatus.value = NetworkStatus.INITIALIZING
            try {
                runtime.start(config)
                // Rebuild the router's in-memory ignored_list from the durable
                // blocked_peers table BEFORE delivery callbacks are wired:
                // no message from a blocked peer can reach any consumer during
                // backend (re)start.
                applySavedBlockedDestinations()
                runCatching { cleanupOrphanedInterfaces(runtime) }
                    .onFailure { Log.w(TAG, "Orphaned interface cleanup failed after start", it) }
                wireRunningStack()
            } catch (e: RnsException) {
                if (e.error is RnsError.RunningConfigConflict) {
                    // Another initializer won the race; the winning stack is
                    // still live, so the backend status remains READY.
                    _networkStatus.value = NetworkStatus.READY
                } else {
                    _networkStatus.value = NetworkStatus.ERROR(e.message ?: "Python RNS init failed")
                }
                throw e
            } catch (e: Throwable) {
                _networkStatus.value = NetworkStatus.ERROR(e.message ?: "Python RNS init failed")
                throw e
            }
        }

    /**
     * Re-applies the durable blocked-peer rows (active identity) to the live
     * router's `ignored_list`, inside [blockStateLock].
     *
     * The read and the append share the same critical section every live
     * block/unblock RPC takes. Block/unblock flows commit the durable row
     * before calling the lock-serialized RPC, so whichever order the core
     * section and the user RPC acquire the lock, the final router list
     * matches the durable table: a stale append of a peer the user just
     * unblocked is removed by that user's later RPC, and a re-block is
     * re-applied or already appended. Delivery callbacks are wired only
     * after this, so blocked messages cannot leak during (re)start.
     *
     * Best-effort: provider or per-hash apply failures are logged and
     * initialization continues without the affected ignores.
     */
    private suspend fun applySavedBlockedDestinations() {
        val router = runtime.lxmRouter
        if (router == null) {
            Log.w(TAG, "LXMRouter unavailable at initialize — skipping saved blocked destinations")
            return
        }
        blockStateLock.withLock {
            val saved =
                try {
                    blockedDestinationsProvider()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Could not read saved blocked destinations at initialize — skipping", e)
                    return@withLock
                }
            if (saved.isEmpty()) return@withLock
            val ignoredList = router["ignored_list"]
            if (ignoredList == null) {
                Log.w(TAG, "LXMRouter.ignored_list missing — skipping saved blocked destinations")
                return@withLock
            }
            saved.forEach { destinationHashHex ->
                try {
                    val hashPy = destinationHashHex.hexToBytes().toPyBytes()
                    if (ignoredList.callAttr("count", hashPy).toJava(Int::class.java) == 0) {
                        router.callAttr("ignore_destination", hashPy)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to restore ignore for ${destinationHashHex.take(16)}… at initialize", e)
                }
            }
        }
    }

    private fun wireRunningStack() {
        // Attach the Kotlin event sinks now that the Reticulum instance +
        // LXMRouter are live (event_bridge.register_callbacks needs both). This
        // is the bridge from upstream RNS/LXMF callbacks into the same SharedFlows
        // the kotlin backend uses.
        runtime.wireEventBridge(
            onAnnounce = events.onAnnounce,
            onPacket = events.onPacket,
            onLinkEvent = events.onLinkEvent,
            onLxmfDelivery = events.onLxmfDelivery,
            onLxmfFailure = events.onLxmfFailure,
            onRNodeAvailability = events.onRNodeAvailability,
        )
        // LXST telephony setup is host-side: PythonCallManager observes this
        // networkStatus flow and runs setup() on READY.
        _networkStatus.value = NetworkStatus.READY
    }

    override suspend fun shutdown(): Result<Unit> =
        pyResult {
            runtime.stop()
            _networkStatus.value = NetworkStatus.SHUTDOWN
        }

    // ==================== Identity management ====================

    override suspend fun createIdentity(): Result<Identity> =
        pyResult {
            val pyId = runtime.rnsModule.callAttr("Identity")
            pyId.toModelIdentity().also { runtime.identities[it.hash.toHex()] = pyId }
        }

    override suspend fun loadIdentity(path: String): Result<Identity> =
        pyResult {
            val identityClass = runtime.rnsModule["Identity"] ?: error("RNS.Identity missing")
            val pyId = identityClass.callAttr("from_file", path)
                ?: throw RnsException(RnsError.Generic("Identity.from_file returned None for $path", null))
            pyId.toModelIdentity().also { runtime.identities[it.hash.toHex()] = pyId }
        }

    override suspend fun saveIdentity(identity: Identity, path: String): Result<Unit> =
        pyResult {
            resolveIdentity(identity).callAttr("to_file", path)
            Unit
        }

    override suspend fun recallIdentity(hash: ByteArray): Identity? =
        pyCall {
            runtime.identities[hash.toHex()]?.let { return@pyCall it.toModelIdentity() }
            val identityClass = runtime.rnsModule["Identity"] ?: return@pyCall null
            val recalled = identityClass.callAttr("recall", hash.toPyBytes()) ?: return@pyCall null
            recalled.toModelIdentity().also { runtime.identities[it.hash.toHex()] = recalled }
        }

    override suspend fun createIdentityWithName(displayName: String): Map<String, Any> =
        pyCall {
            val pyId = runtime.rnsModule.callAttr("Identity")
            val model = pyId.toModelIdentity()
            runtime.identities[model.hash.toHex()] = pyId
            // Contract: callers hand `key_data` to IdentityKeyProvider for
            // Keystore-wrapped storage — the raw key never touches disk here.
            buildIdentityResult(pyId, model, displayName)
        }

    override suspend fun importIdentityFile(fileData: ByteArray, displayName: String): Map<String, Any> =
        pyCall {
            val identityClass = runtime.rnsModule["Identity"] ?: error("RNS.Identity missing")
            // RNS identity files are the raw private-key bytes (Identity.to_file
            // writes get_private_key()). from_bytes reconstructs the keypair.
            val pyId = identityClass.callAttr("from_bytes", fileData.toPyBytes())
                ?: throw RnsException(RnsError.Generic("Identity.from_bytes returned None", null))
            val model = pyId.toModelIdentity()
            runtime.identities[model.hash.toHex()] = pyId
            buildIdentityResult(pyId, model, displayName)
        }

    /**
     * Assemble the map returned by create/import identity calls.
     *
     * Must match the kotlin backend's [NativeRnsBackendImpl.buildIdentityResult]
     * key shape — `IdentityManagerViewModel` reads the same keys regardless of
     * which backend is active, and previously this function returned `hash_hex`
     * (vs the VM's expected `identity_hash`), causing every import to fail
     * silently with "No identity_hash in result" surfaced only to the UI
     * dialog (no logcat).
     *
     * `destination_hash` is the deterministic LXMF delivery destination hash for
     * this identity. Identity creation/import must work before Reticulum and
     * `RNS.Transport` are initialized, which is required by the cloud-restore
     * unlock flow. Compute it through Reticulum's pure hash helper instead of
     * constructing `RNS.Destination(...)`, whose constructor registers with the
     * live Transport and fails when `Transport.owner` is absent. The runtime
     * creates the real delivery destination later during normal initialization.
     * The kotlin backend computes the same hash locally via
     * `NativeDestination.create(..., "lxmf", "delivery")`.
     */
    private fun buildIdentityResult(
        pyId: PyObject,
        model: Identity,
        displayName: String,
    ): Map<String, Any> {
        val destClass = runtime.rnsModule["Destination"] ?: error("RNS.Destination missing")
        val destinationHashHex =
            destClass
                .callAttr(
                    "hash_from_name_and_identity",
                    "lxmf.delivery",
                    pyId,
                ).toJava(ByteArray::class.java)
                .toHex()
        return mapOf(
            "success" to true,
            "identity_hash" to model.hash.toHex(),
            "destination_hash" to destinationHashHex,
            "display_name" to displayName,
            "public_key" to model.publicKey,
            "key_data" to (model.privateKey ?: ByteArray(0)),
            // Empty path signals "no file on disk" to callers that still read
            // LocalIdentityEntity.filePath — the key is Keystore-wrapped in the
            // Room blob via IdentityKeyProvider, no plaintext on disk.
            "file_path" to "",
        )
    }

    override suspend fun exportIdentityFile(keyData: ByteArray, filePath: String): ByteArray =
        pyCall {
            val identityClass = runtime.rnsModule["Identity"] ?: error("RNS.Identity missing")
            val pyId = identityClass.callAttr("from_bytes", keyData.toPyBytes())
                ?: throw RnsException(RnsError.Generic("Identity.from_bytes returned None", null))
            pyId.callAttr("to_file", filePath)
            // The exported file is the raw private key — return it so the caller
            // can hand it to the system share sheet.
            keyData
        }

    override suspend fun getFullIdentityKey(): ByteArray? =
        pyCall {
            runtime.localIdentity?.callAttr("get_private_key")?.toJava(ByteArray::class.java)
        }

    // ==================== Destination management ====================

    // Spread is required: RNS.Destination(identity, dir, type, app_name, *aspects)
    // is variadic in `aspects`, whose count is only known at runtime.
    @Suppress("SpreadOperator")
    override suspend fun createDestination(
        identity: Identity,
        direction: Direction,
        type: DestinationType,
        appName: String,
        aspects: List<String>,
    ): Result<Destination> =
        pyResult {
            val destClass = runtime.rnsModule["Destination"] ?: error("RNS.Destination missing")
            val pyIdentity = resolveIdentity(identity)
            // RNS.Destination(identity, direction, type, app_name, *aspects)
            val args = buildList<Any> {
                add(pyIdentity)
                add(destClass[directionConst(direction)] ?: error("bad direction"))
                add(destClass[typeConst(type)] ?: error("bad dest type"))
                add(appName)
                addAll(aspects)
            }
            val pyDest = resolveCreatedDestination(
                direction,
                type,
                appName,
                aspects,
                pyIdentity,
            ) {
                runtime.rnsModule.callAttr("Destination", *args.toTypedArray())
            }
            val model = pyDest.toModelDestination(identity, direction, type, appName, aspects)
            runtime.cacheDestination(model.hexHash, pyDest)
            model
        }

    internal fun resolveCreatedDestination(
        direction: Direction,
        type: DestinationType,
        appName: String,
        aspects: List<String>,
        identity: PyObject,
        create: () -> PyObject,
    ): PyObject = if (isOutboundLxmfDelivery(direction, type, appName, aspects)) {
        runtime.resolveDestination("lxmf.delivery", identity, create)
    } else {
        create()
    }

    @Suppress("ComplexCondition")
    private fun isOutboundLxmfDelivery(
        direction: Direction,
        type: DestinationType,
        appName: String,
        aspects: List<String>,
    ): Boolean =
        direction == Direction.OUT &&
            type == DestinationType.SINGLE &&
            appName == "lxmf" &&
            aspects == listOf("delivery")

    override suspend fun announceDestination(destination: Destination, appData: ByteArray?): Result<Unit> =
        pyResult {
            val pyDest = runtime.cachedDestination(destination.hexHash)
                ?: throw RnsException(RnsError.IdentityNotFound(destination.hexHash))
            if (appData != null) {
                pyDest.callAttr("announce", appData.toPyBytes())
            } else {
                pyDest.callAttr("announce")
            }
            Unit
        }

    override suspend fun triggerAutoAnnounce(displayName: String): Result<Unit> =
        pyResult {
            // Resolve the router first: the delivery destination we rename
            // must be the one THIS router announces, so the name lands on the
            // exact destination about to broadcast it (not a stale module-level
            // router copy).
            val router = runtime.lxmRouter
                ?: throw RnsException(RnsError.BackendNotReady)
            // The LXMF delivery destination is the one that carries displayName
            // in its app data. `get_announce_app_data` reads the destination's
            // `display_name` attribute live when it builds app data, so apply
            // the fresh name first, then re-announce - otherwise a re-announce
            // re-broadcasts the name frozen at registration (backend start).
            // An identity switch restarts the service (re-registering with the
            // new name), but a display-name *edit* only reaches this path, so
            // honouring the parameter is what makes the next announce current.
            val applied = runCatching {
                runtime.eventBridge
                    .callAttr("set_display_name", displayName, router)
                    .toJava(Boolean::class.javaObjectType) == true
            }.onFailure {
                Log.w(TAG, "Failed to apply display name before re-announce: ${it.message}")
            }.getOrDefault(false)
            if (!applied) {
                // Fail closed: without the fresh name we'd re-announce stale,
                // which is exactly the bug. Surface an error instead.
                throw RnsException(RnsError.Generic(
                    message = "No delivery destination to apply display name to",
                    stackTraceText = null,
                ))
            }
            // Re-announce it through the router.
            router.callAttr("announce", runtime.localDestination?.get("hash"))
            // Keep lxst.telephony announced on the same cadence as
            // lxmf.delivery so inbound callers can resolve a fresh path
            // (PythonCallManager installs this hook in setup()).
            runtime.onLxmfReannounce?.invoke()
            Unit
        }

    override fun recordNetworkChangeAnnounce(timestampMs: Long) {
        _networkChangeAnnounceEvents.tryEmit(timestampMs)
    }

    // ==================== Packet operations ====================

    override suspend fun sendPacket(
        destination: Destination,
        data: ByteArray,
        packetType: PacketType,
    ): Result<PacketReceipt> =
        pyResult {
            val pyDest = runtime.cachedDestination(destination.hexHash)
                ?: throw RnsException(RnsError.IdentityNotFound(destination.hexHash))
            val pyPacket = runtime.rnsModule.callAttr("Packet", pyDest, data.toPyBytes())
            val receipt = pyPacket.callAttr("send")
            val hashBytes = pyPacket["packet_hash"]?.toJava(ByteArray::class.java) ?: ByteArray(0)
            PacketReceipt(
                hash = hashBytes,
                delivered = receipt?.toJava(Boolean::class.javaObjectType) ?: false,
                timestamp = System.currentTimeMillis(),
            )
        }

    override fun observePackets(): Flow<ReceivedPacket> = events.packets

    // ==================== Link operations ====================

    override suspend fun establishLink(destination: Destination): Result<Link> =
        pyResult {
            val pyDest = runtime.cachedDestination(destination.hexHash)
                ?: throw RnsException(RnsError.IdentityNotFound(destination.hexHash))
            val pyLink = runtime.rnsModule.callAttr("Link", pyDest)
            val handle = linkHandleSeq.getAndIncrement()
            runtime.links[handle] = pyLink
            Link(
                id = handle.toString(),
                destination = destination,
                status = LinkStatus.PENDING,
                establishedAt = System.currentTimeMillis(),
                rtt = null,
            )
        }

    override suspend fun closeLink(link: Link): Result<Unit> =
        pyResult {
            val handle = link.id.toLongOrNull()
            val pyLink = handle?.let { runtime.links.remove(it) }
                ?: throw RnsException(RnsError.Generic("Unknown link handle ${link.id}", null))
            pyLink.callAttr("teardown")
            Unit
        }

    override suspend fun sendOverLink(link: Link, data: ByteArray): Result<Unit> =
        pyResult {
            val handle = link.id.toLongOrNull()
            val pyLink = handle?.let { runtime.links[it] }
                ?: throw RnsException(RnsError.Generic("Unknown link handle ${link.id}", null))
            runtime.rnsModule.callAttr("Packet", pyLink, data.toPyBytes()).callAttr("send")
            Unit
        }

    override fun observeLinks(): Flow<LinkEvent> = events.links

    // ==================== Path & transport ====================

    override suspend fun hasPath(destinationHash: ByteArray): Boolean =
        pyCall {
            if (isSharedClientInstance()) {
                val hash = destinationHash.toHex()
                readSharedPathTable().entries.any { it.hash == hash }
            } else {
                transport().callAttr("has_path", destinationHash.toPyBytes())
                    ?.toJava(Boolean::class.javaObjectType) ?: false
            }
        }

    override suspend fun requestPath(destinationHash: ByteArray): Result<Unit> =
        pyResult {
            transport().callAttr("request_path", destinationHash.toPyBytes())
            Unit
        }

    override suspend fun persistTransportData() {
        // Upstream RNS persists path tables on its own cadence + on exit_handler.
        // There is no public per-call flush hook; nothing to do here.
        Log.d(TAG, "persistTransportData: no-op (RNS persists internally)")
    }

    override suspend fun getHopCount(destinationHash: ByteArray): Int? =
        pyCall {
            if (isSharedClientInstance()) {
                val hash = destinationHash.toHex()
                return@pyCall readSharedPathTable().entries.firstOrNull { it.hash == hash }?.hops
            }
            val t = transport()
            if (t.callAttr("has_path", destinationHash.toPyBytes())
                    ?.toJava(Boolean::class.javaObjectType) != true
            ) {
                return@pyCall null
            }
            t.callAttr("hops_to", destinationHash.toPyBytes())?.toJava(Int::class.javaObjectType)
        }

    override suspend fun getNextHopInterfaceName(destinationHash: ByteArray): String? =
        pyCall {
            if (isSharedClientInstance()) {
                return@pyCall readNextHopSnapshot(destinationHash.toHex()).name
            }
            val transport = transport()
            val pyHash = destinationHash.toPyBytes()

            // Strategy 1 — Standard `RNS.Transport.next_hop_interface` lookup.
            // Returns the interface the destination's path is cached on.
            // For AutoInterface, the path-table stores the per-peer
            // `AutoInterfacePeer` (a subclass whose `.name` attribute is
            // empty — its `__str__` carries the useful `wlan0/fe80::…`
            // info instead). For everything else `.name` is populated.
            val rawIface = transport.callAttr("next_hop_interface", pyHash)
            val name1 = rawIface?.let { pyInterfaceName(it) }
            if (name1 != null) return@pyCall name1

            // Strategy 2 — Fall back to `LXMRouter.outbound_propagation_link`
            // when querying the configured propagation node. The link is
            // long-lived and reused across syncs; its `attached_interface`
            // is the interface the propagation packets physically travel
            // over even when `path_table[prop_node_hash]` happens to be
            // empty.
            val router = runtime.lxmRouter ?: return@pyCall null
            val propNode = runCatching {
                router.callAttr("get_outbound_propagation_node")
                    ?.toJava(ByteArray::class.java)
            }.getOrNull()
            if (propNode == null || !propNode.contentEquals(destinationHash)) {
                return@pyCall null
            }
            val propLink = router["outbound_propagation_link"]?.takeIf { it.toString() != "None" }
                ?: return@pyCall null
            val attached = propLink["attached_interface"]?.takeIf { it.toString() != "None" }
                ?: return@pyCall null
            pyInterfaceName(attached)
        }

    /**
     * Best-effort interface-name extraction from a Python `Interface`-like
     * object. Tries `.name` first (set by classes that override it —
     * `AutoInterface`, `TCPInterface`, `RNodeInterface`, …); falls back to
     * `__str__()` (always set, includes useful disambiguators like
     * `wlan0/fe80::…` for `AutoInterfacePeer`); finally to the class name.
     * Returns null only when the input is null or every accessor yielded
     * blank / `"None"`.
     *
     * Necessary because Reticulum's `AutoInterfacePeer` doesn't set
     * `self.name` — its `__init__` only sets `self.ifname` + `self.addr`.
     * Reading `.name` returns the Interface base class's empty default,
     * so the original one-liner `.get("name")?.toString()` always
     * produced null for propagation-link traffic on AutoInterface.
     */
    private fun pyInterfaceName(iface: com.chaquo.python.PyObject): String? {
        val nameAttr = iface.get("name")?.toString()?.takeIf { it.isNotBlank() && it != "None" }
        if (nameAttr != null) return nameAttr
        val strRepr = iface.toString().takeIf { it.isNotBlank() && it != "None" }
        if (strRepr != null) return strRepr
        return iface.callAttr("__class__")?.get("__name__")
            ?.toString()
            ?.takeIf { it.isNotBlank() && it != "None" }
    }

    override suspend fun getPathTableHashes(): List<String> =
        pyCall {
            if (isSharedClientInstance()) {
                return@pyCall readSharedPathTable().entries.map { it.hash }
            }
            runCatching {
                val keys = transport()["path_table"]?.callAttr("keys") ?: return@pyCall emptyList()
                // Materialise the dict_keys view into a real list before asList().
                runtime.python.builtins.callAttr("list", keys)
                    .asList()
                    .map { it.toJava(ByteArray::class.java).toHex() }
            }.getOrElse {
                Log.w(TAG, "getPathTableHashes failed", it)
                emptyList()
            }
        }

    override suspend fun probeLinkSpeed(
        destinationHash: ByteArray,
        timeoutSeconds: Float,
        deliveryMethod: String,
    ): LinkSpeedProbeResult =
        pyCall {
            // Mirrors release/v0.10.x reticulum_wrapper.probe_link_speed:
            //  1. Propagated mode → look at outbound_propagation_link +
            //     backchannel_links for measured rates; otherwise return
            //     success+heuristics (next-hop bitrate, hops).
            //  2. Direct mode → reuse an existing direct/backchannel link
            //     if one is ACTIVE, else establish a fresh link inline.
            //  3. Always fall back to success+heuristics when we have
            //     hops or next-hop bitrate, even if establishment fails.
            //     UI codec recommendation only returns DEFAULT on truly
            //     useless results, so degrading to bare "no_path"/"error"
            //     means a worse UX than necessary.
            Log.d(
                TAG,
                "probeLinkSpeed: dest=${destinationHash.toHex().take(16)} " +
                    "method=$deliveryMethod",
            )
            val result = probeLinkSpeedInternal(destinationHash, timeoutSeconds, deliveryMethod)
            Log.d(
                TAG,
                "probeLinkSpeed: status=${result.status} hops=${result.hops} " +
                    "nextHopBps=${result.nextHopBitrateBps} estRate=${result.establishmentRateBps} " +
                    "expRate=${result.expectedRateBps} mtu=${result.linkMtu}",
            )
            result
        }

    /**
     * Probe a destination's link speed. Returns a fully-populated
     * [LinkSpeedProbeResult] suitable for codec / image-compression
     * recommendation.
     *
     * Strategy mirrors release/v0.10.x's `reticulum_wrapper.probe_link_speed`:
     *  - For `propagated`: prefer the outbound propagation link's measured
     *    `expected_rate`; fall back to heuristics (hops + first-hop bitrate).
     *  - For `direct`: prefer an existing ACTIVE link in
     *    `LXMRouter.direct_links` / `LXMRouter.backchannel_links`; else try
     *    to establish a fresh link; on failure, still return heuristics
     *    when we have useful info (hops, next-hop bitrate).
     *
     * The "always degrade to heuristics" path matters: even when a peer
     * doesn't accept link establishment, the path-table entry tells us
     * how many hops away they are and how fast the local interface is,
     * which is enough for a sane codec tier recommendation.
     */
    @Suppress("LongMethod", "ReturnCount", "CyclomaticComplexMethod")
    private fun probeLinkSpeedInternal(
        destinationHash: ByteArray,
        timeoutSeconds: Float,
        deliveryMethod: String,
    ): LinkSpeedProbeResult {
        val pyHash = destinationHash.toPyBytes()
        val transport = transport()
        val linkClass = runtime.rnsModule["Link"] ?: error("RNS.Link missing")
        val activeStatus = linkClass["ACTIVE"]?.toJava(Int::class.javaObjectType)

        // -- Heuristics gatherers (no link required) ---------------------
        fun heuristicHops(): Int? = runCatching {
            val has = transport.callAttr("has_path", pyHash)
                ?.toJava(Boolean::class.javaObjectType) ?: false
            if (!has) null else transport.callAttr("hops_to", pyHash)
                ?.toJava(Int::class.javaObjectType)
        }.getOrNull()

        fun heuristicNextHopBitrate(): Long? = runCatching {
            val iface = transport.callAttr("next_hop_interface", pyHash)
                ?.takeIf { it.toString() != "None" }
                ?: return@runCatching null
            // Some interface impls expose `bitrate` as int; coerce via Number.
            val raw = runCatching { iface.get("bitrate") }.getOrNull()
                ?: return@runCatching null
            if (raw.toString() == "None") null
            else runCatching { raw.toJava(Long::class.javaObjectType) }.getOrNull()
                ?: runCatching { raw.toJava(Int::class.javaObjectType)?.toLong() }.getOrNull()
        }.getOrNull()

        // -- Helpers that read live RNS.Link metrics ---------------------
        fun linkIsActive(link: PyObject): Boolean {
            val status = runCatching { link["status"]?.toJava(Int::class.javaObjectType) }
                .getOrNull()
            return status != null && status == activeStatus
        }

        fun pyLong(call: PyObject?): Long? {
            if (call == null || call.toString() == "None") return null
            return runCatching { call.toJava(Long::class.javaObjectType) }.getOrNull()
                ?: runCatching { call.toJava(Int::class.javaObjectType)?.toLong() }.getOrNull()
                ?: runCatching { call.toJava(Double::class.javaObjectType)?.toLong() }.getOrNull()
        }

        fun pyDouble(call: PyObject?): Double? {
            if (call == null || call.toString() == "None") return null
            return runCatching { call.toJava(Double::class.javaObjectType) }.getOrNull()
                ?: runCatching { call.toJava(Float::class.javaObjectType)?.toDouble() }.getOrNull()
        }

        fun pyInt(call: PyObject?): Int? {
            if (call == null || call.toString() == "None") return null
            return runCatching { call.toJava(Int::class.javaObjectType) }.getOrNull()
        }

        // `deliveryMethod` is implicit context — LinkSpeedProbeResult does not
        // carry a delivery_method field (the caller knows which method they
        // asked for), unlike the v0.10.x Python `get_link_stats` which writes
        // it into the response dict.
        fun linkStats(
            link: PyObject,
            reused: Boolean,
        ): LinkSpeedProbeResult {
            val establishmentRate =
                pyLong(runCatching { link.callAttr("get_establishment_rate") }.getOrNull())
            val expectedRate =
                pyLong(runCatching { link.callAttr("get_expected_rate") }.getOrNull())
            val rtt = pyDouble(runCatching { link["rtt"] }.getOrNull())
            val mtu = pyInt(runCatching { link.callAttr("get_mtu") }.getOrNull())
                ?: pyInt(runCatching { link["mtu"] }.getOrNull())
            return LinkSpeedProbeResult(
                status = "success",
                establishmentRateBps = establishmentRate,
                expectedRateBps = expectedRate,
                rttSeconds = rtt,
                hops = heuristicHops(),
                linkReused = reused,
                nextHopBitrateBps = heuristicNextHopBitrate(),
                linkMtu = mtu,
                error = null,
            )
        }

        // Find an existing link to this destination (either an outbound
        // direct_link or an inbound backchannel_link — both reuse the same
        // ACTIVE state for codec recommendation).
        fun findExistingLink(): PyObject? {
            val router = runtime.lxmRouter ?: return null
            val candidates = listOf("direct_links", "backchannel_links")
            for (attr in candidates) {
                val dict = runCatching { router[attr]?.takeIf { it.toString() != "None" } }
                    .getOrNull() ?: continue
                val link = runCatching { dict.callAttr("get", pyHash) }
                    .getOrNull()?.takeIf { it.toString() != "None" }
                if (link != null) return link
            }
            return null
        }

        // -- Branch 1: propagated delivery ------------------------------
        if (deliveryMethod == "propagated") {
            val router = runtime.lxmRouter
            // Look for a measured expected_rate on any existing link to this
            // peer; that's our best estimate of real throughput.
            val backchannelExpected = findExistingLink()?.let { link ->
                if (linkIsActive(link)) {
                    pyLong(runCatching { link.callAttr("get_expected_rate") }.getOrNull())
                } else {
                    null
                }
            }
            val propLink = router?.get("outbound_propagation_link")
                ?.takeIf { it.toString() != "None" }
            if (propLink != null && linkIsActive(propLink)) {
                Log.d(TAG, "probeLinkSpeed[propagated]: using outbound_propagation_link")
                val stats = linkStats(propLink, reused = true)
                // Prefer per-peer backchannel rate over the propagation
                // link's, when available — it's specific to this destination.
                return if (backchannelExpected != null && backchannelExpected > 0) {
                    stats.copy(expectedRateBps = backchannelExpected)
                } else {
                    stats
                }
            }
            // No active propagation link: heuristics-only success.
            return LinkSpeedProbeResult(
                status = "success",
                establishmentRateBps = null,
                expectedRateBps = backchannelExpected,
                rttSeconds = null,
                hops = heuristicHops(),
                linkReused = false,
                nextHopBitrateBps = heuristicNextHopBitrate(),
                linkMtu = null,
                error = null,
            )
        }

        // -- Branch 2: direct delivery ----------------------------------
        // Existing active link → reuse + return its measured stats.
        findExistingLink()?.let { link ->
            if (linkIsActive(link)) {
                Log.d(TAG, "probeLinkSpeed[direct]: reusing existing link")
                return linkStats(link, reused = true)
            }
        }

        // No existing link — try to establish one inline. Mirrors
        // reticulum_wrapper.establish_link from release/v0.10.x. Item 2 is
        // fixing establishConversationLink in a sibling worktree; both
        // methods need this same establish-link-with-callback machinery,
        // so duplicating it here is acceptable until the dust settles.
        val establishedResult = tryEstablishLink(destinationHash, timeoutSeconds)
        val establishedLink = establishedResult.first
        val establishError = establishedResult.second

        if (establishedLink != null && linkIsActive(establishedLink)) {
            Log.d(TAG, "probeLinkSpeed[direct]: established fresh link")
            return linkStats(establishedLink, reused = false)
        }

        // Establishment failed. Always fall back to heuristics when we
        // have useful info — this is the path that makes the UI codec
        // recommendation non-trivial when the peer is unreachable but
        // path-table data exists (the common emulator/local-mesh case).
        val hops = heuristicHops()
        val nextHopBps = heuristicNextHopBitrate()
        if (hops != null || nextHopBps != null) {
            Log.d(
                TAG,
                "probeLinkSpeed[direct]: establishment failed but heuristics available " +
                    "(hops=$hops, nextHopBps=$nextHopBps)",
            )
            return LinkSpeedProbeResult(
                status = "success",
                establishmentRateBps = null,
                expectedRateBps = null,
                rttSeconds = null,
                hops = hops,
                linkReused = false,
                nextHopBitrateBps = nextHopBps,
                linkMtu = null,
                error = null,
            )
        }

        // Truly no info — return the most specific failure code.
        val status = when {
            establishError == null -> "no_path"
            establishError.contains("Identity not known", ignoreCase = true) -> "no_identity"
            establishError.contains("No path", ignoreCase = true) -> "no_path"
            establishError.contains("Timeout", ignoreCase = true) -> "timeout"
            else -> "failed"
        }
        return LinkSpeedProbeResult(
            status = status,
            establishmentRateBps = null,
            expectedRateBps = null,
            rttSeconds = null,
            hops = null,
            linkReused = false,
            nextHopBitrateBps = null,
            linkMtu = null,
            error = establishError,
        )
    }

    /**
     * Attempt to establish a fresh `RNS.Link` to [destinationHash], waiting up
     * to [timeoutSeconds] for the established callback to fire.
     *
     * Returns the live link (active or otherwise) + an error string when
     * something went wrong. The link is registered under
     * `LXMRouter.direct_links[recipient_dest.hash]` so subsequent reuse
     * (in `probeLinkSpeed` or `establishConversationLink`) can find it; on
     * failure the entry is cleaned up.
     *
     * Mirrors release/v0.10.x `reticulum_wrapper.establish_link` lines
     * 6447-6727 — kept as a local helper rather than calling out to
     * `establishLink` because that method (a) doesn't run a callback and
     * (b) doesn't wait for ACTIVE state.
     */
    internal fun resolveConversationDestination(
        recipientIdentity: PyObject,
        destClass: PyObject,
    ): PyObject = runtime.resolveDestination("lxmf.delivery", recipientIdentity) {
        runtime.rnsModule.callAttr(
            "Destination",
            recipientIdentity,
            destClass["OUT"] ?: error("RNS.Destination.OUT missing"),
            destClass["SINGLE"] ?: error("RNS.Destination.SINGLE missing"),
            "lxmf",
            "delivery",
        ) ?: throw RnsException(RnsError.Generic("RNS.Destination returned None", null))
    }

    @Suppress(
        "LongMethod",
        "ReturnCount",
        "TooGenericExceptionCaught",
        "CyclomaticComplexMethod",
    )
    private fun tryEstablishLink(
        destinationHash: ByteArray,
        timeoutSeconds: Float,
    ): Pair<PyObject?, String?> {
        val router = runtime.lxmRouter
            ?: return null to "Backend router not ready"
        val identityClass = runtime.rnsModule["Identity"] ?: error("RNS.Identity missing")
        val destClass = runtime.rnsModule["Destination"] ?: error("RNS.Destination missing")
        val linkClass = runtime.rnsModule["Link"] ?: error("RNS.Link missing")
        val activeStatus = linkClass["ACTIVE"]?.toJava(Int::class.javaObjectType)
        val pyHash = destinationHash.toPyBytes()

        // Recall identity. Try direct, then from_identity_hash variant.
        val recipientIdentity = try {
            identityClass.callAttr("recall", pyHash)
                ?.takeIf { it.toString() != "None" }
                ?: identityClass.callAttr("recall", pyHash, true)
                    ?.takeIf { it.toString() != "None" }
                ?: runtime.identities[destinationHash.toHex()]
        } catch (e: Throwable) {
            Log.w(TAG, "probeLinkSpeed: Identity.recall failed: ${e.message}")
            null
        }
        if (recipientIdentity == null) {
            return null to "Identity not known"
        }

        // Build the LXMF delivery destination (links go to the lxmf/delivery
        // app destination, same as direct LXMF sends).
        val recipientDest = try {
            resolveConversationDestination(recipientIdentity, destClass)
        } catch (e: Throwable) {
            return null to "Destination construction failed: ${e.message}"
        }
        val recipientDestHash = runCatching {
            recipientDest["hash"]?.toJava(ByteArray::class.java)
        }.getOrNull() ?: destinationHash
        val recipientHashPy = recipientDestHash.toPyBytes()

        val directLinks = router["direct_links"]?.takeIf { it.toString() != "None" }
        val backchannelLinks = router["backchannel_links"]?.takeIf { it.toString() != "None" }

        // Existing-link recheck under the *created* destination hash (links
        // are keyed under recipient_dest.hash, which may differ from the
        // input hash when callers pass an identity hash).
        listOfNotNull(directLinks, backchannelLinks).forEach { dict ->
            val existing = runCatching { dict.callAttr("get", recipientHashPy) }
                .getOrNull()?.takeIf { it.toString() != "None" }
            if (existing != null) {
                val status = runCatching { existing["status"]?.toJava(Int::class.javaObjectType) }
                    .getOrNull()
                if (status == activeStatus) {
                    return existing to null
                }
            }
        }

        // Wait for path if missing (up to 5s — keeps total probe latency
        // bounded under the caller's timeoutSeconds budget).
        val transport = transport()
        var hasPath = runCatching {
            transport.callAttr("has_path", recipientHashPy)
                ?.toJava(Boolean::class.javaObjectType) ?: false
        }.getOrNull() ?: false
        if (!hasPath) {
            runCatching { transport.callAttr("request_path", recipientHashPy) }
            val pathDeadlineMs = System.currentTimeMillis() + PATH_WAIT_MS
            while (!hasPath && System.currentTimeMillis() < pathDeadlineMs) {
                Thread.sleep(PATH_POLL_MS)
                hasPath = runCatching {
                    transport.callAttr("has_path", recipientHashPy)
                        ?.toJava(Boolean::class.javaObjectType) ?: false
                }.getOrNull() ?: false
            }
            if (!hasPath) {
                return null to "No path available"
            }
        }

        // Create RNS.Link and poll status until ACTIVE — same pattern as
        // PythonRnsNomadnet.establishLink. We deliberately skip the
        // established_callback indirection: it would need a SAM-callable
        // Kotlin->Python bridge, and the
        // status field flips to ACTIVE inside link's internal handshake
        // path before the callback returns, so polling sees the same
        // state.
        val link = try {
            runtime.rnsModule.callAttr("Link", recipientDest)
        } catch (e: Throwable) {
            return null to "Link construction failed: ${e.message}"
        }

        // Register in router.direct_links so subsequent reuse sees this link.
        runCatching {
            directLinks?.callAttr("__setitem__", recipientHashPy, link)
        }

        val timeoutMs = (timeoutSeconds * 1000).toLong().coerceAtLeast(MIN_LINK_WAIT_MS)
        val deadline = System.currentTimeMillis() + timeoutMs
        val closedStatus = linkClass["CLOSED"]?.toJava(Int::class.javaObjectType)
        while (System.currentTimeMillis() < deadline) {
            val status = runCatching { link["status"]?.toJava(Int::class.javaObjectType) }
                .getOrNull()
            if (status == activeStatus) {
                // Identify on the link so the peer adds us to backchannel_links.
                // Best-effort — failure doesn't break codec recommendation.
                runCatching {
                    val ourIdentity = runtime.localIdentity ?: router["identity"]
                    if (ourIdentity != null && ourIdentity.toString() != "None") {
                        link.callAttr("identify", ourIdentity)
                    }
                }
                return link to null
            }
            if (status != null && closedStatus != null && status == closedStatus) {
                runCatching { directLinks?.callAttr("pop", recipientHashPy, null) }
                return null to "Link closed during establishment"
            }
            Thread.sleep(LINK_POLL_MS)
        }

        // Timeout.
        runCatching { link.callAttr("teardown") }
        runCatching { directLinks?.callAttr("pop", recipientHashPy, null) }
        return null to "Timeout"
    }

    override suspend fun isTransportEnabled(): Boolean =
        pyCall {
            if (isSharedClientInstance()) return@pyCall readTransportEnabled()
            runtime.reticulumInstance?.callAttr("transport_enabled")
                ?.toJava(Boolean::class.javaObjectType) ?: false
        }

    // ==================== Conversation Link Management ====================
    //
    // Mirrors release/v0.10.x `reticulum_wrapper.py` `establish_link` /
    // `close_link` / `get_link_status` (lines 6447-6909) directly against
    // upstream RNS/LXMF via `PyObject.callAttr(...)` — no Python facade
    // (slim-Python rule). The router's `direct_links` / `backchannel_links`
    // dicts and `Transport.active_links` are the canonical link registry;
    // we read/write them in place rather than maintaining a parallel
    // Kotlin map so reuse detection works across the broader LXMF code
    // paths that also touch these dicts.

    // Mirrors v0.10.x establish_link() shape 1:1 — 13 numbered steps in
    // sequence (reuse check, identity recall, destination construct,
    // reuse re-check, path request, link construct, wait loop, identify,
    // post-fail cleanup). Splitting it makes each step harder to map back
    // to the reference, so we keep it linear and suppress the size /
    // complexity / return-count warnings instead.
    @Suppress("LongMethod", "CyclomaticComplexMethod", "ReturnCount", "NestedBlockDepth")
    override suspend fun establishConversationLink(
        destinationHash: ByteArray,
        timeoutSeconds: Float,
    ): Result<ConversationLinkResult> =
        pyResult {
            val router = runtime.lxmRouter
                ?: throw RnsException(RnsError.BackendNotReady)

            val destHash = destinationHash
            val destHashPy = destHash.toPyBytes()
            val destHashHex = destHash.toHex()
            Log.i(TAG, "establishConversationLink: ${destHashHex.take(16)}...")

            // ---- 1. Reuse check against the input dest_hash. ----
            // Look in direct_links (outgoing) + backchannel_links (incoming)
            // under both bytes and hex keys (v0.10.x stored under either
            // depending on call path), then fall back to scanning
            // Transport.active_links for matching remote identity.
            var existing = findExistingLink(router, destHashPy, destHashHex)
            if (existing != null) {
                if (linkIsActive(existing)) {
                    Log.i(TAG, "establishConversationLink: existing active link to ${destHashHex.take(16)}")
                    return@pyResult buildLinkStats(existing, alreadyExisted = true, hashForPath = destHashPy)
                }
                // Stale — clean up from both dicts under both key shapes
                // before we try to make a fresh one.
                pruneLink(router, destHashPy, destHashHex)
                existing = null
            }

            // ---- 2. Identity recall. ----
            // Try as destination hash, then as identity hash, then the
            // local cache. If none yield an identity we can't construct
            // a destination — fail with "Identity not known" and let the
            // UI keep showing "Connecting…"/last-seen.
            val identityClass = runtime.rnsModule["Identity"] ?: error("RNS.Identity missing")
            val recipientIdentity = recallIdentity(identityClass, destHashPy, destHashHex)
                ?: return@pyResult ConversationLinkResult(isActive = false, error = "Identity not known")

            // ---- 3. Construct lxmf.delivery destination. ----
            // Same shape as LXMF DIRECT delivery (and as
            // `PythonRnsLxmf.resolveRecipientDestination`). Recipient
            // dest hash may differ from input dest_hash, so re-check
            // reuse against the new hash.
            val destClass = runtime.rnsModule["Destination"] ?: error("RNS.Destination missing")
            val recipientDest = resolveConversationDestination(recipientIdentity, destClass)
            val createdHashPy = recipientDest["hash"] ?: error("recipient_dest.hash missing")
            val createdHash = createdHashPy.toJava(ByteArray::class.java)
            val createdHashHex = createdHash.toHex()

            existing = findExistingLink(router, createdHashPy, createdHashHex)
            if (existing != null) {
                if (linkIsActive(existing)) {
                    Log.i(TAG, "establishConversationLink: existing active link (via created hash) to ${createdHashHex.take(16)}")
                    return@pyResult buildLinkStats(existing, alreadyExisted = true, hashForPath = createdHashPy)
                }
                pruneLink(router, createdHashPy, createdHashHex)
                existing = null
            }

            // ---- 4. Path check + request. ----
            // Reticulum needs a known path before Link() will progress;
            // request a path and wait up to 5s for it to arrive.
            val transport = transport()
            var hasPath = transport.callAttr("has_path", createdHashPy)
                ?.toJava(Boolean::class.javaObjectType) ?: false
            if (!hasPath) {
                Log.d(TAG, "establishConversationLink: requesting path to ${createdHashHex.take(16)}")
                runCatching { transport.callAttr("request_path", createdHashPy) }
                    .onFailure { Log.w(TAG, "request_path failed", it) }
                val pathDeadline = System.currentTimeMillis() + PATH_WAIT_MS
                while (!hasPath && System.currentTimeMillis() < pathDeadline) {
                    Thread.sleep(PATH_POLL_MS)
                    hasPath = transport.callAttr("has_path", createdHashPy)
                        ?.toJava(Boolean::class.javaObjectType) ?: false
                }
            }
            if (!hasPath) {
                Log.w(TAG, "establishConversationLink: no path available to ${createdHashHex.take(16)}")
                return@pyResult ConversationLinkResult(isActive = false, error = "No path available")
            }

            // ---- 5. Construct the RNS.Link. ----
            // v0.10.x passes an `established_callback`; the wait loop
            // also checks `link.status == ACTIVE`, so we can rely on
            // the status field and skip the callback (Chaquopy callback
            // wiring is heavier than needed here).
            val link = runtime.rnsModule.callAttr("Link", recipientDest)
                ?: throw RnsException(RnsError.Generic("RNS.Link returned None", null))

            // Store immediately under the created destination's hash so
            // concurrent callers see this link and don't open a parallel
            // one. We use __setitem__ to set a bytes key directly.
            runCatching {
                router["direct_links"]?.callAttr("__setitem__", createdHashPy, link)
            }.onFailure { Log.w(TAG, "store direct_links failed", it) }

            try {
                // ---- 6. Wait for ACTIVE / CLOSED / timeout. ----
                val linkClass = runtime.rnsModule["Link"] ?: error("RNS.Link class missing")
                val activeConst = linkClass["ACTIVE"]?.toJava(Int::class.javaObjectType)
                    ?: error("RNS.Link.ACTIVE missing")
                val closedConst = linkClass["CLOSED"]?.toJava(Int::class.javaObjectType)
                    ?: error("RNS.Link.CLOSED missing")
                val timeoutMs = (timeoutSeconds * 1000f).toLong().coerceAtLeast(0L)
                val deadline = System.currentTimeMillis() + timeoutMs
                while (System.currentTimeMillis() < deadline) {
                    val status = link["status"]?.toJava(Int::class.javaObjectType) ?: -1
                    if (status == activeConst) {
                        // ---- 7. Identify on the link so the peer's LXMRouter ----
                        // adds us to their backchannel_links via
                        // delivery_remote_identified — this is the bit
                        // missing from the prior stub.
                        runCatching {
                            runtime.localIdentity?.let { link.callAttr("identify", it) }
                        }.onFailure { Log.w(TAG, "link.identify failed (non-fatal)", it) }
                        Log.i(TAG, "establishConversationLink: ACTIVE to ${createdHashHex.take(16)}")
                        return@pyResult buildLinkStats(link, alreadyExisted = false, hashForPath = createdHashPy)
                    }
                    if (status == closedConst) {
                        Log.w(TAG, "establishConversationLink: link closed during establishment")
                        return@pyResult ConversationLinkResult(isActive = false, error = "Link closed")
                    }
                    Thread.sleep(LINK_POLL_MS)
                }
                // Timeout
                runCatching { link.callAttr("teardown") }
                    .onFailure { Log.w(TAG, "teardown after timeout failed", it) }
                Log.i(TAG, "establishConversationLink: timeout to ${createdHashHex.take(16)} (peer may be offline)")
                ConversationLinkResult(isActive = false, error = "Timeout")
            } finally {
                // v0.10.x parity: clean up if the link didn't reach ACTIVE.
                // Only remove if it's still our link (not replaced by a
                // concurrent call).
                val finalStatus = runCatching {
                    link["status"]?.toJava(Int::class.javaObjectType) ?: -1
                }.getOrDefault(-1)
                val activeConst = runCatching {
                    runtime.rnsModule["Link"]?.get("ACTIVE")?.toJava(Int::class.javaObjectType) ?: -1
                }.getOrDefault(-1)
                if (finalStatus != activeConst) {
                    runCatching {
                        val stored = router["direct_links"]?.callAttr("get", createdHashPy)
                        if (stored != null && stored.toString() == link.toString()) {
                            router["direct_links"]?.callAttr("__delitem__", createdHashPy)
                        }
                    }.onFailure { Log.d(TAG, "post-fail prune skipped: ${it.message}") }
                }
            }
        }

    override suspend fun closeConversationLink(destinationHash: ByteArray): Result<Boolean> =
        pyResult {
            val router = runtime.lxmRouter ?: return@pyResult false
            val destHashPy = destinationHash.toPyBytes()
            val destHashHex = destinationHash.toHex()

            // First, try input hash; if not found fall back to recall+rebuild
            // (handles the "input dest_hash != recipient_dest.hash" case).
            var link = findExistingLink(router, destHashPy, destHashHex)
            var keyBytesPy: PyObject? = destHashPy
            var keyHex: String = destHashHex

            if (link == null) {
                val identityClass = runtime.rnsModule["Identity"] ?: error("RNS.Identity missing")
                val identity = recallIdentity(identityClass, destHashPy, destHashHex)
                if (identity != null) {
                    val destClass = runtime.rnsModule["Destination"] ?: error("RNS.Destination missing")
                    runCatching { resolveConversationDestination(identity, destClass) }
                        .onSuccess { recipientDest ->
                            val createdHashPy = recipientDest["hash"]
                            if (createdHashPy != null) {
                                keyBytesPy = createdHashPy
                                keyHex = createdHashPy.toJava(ByteArray::class.java).toHex()
                                link = findExistingLink(router, createdHashPy, keyHex)
                            }
                        }
                        .onFailure { Log.d(TAG, "closeConversationLink: fallback rebuild skipped: ${it.message}") }
                }
            }

            if (link == null) {
                Log.d(TAG, "closeConversationLink: no link to ${destHashHex.take(16)}")
                return@pyResult false
            }

            val wasActive = linkIsActive(link)
            if (wasActive) {
                Log.i(TAG, "closeConversationLink: tearing down link to ${keyHex.take(16)}")
                runCatching { link.callAttr("teardown") }
                    .onFailure { Log.w(TAG, "teardown failed", it) }
            }
            if (keyBytesPy != null) {
                pruneLink(router, keyBytesPy, keyHex)
            }
            wasActive
        }

    override suspend fun getConversationLinkStatus(destinationHash: ByteArray): ConversationLinkResult =
        pyCall {
            val router = runtime.lxmRouter ?: return@pyCall ConversationLinkResult(isActive = false)
            val destHashPy = destinationHash.toPyBytes()
            val destHashHex = destinationHash.toHex()

            // Reuse search order: direct_links + backchannel_links under
            // bytes/hex, then Transport.active_links scan, then fall
            // back to recall+rebuild via created destination.
            var link = findExistingLink(router, destHashPy, destHashHex)
            var hashForPath: PyObject = destHashPy
            if (link == null) {
                val identityClass = runtime.rnsModule["Identity"] ?: error("RNS.Identity missing")
                val identity = recallIdentity(identityClass, destHashPy, destHashHex)
                if (identity != null) {
                    val destClass = runtime.rnsModule["Destination"] ?: error("RNS.Destination missing")
                    runCatching { resolveConversationDestination(identity, destClass) }
                        .onSuccess { recipientDest ->
                            val createdHashPy = recipientDest["hash"]
                            if (createdHashPy != null) {
                                val createdHex = createdHashPy.toJava(ByteArray::class.java).toHex()
                                link = findExistingLink(router, createdHashPy, createdHex)
                                if (link != null) hashForPath = createdHashPy
                            }
                        }
                        .onFailure { Log.d(TAG, "getConversationLinkStatus: fallback rebuild skipped: ${it.message}") }
                }
            }

            if (link != null && linkIsActive(link)) {
                buildLinkStats(link, alreadyExisted = true, hashForPath = hashForPath)
            } else {
                ConversationLinkResult(isActive = false)
            }
        }

    // ---- Conversation-link helpers ----

    /**
     * Look up a live `RNS.Link` for [hashPy] across the LXMF router's
     * `direct_links` + `backchannel_links` (under both bytes and hex
     * keys, since v0.10.x stored under either depending on call path)
     * and `RNS.Transport.active_links` (iterate + match
     * `link.get_remote_identity()` to the lxmf.delivery destination of
     * the target). Returns null if no match.
     */
    // Each lookup short-circuits with an early return when it finds a
    // match — refactoring to a single exit makes the search harder to
    // read, so we suppress the return-count + complexity warnings.
    @Suppress("ReturnCount", "CyclomaticComplexMethod", "LoopWithTooManyJumpStatements", "NestedBlockDepth")
    private fun findExistingLink(router: PyObject, hashPy: PyObject, hashHex: String): PyObject? {
        // direct_links[bytes] then direct_links[hex]
        router["direct_links"]?.let { dl ->
            dl.callAttr("get", hashPy)?.takeIfNotNone()?.let { return it }
            dl.callAttr("get", hashHex)?.takeIfNotNone()?.let { return it }
        }
        // backchannel_links[bytes] then backchannel_links[hex]
        router["backchannel_links"]?.let { bl ->
            bl.callAttr("get", hashPy)?.takeIfNotNone()?.let { return it }
            bl.callAttr("get", hashHex)?.takeIfNotNone()?.let { return it }
        }
        // Transport.active_links scan — for incoming links not yet in
        // backchannel_links. Match on the remote identity's
        // lxmf.delivery destination hash.
        runCatching {
            val transport = transport()
            val activeLinks = transport["active_links"]?.takeIfNotNone() ?: return@runCatching
            val activeConst = runtime.rnsModule["Link"]?.get("ACTIVE")
                ?.toJava(Int::class.javaObjectType) ?: return@runCatching
            val destClass = runtime.rnsModule["Destination"] ?: return@runCatching
            val hashBytes = hashPy.toJava(ByteArray::class.java)
            for (active in activeLinks.asList()) {
                val status = active["status"]?.toJava(Int::class.javaObjectType) ?: continue
                if (status != activeConst) continue
                val remoteIdentity = runCatching { active.callAttr("get_remote_identity") }
                    .getOrNull()?.takeIfNotNone() ?: continue
                val remoteDest = runCatching {
                    resolveConversationDestination(remoteIdentity, destClass)
                }.getOrNull() ?: continue
                val remoteHash = remoteDest["hash"]?.toJava(ByteArray::class.java) ?: continue
                if (remoteHash.contentEquals(hashBytes)) {
                    Log.d(TAG, "findExistingLink: matched via Transport.active_links for ${hashHex.take(16)}")
                    return active
                }
            }
        }.onFailure { Log.d(TAG, "active_links scan failed: ${it.message}") }
        return null
    }

    /** Returns true iff `link.status == RNS.Link.ACTIVE`. */
    private fun linkIsActive(link: PyObject): Boolean = runCatching {
        val activeConst = runtime.rnsModule["Link"]?.get("ACTIVE")
            ?.toJava(Int::class.javaObjectType) ?: return false
        val status = link["status"]?.toJava(Int::class.javaObjectType) ?: return false
        status == activeConst
    }.getOrDefault(false)

    /**
     * Remove a stale link entry from `router.direct_links` and
     * `router.backchannel_links` under both bytes and hex keys.
     */
    private fun pruneLink(router: PyObject, hashPy: PyObject, hashHex: String) {
        listOf("direct_links", "backchannel_links").forEach { name ->
            runCatching {
                val dict = router[name] ?: return@runCatching
                dict.callAttr("pop", hashPy, null)
                dict.callAttr("pop", hashHex, null)
            }.onFailure { Log.d(TAG, "$name prune skipped: ${it.message}") }
        }
    }

    /**
     * Recall the live `RNS.Identity` for a target hash by trying:
     *   1. `Identity.recall(hash)` — destination-hash path (LXMF default)
     *   2. `Identity.recall(hash, from_identity_hash=True)` — identity-hash path
     *   3. The runtime's local identity cache (seeded by announces /
     *      `restorePeerIdentities`).
     * Returns null only when all three strategies miss.
     */
    private fun recallIdentity(
        identityClass: PyObject,
        hashPy: PyObject,
        hashHex: String,
    ): PyObject? {
        runCatching { identityClass.callAttr("recall", hashPy) }
            .getOrNull()?.takeIfNotNone()?.let { return it }
        runCatching {
            // RNS.Identity.recall(target_hash, from_identity_hash=False)
            // positional second arg works (keyword would need
            // `**kwargs`-style; positional is the cleaner Chaquopy path).
            identityClass.callAttr("recall", hashPy, true)
        }.getOrNull()?.takeIfNotNone()?.let { return it }
        return runtime.identities[hashHex]
    }

    /**
     * Build [ConversationLinkResult] from a live ACTIVE `RNS.Link`.
     * Mirrors v0.10.x `get_full_link_stats`. Reads
     * `link.get_establishment_rate() / get_expected_rate() / rtt / mtu`
     * defensively (older RNS versions don't expose mtu) and pairs them
     * with `Transport.hops_to` + `next_hop_interface.bitrate` keyed by
     * [hashForPath] (which may be the original input hash or the
     * recipient destination's hash when those differ).
     */
    private fun buildLinkStats(
        link: PyObject,
        alreadyExisted: Boolean,
        hashForPath: PyObject,
    ): ConversationLinkResult {
        val establishmentRate = runCatching {
            link.callAttr("get_establishment_rate")?.toJava(Long::class.javaObjectType)
        }.getOrNull()
        val expectedRate = runCatching {
            link.callAttr("get_expected_rate")?.toJava(Long::class.javaObjectType)
        }.getOrNull()
        val rtt = runCatching {
            link["rtt"]?.toJava(Double::class.javaObjectType)
        }.getOrNull()
        val mtu = runCatching {
            link["mtu"]?.toJava(Int::class.javaObjectType)
        }.getOrNull()

        val transport = transport()
        val hasPath = runCatching {
            transport.callAttr("has_path", hashForPath)?.toJava(Boolean::class.javaObjectType)
        }.getOrNull() ?: false
        val hops = if (hasPath) {
            runCatching {
                transport.callAttr("hops_to", hashForPath)?.toJava(Int::class.javaObjectType)
            }.getOrNull()
        } else {
            null
        }
        val nextHopBitrate = if (hasPath) {
            runCatching {
                transport.callAttr("next_hop_interface", hashForPath)
                    ?.takeIfNotNone()
                    ?.get("bitrate")
                    ?.toJava(Long::class.javaObjectType)
            }.getOrNull()
        } else {
            null
        }

        return ConversationLinkResult(
            isActive = true,
            establishmentRateBps = establishmentRate,
            expectedRateBps = expectedRate,
            nextHopBitrateBps = nextHopBitrate,
            rttSeconds = rtt,
            hops = hops,
            linkMtu = mtu,
            alreadyExisted = alreadyExisted,
        )
    }

    // ==================== Announce handling ====================

    override fun observeAnnounces(): Flow<AnnounceEvent> = events.announces

    // ==================== Peer / Announce identity restoration ====================

    // App-side skip gates live in IdentityRestorationPolicy (app module). If this
    // backend starts consuming peer entries differently, revisit that policy and
    // the startup/reconfiguration call sites.
    override suspend fun restorePeerIdentities(peerIdentities: List<Pair<String, ByteArray>>): Result<Int> =
        pyResult {
            val identityClass = runtime.rnsModule["Identity"] ?: error("RNS.Identity missing")
            var restored = 0
            peerIdentities.forEach { (hashHex, publicKey) ->
                runCatching {
                    // Re-seed RNS's identity cache from persisted peer public keys
                    // so destinations resolve without waiting for fresh announces.
                    identityClass.callAttr("remember", null, hashHex.hexToBytes().toPyBytes(), publicKey.toPyBytes(), null)
                    restored++
                }.onFailure { Log.w(TAG, "restorePeerIdentity $hashHex failed", it) }
            }
            restored
        }

    // App-side skip gates live in IdentityRestorationPolicy (app module). If this
    // backend starts consuming announce entries, revisit that policy and the
    // reconfiguration call site.
    override suspend fun restoreAnnounceIdentities(announces: List<Pair<String, ByteArray>>): Result<Int> =
        pyResult {
            // Parity with NativeRnsBackendImpl, whose impl is literally
            // `Result.success(announces.size)`: neither backend re-injects the
            // persisted raw announce packets. Upstream RNS has no clean
            // Transport re-inject API for a stored announce, and it re-learns
            // paths from live announces on its own. The part that actually
            // matters for resolving destinations before a fresh announce
            // arrives — the identity/public-key cache — is re-seeded by
            // restorePeerIdentities() (Identity.remember). The persisted
            // announce bytes are belt-and-suspenders with no live consumer.
            Log.i(TAG, "restoreAnnounceIdentities: ${announces.size} announces (no-op, parity with kotlin backend)")
            announces.size
        }

    // ==================== Peer Blocking & Blackhole ====================
    // Destination blocks are enforced by the LXMF router itself: upstream keeps
    // an in-memory `ignored_list` that `lxmf_delivery()` checks before dedupe,
    // the delivery callback, and receipt — a message from an ignored
    // destination never reaches either process, so no collector or notifier
    // can leak it. The list lives only as long as the router instance, so
    // every backend (re)start rebuilds it from the `blocked_peers` table (the
    // source of truth the block UI writes) inside [initialize], before
    // delivery callbacks are wired (see [applySavedBlockedDestinations]).
    // Identity-level blocks and blackholes remain app-side sets: they gate
    // the announce/ingest paths in :rns-host, not the LXMF router. All
    // destination-list mutations are serialized by [blockStateLock]: pyResult
    // runs on Dispatchers.IO, and concurrent block callers of the same peer
    // must not interleave their check-and-append (or the initialize rebuild).

    override suspend fun blockDestination(destinationHashHex: String): Result<Unit> =
        pyResult {
            val router =
                runtime.lxmRouter
                    ?: error(
                        "LXMRouter not initialized — destination $destinationHashHex " +
                            "will be re-applied from blocked_peers at the next backend start",
                    )
            val hashPy = destinationHashHex.hexToBytes().toPyBytes()
            // Upstream `ignore_destination` appends unconditionally. Repeated
            // blocks of the same destination (identity block + explicit peer
            // block, or two concurrent block callers) would leave duplicates that
            // `unignore_destination`'s `list.remove` (first occurrence only)
            // cannot fully drain. The check-and-append must be atomic:
            // pyResult runs on Dispatchers.IO with no shared lock upstream.
            blockStateLock.withLock {
                val ignoredList = router["ignored_list"] ?: error("LXMRouter.ignored_list missing")
                if (ignoredList.callAttr("count", hashPy).toJava(Int::class.java) == 0) {
                    router.callAttr("ignore_destination", hashPy)
                }
            }
            Unit
        }

    override suspend fun unblockDestination(destinationHashHex: String): Result<Unit> =
        pyResult {
            val router =
                runtime.lxmRouter
                    ?: error(
                        "LXMRouter not initialized — destination $destinationHashHex " +
                            "is not ignored on this router instance",
                    )
            val hashPy = destinationHashHex.hexToBytes().toPyBytes()
            // Guarded and locked under the same mutex as blockDestination:
            // upstream `unignore_destination` is a bare `list.remove` —
            // ValueError when absent — and removes only one occurrence.
            // Idempotent success matches the pre-router behavior and keeps
            // the restore reconcile pass quiet when the user's own unblock
            // RPC already drained the entry.
            blockStateLock.withLock {
                val ignoredList = router["ignored_list"] ?: error("LXMRouter.ignored_list missing")
                if (ignoredList.callAttr("count", hashPy).toJava(Int::class.java) > 0) {
                    router.callAttr("unignore_destination", hashPy)
                }
            }
            Unit
        }

    override suspend fun blockIdentity(identityHashHex: String): Result<Unit> =
        pyResult { blockedIdentities.add(identityHashHex.lowercase()); Unit }

    override suspend fun unblockIdentity(identityHashHex: String): Result<Unit> =
        pyResult { blockedIdentities.remove(identityHashHex.lowercase()); Unit }

    override suspend fun blackholeIdentity(identityHashHex: String): Result<Unit> =
        pyResult { blackholedIdentities.add(identityHashHex); Unit }

    override suspend fun unblackholeIdentity(identityHashHex: String): Result<Unit> =
        pyResult { blackholedIdentities.remove(identityHashHex); Unit }

    // ==================== Internal helpers ====================

    /** `RNS.Transport` — used statically by upstream RNS. */
    private fun transport(): PyObject =
        runtime.rnsModule["Transport"] ?: error("RNS.Transport not resolvable")

    private fun isSharedClientInstance(): Boolean {
        val instance = runtime.reticulumInstance ?: return false
        return runCatching {
            instance.get("is_connected_to_shared_instance")?.toJava(Boolean::class.javaObjectType)
        }.getOrNull() != false
    }

    private fun readSharedPathTable(): PathTableSnapshot {
        val json =
            runtime.eventBridge
                .callAttr("serialize_path_table")
                .takeIfNotNone()
                ?.toJava(String::class.javaObjectType)
        val snapshot = parsePathTableSnapshot(json)
            ?: error("Reticulum path table unavailable")
        snapshot.error?.let { error(it) }
        return snapshot
    }

    private fun readNextHopSnapshot(destinationHashHex: String): NextHopSnapshot {
        val json =
            runtime.eventBridge
                .callAttr("serialize_next_hop_interface_name", destinationHashHex)
                .takeIfNotNone()
                ?.toJava(String::class.javaObjectType)
        val snapshot = parseNextHopSnapshot(json)
            ?: error("Reticulum next-hop lookup unavailable")
        snapshot.error?.let { error(it) }
        return snapshot
    }

    private fun readTransportEnabled(): Boolean {
        val json =
            runtime.eventBridge
                .callAttr("serialize_transport_enabled")
                .takeIfNotNone()
                ?.toJava(String::class.javaObjectType)
        return parseTransportEnabledSnapshot(json)
            ?: error("Reticulum transport state unavailable")
    }

    /**
     * Resolve a model [Identity] to a live `RNS.Identity` PyObject: prefer the
     * runtime cache, else reconstruct from the private key bytes.
     */
    private fun resolveIdentity(identity: Identity): PyObject {
        runtime.identities[identity.hash.toHex()]?.let { return it }
        val identityClass = runtime.rnsModule["Identity"] ?: error("RNS.Identity missing")
        val key = identity.privateKey
            ?: throw RnsException(RnsError.IdentityNotFound(identity.hash.toHex()))
        return identityClass.callAttr("from_bytes", key.toPyBytes())
            .also { runtime.identities[identity.hash.toHex()] = it }
    }

    /** `RNS.Identity` PyObject -> model. `.hash` is an attribute; keys are getters. */
    private fun PyObject.toModelIdentity(): Identity {
        val hash = this["hash"]?.toJava(ByteArray::class.java) ?: ByteArray(0)
        val pub = runCatching { callAttr("get_public_key")?.toJava(ByteArray::class.java) }.getOrNull()
            ?: ByteArray(0)
        val prv = runCatching { callAttr("get_private_key")?.toJava(ByteArray::class.java) }.getOrNull()
        return Identity(hash = hash, publicKey = pub, privateKey = prv)
    }

    private fun PyObject.toModelDestination(
        identity: Identity,
        direction: Direction,
        type: DestinationType,
        appName: String,
        aspects: List<String>,
    ): Destination {
        val hash = this["hash"]?.toJava(ByteArray::class.java) ?: ByteArray(0)
        return Destination(
            hash = hash,
            hexHash = hash.toHex(),
            identity = identity,
            direction = direction,
            type = type,
            appName = appName,
            aspects = aspects,
        )
    }

    private fun directionConst(direction: Direction): String =
        when (direction) {
            Direction.IN -> "IN"
            Direction.OUT -> "OUT"
        }

    private fun typeConst(type: DestinationType): String =
        when (type) {
            DestinationType.SINGLE -> "SINGLE"
            DestinationType.GROUP -> "GROUP"
            DestinationType.PLAIN -> "PLAIN"
        }
}
