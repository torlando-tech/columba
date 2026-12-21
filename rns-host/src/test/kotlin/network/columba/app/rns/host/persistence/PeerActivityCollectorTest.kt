package network.columba.app.rns.host.persistence

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import network.columba.app.data.db.entity.PeerActivityType
import network.columba.app.data.model.InterfaceType
import network.columba.app.rns.api.model.AnnounceEvent
import network.columba.app.rns.api.model.DeliveryStatus
import network.columba.app.rns.api.model.DeliveryStatusUpdate
import network.columba.app.rns.api.model.Identity
import network.columba.app.rns.api.model.Link
import network.columba.app.rns.api.model.LinkEvent
import network.columba.app.rns.api.model.LocationTelemetry
import network.columba.app.rns.api.model.NodeType
import network.columba.app.rns.api.model.ReceivedMessage
import network.columba.app.rns.api.RnsBackend
import network.columba.app.rns.api.RnsCore
import network.columba.app.rns.api.RnsLxmf
import network.columba.app.rns.api.RnsTelemetry
import network.columba.app.rns.api.RnsTransportAdmin
import network.columba.app.rns.api.util.Aspects
import network.columba.app.rns.host.notifications.ServiceMessageNotifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Before
import org.junit.Test
import org.msgpack.core.MessagePack

@OptIn(ExperimentalCoroutinesApi::class)
class PeerActivityCollectorTest {
    private val backend = mockk<RnsBackend>()
    private val core = mockk<RnsCore>()
    private val lxmf = mockk<RnsLxmf>()
    private val telemetryApi = mockk<RnsTelemetry>()
    private val transportAdmin = mockk<RnsTransportAdmin>()
    private val persistence = mockk<ServicePersistenceManager>()
    private val notifier = mockk<ServiceMessageNotifier>()
    private val messages = MutableSharedFlow<ReceivedMessage>(extraBufferCapacity = 4)
    private val announces = MutableSharedFlow<AnnounceEvent>(extraBufferCapacity = 4)
    private val statuses = MutableSharedFlow<DeliveryStatusUpdate>(extraBufferCapacity = 8)
    private val telemetry = MutableSharedFlow<LocationTelemetry>(extraBufferCapacity = 4)
    private val links = MutableSharedFlow<LinkEvent>(extraBufferCapacity = 4)
    private val reactions = MutableSharedFlow<String>(extraBufferCapacity = 4)
    private lateinit var collector: PeerActivityCollector

    @Before
    fun setup() {
        every { backend.core } returns core
        every { backend.lxmf } returns lxmf
        every { backend.telemetry } returns telemetryApi
        every { backend.transportAdmin } returns transportAdmin
        every { lxmf.observeMessages() } returns messages
        every { lxmf.observeDeliveryStatus() } returns statuses
        every { core.observeAnnounces() } returns announces
        every { core.observeLinks() } returns links
        every { telemetryApi.locationTelemetryFlow } returns telemetry
        every { transportAdmin.reactionReceivedFlow } returns reactions
        coEvery { persistence.recordPeerActivity(any(), any(), any()) } returns true
        coEvery { notifier.notifyReceivedMessage(any()) } returns Unit
        coEvery { persistence.persistReceivedMessage(match { it.messageHash == "message" }) } returns
            ReceivedMessagePersist.Inserted(
                identityHash = "identity",
                messageId = "message",
                peerHash = "peer",
                peerName = "Peer",
                preview = "hello",
                threadIdHex = null,
                isSavedPeer = false,
            )
        // A replay of an already-stored message must never notify again.
        coEvery { persistence.persistReceivedMessage(match { it.messageHash == "replay" }) } returns
            ReceivedMessagePersist.Duplicate
        coEvery { persistence.persistIncomingMessageActivity(any(), any(), any(), any()) } returns true
        coEvery { persistence.persistReactionActivity(any(), any(), any()) } returns true
        coEvery { persistence.persistDeliveryProof(any(), any()) } returns true
        coEvery { persistence.persistDeliveryStatus(any()) } returns true
        coEvery { persistence.persistTelemetryActivity(any(), any(), any(), any()) } returns true
        coEvery {
            persistence.persistAnnounce(
                any(),
                any(),
                any(),
                any(),
                any(),
                any(),
                any(),
                any(),
                any(),
                any(),
                any(),
                any(),
                any(),
                any(),
                any(),
                any(),
            )
        } returns true

        collector = PeerActivityCollector(backend, persistence, notifier) { 500L }
    }

    @Test
    fun `collector records inbound events and rejects unverified states`() = runTest {
        val firstJob = collector.start(this)
        val secondJob = collector.start(this)
        assertSame(firstJob, secondJob)
        runCurrent()

        emitInboundEvents()
        runCurrent()

        verifyMessagePersistence(persistence, sourceHex(), notifier)
        verifyAnnounceAndDeliveryPersistence(persistence, sourceHex(), announcePublicKey)

        firstJob.cancel()
        runCurrent()
        val restartedJob = collector.start(this)
        assertNotSame(firstJob, restartedJob)
        restartedJob.cancel()
        advanceUntilIdle()
    }

