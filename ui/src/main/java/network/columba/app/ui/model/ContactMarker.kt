package network.columba.app.ui.model

import androidx.compose.runtime.Immutable
import network.columba.app.viewmodel.UiMessage

/**
 * Represents the freshness state of a contact's location marker.
 */
enum class MarkerState {
    /** Location is fresh (received within stale threshold). */
    FRESH,

    /** Location is stale (older than threshold but sharing not yet expired). */
    STALE,

    /** Sharing has expired but within grace period (last known location). */
    EXPIRED_GRACE_PERIOD,
}

/**
 * Represents a contact's location marker on the map.
 *
 * Locations come from LXMF location telemetry (field 7).
 */
@Immutable
data class ContactMarker(
    val destinationHash: String,
    val displayName: UiMessage,
    val latitude: Double,
    val longitude: Double,
    val accuracy: Float = 0f,
    val timestamp: Long = 0L,
    val expiresAt: Long? = null,
    val state: MarkerState = MarkerState.FRESH,
    // Coarsening radius in meters (0 = precise)
    val approximateRadius: Int = 0,
    // Profile icon fields (null = use identicon/initials fallback)
    // iconForegroundColor/iconBackgroundColor are Hex RGB e.g., "FFFFFF", "1E88E5"
    val iconName: String? = null,
    val iconForegroundColor: String? = null,
    val iconBackgroundColor: String? = null,
    // publicKey is for identicon fallback when no icon available
    val publicKey: ByteArray? = null,
)
