package network.columba.app.data.repository

import network.columba.app.data.db.dao.RelayHealthDao
import network.columba.app.data.db.entity.RelayHealthEntity
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Per-identity propagation-node health records.
 *
 * Records attempts, verified successes, and failures for every relay the
 * manager tries — preferred and legacy auto-selected alike. Selection reads
 * these records to exclude cooling-down candidates and to prefer nodes with
 * recent verified success over merely-near ones.
 */
@Singleton
class RelayHealthRepository
    @Inject
    constructor(
        private val dao: RelayHealthDao,
    ) {
        fun observeByIdentity(identityHash: String): Flow<List<RelayHealthEntity>> =
            dao.observeByIdentity(identityHash)

        suspend fun getByIdentity(identityHash: String): List<RelayHealthEntity> =
            dao.getByIdentity(identityHash)

        suspend fun find(identityHash: String, destinationHash: String): RelayHealthEntity? =
            dao.find(identityHash, destinationHash)

        fun observeLastVerified(identityHash: String): Flow<RelayHealthEntity?> =
            dao.observeLastVerified(identityHash)

        suspend fun lastVerified(identityHash: String): RelayHealthEntity? =
            dao.lastVerified(identityHash)

        /**
         * Record a retrieval attempt against [destinationHash]. Does not touch
         * success/failure state — only the attempt timestamp.
         */
        suspend fun recordAttempt(
            identityHash: String,
            destinationHash: String,
            timestamp: Long,
        ) {
            val existing = dao.find(identityHash, destinationHash)
            dao.upsert(
                (existing ?: RelayHealthEntity(identityHash = identityHash, destinationHash = destinationHash))
                    .copy(lastAttemptAt = timestamp),
            )
        }

        /**
         * Record a verified success: a fresh completed retrieval (including
         * zero new messages). Clears the failure streak and any access-denied
         * exclusion, and makes this node the last verified relay.
         */
        suspend fun recordSuccess(
            identityHash: String,
            destinationHash: String,
            timestamp: Long,
        ) {
            val existing = dao.find(identityHash, destinationHash)
            dao.upsert(
                (existing ?: RelayHealthEntity(identityHash = identityHash, destinationHash = destinationHash))
                    .copy(
                        lastAttemptAt = timestamp,
                        lastSuccessAt = timestamp,
                        consecutiveFailures = 0,
                        lastFailureReason = null,
                        retryAfterMs = null,
                        accessDenied = false,
                    ),
            )
        }

        /**
         * Record a failure against [destinationHash]. Increments the
         * consecutive-failure streak and sets the retry time from [retryAfterMs].
         * Access-denied failures set [accessDenied] so selection excludes the
         * node until an explicit retry clears it.
         */
        suspend fun recordFailure(
            identityHash: String,
            destinationHash: String,
            reasonToken: String,
            timestamp: Long,
            retryAfterMs: Long?,
            accessDenied: Boolean,
        ) {
            val existing = dao.find(identityHash, destinationHash)
            dao.upsert(
                (existing ?: RelayHealthEntity(identityHash = identityHash, destinationHash = destinationHash))
                    .copy(
                        lastAttemptAt = timestamp,
                        consecutiveFailures = (existing?.consecutiveFailures ?: 0) + 1,
                        lastFailureReason = reasonToken,
                        retryAfterMs = retryAfterMs,
                        accessDenied = accessDenied,
                    ),
            )
        }

        /**
         * Whether [destinationHash] is currently excluded for [identityHash]:
         * access-denied (until explicit retry) or inside its retry window.
         */
        suspend fun isExcluded(
            identityHash: String,
            destinationHash: String,
            nowMillis: Long,
        ): Boolean {
            val record = dao.find(identityHash, destinationHash) ?: return false
            val retryAfter = record.retryAfterMs
            return record.accessDenied || (retryAfter != null && nowMillis < retryAfter)
        }

        /**
         * Clear an access-denied exclusion after an explicit user retry, so the
         * node can be attempted again. Does not clear failure streaks.
         */
        suspend fun clearAccessDenied(identityHash: String, destinationHash: String) {
            val existing = dao.find(identityHash, destinationHash) ?: return
            if (!existing.accessDenied) return
            dao.upsert(existing.copy(accessDenied = false, retryAfterMs = null))
        }
    }
