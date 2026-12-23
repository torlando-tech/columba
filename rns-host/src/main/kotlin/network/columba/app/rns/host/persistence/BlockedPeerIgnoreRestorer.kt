package network.columba.app.rns.host.persistence

import android.util.Log
import network.columba.app.data.db.ColumbaDatabase
import network.columba.app.rns.api.RnsCore

/**
 * Re-applies blocked-peer destinations to the LXMF router's in-memory
 * `ignored_list` after the backend becomes ready.
 *
 * Upstream LXMF keeps `ignored_list` in memory only — every restart of the
 * `:reticulum` process (reboot, OOM kill, config re-apply) creates a fresh
 * router with an empty list, so without this restore, previously blocked
 * peers leak notifications from the moment the backend comes back up. The
 * durable authority is the `blocked_peers` table (written by the UI process
 * before `blockDestination` returns), so any process can rebuild the router
 * state: the UI (InterfaceConfigManager, after `initialize()`), the service
 * self-init path ([BackendInitializer], where the UI process may be dead),
 * or app cold start (ColumbaApplication, headless boot recovery).
 *
 * The restore reconciles against live block-state changes: a peer unblocked
 * while this snapshot was being applied is un-ignored again, so a stale
 * restore can never overwrite a completed unblock. The unblock flows remove
 * the durable row before their RPC (see CallDetailsViewModel's "durable
 * authority is removed first" comment), so if the row deletion has not
 * committed by the reconcile read below, the flow's own — mutex-serialized
 * in [RnsCore.unblockDestination] — RPC removes the stale entry. Either
 * ordering converges to unblocked.
 *
 * Delivery-window note: the backend wires its delivery event bridge inside
 * `initialize()`, before this restore runs, so a blocked sender delivering
 * in the [backend-ready → ignores-applied] window can still reach the
 * app-process collector. The window is bounded by this loop (one DB read +
 * one RPC per peer, milliseconds) and is strictly narrower than the pre-fix
 * state, where blocks were never enforced at the router at all. Full closure
 * would require deferring delivery wiring until after the restore — a
 * cross-cutting change across both init paths and the event plumbing, out of
 * scope here. The :rns-host persistence path already drops blocked messages
 * via its own durable check, so only the app-side collector path is exposed
 * during the window.
 */
object BlockedPeerIgnoreRestorer {
    private const val TAG = "BlockedPeerIgnoreRestore"

    /**
     * Re-applies every blocked destination of the active identity to [core]'s
     * router, then reconciles against the durable table. Returns the number
     * of destinations left ignored after reconciliation.
     */
    suspend fun restore(core: RnsCore, database: ColumbaDatabase): Int {
        val identityHash =
            database.localIdentityDao().getActiveIdentitySync()?.identityHash
                ?: run {
                    Log.d(TAG, "No active identity — nothing to restore")
                    return 0
                }
        val blockedHashes = database.blockedPeerDao().getBlockedPeerHashes(identityHash)
        if (blockedHashes.isEmpty()) return 0

        val applied = mutableSetOf<String>()
        blockedHashes.forEach { peerHash ->
            core.blockDestination(peerHash)
                .onSuccess { applied.add(peerHash) }
                .onFailure {
                    Log.w(TAG, "Failed to re-ignore blocked destination ${peerHash.take(16)}…", it)
                }
        }

        // Reconcile: undo stale applies for peers unblocked during the loop.
        // Re-read the durable table; anything applied here but no longer
        // blocked gets un-ignored so the user's completed unblock wins.
        val stillBlocked = database.blockedPeerDao().getBlockedPeerHashes(identityHash).toSet()
        val reconciled = applied.filterNot { it in stillBlocked }
        reconciled.forEach { peerHash ->
            core.unblockDestination(peerHash)
                .onFailure {
                    // Best-effort: the common failure is the user's own
                    // unblock RPC having already drained the entry.
                    Log.d(TAG, "Reconcile un-ignore for ${peerHash.take(16)}… failed", it)
                }
        }

        val finalCount = applied.size - reconciled.size
        Log.i(
            TAG,
            "Re-applied $finalCount/${blockedHashes.size} blocked destination(s) " +
                "for identity ${identityHash.take(8)}…",
        )
        return finalCount
    }
}