package network.columba.app.service

/** One active location-sharing session, rendered by the Location Sharing card. */
data class SharingSession(
    val destinationHash: String,
    val displayName: String,
    val startTime: Long,
    val endTime: Long?,
)
