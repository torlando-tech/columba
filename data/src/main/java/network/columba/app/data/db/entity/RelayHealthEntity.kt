package network.columba.app.data.db.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Bounded local health record for one propagation node under one identity.
 *
 * Unlike [PreferredPropagationNodeEntity] (which only exists for nodes the user
 * pinned to the priority list), this table covers *every* relay the manager
 * attempts — including legacy auto-selected relays that have no preferred row.
 * Without it, a failing auto-selected relay was retried every cycle and its
 * failure was invisible to selection, so recovery waited for the next periodic
 * sync instead of advancing to a working candidate.
 *
 * [lastSuccessAt] is the only evidence that a node is *verified*: a fresh
 * completed retrieval (including zero new messages) sets it. A bare idle,
 * cached result, cancellation, or reset never does. [lastVerifiedRelay] is
 * derived from the most recent success, kept distinct from the current attempt.
 */
@Entity(
    tableName = "relay_health",
    indices = [
        Index(value = ["identityHash", "destinationHash"], unique = true),
        Index("lastSuccessAt"),
    ],
)
data class RelayHealthEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    /** Identity hash this record belongs to (empty string when no active identity). */
    val identityHash: String,
    /** Hex (32-char) destination hash of the propagation node. */
    val destinationHash: String,
    /** Epoch millis of the most recent retrieval attempt against this node. */
    val lastAttemptAt: Long? = null,
    /** Epoch millis of the most recent *verified* success (fresh completion, incl. zero messages). */
    val lastSuccessAt: Long? = null,
    /** Consecutive failures since the last verified success. */
    val consecutiveFailures: Int = 0,
    /** Normalized failure reason token (see `PropagationFailureReason.Explanation.storageToken`). */
    val lastFailureReason: String? = null,
    /** Epoch millis when this node may be retried again (cooldown / backoff expiry). */
    val retryAfterMs: Long? = null,
    /** True when the last failure was access-denied: excluded until explicit retry or policy change. */
    val accessDenied: Boolean = false,
)
