package network.columba.app.viewmodel

import android.location.Location

/**
 * Action callbacks for [network.columba.app.ui.screens.offlinemaps.OfflineMapDownloadScreen];
 * the call site forwards each to the OfflineMapDownloadViewModel. Defaults are
 * no-ops so previews and harness fixtures can render the screen without a live VM.
 */
@Suppress("LongParameterList") // mirrors the VM surface the state+callbacks seam hoisted
class OfflineMapDownloadActions(
    val initForUpdate: (regionId: Long) -> Unit = {},
    val previousStep: () -> Unit = {},
    val nextStep: () -> Unit = {},
    val setLocation: (latitude: Double, longitude: Double) -> Unit = { _, _ -> },
    val setLocationFromCurrent: (location: Location) -> Unit = {},
    val setAddressQuery: (query: String) -> Unit = {},
    val searchAddress: () -> Unit = {},
    val selectAddressResult: (result: AddressSearchResult) -> Unit = {},
    val enableHttp: () -> Unit = {},
    val setRadiusOption: (option: RadiusOption) -> Unit = {},
    val setZoomRange: (minZoom: Int, maxZoom: Int) -> Unit = { _, _ -> },
    val setName: (name: String) -> Unit = {},
    val clearError: () -> Unit = {},
    val cancelDownload: () -> Unit = {},
)