    @Test
    fun `collector forwards propagation node metadata and transfer limit`() = runTest {
        val job = collector.start(this)
        runCurrent()

        announces.emit(propagationAnnounce(source, announcePublicKey))
        runCurrent()

        val propagationTransferLimitSlot = slot<Int>()
        coVerify(exactly = 1) {
            persistence.persistAnnounce(
                destinationHash = sourceHex(),
                peerName = "Relay Alpha",
                publicKey = announcePublicKey,
                appData = any(),
                hops = 4,
                timestamp = 500L,
                nodeType = NodeType.PROPAGATION_NODE.name,
                receivingInterface = "RNodeInterface[Radio]",
                receivingInterfaceType = InterfaceType.RNODE.storageName,
                aspect = Aspects.LXMF_PROPAGATION,
                stampCost = 16,
                stampCostFlexibility = 3,
                peeringCost = 18,
                propagationTransferLimitKb = capture(propagationTransferLimitSlot),
                announcePacketHash = "0a0b0c0d",
                isPathResponse = false,
            )
        }
        assertEquals(256, propagationTransferLimitSlot.captured)

        job.cancel()
        advanceUntilIdle()
    }

    private val source = ByteArray(16) { it.toByte() }
    private val announcePublicKey = ByteArray(32) { (it + 1).toByte() }

    private fun sourceHex(): String = source.joinToString("") { "%02x".format(it) }

    /** One of each event type, including the ones the collector must reject. */
    private suspend fun emitInboundEvents() {
        messages.emit(ReceivedMessage("message", "hello", source, ByteArray(16), Long.MAX_VALUE))
        messages.emit(ReceivedMessage("replay", "hello again", source, ByteArray(16), Long.MAX_VALUE))
        val announceIdentityHash = ByteArray(16) { (it + 32).toByte() }
        announces.emit(lxmfDeliveryAnnounce(source, announceIdentityHash, announcePublicKey))
        announces.emit(lxmfDeliveryAnnounce(source, announceIdentityHash, byteArrayOf()))
        val identityHash = "originating-identity"
        statuses.emit(DeliveryStatusUpdate("delivered", DeliveryStatus.DELIVERED, Long.MAX_VALUE, identityHash))
        statuses.emit(DeliveryStatusUpdate("failed", DeliveryStatus.FAILED, Long.MAX_VALUE, identityHash))
        statuses.emit(DeliveryStatusUpdate("propagated", DeliveryStatus.PROPAGATED, Long.MAX_VALUE, identityHash))
        telemetry.emit(LocationTelemetry(lat = 1.0, lng = 2.0, acc = 3f, ts = Long.MAX_VALUE, sourceHash = "direct", isDirect = true))
        telemetry.emit(LocationTelemetry(lat = 1.0, lng = 2.0, acc = 3f, ts = Long.MAX_VALUE, sourceHash = "relayed", isDirect = false))
        reactions.emit(
            """{"reaction_to":"target","emoji":"👍","sender":"spoofed-peer","source_hash":"reaction-peer","timestamp":123}""",
        )
        reactions.emit("not-json")
        val link = mockk<Link>()
        every { link.destination.hexHash } returns "linked-peer"
        links.emit(LinkEvent.Established(link))
        links.emit(LinkEvent.Closed(link, "closed"))
    }

    private fun lxmfDeliveryAnnounce(
        destinationHash: ByteArray,
        identityHash: ByteArray,
        publicKey: ByteArray,
    ) = AnnounceEvent(
        destinationHash = destinationHash,
        identity = Identity(identityHash, publicKey, null),
        // Canonical LXMF delivery announce: msgpack
        // [binary display_name, nil stamp_cost, supported_functions].
        // Leave displayName null to prove service-side persistence can recover
        // the iOS name directly from app_data below the IPC seam.
        appData =
            byteArrayOf(0x93.toByte(), 0xc4.toByte(), 0x08.toByte()) +
                "iOS Name".encodeToByteArray() +
                byteArrayOf(0xc0.toByte(), 0x91.toByte(), 0x00.toByte()),
        hops = 1,
        timestamp = Long.MAX_VALUE,
        nodeType = NodeType.PEER,
        receivingInterface = "Bluetooth_LE",
        aspect = "lxmf.delivery",
        displayName = null,
        announcePacketHash = byteArrayOf(0x00, 0x80.toByte(), 0xFF.toByte(), 0x01),
        isPathResponse = false,
    )

