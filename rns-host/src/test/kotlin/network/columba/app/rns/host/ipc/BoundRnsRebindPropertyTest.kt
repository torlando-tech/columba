import java.util.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.job
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import network.columba.app.rns.api.BackendCapabilities
import network.columba.app.rns.api.RnsBackend
import network.columba.app.rns.api.RnsCore
import network.columba.app.rns.api.RnsError
import network.columba.app.rns.api.RnsException
import network.columba.app.rns.api.RnsLxmf
import network.columba.app.rns.api.RnsNomadnet
import network.columba.app.rns.api.RnsTelemetry
import network.columba.app.rns.api.RnsTelephony
import network.columba.app.rns.api.RnsTransportAdmin
import network.columba.app.rns.api.model.AnnounceEvent
import network.columba.app.rns.api.model.BatteryProfile
import network.columba.app.rns.api.model.CallAudioRoute
import network.columba.app.rns.api.model.CallState
import network.columba.app.rns.api.model.ConversationLinkResult
import network.columba.app.rns.api.model.DeliveryMethod
import network.columba.app.rns.api.model.DeliveryStatusUpdate
import network.columba.app.rns.api.model.Destination
import network.columba.app.rns.api.model.DestinationType
import network.columba.app.rns.api.model.DiscoveredInterface
import network.columba.app.rns.api.model.Direction
import network.columba.app.rns.api.model.FailedInterface
import network.columba.app.rns.api.model.IconAppearance
import network.columba.app.rns.api.model.Identity
import network.columba.app.rns.api.model.InterfaceConfig
import network.columba.app.rns.api.model.Link
import network.columba.app.rns.api.model.LinkEvent
import network.columba.app.rns.api.model.LinkSpeedProbeResult
import network.columba.app.rns.api.model.LocationTelemetry
import network.columba.app.rns.api.model.MessageReceipt
import network.columba.app.rns.api.model.NetworkStatus
import network.columba.app.rns.api.model.NomadnetLinkStats
import network.columba.app.rns.api.model.NomadnetPageResult
import network.columba.app.rns.api.model.PacketReceipt
import network.columba.app.rns.api.model.PacketType
import network.columba.app.rns.api.model.PropagationState
import network.columba.app.rns.api.model.ReceivedMessage
import network.columba.app.rns.api.model.ReceivedPacket
import network.columba.app.rns.api.model.ReticulumConfig
import network.columba.app.rns.api.model.TransferProgressUpdate
import network.columba.app.rns.api.model.VoiceCallState
import network.columba.app.rns.host.ipc.BoundRnsCore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Stateful property tests for the backend rebind / service-death lifecycle
 * (`BoundRnsBackend`'s `StateFlow<RnsBackend?>` seam — the `flatMapLatest`
 * republishing layer beneath `ProcessAwareBackendModule`'s UI-process branch).
 *
 * The model under test is exactly the downstream contract
 * [network.columba.app.rns.host.ReticulumServiceConnection.bind] presents to
 * `BoundRnsBackend`: a `StateFlow<RnsBackend?>` that emits a live client on
 * `onServiceConnected`, a `null` sentinel on disconnect / binder death, and a
 * fresh client after rebind. Each scenario draws a random interleaving of the
 * commands the real world can emit (bind, clean disconnect, silent binder
 * death with a stale reference still cached — the COLUMBA-AZ race, death +
 * null sentinel, rapid rebind cycles, requests issued before bind / while
 * bound / mid-rebind) from a fixed-seed [java.util.Random], plays it against
 * the real [BoundRnsCore] on the test dispatcher's virtual time, and asserts:
 *
 * 1. **No hang on request-during-rebind** — every suspend request issued at
 *    any point completes under bounded virtual time: either it resolves
 *    against a live binding, or it fails with the typed
 *    [RnsError.BackendNotReady]. Never suspends forever, never throws
 *    anything else.
 * 2. **No stale proxy after rebind** — once a fresh binding lands, every
 *    subsequent request is served by the newest backend only; the retrying
 *    `initialize` path recovers from a [RnsError.BackendNotReady] on a stale
 *    reference and succeeds against the fresh binding (punch-list item 10).
 * 3. **No leaked upstream subscriptions** — after a rebind settles, every
 *    superseded backend's `networkStatus` StateFlow has zero collectors (the
 *    `flatMapLatest` republishing cancelled the dead binding's upstream), and
 *    only the live backend has exactly one.
 *
 * Hand-rolled seeded generation instead of kotest-property keeps the suite
 * dependency-free and fully deterministic: each `@Test` run replays seeds
 * 0..49, and a failing seed is reproducible by construction.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class BoundRnsRebindPropertyTest {

    private companion object {
        val REFERENCE_CONFIG = ReticulumConfig(
            storagePath = "/tmp/test",
            enabledInterfaces = emptyList(),
            enableTransport = false,
            logLevel = network.columba.app.rns.api.model.LogLevel.INFO,
        )

        /** Seeds replayed by every property; fixed so failures are reproducible. */
        val SEEDS = 0..49L
    }

    @Test
    fun `no hang - requests issued during arbitrary bind-death-rebind interleavings always complete`() = runTest {
        repeatScenarios { scenario ->
            assertTrue(
                "all requests must complete under bounded virtual time",
                scenario.requests.all { it.isCompleted },
            )
            // Every request issued at ANY point — not just the final batch —
            // must resolve to success or the typed BackendNotReady; any other
            // exception (or a silently swallowed error) fails the invariant.
            for (deferred in scenario.requests) {
                val result = deferred.getCompleted()
                if (result.isFailure) {
                    val error = (result.exceptionOrNull() as? RnsException)?.error
                    assertEquals(
                        "only the typed BackendNotReady error may surface",
                        RnsError.BackendNotReady,
                        error,
                    )
                }
            }
        }
    }

    @Test
    fun `no stale proxy - after rebind all requests hit the newest backend and initialize recovers`() = runTest {
        repeatScenarios { scenario ->
            // The retrying initialize against the final fresh binding must
            // succeed (punch-list item 10: a stale dead reference must not
            // propagate BackendNotReady to the UI).
            val initialize = scenario.finalInitialize.await()
            assertTrue(
                "initialize must recover to success against the fresh binding, got ${initialize.exceptionOrNull()}",
                initialize.isSuccess,
            )

            // The retry path itself is exercised: when the scenario ended with
            // a dead cached binding, that backend must have received exactly
            // the failed first attempt, and the fresh binding exactly the
            // successful retry. Deleting the retry in BoundRnsCore would leave
            // first-attempt-against-stale failing here.
            if (scenario.staleCacheExercised) {
                val staleCache = scenario.backends[scenario.backends.lastIndex - 1]
                assertEquals(
                    "the dead cached binding must receive exactly the first initialize attempt",
                    1,
                    staleCache.initializeCalls,
                )
            }
            assertEquals(
                "the fresh binding must receive exactly the successful retry initialize",
                1,
                scenario.backends.last().initializeCalls,
            )

            // Post-rebind requests must be served by the newest backend only.
            val before = scenario.backends.map { it.hasPathCalls }
            repeat(3) { scenario.core.hasPath(ByteArray(32)) }
            scenario.backends.forEachIndexed { i, fake ->
                val served = fake.hasPathCalls - before[i]
                assertEquals(
                    "backend #$i must not serve requests after a newer binding landed",
                    if (i == scenario.backends.lastIndex) 3 else 0,
                    served,
                )
            }
        }
    }

    @Test
    fun `no leaked subscriptions - superseded backends have zero networkStatus collectors after rebind`() = runTest {
        repeatScenarios { scenario ->
            scenario.backends.forEachIndexed { i, fake ->
                val expected = if (i == scenario.backends.lastIndex) 1 else 0
                assertEquals(
                    "backend #$i networkStatus collector count after rebind settled",
                    expected,
                    fake.networkStatusEmitter.subscriptionCount.value,
                )
            }
        }
    }

    // ====================================================================
    // Scenario model.
    // ====================================================================

    /**
     * One randomized scenario: a [BoundRnsCore] wired to a `StateFlow` that
     * stands in for the service connection, plus the record of every request
     * issued while playing the interleaving.
     */
    private class Scenario(
        val core: BoundRnsCore,
        val backends: MutableList<RecordingBackend>,
        /** Every request issued during the interleaving, including the final batch. */
        val requests: List<Deferred<Result<Boolean>>>,
        val finalInitialize: Deferred<Result<Unit>>,
        /**
         * True when a dead binding was still cached when the final binding
         * landed — the COLUMBA-AZ shape that exercises the retry path in
         * [BoundRnsCore.initialize]. False when the flow was null at settle
         * (the first attempt simply waits for the fresh binding).
         */
        val staleCacheExercised: Boolean,
    )

    private fun repeatScenarios(block: suspend (Scenario) -> Unit) = runTest {
        for (seed in SEEDS) {
            playScenario(Random(seed), block)
        }
    }

    private suspend fun TestScope.playScenario(random: Random, block: suspend (Scenario) -> Unit) {
        val flow = MutableStateFlow<RnsBackend?>(null)
        // Child scope of the TestScope (same scheduler) so stateIn/flatMapLatest
        // sharing work participates in advanceUntilIdle — see BoundRnsBackendTest.
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val core = BoundRnsCore(flow.asStateFlow(), scope)
        val backends = mutableListOf<RecordingBackend>()
        val requests = mutableListOf<Deferred<Result<Boolean>>>()
        val hasPathDeferreds = mutableListOf<Deferred<Result<Boolean>>>()
        var current: RecordingBackend? = null

        fun bind(): RecordingBackend {
            val fresh = RecordingBackend()
            backends.add(fresh)
            current = fresh
            flow.value = fresh
            return fresh
        }

        // Subscribe once so the stateIn(Eagerly) networkStatus republishing is
        // actually collecting upstreams (the leak invariant observes this).
        val collector = launch { core.networkStatus.collect {} }

        // Everything below — generation, settling, and the caller's assertions
        // inside block() — runs under this guard, so a failure or timeout at
        // any point still releases the collector and the SupervisorJob'd scope.
        try {
            repeat(random.nextInt(8) + 6) {
                advanceUntilIdle()
                when (random.nextInt(7)) {
                    0, 1 -> bind()
                    2 -> flow.value = null // clean disconnect; rebind lands later
                    3 -> current?.dead = true // silent binder death, stale ref cached
                    4 -> { // binder death + null sentinel (onServiceDisconnected path)
                        current?.dead = true
                        flow.value = null
                    }
                    5 -> { // rapid rebind cycle: death + null + fresh bind at once
                        current?.dead = true
                        flow.value = null
                        bind()
                    }
                    else -> requests += async { runCatching { core.hasPath(ByteArray(32)) } }
                }
            }

            // A few more requests issued at whatever mid-rebind state we ended in.
            repeat(random.nextInt(3) + 1) {
                hasPathDeferreds += async { runCatching { core.hasPath(ByteArray(32)) } }
            }
            requests += hasPathDeferreds

            // Settle: supersede everything with a final fresh binding, then issue
            // the retrying initialize that must recover against it. The initialize
            // is STARTED while the dead backend is still cached and given a drain
            // to fail in — only then does the fresh binding land — so the retry
            // path in BoundRnsCore.initialize (awaitNextFreshBound) is what this
            // scenario actually exercises, not a lucky ordering.
            current?.dead = true
            val staleCacheExercised = flow.value != null
            val finalInitialize = async { core.initialize(REFERENCE_CONFIG) }
            advanceUntilIdle() // first attempt hits the dead cache and suspends in awaitNextFreshBound
            val final = RecordingBackend()
            backends.add(final)
            flow.value = final
            advanceUntilIdle() // retry succeeds against the fresh binding

            // Bounded-completion formality. The drain above already settled every
            // deferred; awaiting under a timeout keeps the no-hang intent readable
            // without advanceUntilIdle racing the timeout's own virtual timer.
            advanceUntilIdle()
            withTimeout(10_000) {
                hasPathDeferreds.forEach { it.await() }
                finalInitialize.await()
            }

            block(
                Scenario(
                    core = core,
                    backends = backends,
                    requests = requests,
                    finalInitialize = finalInitialize,
                    staleCacheExercised = staleCacheExercised,
                ),
            )
        } finally {
            collector.cancel()
            scope.coroutineContext.job.cancel()
        }
    }

    // ====================================================================
    // Test doubles.
    // ====================================================================

    /**
     * Records hasPath calls and models binder death: once [dead], calls fail
     * with the typed [RnsError.BackendNotReady] (what the AIDL layer surfaces
     * for a dead binder, per `ClientAidlBridge.remoteToRnsException`).
     */
    private class RecordingBackend : RnsBackend {
        val coreFake = RecordingCore()

        /** Models binder death: surfaced as the typed BackendNotReady error. */
        var dead: Boolean
            get() = coreFake.backendDead
            set(value) { coreFake.backendDead = value }

        val hasPathCalls get() = coreFake.hasPathCalls
        val initializeCalls get() = coreFake.initializeCalls
        val networkStatusEmitter get() = coreFake.networkStatusEmitter

        override val core: RnsCore = coreFake
        override val lxmf: RnsLxmf = StubRnsLxmf()
        override val telephony: RnsTelephony = StubRnsTelephony()
        override val telemetry: RnsTelemetry = StubRnsTelemetry()
        override val nomadnet: RnsNomadnet = StubRnsNomadnet()
        override val transportAdmin: RnsTransportAdmin = StubRnsTransportAdmin()
        override val capabilities: StateFlow<BackendCapabilities> =
            MutableStateFlow(BackendCapabilities.UNKNOWN).asStateFlow()
    }

    private class RecordingCore : RnsCore {
        var initializeCalls = 0
        var backendDead = false
        var hasPathCalls: Int = 0
            private set
        val networkStatusEmitter = MutableStateFlow<NetworkStatus>(NetworkStatus.INITIALIZING)

        override suspend fun initialize(config: ReticulumConfig): Result<Unit> {
            initializeCalls++
            return if (backendDead) {
                Result.failure(RnsException(RnsError.BackendNotReady))
            } else {
                Result.success(Unit)
            }
        }

        override suspend fun hasPath(destinationHash: ByteArray): Boolean {
            hasPathCalls++
            if (backendDead) throw RnsException(RnsError.BackendNotReady)
            return true
        }

        override suspend fun shutdown(): Result<Unit> = Result.success(Unit)
        override val networkStatus: StateFlow<NetworkStatus> = networkStatusEmitter.asStateFlow()
        override val networkChangeAnnounceEvents: Flow<Long> = emptyFlow()
        override suspend fun createIdentity(): Result<Identity> = error("not used")
        override suspend fun loadIdentity(path: String): Result<Identity> = error("not used")
        override suspend fun saveIdentity(identity: Identity, path: String) = Result.success(Unit)
        override suspend fun recallIdentity(hash: ByteArray): Identity? = null
        override suspend fun createIdentityWithName(displayName: String): Map<String, Any> = emptyMap()
        override suspend fun importIdentityFile(fileData: ByteArray, displayName: String): Map<String, Any> = emptyMap()
        override suspend fun exportIdentityFile(keyData: ByteArray, filePath: String): ByteArray = ByteArray(0)
        override suspend fun getFullIdentityKey(): ByteArray? = null
        override suspend fun createDestination(
            identity: Identity,
            direction: Direction,
            type: DestinationType,
            appName: String,
            aspects: List<String>,
        ): Result<Destination> = error("not used")
        override suspend fun announceDestination(destination: Destination, appData: ByteArray?) = Result.success(Unit)
        override suspend fun triggerAutoAnnounce(displayName: String) = Result.success(Unit)
        override fun recordNetworkChangeAnnounce(timestampMs: Long) = Unit
        override suspend fun sendPacket(
            destination: Destination,
            data: ByteArray,
            packetType: PacketType,
        ): Result<PacketReceipt> = error("not used")
        override fun observePackets() = emptyFlow<ReceivedPacket>()
        override suspend fun establishLink(destination: Destination): Result<Link> = error("not used")
        override suspend fun closeLink(link: Link) = Result.success(Unit)
        override suspend fun sendOverLink(link: Link, data: ByteArray) = Result.success(Unit)
        override fun observeLinks() = emptyFlow<LinkEvent>()
        override suspend fun requestPath(destinationHash: ByteArray) = Result.success(Unit)
        override suspend fun persistTransportData() = Unit
        override suspend fun getHopCount(destinationHash: ByteArray): Int? = null
        override suspend fun getNextHopInterfaceName(destinationHash: ByteArray): String? = null
        override suspend fun getPathTableHashes(): List<String> = emptyList()
        override suspend fun probeLinkSpeed(
            destinationHash: ByteArray,
            timeoutSeconds: Float,
            deliveryMethod: String,
        ): LinkSpeedProbeResult = error("not used")
        override suspend fun isTransportEnabled() = false
        override suspend fun establishConversationLink(
            destinationHash: ByteArray,
            timeoutSeconds: Float,
        ): Result<ConversationLinkResult> = error("not used")
        override suspend fun closeConversationLink(destinationHash: ByteArray) = Result.success(false)
        override suspend fun getConversationLinkStatus(destinationHash: ByteArray): ConversationLinkResult = error("not used")
        override fun observeAnnounces() = emptyFlow<AnnounceEvent>()
        override suspend fun restorePeerIdentities(peerIdentities: List<Pair<String, ByteArray>>) = Result.success(0)
        override suspend fun restoreAnnounceIdentities(announces: List<Pair<String, ByteArray>>) = Result.success(0)
        override suspend fun blockDestination(destinationHashHex: String) = Result.success(Unit)
        override suspend fun unblockDestination(destinationHashHex: String) = Result.success(Unit)
        override suspend fun blockIdentity(identityHashHex: String) = Result.success(Unit)
        override suspend fun unblockIdentity(identityHashHex: String) = Result.success(Unit)
        override suspend fun blackholeIdentity(identityHashHex: String) = Result.success(Unit)
        override suspend fun unblackholeIdentity(identityHashHex: String) = Result.success(Unit)
    }

    // Trivial stubs so RecordingBackend is a concrete RnsBackend; none of the
    // properties below are touched by the scenarios under test.
    private class StubRnsLxmf : RnsLxmf {
        override suspend fun sendLxmfMessage(
            destinationHash: ByteArray,
            content: String,
            sourceIdentity: Identity,
            imageData: ByteArray?,
            imageFormat: String?,
            fileAttachments: List<Pair<String, ByteArray>>?,
        ): Result<MessageReceipt> = error("not used")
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
        ): Result<MessageReceipt> = error("not used")
        override suspend fun sendReaction(
            destinationHash: ByteArray,
            targetMessageId: String,
            emoji: String,
            sourceIdentity: Identity,
        ): Result<MessageReceipt> = error("not used")
        override fun observeMessages() = emptyFlow<ReceivedMessage>()
        override fun observeDeliveryStatus() = emptyFlow<DeliveryStatusUpdate>()
        override fun observeTransferProgress() = emptyFlow<TransferProgressUpdate>()
        override suspend fun getLxmfIdentity(): Result<Identity> = error("not used")
        override suspend fun getLxmfDestination(): Result<Destination> = error("not used")
        override suspend fun setOutboundPropagationNode(destHash: ByteArray?) = Result.success(Unit)
        override suspend fun getOutboundPropagationNode(): Result<String?> = Result.success(null)
        override suspend fun requestMessagesFromPropagationNode(
            identityPrivateKey: ByteArray?,
            maxMessages: Int,
        ): Result<PropagationState> = error("not used")
        override suspend fun getPropagationState(): Result<PropagationState> = error("not used")
        override suspend fun cancelMessageSync() = Result.success(Unit)
        override val propagationStateFlow: SharedFlow<PropagationState> =
            MutableStateFlow(PropagationState.IDLE).asStateFlow()
        override fun setConversationActive(active: Boolean) = Unit
        override fun setIncomingMessageSizeLimit(limitKb: Int) = Unit
    }

    private class StubRnsTelemetry : RnsTelemetry {
        override suspend fun sendLocationTelemetry(
            destinationHash: ByteArray,
            telemetry: LocationTelemetry,
            sourceIdentity: Identity,
            iconAppearance: IconAppearance?,
        ): Result<MessageReceipt> = error("not used")
        override suspend fun sendTelemetryRequest(
            destinationHash: ByteArray,
            sourceIdentity: Identity,
            timebase: Long?,
            isCollectorRequest: Boolean,
        ): Result<MessageReceipt> = error("not used")
        override suspend fun setTelemetryCollectorMode(enabled: Boolean) = Result.success(Unit)
        override suspend fun storeOwnTelemetry(locationJson: String, iconAppearance: IconAppearance?) = Result.success(Unit)
        override suspend fun setTelemetryAllowedRequesters(allowedHashes: Set<String>) = Result.success(Unit)
        override val locationTelemetryFlow: SharedFlow<LocationTelemetry> = MutableStateFlow(
            LocationTelemetry(lat = 0.0, lng = 0.0, acc = 0f, ts = 0L),
        ).asStateFlow()
    }

    private class StubRnsNomadnet : RnsNomadnet {
        override suspend fun requestNomadnetPage(
            destinationHash: String,
            path: String,
            formDataJson: String?,
            timeoutSeconds: Float,
        ): Result<NomadnetPageResult> = error("not used")
        override suspend fun cancelNomadnetPageRequest() = Unit
        override suspend fun requestNomadnetMedia(
            destinationHash: String,
            path: String,
            timeoutSeconds: Float,
            maxBytes: Long,
        ): Result<network.columba.app.rns.api.model.NomadnetMediaResult> = error("not used")
        override suspend fun getNomadnetLinkStats(destinationHash: String): NomadnetLinkStats? = null
        override suspend fun getNomadnetRequestStatus(): String = "idle"
        override suspend fun getNomadnetDownloadProgress(): Float = 0f
        override suspend fun identifyNomadnetLink(destinationHash: String) = Result.success(false)
        override suspend fun setIdentifyOnConnectNodes(nodes: Set<String>) = Unit
        override val nomadnetRequestStatusFlow: StateFlow<String> = MutableStateFlow("idle").asStateFlow()
        override val nomadnetDownloadProgressFlow: StateFlow<Float> = MutableStateFlow(0f).asStateFlow()
    }

    private class StubRnsTelephony : RnsTelephony {
        override suspend fun initiateCall(destinationHash: String, profileCode: Int?) = Result.success(Unit)
        override suspend fun answerCall() = Result.success(Unit)
        override suspend fun hangupCall() = Unit
        override suspend fun declineCall() = Unit
        override suspend fun setCallMuted(muted: Boolean) = Unit
        override suspend fun setCallSpeaker(speakerOn: Boolean) = Unit
        override suspend fun getCallAudioRoutes(): Result<List<CallAudioRoute>> = Result.success(emptyList())
        override suspend fun selectCallAudioRoute(deviceId: Int) = Unit
        override suspend fun switchCallProfile(profileCode: Int) = Unit
        override suspend fun cycleCallMode() = Unit
        override suspend fun setPttActive(active: Boolean) = Unit
        override suspend fun getCallState(): Result<VoiceCallState> = error("not used")
        override val callState: StateFlow<CallState> = MutableStateFlow(CallState.Idle).asStateFlow()
        override val remoteIdentity: StateFlow<String?> = MutableStateFlow(null).asStateFlow()
        override val isMuted: StateFlow<Boolean> = MutableStateFlow(false).asStateFlow()
        override val isSpeakerOn: StateFlow<Boolean> = MutableStateFlow(false).asStateFlow()
        override val isPttMode: StateFlow<Boolean> = MutableStateFlow(false).asStateFlow()
        override val isPttActive: StateFlow<Boolean> = MutableStateFlow(false).asStateFlow()
        override val activeProfileCode: StateFlow<Int?> = MutableStateFlow(null).asStateFlow()
        override val callMode: StateFlow<String?> = MutableStateFlow(null).asStateFlow()
        override suspend fun setConnecting(destinationHash: String) = Unit
        override suspend fun setEnded() = Unit
        override suspend fun setMutedLocally(muted: Boolean) = Unit
        override suspend fun setSpeakerLocally(enabled: Boolean) = Unit
        override suspend fun setPttModeLocally(enabled: Boolean) = Unit
        override suspend fun setPttActiveLocally(active: Boolean) = Unit
        override suspend fun setIncomingEnabled(enabled: Boolean) = Unit
    }

    private class StubRnsTransportAdmin : RnsTransportAdmin {
        override fun setBatteryProfile(profile: BatteryProfile) = Unit
        override suspend fun reloadInterfaces(configs: List<InterfaceConfig>) = Unit
        override suspend fun setDiscoveryEnabled(enabled: Boolean) = Unit
        override suspend fun setAutoconnectLimit(count: Int) = Unit
        override suspend fun setAutoconnectIfacOnly(enabled: Boolean) = Unit
        override suspend fun getDiscoveredInterfaces(): List<DiscoveredInterface> = emptyList()
        override suspend fun isDiscoveryEnabled() = false
        override suspend fun getAutoconnectedEndpoints() = emptySet<String>()
        override suspend fun isSharedInstanceAvailable() = false
        override suspend fun isHostingSharedInstance() = false
        override suspend fun getSharedInstanceAccessConfig(): String? = null
        override suspend fun getDebugInfo() = emptyMap<String, Any>()
        override suspend fun getInterfaceStatusSnapshot(): List<Map<String, Any>> = emptyList()
        override suspend fun getFailedInterfaces(): List<FailedInterface> = emptyList()
        override suspend fun getInterfaceStats(interfaceName: String) = null
        override suspend fun reconnectRNodeInterface() = Unit
        override fun getRNodeRssi(): Int = -100
        override suspend fun getRNodeBattery(): Int = -1
        override fun getBleConnectionDetails(): String = "[]"
        override val interfaceStatusChanged: SharedFlow<Unit> =
            MutableStateFlow(Unit).asStateFlow()
        override val bleConnectionsFlow: SharedFlow<String> = MutableStateFlow("[]").asStateFlow()
        override val debugInfoFlow: SharedFlow<String> = MutableStateFlow("").asStateFlow()
        override val interfaceStatusSnapshotFlow: SharedFlow<String> = MutableStateFlow("").asStateFlow()
        override val interfaceStatusFlow: SharedFlow<String> = MutableStateFlow("").asStateFlow()
        override val rnodeAvailableFlow: StateFlow<Boolean> = MutableStateFlow(false).asStateFlow()
        override val reactionReceivedFlow: SharedFlow<String> = MutableStateFlow("").asStateFlow()
    }
}
