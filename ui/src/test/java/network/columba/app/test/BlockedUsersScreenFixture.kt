package network.columba.app.test

import androidx.compose.runtime.Composable
import network.columba.app.data.db.entity.BlockedPeerEntity
import network.columba.app.ui.screens.BlockedUsersScreen

/**
 * State-only seam for [BlockedUsersScreen] harness tests.
 *
 * The screen takes precomputed state and callbacks; its ViewModel stays in :app and is
 * wired at the navigation call site. A harness renders the peer list it wants to
 * characterize directly, and the two row actions record into [unblockCalls] and
 * [toggleBlackholeCalls] instead of reaching a live repository — they record but do
 * not mutate, so the rendered list and switch states survive the calls exactly as the
 * flow-backed seam they replace did.
 */
class BlockedUsersScreenFixture(
    val blockedPeers: List<BlockedPeerEntity> = emptyList(),
) {
    val unblockCalls = mutableListOf<BlockedPeerEntity>()
    val toggleBlackholeCalls = mutableListOf<Pair<BlockedPeerEntity, Boolean>>()

    @Composable
    fun Render(onBackClick: () -> Unit = {}) {
        BlockedUsersScreen(
            onBackClick = onBackClick,
            onUnblock = { unblockCalls += it },
            onToggleBlackhole = { peer, enabled -> toggleBlackholeCalls += peer to enabled },
            blockedPeers = blockedPeers,
        )
    }
}