    private fun propagationAnnounce(
        destinationHash: ByteArray,
        publicKey: ByteArray,
    ): AnnounceEvent {
        val packer = MessagePack.newDefaultBufferPacker()
        packer.packArrayHeader(7)
        packer.packBoolean(false)
        packer.packLong(1_700_000_000L)
        packer.packBoolean(true)
        packer.packDouble(256.0)
        packer.packDouble(10240.0)
        packer.packArrayHeader(3)
        packer.packInt(16)
        packer.packInt(3)
        packer.packInt(18)
        packer.packMapHeader(2)
        packer.packInt(0xFE)
        packer.packString("lxmd")
        packer.packInt(0x01)
        val name = "Relay Alpha".encodeToByteArray()
        packer.packBinaryHeader(name.size)
        packer.writePayload(name)
        val appData = packer.toByteArray()
        packer.close()

        return AnnounceEvent(
            destinationHash = destinationHash,
            identity = Identity(ByteArray(16) { (it + 32).toByte() }, publicKey, null),
            appData = appData,
            hops = 4,
            timestamp = Long.MAX_VALUE,
            nodeType = NodeType.PROPAGATION_NODE,
            receivingInterface = "RNodeInterface[Radio]",
            aspect = Aspects.LXMF_PROPAGATION,
            displayName = null,
            stampCost = 16,
            stampCostFlexibility = 3,
            peeringCost = 18,
            announcePacketHash = byteArrayOf(0x0a, 0x0b, 0x0c, 0x0d),
            isPathResponse = false,
        )
    }

    private fun verifyMessagePersistence(
        persistence: ServicePersistenceManager,
        sourceHex: String,
        notifier: ServiceMessageNotifier,
    ) {
        coVerify(exactly = 1) {
            persistence.persistIncomingMessageActivity("message", sourceHex, null, 500L)
        }
        coVerify(exactly = 1) {
            persistence.persistIncomingMessageActivity("replay", sourceHex, null, 500L)
        }
        // Only the Inserted outcome notifies; the Duplicate above must not.
        coVerify(exactly = 1) {
            notifier.notifyReceivedMessage(match { it.messageId == "message" })
        }
        coVerify(exactly = 0) {
            notifier.notifyReceivedMessage(match { it.messageId == "replay" })
        }
    }

    private fun verifyAnnounceAndDeliveryPersistence(
        persistence: ServicePersistenceManager,
        sourceHex: String,
        announcePublicKey: ByteArray,
    ) {
        coVerify(exactly = 1) {
            persistence.persistAnnounce(
                destinationHash = sourceHex,
                peerName = "iOS Name",
                publicKey = announcePublicKey,
                appData = any(),
                hops = 1,
                timestamp = 500L,
                nodeType = NodeType.PEER.name,
                receivingInterface = "Bluetooth_LE",
                receivingInterfaceType = any(),
                aspect = "lxmf.delivery",
                stampCost = null,
                stampCostFlexibility = null,
                peeringCost = null,
                propagationTransferLimitKb = null,
                announcePacketHash = "0080ff01",
                isPathResponse = false,
            )
        }
        coVerify(exactly = 0) {
            persistence.recordPeerActivity(sourceHex, PeerActivityType.ANNOUNCE, any())
        }
        coVerify(exactly = 1) {
            persistence.persistDeliveryProof(
                DeliveryStatusUpdate("delivered", DeliveryStatus.DELIVERED, Long.MAX_VALUE, "originating-identity"),
                500L,
            )
        }
        coVerify(exactly = 0) {
            persistence.persistDeliveryProof(match { it.messageHash == "failed" }, any())
        }
        coVerify(exactly = 0) {
            persistence.persistDeliveryProof(match { it.messageHash == "propagated" }, any())
        }
        coVerify(exactly = 1) {
            persistence.persistDeliveryStatus(
                DeliveryStatusUpdate("delivered", DeliveryStatus.DELIVERED, Long.MAX_VALUE, "originating-identity"),
            )
        }
        coVerify(exactly = 1) {
            persistence.persistDeliveryStatus(
                DeliveryStatusUpdate("failed", DeliveryStatus.FAILED, Long.MAX_VALUE, "originating-identity"),
            )
        }
        coVerify(exactly = 1) {
            persistence.persistDeliveryStatus(
                DeliveryStatusUpdate("propagated", DeliveryStatus.PROPAGATED, Long.MAX_VALUE, "originating-identity"),
            )
        }
        coVerify(exactly = 1) {
            persistence.persistTelemetryActivity(
                "direct",
                "direct:${Long.MAX_VALUE}:${1.0.toBits()}:${2.0.toBits()}:${3f.toRawBits()}:false",
                500L,
                true,
            )
        }
        coVerify(exactly = 1) {
            persistence.persistTelemetryActivity(
                "relayed",
                "relayed:${Long.MAX_VALUE}:${1.0.toBits()}:${2.0.toBits()}:${3f.toRawBits()}:false",
                500L,
                false,
            )
        }
        coVerify(exactly = 1) {
            persistence.persistReactionActivity("reaction-peer:target:👍:123", "reaction-peer", 500L)
        }
        coVerify(exactly = 1) {
            persistence.recordPeerActivity("linked-peer", PeerActivityType.LINK, 500L)
        }
    }
}
