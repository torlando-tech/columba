package network.columba.app.repository

import network.columba.app.data.repository.Announce
import network.columba.app.rns.api.model.PropagationState

/** Retrieval history, never a user preference. Partition failures (especially access denials) by identity. */
internal data class AutomaticRelayHealth(
    val identity: String,
    val relay: String,
    val attempted: Long,
    val succeeded: Long?,
    val failures: Int,
    val reason: String,
    val retryAt: Long,
) {
    fun paused(now: Long): Boolean = now >= attempted && now < retryAt

    fun encode(): String = listOf(identity, relay, attempted, succeeded ?: "", failures, reason, retryAt).joinToString("|")

    companion object {
        const val MAX_RECORDS = 128
        const val MAX_ATTEMPTS = 3
        const val COOLDOWN_MS = 10 * 60_000L
        private const val DAY_MS = 24 * 60 * 60_000L

        fun decode(row: String): AutomaticRelayHealth? {
            val fields = row.split('|')
            if (fields.size != 7) return null
            return try {
                AutomaticRelayHealth(
                    fields[0], fields[1], fields[2].toLong(), fields[3].toLongOrNull(),
                    fields[4].toInt(), fields[5], fields[6].toLong(),
                )
            } catch (_: NumberFormatException) {
                null
            }
        }

        fun result(
            identity: String,
            relay: String,
            now: Long,
            previous: AutomaticRelayHealth?,
            state: PropagationState?,
        ): AutomaticRelayHealth {
            if (state?.stateName == "complete") return AutomaticRelayHealth(identity, relay, now, now, 0, "complete", 0)
            val failures = (previous?.failures ?: 0) + 1
            val reason = when (state?.state) {
                null -> "timeout"
                0xf4 -> "access_denied"
                0xf3 -> "identity_missing"
                0xf2 -> "transfer_failed"
                0xf1 -> "no_link"
                0xf0 -> "no_path"
                else -> state.stateName
            }
            val retryAt = when (reason) {
                "access_denied" -> Long.MAX_VALUE
                "no_path", "no_link" -> now + COOLDOWN_MS
                else -> now + COOLDOWN_MS * failures.coerceAtMost(6)
            }
            return AutomaticRelayHealth(identity, relay, now, previous?.succeeded, failures, reason, retryAt)
        }

        fun choose(
            candidates: List<Announce>,
            history: Map<String, AutomaticRelayHealth>,
            now: Long,
        ): Announce? =
            candidates.asSequence()
                .filterNot { history[it.destinationHash]?.paused(now) == true }
                .minWithOrNull(
                    compareByDescending<Announce> {
                        val success = history[it.destinationHash]?.takeIf { record -> record.failures == 0 }?.succeeded
                        success != null && now - success in 0..DAY_MS
                    }.thenBy { history[it.destinationHash]?.failures ?: 0 }
                        .thenBy { if (now - it.lastSeenTimestamp > DAY_MS) 1 else 0 }
                        .thenBy { if (it.hops > 0) it.hops else Int.MAX_VALUE }
                        .thenBy { it.destinationHash },
                )
    }
}
