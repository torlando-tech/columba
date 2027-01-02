package network.columba.app.service

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import network.columba.app.rns.api.RnsCore
import network.columba.app.rns.api.model.AnnounceEvent
import network.columba.app.rns.api.model.ConversationLinkResult
import network.columba.app.rns.api.model.Destination
import network.columba.app.rns.api.model.DestinationType
import network.columba.app.rns.api.model.Direction
import network.columba.app.rns.api.model.Identity
import network.columba.app.rns.api.model.Link
import network.columba.app.rns.api.model.LinkEvent
import network.columba.app.rns.api.model.LinkSpeedProbeResult
import network.columba.app.rns.api.model.NetworkStatus
import network.columba.app.rns.api.model.PacketReceipt
import network.columba.app.rns.api.model.PacketType
import network.columba.app.rns.api.model.ReceivedPacket
import network.columba.app.rns.api.model.ReticulumConfig

/**
 * Concrete consuming fake for the restore calls exercised by InterfaceConfigManager.
 * Each restore call records the exact hash/key pairs it received, then delegates to a
 * configurable result handler so tests can cover success, partial success, failure and
 * cancellation without relying on unconsumed mock stubs.
 */
internal class RestoringRnsCore : RnsCore {
    var initializeCalls = 0
    var shutdownCalls = 0
    var peerRestoreCalls = 0
    var announceRestoreCalls = 0
    val consumedPeerIdentities = mutableListOf<List<Pair<String, ByteArray>>>()
    val consumedAnnounceIdentities = mutableListOf<List<Pair<String, ByteArray>>>()

    var peerRestoreHandler: (List<Pair<String, ByteArray>>) -> Result<Int> =
        { Result.success(it.size) }
    var announceRestoreHandler: (List<Pair<String, ByteArray>>) -> Result<Int> =
        { Result.success(it.size) }

    private val networkStatusEmitter = MutableStateFlow<NetworkStatus>(NetworkStatus.INITIALIZING)

    override suspend fun initialize(config: ReticulumConfig): Result<Unit> {
        initializeCalls++
        return Result.success(Unit)
    }

    override suspend fun shutdown(): Result<Unit> {
        shutdownCalls++
        return Result.success(Unit)
    }

    override val networkStatus: StateFlow<NetworkStatus> = networkStatusEmitter.asStateFlow()

    override suspend fun createIdentity(): Result<Identity> = error("not used")

    override suspend fun loadIdentity(path: String): Result<Identity> = error("not used")

    override suspend fun saveIdentity(
        identity: Identity,
        path: String,
    ): Result<Unit> = Result.success(Unit)

    override suspend fun recallIdentity(hash: ByteArray): Identity? = null

    override suspend fun createIdentityWithName(displayName: String): Map<String, Any> = emptyMap()

    override suspend fun importIdentityFile(
        fileData: ByteArray,
        displayName: String,
    ): Map<String, Any> = emptyMap()

    override suspend fun exportIdentityFile(
        keyData: ByteArray,
        filePath: String,
    ): ByteArray = ByteArray(0)

    override suspend fun getFullIdentityKey(): ByteArray? = null

    override suspend fun createDestination(
        identity: Identity,
        direction: Direction,
        type: DestinationType,
        appName: String,
        aspects: List<String>,
    ): Result<Destination> = error("not used")

    override suspend fun announceDestination(
        destination: Destination,
        appData: ByteArray?,
    ): Result<Unit> = Result.success(Unit)

    override suspend fun triggerAutoAnnounce(displayName: String): Result<Unit> = Result.success(Unit)

    override val networkChangeAnnounceEvents: Flow<Long> = emptyFlow()

    override fun recordNetworkChangeAnnounce(timestampMs: Long) = Unit

    override suspend fun sendPacket(
        destination: Destination,
        data: ByteArray,
        packetType: PacketType,
    ): Result<PacketReceipt> = error("not used")

    override fun observePackets(): Flow<ReceivedPacket> = emptyFlow()

    override suspend fun establishLink(destination: Destination): Result<Link> = error("not used")

    override suspend fun closeLink(link: Link): Result<Unit> = Result.success(Unit)

    override suspend fun sendOverLink(
        link: Link,
        data: ByteArray,
    ): Result<Unit> = Result.success(Unit)

    override fun observeLinks(): Flow<LinkEvent> = emptyFlow()

    override suspend fun hasPath(destinationHash: ByteArray): Boolean = false

    override suspend fun requestPath(destinationHash: ByteArray): Result<Unit> = Result.success(Unit)

    override suspend fun persistTransportData() = Unit

    override suspend fun getHopCount(destinationHash: ByteArray): Int? = null

    override suspend fun getNextHopInterfaceName(destinationHash: ByteArray): String? = null

    override suspend fun getPathTableHashes(): List<String> = emptyList()

    override suspend fun probeLinkSpeed(
        destinationHash: ByteArray,
        timeoutSeconds: Float,
        deliveryMethod: String,
    ): LinkSpeedProbeResult = error("not used")

    override suspend fun isTransportEnabled(): Boolean = false

    override suspend fun establishConversationLink(
        destinationHash: ByteArray,
        timeoutSeconds: Float,
    ): Result<ConversationLinkResult> = error("not used")

    override suspend fun closeConversationLink(destinationHash: ByteArray): Result<Boolean> =
        Result.success(false)

    override suspend fun getConversationLinkStatus(
        destinationHash: ByteArray,
    ): ConversationLinkResult = error("not used")

    override fun observeAnnounces(): Flow<AnnounceEvent> = emptyFlow()

    override suspend fun restorePeerIdentities(
        peerIdentities: List<Pair<String, ByteArray>>,
    ): Result<Int> {
        peerRestoreCalls++
        consumedPeerIdentities += peerIdentities.map { it.first to it.second.copyOf() }
        return peerRestoreHandler(peerIdentities)
    }

    override suspend fun restoreAnnounceIdentities(
        announces: List<Pair<String, ByteArray>>,
    ): Result<Int> {
        announceRestoreCalls++
        consumedAnnounceIdentities += announces.map { it.first to it.second.copyOf() }
        return announceRestoreHandler(announces)
    }

    override suspend fun blockDestination(destinationHashHex: String): Result<Unit> =
        Result.success(Unit)

    override suspend fun unblockDestination(destinationHashHex: String): Result<Unit> =
        Result.success(Unit)

    override suspend fun blockIdentity(identityHashHex: String): Result<Unit> = Result.success(Unit)

    override suspend fun unblockIdentity(identityHashHex: String): Result<Unit> = Result.success(Unit)

    override suspend fun blackholeIdentity(identityHashHex: String): Result<Unit> = Result.success(Unit)

    override suspend fun unblackholeIdentity(identityHashHex: String): Result<Unit> =
        Result.success(Unit)
}
