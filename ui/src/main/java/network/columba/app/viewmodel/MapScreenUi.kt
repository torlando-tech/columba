package network.columba.app.viewmodel

import android.location.Location
import network.columba.app.data.model.EnrichedContact
import network.columba.app.data.model.MapStylePreference
import network.columba.app.map.MapStyleResult
import network.columba.app.service.SharingSession
import network.columba.app.ui.model.ContactMarker
import network.columba.app.ui.model.SharingDuration
import network.columba.app.ui.util.InterfaceCategory

/**
 * Precomputed UI state for [network.columba.app.ui.screens.MapScreen].
 *
 * The screen takes state + callbacks only (its ViewModel stays in :app and is
 * wired at the navigation call site), so the call site collects the VM flows
 * and constructs this snapshot. Field names mirror the MapViewModel members
 * they were collected from; `contacts`, `filteredInterfaceMarkers`,
 * `pendingFocusContact` and `mapStylePreference` come from the separate flows
 * the screen used to collect itself.
 */
@Suppress("LongParameterList") // mirrors the VM surface the state+callbacks seam hoisted
data class MapUiState(
    val userLocation: Location? = null,
    val hasLocationPermission: Boolean = false,
    val contactMarkers: List<ContactMarker> = emptyList(),
    val isLoading: Boolean = true,
    /** True after the current resumed map session emitted its first fresh marker result */
    val contactMarkersReady: Boolean = false,
    val isSharing: Boolean = false,
    val activeSessions: List<SharingSession> = emptyList(),
    val mapStyleResult: MapStyleResult? = null,
    val collectorAddress: String? = null,
    val isTelemetrySendEnabled: Boolean = false,
    val isTelemetryRequestEnabled: Boolean = false,
    val isSendingTelemetry: Boolean = false,
    val isRequestingTelemetry: Boolean = false,
    val mapMarkerDeclutterEnabled: Boolean = true,
    /** Center coordinates of the default offline map region (fallback when no GPS) */
    val defaultRegionCenter: SavedCameraPosition? = null,
    /** Whether the default region lookup has completed (even if no region was found) */
    val defaultRegionLoaded: Boolean = false,
    /** Last camera position for restoring viewport after tab switches */
    val lastCameraPosition: SavedCameraPosition? = null,
    /** Discovered interface markers with location data */
    val interfaceMarkers: List<InterfaceMarker> = emptyList(),
    /** Per-category filter state for interface markers (true = visible) */
    val interfaceFilterEnabled: Map<InterfaceCategory, Boolean> = emptyMap(),
    /** Enriched contacts for the share-location sheet (from the contacts flow) */
    val contacts: List<EnrichedContact> = emptyList(),
    /** Interface markers after the category filter (from the filtered flow) */
    val filteredInterfaceMarkers: List<InterfaceMarker> = emptyList(),
    /** One-shot "Locate on Map" target not yet consumed by the screen */
    val pendingFocusContact: String? = null,
    /** User's map base-style preference */
    val mapStylePreference: MapStylePreference = MapStylePreference.DEFAULT,
)

/**
 * Action callbacks for [network.columba.app.ui.screens.MapScreen]; the call
 * site forwards each to the MapViewModel. Defaults are no-ops so previews and
 * harness fixtures can render the screen without a live VM.
 */
@Suppress("LongParameterList") // mirrors the VM surface the state+callbacks seam hoisted
class MapActions(
    val setPollingOwnerResumed: (ownerId: Any, resumed: Boolean) -> Unit = { _, _ -> },
    val onPermissionResult: (granted: Boolean) -> Unit = {},
    val updateUserLocation: (location: Location) -> Unit = {},
    val refreshDefaultRegion: () -> Unit = {},
    val saveCameraPosition: (latitude: Double, longitude: Double, zoom: Double) -> Unit = { _, _, _ -> },
    val clearCameraPosition: () -> Unit = {},
    val consumePendingFocus: () -> Unit = {},
    val startSharing: (selectedContacts: List<EnrichedContact>, duration: SharingDuration) -> Unit = { _, _ -> },
    val stopSharing: () -> Unit = {},
    val sendTelemetryNow: () -> Unit = {},
    val requestTelemetryNow: () -> Unit = {},
    val deleteMarker: (destinationHash: String) -> Unit = {},
    val enableHttp: () -> Unit = {},
    val dismissPermissionCard: () -> Unit = {},
    val dismissLocationPermissionSheet: () -> Unit = {},
    val toggleInterfaceFilter: (category: InterfaceCategory) -> Unit = {},
    val setMapStylePreference: (preference: MapStylePreference) -> Unit = {},
)
