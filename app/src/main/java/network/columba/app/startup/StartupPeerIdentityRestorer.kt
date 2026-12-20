package network.columba.app.startup

import android.util.Log
import kotlinx.coroutines.CancellationException
import network.columba.app.ColumbaApplication
import network.columba.app.data.repository.ContactRepository
import network.columba.app.data.repository.ConversationRepository
import network.columba.app.rns.api.RnsCore

/**
 * Runs the startup prioritized-contact and bulk peer restoration path.
 *
 * Extracted from [ColumbaApplication] so the policy gates and the call ordering can be
 * tested with explicit counters and without an Application/Hilt instance.
 */
internal class StartupPeerIdentityRestorer(
    private val contactRepository: ContactRepository,
    private val conversationRepository: ConversationRepository,
    private val delayBeforeBulk: suspend (Long) -> Unit = { kotlinx.coroutines.delay(it) },
    private val yieldBetweenBatches: suspend () -> Unit = { kotlinx.coroutines.yield() },
) {
    suspend fun restore(
        rnsCore: RnsCore,
        policy: IdentityRestorationPolicy,
        delayMillis: Long = ColumbaApplication.PEER_IDENTITY_BULK_RESTORE_DELAY_MS,
    ) {
        if (!policy.shouldStartStartupPeerRestoration) {
            Log.d(TAG, "Skipping startup peer identity restoration (RNS_IMPL=${policy.rnsImpl})")
            return
        }

        val restoredContactIdentityHashes =
            if (policy.restoreStartupContacts) {
                restoreContactIdentities(rnsCore)
            } else {
                emptySet()
            }

        delayBeforeBulk(delayMillis)

        if (policy.restoreStartupPeerPages) {
            restorePeerIdentitiesInBatches(rnsCore, restoredContactIdentityHashes)
        }
    }

    private suspend fun restoreContactIdentities(rnsCore: RnsCore): Set<String> {
        val contactIdentities = contactRepository.getRestorableContactIdentitiesForActiveIdentity()
        if (contactIdentities.isEmpty()) {
            Log.d(TAG, "No restorable contact identities found")
            return emptySet()
        }

        val batchSize = 500
        val restoredIdentityHashes = mutableSetOf<String>()

        contactIdentities.chunked(batchSize).forEachIndexed { index, chunk ->
            try {
                val result = rnsCore.restorePeerIdentities(chunk)
                result
                    .onSuccess { count ->
                        Log.d(
                            TAG,
                            "✓ Restored $count prioritized contact identities from chunk ${index + 1}",
                        )
                        restoredIdentityHashes.addAll(chunk.map { it.first })
                    }.onFailure { error ->
                        Log.w(
                            TAG,
                            "Failed to restore prioritized contact identities chunk ${index + 1}: ${error.message}",
                            error,
                        )
                    }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(
                    TAG,
                    "Error restoring prioritized contact identities chunk ${index + 1}",
                    e,
                )
            }
        }

        return restoredIdentityHashes
    }

    /**
     * Restore peer identities in batches to prevent OOM on devices with large amounts of identity data.
     * Uses pagination to load peer identities in manageable chunks.
     */
    private suspend fun restorePeerIdentitiesInBatches(
        rnsCore: RnsCore,
        alreadyRestoredIdentityHashes: Set<String>,
    ) {
        val batchSize = 500 // Process 500 peer identities at a time to limit memory usage
        var offset = 0
        var totalRestored = 0
        var hasMoreBatches = true

        Log.d(TAG, "Starting batched peer identity restoration (batch size: $batchSize)")

        while (hasMoreBatches) {
            val rawBatch =
                try {
                    conversationRepository.getPeerIdentitiesBatch(batchSize, offset)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(TAG, "Error fetching peer identity batch at offset $offset", e)
                    emptyList()
                }

            if (rawBatch.isEmpty()) {
                hasMoreBatches = false
                continue
            }

            val batch = rawBatch.filterNot { alreadyRestoredIdentityHashes.contains(it.first) }
            val skippedCount = rawBatch.size - batch.size
            Log.d(
                TAG,
                "Processing batch ${offset / batchSize + 1}: ${batch.size}/${rawBatch.size} peer identities (offset $offset)",
            )
            if (skippedCount > 0) {
                Log.d(
                    TAG,
                    "Skipped $skippedCount already-restored peer identities in batch ${offset / batchSize + 1}",
                )
            }

            val batchCount = rawBatch.size
            try {
                if (batch.isNotEmpty()) {
                    rnsCore
                        .restorePeerIdentities(batch)
                        .onSuccess { count ->
                            totalRestored += count
                            Log.d(TAG, "✓ Restored $count peer identities from batch (total: $totalRestored)")
                        }.onFailure { error ->
                            Log.w(TAG, "Failed to restore peer identity batch at offset $offset: ${error.message}", error)
                        }
                }

                offset += batchSize
                hasMoreBatches = batchCount >= batchSize
                if (hasMoreBatches) {
                    yieldBetweenBatches()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Error processing peer identity batch at offset $offset", e)
                hasMoreBatches = false
            }
        }

        Log.d(TAG, "✓ Batch restore complete: $totalRestored peer identities restored")
    }

    private companion object {
        const val TAG = "StartupPeerIdentityRestorer"
    }
}
