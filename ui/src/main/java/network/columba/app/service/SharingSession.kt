package network.columba.app.service

/**
 * Represents an active location sharing session.
 *
 * @property destinationHash The identity hash of the recipient (hex string)
 * @property displayName Display name of the recipient
 * @property startTime When sharing started (millis since epoch)
 * @property endTime When sharing will end (millis since epoch), null for indefinite
 */
data class SharingSession(
    val destinationHash: String,
    val displayName: String,
    val startTime: Long,
    val endTime: Long?,
)
