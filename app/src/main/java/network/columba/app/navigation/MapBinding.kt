package network.columba.app.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import network.columba.app.ui.screens.FocusInterfaceDetails
import network.columba.app.ui.screens.MapScreen
import network.columba.app.viewmodel.MapActions
import network.columba.app.viewmodel.MapUiState
import network.columba.app.viewmodel.MapViewModel

/**
 * :app-resident binding for the Map destination: collects the [MapViewModel]
 * into the hoisted [MapUiState]/[MapActions] bundles and wires [MapScreen]'s
 * full seam, exposing one bundled call.
 */
@Composable
@Suppress("LongParameterList") // mirrors the VM surface the state+callbacks seam hoisted
internal fun MapBinding(
    mapViewModel: MapViewModel,
    onNavigateToConversation: (destinationHash: String) -> Unit,
    onNavigateToOfflineMaps: () -> Unit,
    onNavigateToRNodeWizardWithParams: (
        frequency: Long?,
        bandwidth: Int?,
        spreadingFactor: Int?,
        codingRate: Int?,
    ) -> Unit,
    focusLatitude: Double? = null,
    focusLongitude: Double? = null,
    focusLabel: String? = null,
    focusInterfaceDetails: FocusInterfaceDetails? = null,
    permissionSheetDismissed: Boolean,
    onPermissionSheetDismissed: () -> Unit,
    permissionCardDismissed: Boolean,
    onPermissionCardDismissed: () -> Unit,
) {
    val mapState by mapViewModel.state.collectAsStateWithLifecycle()
    val contacts by mapViewModel.contacts.collectAsStateWithLifecycle()
    val filteredInterfaceMarkers by mapViewModel.filteredInterfaceMarkers.collectAsStateWithLifecycle()
    val pendingFocusContact by mapViewModel.pendingFocusContact.collectAsStateWithLifecycle()
    val mapStylePreference by mapViewModel.mapStylePreference.collectAsStateWithLifecycle()

    MapScreen(
        state =
            MapUiState(
                userLocation = mapState.userLocation,
                hasLocationPermission = mapState.hasLocationPermission,
                contactMarkers = mapState.contactMarkers,
                isLoading = mapState.isLoading,
                contactMarkersReady = mapState.contactMarkersReady,
                isSharing = mapState.isSharing,
                activeSessions = mapState.activeSessions,
                mapStyleResult = mapState.mapStyleResult,
                collectorAddress = mapState.collectorAddress,
                isTelemetrySendEnabled = mapState.isTelemetrySendEnabled,
                isTelemetryRequestEnabled = mapState.isTelemetryRequestEnabled,
                isSendingTelemetry = mapState.isSendingTelemetry,
                isRequestingTelemetry = mapState.isRequestingTelemetry,
                mapMarkerDeclutterEnabled = mapState.mapMarkerDeclutterEnabled,
                defaultRegionCenter = mapState.defaultRegionCenter,
                defaultRegionLoaded = mapState.defaultRegionLoaded,
                lastCameraPosition = mapState.lastCameraPosition,
                interfaceMarkers = mapState.interfaceMarkers,
                interfaceFilterEnabled = mapState.interfaceFilterEnabled,
                contacts = contacts,
                filteredInterfaceMarkers = filteredInterfaceMarkers,
                pendingFocusContact = pendingFocusContact,
                mapStylePreference = mapStylePreference,
            ),
        actions =
            MapActions(
                setPollingOwnerResumed = mapViewModel::setPollingOwnerResumed,
                onPermissionResult = mapViewModel::onPermissionResult,
                updateUserLocation = mapViewModel::updateUserLocation,
                refreshDefaultRegion = mapViewModel::refreshDefaultRegion,
                saveCameraPosition = mapViewModel::saveCameraPosition,
                clearCameraPosition = mapViewModel::clearCameraPosition,
                consumePendingFocus = mapViewModel::consumePendingFocus,
                startSharing = mapViewModel::startSharing,
                stopSharing = { mapViewModel.stopSharing() },
                sendTelemetryNow = mapViewModel::sendTelemetryNow,
                requestTelemetryNow = mapViewModel::requestTelemetryNow,
                deleteMarker = mapViewModel::deleteMarker,
                enableHttp = mapViewModel::enableHttp,
                dismissPermissionCard = mapViewModel::dismissPermissionCard,
                dismissLocationPermissionSheet = mapViewModel::dismissLocationPermissionSheet,
                toggleInterfaceFilter = mapViewModel::toggleInterfaceFilter,
                setMapStylePreference = mapViewModel::setMapStylePreference,
            ),
        onNavigateToConversation = onNavigateToConversation,
        onNavigateToOfflineMaps = onNavigateToOfflineMaps,
        onNavigateToRNodeWizardWithParams = onNavigateToRNodeWizardWithParams,
        focusLatitude = focusLatitude,
        focusLongitude = focusLongitude,
        focusLabel = focusLabel,
        focusInterfaceDetails = focusInterfaceDetails,
        permissionSheetDismissed = permissionSheetDismissed,
        onPermissionSheetDismissed = onPermissionSheetDismissed,
        permissionCardDismissed = permissionCardDismissed,
        onPermissionCardDismissed = onPermissionCardDismissed,
        locationSharingMessage = mapViewModel.locationSharingMessage,
    )
}
