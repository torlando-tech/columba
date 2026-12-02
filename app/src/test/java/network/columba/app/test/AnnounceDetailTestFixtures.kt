package network.columba.app.test

import network.columba.app.data.repository.Announce
import network.columba.app.viewmodel.AnnounceStreamViewModel
import network.columba.app.viewmodel.NomadNetAutoIdentifyViewModel
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Fixtures for the harness classes over `AnnounceDetailScreen`
 * (`.scratch/ui-extraction-harness/plan-harness.md` §5).
 *
 * The screen reads six flows off [AnnounceStreamViewModel] before it renders anything and calls
 * five more methods through its buttons, so every harness class would otherwise repeat the same
 * eleven `every` lines - and, worse, a test that forgot one would fail with a MockK exception
 * instead of the assertion it meant to make. Everything the screen observes is stubbed here,
 * explicitly, per plan §4 (no relaxed mocks).
 */
object AnnounceDetailTestFixtures {
    const val HASH = "0102030405060708090a0b0c0d0e0f10"

    fun announce(
        destinationHash: String = HASH,
        peerName: String = "Harness Peer",
        nodeType: String = "LXMF_PEER",
        aspect: String? = "lxmf.delivery",
        hops: Int = 1,
        lastSeenTimestamp: Long = System.currentTimeMillis(),
        receivingInterface: String? = "BLE",
        stampCost: Int? = null,
        stampCostFlexibility: Int? = null,
        peeringCost: Int? = null,
        propagationTransferLimitKb: Int? = null,
    ): Announce =
        Announce(
            destinationHash = destinationHash,
            peerName = peerName,
            publicKey = ByteArray(32) { it.toByte() },
            appData = null,
            hops = hops,
            lastSeenTimestamp = lastSeenTimestamp,
            nodeType = nodeType,
            receivingInterface = receivingInterface,
            receivingInterfaceType = receivingInterface,
            aspect = aspect,
            isFavorite = false,
            stampCost = stampCost,
            stampCostFlexibility = stampCostFlexibility,
            peeringCost = peeringCost,
            propagationTransferLimitKb = propagationTransferLimitKb,
        )

    fun announceStreamViewModel(
        announce: Announce? = announce(),
        isContact: Boolean = false,
        isMyRelay: Boolean = false,
        isPreferredRelay: Boolean = false,
        linkedAnnounces: List<Announce> = emptyList(),
        transportEnabled: Boolean = false,
    ): AnnounceStreamViewModel =
        mockk {
            every { getAnnounceFlow(any()) } returns MutableStateFlow(announce)
            every { isContactFlow(any()) } returns MutableStateFlow(isContact)
            every { isMyRelayFlow(any()) } returns MutableStateFlow(isMyRelay)
            every { isPreferredRelayFlow(any()) } returns MutableStateFlow(isPreferredRelay)
            every { getLinkedAnnouncesFlow(any()) } returns MutableStateFlow(linkedAnnounces)
            every { getRecentInterfaceSightings(any()) } returns MutableStateFlow(emptyList())
            every { isTransportEnabled } returns MutableStateFlow(transportEnabled)
            every { toggleContact(any()) } just Runs
            every { setAsMyRelay(any()) } just Runs
            every { addToPriorityList(any(), any()) } just Runs
            every { blockPeer(any(), any(), any(), any()) } just Runs
            every { unsetRelayAndDelete(any(), any()) } just Runs
        }

    fun autoIdentifyViewModel(nodes: Set<String> = emptySet()): NomadNetAutoIdentifyViewModel =
        mockk {
            every { autoIdentifyNodes } returns MutableStateFlow(nodes)
            every { setAutoIdentifyForNode(any(), any()) } just Runs
        }
}
