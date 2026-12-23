package network.columba.app.rns.host.persistence

import android.util.Log
import network.columba.app.data.db.ColumbaDatabase
import network.columba.app.rns.api.RnsCore

/**
 * Rebuilds the LXMF router's per-peer ignore list from the `blocked_peers`
 * table after a backend (re)start.
 *
 * Upstream LXMF keeps `ignored_list` in memory only, so every router
 * recreation — cold boot, OOM restart, identity switch, config apply — starts
 * empty. The live block/unblock RPCs ([RnsCore.blockDestination] /
 * [RnsCore.unblockDestination]) maintain it while the app process is running;
 * this restorer rebuilds it from the database (the source of truth the block
 * UI writes) at the backend-ready points: [BackendInitializer] self-init and
 * the app-driven cold-start / apply flows.
 *
 * Scope: only the active identity's rows — the router only delivers to that
 * identity's destination, so another identity's blocks must not drop its
 * messages. Best-effort: per-peer failures are logged and the next restore
 * point retries.
 */
object BlockedPeerIgnoreRestorer {
    private const val TAG = "BlockedPeerIgnoreRestore"

    /**
     * Re-apply every blocked destination of the active identity to [core]'s
     * router. Returns the number of destinations successfully ignored.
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

        var applied = 0
        blockedHashes.forEach { peerHash ->
            core.blockDestination(peerHash)
                .onSuccess { applied++ }
                .onFailure { Log.w(TAG, "Failed to re-ignore blocked destination ${peerHash.take(16)}…", it) }
        }
        Log.i(
            TAG,
            "Re-applied $applied/${blockedHashes.size} blocked destination(s) " +
                "for identity ${identityHash.take(8)}…",
        )
        return applied
    }
}