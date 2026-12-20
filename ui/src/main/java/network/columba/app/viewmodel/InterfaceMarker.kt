package network.columba.app.viewmodel

import androidx.compose.runtime.Immutable
import network.columba.app.ui.screens.FocusInterfaceDetails
import network.columba.app.ui.util.InterfaceCategory

/**
 * Represents a discovered network interface with a known location, shown as a map pin.
 */
@Immutable
data class InterfaceMarker(
    val id: String,
    val name: String,
    val type: String,
    val category: network.columba.app.ui.util.InterfaceCategory,
    val latitude: Double,
    val longitude: Double,
    val height: Double? = null,
    val frequency: Long? = null,
    val bandwidth: Int? = null,
    val spreadingFactor: Int? = null,
    val codingRate: Int? = null,
    val modulation: String? = null,
    val reachableOn: String? = null,
    val port: Int? = null,
    val status: String,
    val lastHeard: Long,
    val hops: Int,
    val firstSeen: Long? = null,
)

fun InterfaceMarker.toFocusInterfaceDetails() =
    FocusInterfaceDetails(
        name = name,
        type = type,
        latitude = latitude,
        longitude = longitude,
        height = height,
        reachableOn = reachableOn,
        port = port,
        frequency = frequency,
        bandwidth = bandwidth,
        spreadingFactor = spreadingFactor,
        codingRate = codingRate,
        modulation = modulation,
        status = status,
        lastHeard = lastHeard,
        hops = hops,
        firstSeen = firstSeen,
    )
