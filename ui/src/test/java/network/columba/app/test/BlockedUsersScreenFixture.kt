package network.columba.app.test

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.ComposeTestRule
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
    blockedPeers: List<BlockedPeerEntity> = emptyList(),
) {
    /**
     * Deterministic recomposition trigger the rendered composition reads; see
     * [RecompositionChurn]. Call [churn] between interactions (the default)
     * or suppress with `churn.withoutChurn { }`.
     */
    val churn = RecompositionChurn()

    /** Times `Render` ran; a churn must increment it (tests assert this). */
    var renderRuns: Int = 0

    /**
     * Forces one recomposition of the rendered screen and waits for it to
     * settle: the churn contract — recomposition must be observationally
     * silent except for changes the state itself requires. No-op inside
     * `churn.withoutChurn { }`.
     */
    fun churn(rule: ComposeTestRule) = rule.churn(churn)

    // Compose-observable so a callback that mutates the fixture recomposes the
    // rendered screen (the flow-backed seam this replaces).
    var blockedPeers: List<BlockedPeerEntity> by mutableStateOf(blockedPeers)

    val unblockCalls = mutableListOf<BlockedPeerEntity>()
    val toggleBlackholeCalls = mutableListOf<Pair<BlockedPeerEntity, Boolean>>()

    @Composable
    fun Render(onBackClick: () -> Unit = {}) {
        // Read so a churn bump recomposes the whole Render body, rebuilding
        // every parameter object the screen receives — the shape of the
        // ordinary state change a real caller's recomposition produces.
        @Suppress("UNUSED_EXPRESSION")
        churn.tick
        renderRuns++
        BlockedUsersScreen(
            onBackClick = onBackClick,
            onUnblock = { unblockCalls += it },
            onToggleBlackhole = { peer, enabled -> toggleBlackholeCalls += peer to enabled },
            // Fresh instances of unstable-typed state: Compose compares unstable
            // parameters by reference, so a copied-but-otherwise-equal list
            // guarantees a churn re-enters the screen's own body instead of
            // skipping the call.
            blockedPeers = blockedPeers.map { it.copy() },
        )
    }
}
