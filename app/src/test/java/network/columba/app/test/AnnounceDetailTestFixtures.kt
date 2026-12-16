// MIGRATED-COPY of ui/src/test/java/network/columba/app/test/AnnounceDetailTestFixtures.kt; dedupe in cleanup wave
package network.columba.app.test

import network.columba.app.data.repository.Announce

/**
 * Fixtures for the harness classes over `AnnounceDetailScreen`
 * (`.scratch/ui-extraction-harness/plan-harness.md` §5).
 *
 * The screen renders seven values from [network.columba.app.viewmodel.AnnounceStreamViewModel]
 * state and calls six more methods through its buttons, so every harness class would otherwise
 * repeat the same wiring — and, worse, a test that forgot one would fail with a MockK exception
 * instead of the assertion it meant to make. Everything the screen observes is declared here and
 * every callback is recorded, per plan §4 (no relaxed mocks).
 */
object AnnounceDetailTestFixtures {
    const val HASH = "0102030405060708090a0b0c0d0e0f10"

    /**
     * The fields the harness classes actually vary. The rest of [Announce] is filled with values
     * that keep every card on the screen deterministic; a test that needs another field calls
     * `.copy(...)` on the result rather than growing this list (detekt's parameter limit).
     */
    fun announce(
        destinationHash: String = HASH,
        peerName: String = "Harness Peer",
        nodeType: String = "LXMF_PEER",
        aspect: String? = "lxmf.delivery",
        stampCost: Int? = null,
        stampCostFlexibility: Int? = null,
    ): Announce =
        Announce(
            destinationHash = destinationHash,
            peerName = peerName,
            publicKey = ByteArray(32) { it.toByte() },
            appData = null,
            hops = 1,
            // Seen "now", so the relative form the screen shows is stable; Bluetooth, so the
            // Current Path card always renders.
            lastSeenTimestamp = System.currentTimeMillis(),
            nodeType = nodeType,
            receivingInterface = "BLE",
            receivingInterfaceType = "BLE",
            aspect = aspect,
            isFavorite = false,
            stampCost = stampCost,
            stampCostFlexibility = stampCostFlexibility,
            peeringCost = null,
            propagationTransferLimitKb = null,
        )

    /**
     * Recorded state + callbacks standing in for the hoisted ViewModel seam.
     * The parameter list mirrors what the screen renders; the callback lists are
     * what tests assert instead of `verify` on a mocked ViewModel.
     */
    @Suppress("detekt:LongParameterList")
    fun announceDetailStub(
        announce: Announce? = announce(),
        isContact: Boolean = false,
        isMyRelay: Boolean = false,
        isPreferredRelay: Boolean = false,
        linkedAnnounces: List<Announce> = emptyList(),
        transportEnabled: Boolean = false,
    ): AnnounceDetailStub =
        AnnounceDetailStub(
            announce = announce,
            isContact = isContact,
            isMyRelay = isMyRelay,
            isPreferredRelay = isPreferredRelay,
            linkedAnnounces = linkedAnnounces,
            transportEnabled = transportEnabled,
        )

    /** Back-compat alias used by the auto-identify harness class. */
    fun autoIdentifyNodes(nodes: Set<String> = emptySet()): Set<String> = nodes
}

/** Recorded invocations of the detail screen's hoisted callbacks. */
class AnnounceDetailStub(
    val announce: Announce?,
    val isContact: Boolean,
    val isMyRelay: Boolean,
    val isPreferredRelay: Boolean,
    val linkedAnnounces: List<Announce>,
    val transportEnabled: Boolean,
) {
    val toggledContacts = mutableListOf<String>()
    val setAsMyRelays = mutableListOf<String>()
    val priorityAdds = mutableListOf<Pair<String, String?>>()
    val blocks = mutableListOf<BlockCall>()
    val unsets = mutableListOf<Pair<String, Boolean>>()
    val autoIdentifyWrites = mutableListOf<Pair<String, Boolean>>()

    /** Arguments of one [blockPeer]-shaped callback invocation. */
    data class BlockCall(
        val destinationHash: String,
        val peerName: String,
        val publicKey: ByteArray?,
        val blackholeEnabled: Boolean,
    )
}
