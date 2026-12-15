package network.columba.app.ui.screens.offlinemaps

import android.app.Application
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import network.columba.app.ui.R
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.viewmodel.AddressSearchResult
import network.columba.app.viewmodel.DownloadProgress
import network.columba.app.viewmodel.DownloadWizardStep
import network.columba.app.viewmodel.OfflineMapDownloadActions
import network.columba.app.viewmodel.OfflineMapDownloadState
import network.columba.app.viewmodel.RadiusOption
import network.columba.app.viewmodel.UiMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast
import java.util.Locale

/**
 * Unit tests for OfflineMapDownloadScreen UI components.
 *
 * Tests cover:
 * - LocationSelectionStep display and interactions
 * - RadiusSelectionStep display and interactions
 * - ConfirmDownloadStep display and interactions
 * - DownloadingStep progress states
 * - SummaryRow rendering
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class OfflineMapDownloadScreenTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private val composeTestRule get() = composeRule

    private fun resText(
        id: Int,
        vararg args: Any,
    ): String =
        ApplicationProvider.getApplicationContext<Application>().getString(id, *args)

    private fun resPlural(
        id: Int,
        quantity: Int,
        vararg args: Any,
    ): String =
        ApplicationProvider.getApplicationContext<Application>().resources.getQuantityString(id, quantity, *args)

    // ========== LocationSelectionStep Tests ==========

    @Test
    fun locationStep_displaysInstructions() {
        composeTestRule.setContent {
            LocationSelectionStep(
                hasLocation = false,
                latitude = null,
                longitude = null,
                isGeocoderAvailable = true,
                addressQuery = "",
                addressSearchResults = emptyList(),
                isSearchingAddress = false,
                addressSearchError = null,
                onLocationSet = { _, _ -> },
                onCurrentLocationRequest = {},
                onAddressQueryChange = {},
                onSearchAddress = {},
                onSelectAddressResult = {},
                httpEnabled = true,
                onEnableHttp = {},
                onNext = {},
            )
        }

        composeTestRule
            .onNodeWithText(resText(R.string.offline_map_download_location_subtitle))
            .assertIsDisplayed()
    }

    @Test
    fun locationStep_displaysUseCurrentLocationButton() {
        composeTestRule.setContent {
            LocationSelectionStep(
                hasLocation = false,
                latitude = null,
                longitude = null,
                isGeocoderAvailable = true,
                addressQuery = "",
                addressSearchResults = emptyList(),
                isSearchingAddress = false,
                addressSearchError = null,
                onLocationSet = { _, _ -> },
                onCurrentLocationRequest = {},
                onAddressQueryChange = {},
                onSearchAddress = {},
                onSelectAddressResult = {},
                httpEnabled = true,
                onEnableHttp = {},
                onNext = {},
            )
        }

        composeTestRule.onNodeWithText(resText(R.string.offline_map_download_use_current_location)).assertIsDisplayed()
    }

    @Test
    fun locationStep_displaysLatitudeField() {
        composeTestRule.setContent {
            LocationSelectionStep(
                hasLocation = false,
                latitude = null,
                longitude = null,
                isGeocoderAvailable = true,
                addressQuery = "",
                addressSearchResults = emptyList(),
                isSearchingAddress = false,
                addressSearchError = null,
                onLocationSet = { _, _ -> },
                onCurrentLocationRequest = {},
                onAddressQueryChange = {},
                onSearchAddress = {},
                onSelectAddressResult = {},
                httpEnabled = true,
                onEnableHttp = {},
                onNext = {},
            )
        }

        composeTestRule.onNodeWithText(resText(R.string.offline_map_download_latitude)).assertIsDisplayed()
    }

    @Test
    fun locationStep_displaysLongitudeField() {
        composeTestRule.setContent {
            LocationSelectionStep(
                hasLocation = false,
                latitude = null,
                longitude = null,
                isGeocoderAvailable = true,
                addressQuery = "",
                addressSearchResults = emptyList(),
                isSearchingAddress = false,
                addressSearchError = null,
                onLocationSet = { _, _ -> },
                onCurrentLocationRequest = {},
                onAddressQueryChange = {},
                onSearchAddress = {},
                onSelectAddressResult = {},
                httpEnabled = true,
                onEnableHttp = {},
                onNext = {},
            )
        }

        composeTestRule.onNodeWithText(resText(R.string.offline_map_download_longitude)).assertIsDisplayed()
    }

    @Test
    fun locationStep_displaysGeohashField() {
        composeTestRule.setContent {
            LocationSelectionStep(
                hasLocation = false,
                latitude = null,
                longitude = null,
                isGeocoderAvailable = true,
                addressQuery = "",
                addressSearchResults = emptyList(),
                isSearchingAddress = false,
                addressSearchError = null,
                onLocationSet = { _, _ -> },
                onCurrentLocationRequest = {},
                onAddressQueryChange = {},
                onSearchAddress = {},
                onSelectAddressResult = {},
                httpEnabled = true,
                onEnableHttp = {},
                onNext = {},
            )
        }

        composeTestRule.onNodeWithText(resText(R.string.offline_map_download_geohash_label)).assertExists()
        composeTestRule.onNodeWithText(resText(R.string.offline_map_download_geohash_helper)).assertExists()
    }

    @Test
    fun locationStep_junkGeohashIsRejectedWithErrorAndDoesNotCallOnLocationSet() {
        var received: Pair<Double, Double>? = null

        composeTestRule.setContent {
            LocationSelectionStep(
                hasLocation = false,
                latitude = null,
                longitude = null,
                isGeocoderAvailable = false,
                addressQuery = "",
                addressSearchResults = emptyList(),
                isSearchingAddress = false,
                addressSearchError = null,
                onLocationSet = { lat, lon -> received = lat to lon },
                onCurrentLocationRequest = {},
                onAddressQueryChange = {},
                onSearchAddress = {},
                onSelectAddressResult = {},
                httpEnabled = true,
                onEnableHttp = {},
                onNext = {},
            )
        }

        composeTestRule
            .onNodeWithText(resText(R.string.offline_map_download_geohash_label))
            .performTextInput("!!!")

        composeTestRule
            .onNodeWithText(resText(R.string.offline_map_download_err_invalid_geohash))
            .assertExists()
        assert(received == null) { "onLocationSet must not be called for junk geohash" }
    }

    @Test
    fun locationStep_nextButtonDisabledWithoutLocation() {
        composeTestRule.setContent {
            LocationSelectionStep(
                hasLocation = false,
                latitude = null,
                longitude = null,
                isGeocoderAvailable = true,
                addressQuery = "",
                addressSearchResults = emptyList(),
                isSearchingAddress = false,
                addressSearchError = null,
                onLocationSet = { _, _ -> },
                onCurrentLocationRequest = {},
                onAddressQueryChange = {},
                onSearchAddress = {},
                onSelectAddressResult = {},
                httpEnabled = true,
                onEnableHttp = {},
                onNext = {},
            )
        }

        composeTestRule.onNodeWithText(resText(R.string.offline_map_download_next)).assertIsNotEnabled()
    }

    @Test
    fun locationStep_nextButtonEnabledWithLocation() {
        composeTestRule.setContent {
            LocationSelectionStep(
                hasLocation = true,
                latitude = 37.7749,
                longitude = -122.4194,
                isGeocoderAvailable = true,
                addressQuery = "",
                addressSearchResults = emptyList(),
                isSearchingAddress = false,
                addressSearchError = null,
                onLocationSet = { _, _ -> },
                onCurrentLocationRequest = {},
                onAddressQueryChange = {},
                onSearchAddress = {},
                onSelectAddressResult = {},
                httpEnabled = true,
                onEnableHttp = {},
                onNext = {},
            )
        }

        composeTestRule.onNodeWithText(resText(R.string.offline_map_download_next)).assertIsEnabled()
    }

    @Test
    fun locationStep_showsLocationSetCard() {
        composeTestRule.setContent {
            LocationSelectionStep(
                hasLocation = true,
                latitude = 37.7749,
                longitude = -122.4194,
                isGeocoderAvailable = true,
                addressQuery = "",
                addressSearchResults = emptyList(),
                isSearchingAddress = false,
                addressSearchError = null,
                onLocationSet = { _, _ -> },
                onCurrentLocationRequest = {},
                onAddressQueryChange = {},
                onSearchAddress = {},
                onSelectAddressResult = {},
                httpEnabled = true,
                onEnableHttp = {},
                onNext = {},
            )
        }

        composeTestRule.onNodeWithText(resText(R.string.offline_map_download_location_set, "37.7749", "-122.4194")).assertExists()
    }

    @Test
    fun locationStep_displaysAddressSearchField() {
        composeTestRule.setContent {
            LocationSelectionStep(
                hasLocation = false,
                latitude = null,
                longitude = null,
                isGeocoderAvailable = true,
                addressQuery = "",
                addressSearchResults = emptyList(),
                isSearchingAddress = false,
                addressSearchError = null,
                onLocationSet = { _, _ -> },
                onCurrentLocationRequest = {},
                onAddressQueryChange = {},
                onSearchAddress = {},
                onSelectAddressResult = {},
                httpEnabled = true,
                onEnableHttp = {},
                onNext = {},
            )
        }

        composeTestRule.onNodeWithText(resText(R.string.offline_map_download_search_label)).assertExists()
    }

    @Test
    fun locationStep_displaysAddressSearchResults() {
        val searchResults =
            listOf(
                AddressSearchResult(UiMessage.Raw("Dallas, TX, USA"), 32.7767, -96.7970),
                AddressSearchResult(UiMessage.Raw("Dallas, OR, USA"), 44.9193, -123.3172),
            )

        composeTestRule.setContent {
            LocationSelectionStep(
                hasLocation = false,
                latitude = null,
                longitude = null,
                isGeocoderAvailable = true,
                addressQuery = "Dallas",
                addressSearchResults = searchResults,
                isSearchingAddress = false,
                addressSearchError = null,
                onLocationSet = { _, _ -> },
                onCurrentLocationRequest = {},
                onAddressQueryChange = {},
                onSearchAddress = {},
                onSelectAddressResult = {},
                httpEnabled = true,
                onEnableHttp = {},
                onNext = {},
            )
        }

        composeTestRule.onNodeWithText("Dallas, TX, USA").assertExists()
        composeTestRule.onNodeWithText("Dallas, OR, USA").assertExists()
    }

    @Test
    fun locationStep_displaysAddressSearchError() {
        composeTestRule.setContent {
            LocationSelectionStep(
                hasLocation = false,
                latitude = null,
                longitude = null,
                isGeocoderAvailable = true,
                addressQuery = "xyz123",
                addressSearchResults = emptyList(),
                isSearchingAddress = false,
                addressSearchError = UiMessage.Raw("No results found"),
                onLocationSet = { _, _ -> },
                onCurrentLocationRequest = {},
                onAddressQueryChange = {},
                onSearchAddress = {},
                onSelectAddressResult = {},
                httpEnabled = true,
                onEnableHttp = {},
                onNext = {},
            )
        }

        composeTestRule.onNodeWithText(resText(R.string.offline_map_no_results)).assertExists()
    }

    @Test
    fun locationStep_showsLoadingIndicatorDuringSearch() {
        composeTestRule.setContent {
            LocationSelectionStep(
                hasLocation = false,
                latitude = null,
                longitude = null,
                isGeocoderAvailable = true,
                addressQuery = "New York",
                addressSearchResults = emptyList(),
                isSearchingAddress = true,
                addressSearchError = null,
                onLocationSet = { _, _ -> },
                onCurrentLocationRequest = {},
                onAddressQueryChange = {},
                onSearchAddress = {},
                onSelectAddressResult = {},
                httpEnabled = true,
                onEnableHttp = {},
                onNext = {},
            )
        }

        // The CircularProgressIndicator should be displayed when isSearchingAddress is true
        // We can't easily test for CircularProgressIndicator directly, but we can verify
        // the search icon is NOT displayed when searching
        composeTestRule.onNodeWithContentDescription(resText(R.string.offline_map_download_search_cd)).assertDoesNotExist()
    }

    @Test
    fun locationStep_hidesAddressSearchWhenGeocoderUnavailable() {
        composeTestRule.setContent {
            LocationSelectionStep(
                hasLocation = false,
                latitude = null,
                longitude = null,
                isGeocoderAvailable = false,
                addressQuery = "",
                addressSearchResults = emptyList(),
                isSearchingAddress = false,
                addressSearchError = null,
                onLocationSet = { _, _ -> },
                onCurrentLocationRequest = {},
                onAddressQueryChange = {},
                onSearchAddress = {},
                onSelectAddressResult = {},
                httpEnabled = true,
                onEnableHttp = {},
                onNext = {},
            )
        }

        // Address search field should NOT be displayed when geocoder is unavailable
        composeTestRule.onNodeWithText(resText(R.string.offline_map_download_search_label)).assertDoesNotExist()
        // But other location options should still be available
        composeTestRule.onNodeWithText(resText(R.string.offline_map_download_use_current_location)).assertExists()
        composeTestRule.onNodeWithText(resText(R.string.offline_map_download_latitude)).assertExists()
        composeTestRule.onNodeWithText(resText(R.string.offline_map_download_geohash_label)).assertExists()
    }

    // ========== LocationSelectionStep Validation Tests (Issue #574) ==========

    @Test
    fun locationStep_showsErrorForLatitudeAbove90() {
        var receivedLat: Double? = null

        composeTestRule.setContent {
            LocationSelectionStep(
                hasLocation = false,
                latitude = null,
                longitude = null,
                isGeocoderAvailable = false,
                addressQuery = "",
                addressSearchResults = emptyList(),
                isSearchingAddress = false,
                addressSearchError = null,
                onLocationSet = { lat, _ -> receivedLat = lat },
                onCurrentLocationRequest = {},
                onAddressQueryChange = {},
                onSearchAddress = {},
                onSelectAddressResult = {},
                httpEnabled = true,
                onEnableHttp = {},
                onNext = {},
            )
        }

        // Type an out-of-range latitude
        composeTestRule.onNodeWithText(resText(R.string.offline_map_download_latitude)).performTextInput("123")
        composeTestRule.onNodeWithText(resText(R.string.offline_map_download_err_lat_range)).assertExists()
        // Should NOT have called onLocationSet with invalid value
        assert(receivedLat == null) { "onLocationSet should not be called with out-of-range latitude" }
    }

    @Test
    fun locationStep_showsErrorForLatitudeBelowNegative90() {
        composeTestRule.setContent {
            LocationSelectionStep(
                hasLocation = false,
                latitude = null,
                longitude = null,
                isGeocoderAvailable = false,
                addressQuery = "",
                addressSearchResults = emptyList(),
                isSearchingAddress = false,
                addressSearchError = null,
                onLocationSet = { _, _ -> },
                onCurrentLocationRequest = {},
                onAddressQueryChange = {},
                onSearchAddress = {},
                onSelectAddressResult = {},
                httpEnabled = true,
                onEnableHttp = {},
                onNext = {},
            )
        }

        composeTestRule.onNodeWithText(resText(R.string.offline_map_download_latitude)).performTextInput("-91")
        composeTestRule.onNodeWithText(resText(R.string.offline_map_download_err_lat_range)).assertExists()
    }

    @Test
    fun locationStep_showsErrorForLongitudeAbove180() {
        composeTestRule.setContent {
            LocationSelectionStep(
                hasLocation = false,
                latitude = null,
                longitude = null,
                isGeocoderAvailable = false,
                addressQuery = "",
                addressSearchResults = emptyList(),
                isSearchingAddress = false,
                addressSearchError = null,
                onLocationSet = { _, _ -> },
                onCurrentLocationRequest = {},
                onAddressQueryChange = {},
                onSearchAddress = {},
                onSelectAddressResult = {},
                httpEnabled = true,
                onEnableHttp = {},
                onNext = {},
            )
        }

        composeTestRule.onNodeWithText(resText(R.string.offline_map_download_longitude)).performTextInput("200")
        composeTestRule.onNodeWithText(resText(R.string.offline_map_download_err_lon_range)).assertExists()
    }

    @Test
    fun locationStep_noErrorForValidLatitude() {
        var receivedLat: Double? = null

        composeTestRule.setContent {
            LocationSelectionStep(
                hasLocation = false,
                latitude = null,
                longitude = null,
                isGeocoderAvailable = false,
                addressQuery = "",
                addressSearchResults = emptyList(),
                isSearchingAddress = false,
                addressSearchError = null,
                onLocationSet = { lat, _ -> receivedLat = lat },
                onCurrentLocationRequest = {},
                onAddressQueryChange = {},
                onSearchAddress = {},
                onSelectAddressResult = {},
                httpEnabled = true,
                onEnableHttp = {},
                onNext = {},
            )
        }

        // Type valid lat; note: lon is still empty so onLocationSet won't fire (lon is null)
        composeTestRule.onNodeWithText(resText(R.string.offline_map_download_latitude)).performTextInput("45")
        composeTestRule.onNodeWithText(resText(R.string.offline_map_download_err_lat_range)).assertDoesNotExist()
        composeTestRule.onNodeWithText(resText(R.string.offline_map_download_err_invalid_number)).assertDoesNotExist()
    }

    @Test
    fun locationStep_noErrorWhileTypingNegativeSign() {
        composeTestRule.setContent {
            LocationSelectionStep(
                hasLocation = false,
                latitude = null,
                longitude = null,
                isGeocoderAvailable = false,
                addressQuery = "",
                addressSearchResults = emptyList(),
                isSearchingAddress = false,
                addressSearchError = null,
                onLocationSet = { _, _ -> },
                onCurrentLocationRequest = {},
                onAddressQueryChange = {},
                onSearchAddress = {},
                onSelectAddressResult = {},
                httpEnabled = true,
                onEnableHttp = {},
                onNext = {},
            )
        }

        // Typing just "-" should not show an error (user is still typing)
        composeTestRule.onNodeWithText(resText(R.string.offline_map_download_latitude)).performTextInput("-")
        composeTestRule.onNodeWithText(resText(R.string.offline_map_download_err_invalid_number)).assertDoesNotExist()
        composeTestRule.onNodeWithText(resText(R.string.offline_map_download_err_lat_range)).assertDoesNotExist()
    }

    @Test
    fun locationStep_showsInvalidNumberForNonNumericInput() {
        composeTestRule.setContent {
            LocationSelectionStep(
                hasLocation = false,
                latitude = null,
                longitude = null,
                isGeocoderAvailable = false,
                addressQuery = "",
                addressSearchResults = emptyList(),
                isSearchingAddress = false,
                addressSearchError = null,
                onLocationSet = { _, _ -> },
                onCurrentLocationRequest = {},
                onAddressQueryChange = {},
                onSearchAddress = {},
                onSelectAddressResult = {},
                httpEnabled = true,
                onEnableHttp = {},
                onNext = {},
            )
        }

        composeTestRule.onNodeWithText(resText(R.string.offline_map_download_latitude)).performTextInput("abc")
        composeTestRule.onNodeWithText(resText(R.string.offline_map_download_err_invalid_number)).assertExists()
    }

    @Test
    fun locationStep_callsOnLocationSetWithValidCoordinates() {
        var receivedLat: Double? = null
        var receivedLon: Double? = null

        composeTestRule.setContent {
            LocationSelectionStep(
                hasLocation = false,
                latitude = null,
                longitude = null,
                isGeocoderAvailable = false,
                addressQuery = "",
                addressSearchResults = emptyList(),
                isSearchingAddress = false,
                addressSearchError = null,
                onLocationSet = { lat, lon ->
                    receivedLat = lat
                    receivedLon = lon
                },
                onCurrentLocationRequest = {},
                onAddressQueryChange = {},
                onSearchAddress = {},
                onSelectAddressResult = {},
                httpEnabled = true,
                onEnableHttp = {},
                onNext = {},
            )
        }

        // Type valid longitude first, then latitude — onLocationSet fires when both are valid
        composeTestRule.onNodeWithText(resText(R.string.offline_map_download_longitude)).performTextInput("-74")
        composeTestRule.onNodeWithText(resText(R.string.offline_map_download_latitude)).performTextInput("40")

        assertEquals(40.0, receivedLat)
        assertEquals(-74.0, receivedLon)
    }

    @Test
    fun locationStep_errorClearsWhenLocationSetExternally() {
        // Simulates: user types invalid lat, then GPS/address sets a valid location
        val latState = mutableStateOf<Double?>(null)

        composeTestRule.setContent {
            LocationSelectionStep(
                hasLocation = latState.value != null,
                latitude = latState.value,
                longitude = null,
                isGeocoderAvailable = false,
                addressQuery = "",
                addressSearchResults = emptyList(),
                isSearchingAddress = false,
                addressSearchError = null,
                onLocationSet = { _, _ -> },
                onCurrentLocationRequest = {},
                onAddressQueryChange = {},
                onSearchAddress = {},
                onSelectAddressResult = {},
                httpEnabled = true,
                onEnableHttp = {},
                onNext = {},
            )
        }

        // Type an invalid latitude — error should appear
        composeTestRule.onNodeWithText(resText(R.string.offline_map_download_latitude)).performTextInput("123")
        composeTestRule.onNodeWithText(resText(R.string.offline_map_download_err_lat_range)).assertExists()

        // Simulate GPS setting a valid latitude (recomposition with new prop)
        latState.value = 40.0

        // Error should be cleared because latitude prop changed, resetting the remember key
        composeTestRule.onNodeWithText(resText(R.string.offline_map_download_err_lat_range)).assertDoesNotExist()
    }

    // ========== RadiusSelectionStep Tests ==========

    @Test
    fun radiusStep_displaysTitle() {
        composeTestRule.setContent {
            RadiusSelectionStep(
                radiusOption = RadiusOption.SMALL,
                minZoom = 5,
                maxZoom = 14,
                estimatedTileCount = 1000L,
                estimatedSize = "15 MB",
                onRadiusChange = {},
                onZoomRangeChange = { _, _ -> },
                onNext = {},
                onBack = {},
            )
        }

        composeTestRule.onNodeWithText(resText(R.string.offline_map_download_area_size_title)).assertIsDisplayed()
    }

    @Test
    fun radiusStep_displaysAllRadiusOptions() {
        composeTestRule.setContent {
            RadiusSelectionStep(
                radiusOption = RadiusOption.SMALL,
                minZoom = 5,
                maxZoom = 14,
                estimatedTileCount = 1000L,
                estimatedSize = "15 MB",
                onRadiusChange = {},
                onZoomRangeChange = { _, _ -> },
                onNext = {},
                onBack = {},
            )
        }

        // Check all radius option labels are displayed
        RadiusOption.entries.forEach { option ->
            composeTestRule.onNodeWithText(option.label).assertIsDisplayed()
        }
    }

    @Test
    fun radiusStep_displaysZoomRangeSection() {
        composeTestRule.setContent {
            RadiusSelectionStep(
                radiusOption = RadiusOption.MEDIUM,
                minZoom = 5,
                maxZoom = 14,
                estimatedTileCount = 1000L,
                estimatedSize = "15 MB",
                onRadiusChange = {},
                onZoomRangeChange = { _, _ -> },
                onNext = {},
                onBack = {},
            )
        }

        composeTestRule.onNodeWithText(resText(R.string.offline_map_download_zoom_range_title)).assertExists()
        composeTestRule.onNodeWithText(resText(R.string.offline_map_download_min_zoom, 5)).assertExists()
        composeTestRule.onNodeWithText(resText(R.string.offline_map_download_max_zoom, 14)).assertExists()
    }

    @Test
    fun radiusStep_displaysEstimatedDownloadCard() {
        composeTestRule.setContent {
            RadiusSelectionStep(
                radiusOption = RadiusOption.MEDIUM,
                minZoom = 5,
                maxZoom = 14,
                estimatedTileCount = 2500L,
                estimatedSize = "37 MB",
                onRadiusChange = {},
                onZoomRangeChange = { _, _ -> },
                onNext = {},
                onBack = {},
            )
        }

        composeTestRule.onNodeWithText(resText(R.string.offline_map_download_estimated_download_title)).assertExists()
        composeTestRule.onNodeWithText(resPlural(R.plurals.offline_map_download_tiles, 2500, 2500)).assertExists()
        composeTestRule.onNodeWithText("~37 MB").assertExists()
    }

    @Test
    fun radiusStep_hasBackAndNextButtons() {
        composeTestRule.setContent {
            RadiusSelectionStep(
                radiusOption = RadiusOption.SMALL,
                minZoom = 5,
                maxZoom = 14,
                estimatedTileCount = 1000L,
                estimatedSize = "15 MB",
                onRadiusChange = {},
                onZoomRangeChange = { _, _ -> },
                onNext = {},
                onBack = {},
            )
        }

        composeTestRule.onNodeWithText(resText(R.string.offline_map_download_back)).assertExists()
        composeTestRule.onNodeWithText(resText(R.string.offline_map_download_next)).assertExists()
    }

    @Test
    fun radiusStep_backButtonCallsOnBack() {
        var backCalled = false

        composeTestRule.setContent {
            RadiusSelectionStep(
                radiusOption = RadiusOption.SMALL,
                minZoom = 5,
                maxZoom = 14,
                estimatedTileCount = 1000L,
                estimatedSize = "15 MB",
                onRadiusChange = {},
                onZoomRangeChange = { _, _ -> },
                onNext = {},
                onBack = { backCalled = true },
            )
        }

        composeTestRule.onNodeWithText(resText(R.string.offline_map_download_back)).performScrollTo().performClick()
        assert(backCalled) { "onBack should have been called" }
    }

    @Test
    fun radiusStep_nextButtonCallsOnNext() {
        var nextCalled = false

        composeTestRule.setContent {
            RadiusSelectionStep(
                radiusOption = RadiusOption.SMALL,
                minZoom = 5,
                maxZoom = 14,
                estimatedTileCount = 1000L,
                estimatedSize = "15 MB",
                onRadiusChange = {},
                onZoomRangeChange = { _, _ -> },
                onNext = { nextCalled = true },
                onBack = {},
            )
        }

        composeTestRule.onNodeWithText(resText(R.string.offline_map_download_next)).performScrollTo().performClick()
        assert(nextCalled) { "onNext should have been called" }
    }

    // ========== ConfirmDownloadStep Tests ==========

    @Test
    fun confirmStep_displaysNameField() {
        composeTestRule.setContent {
            ConfirmDownloadStep(
                latitude = 37.7749,
                longitude = -122.4194,
                radiusKm = 10,
                minZoom = 5,
                maxZoom = 14,
                estimatedTileCount = 1000L,
                estimatedSize = "15 MB",
                name = "",
                httpEnabled = true,
                onNameChange = {},
                onEnableHttp = {},
                onStartDownload = {},
                onBack = {},
            )
        }

        composeTestRule.onNodeWithText(resText(R.string.offline_map_download_name_title)).assertIsDisplayed()
        composeTestRule.onNodeWithText(resText(R.string.offline_map_download_region_name_label)).assertIsDisplayed()
    }

    @Test
    fun confirmStep_displaysSummary() {
        composeTestRule.setContent {
            ConfirmDownloadStep(
                latitude = 37.7749,
                longitude = -122.4194,
                radiusKm = 10,
                minZoom = 5,
                maxZoom = 14,
                estimatedTileCount = 1000L,
                estimatedSize = "15 MB",
                name = "Test Region",
                httpEnabled = true,
                onNameChange = {},
                onEnableHttp = {},
                onStartDownload = {},
                onBack = {},
            )
        }

        composeTestRule.onNodeWithText(resText(R.string.offline_map_download_summary_title)).assertIsDisplayed()
        composeTestRule.onNodeWithText(resText(R.string.offline_map_download_summary_location)).assertExists()
        composeTestRule.onNodeWithText(resText(R.string.offline_map_download_summary_radius)).assertExists()
        composeTestRule.onNodeWithText("10 km").assertExists()
        composeTestRule.onNodeWithText("5 - 14").assertExists()
        composeTestRule.onNodeWithText("1000").assertExists()
        composeTestRule.onNodeWithText("~15 MB").assertExists()
    }

    @Test
    fun confirmStep_displaysWifiWarning() {
        composeTestRule.setContent {
            ConfirmDownloadStep(
                latitude = 37.7749,
                longitude = -122.4194,
                radiusKm = 10,
                minZoom = 5,
                maxZoom = 14,
                estimatedTileCount = 1000L,
                estimatedSize = "15 MB",
                name = "Test",
                httpEnabled = true,
                onNameChange = {},
                onEnableHttp = {},
                onStartDownload = {},
                onBack = {},
            )
        }

        composeTestRule.onNodeWithText(resText(R.string.offline_map_download_notice)).assertExists()
    }

    @Test
    fun confirmStep_downloadButtonDisabledWithEmptyName() {
        composeTestRule.setContent {
            ConfirmDownloadStep(
                latitude = 37.7749,
                longitude = -122.4194,
                radiusKm = 10,
                minZoom = 5,
                maxZoom = 14,
                estimatedTileCount = 1000L,
                estimatedSize = "15 MB",
                name = "",
                httpEnabled = true,
                onNameChange = {},
                onEnableHttp = {},
                onStartDownload = {},
                onBack = {},
            )
        }

        composeTestRule.onNodeWithText(resText(R.string.offline_map_download_download_button)).assertIsNotEnabled()
    }

    @Test
    fun confirmStep_downloadButtonEnabledWithName() {
        composeTestRule.setContent {
            ConfirmDownloadStep(
                latitude = 37.7749,
                longitude = -122.4194,
                radiusKm = 10,
                minZoom = 5,
                maxZoom = 14,
                estimatedTileCount = 1000L,
                estimatedSize = "15 MB",
                name = "My Region",
                httpEnabled = true,
                onNameChange = {},
                onEnableHttp = {},
                onStartDownload = {},
                onBack = {},
            )
        }

        composeTestRule.onNodeWithText(resText(R.string.offline_map_download_download_button)).assertIsEnabled()
    }

    @Test
    fun confirmStep_downloadButtonCallsOnStartDownload() {
        var downloadStarted = false

        composeTestRule.setContent {
            ConfirmDownloadStep(
                latitude = 37.7749,
                longitude = -122.4194,
                radiusKm = 10,
                minZoom = 5,
                maxZoom = 14,
                estimatedTileCount = 1000L,
                estimatedSize = "15 MB",
                name = "Test",
                httpEnabled = true,
                onNameChange = {},
                onEnableHttp = {},
                onStartDownload = { downloadStarted = true },
                onBack = {},
            )
        }

        composeTestRule.onNodeWithText(resText(R.string.offline_map_download_download_button)).performScrollTo().performClick()
        assert(downloadStarted) { "onStartDownload should have been called" }
    }

    // ========== DownloadingStep Tests ==========

    @Test
    fun downloadingStep_showsPreparingWhenProgressNull() {
        composeTestRule.setContent {
            DownloadingStep(
                progress = null,
                onCancel = {},
            )
        }

        composeTestRule.onNodeWithText(resText(R.string.offline_map_download_preparing_download)).assertIsDisplayed()
    }

    @Test
    fun downloadingStep_showsPreparingStatus() {
        val progress =
            DownloadProgress(
                progress = 0f,
                completedResources = 0L,
                requiredResources = 0L,
                isComplete = false,
                errorMessage = null,
            )

        composeTestRule.setContent {
            DownloadingStep(
                progress = progress,
                onCancel = {},
            )
        }

        composeTestRule.onNodeWithText(resText(R.string.offline_map_download_status_preparing)).assertIsDisplayed()
    }

    @Test
    fun downloadingStep_showsDownloadingStatus() {
        val progress =
            DownloadProgress(
                progress = 0.5f,
                completedResources = 50L,
                requiredResources = 100L,
                isComplete = false,
                errorMessage = null,
            )

        composeTestRule.setContent {
            DownloadingStep(
                progress = progress,
                onCancel = {},
            )
        }

        composeTestRule.onNodeWithText(resText(R.string.offline_map_download_status_downloading)).assertIsDisplayed()
        composeTestRule.onNodeWithText("50%").assertIsDisplayed()
        composeTestRule.onNodeWithText(resText(R.string.offline_map_download_resources_progress, 50L, 100L)).assertIsDisplayed()
    }

    @Test
    fun downloadingStep_showsCompleteStatus() {
        val progress =
            DownloadProgress(
                progress = 1.0f,
                completedResources = 100L,
                requiredResources = 100L,
                isComplete = true,
                errorMessage = null,
            )

        composeTestRule.setContent {
            DownloadingStep(
                progress = progress,
                onCancel = {},
            )
        }

        composeTestRule.onNodeWithText(resText(R.string.offline_map_download_status_complete)).assertIsDisplayed()
    }

    @Test
    fun downloadingStep_showsErrorStatus() {
        val progress =
            DownloadProgress(
                progress = 0.5f,
                completedResources = 50L,
                requiredResources = 100L,
                isComplete = false,
                errorMessage = UiMessage.Raw("Network error"),
            )

        composeTestRule.setContent {
            DownloadingStep(
                progress = progress,
                onCancel = {},
            )
        }

        composeTestRule.onNodeWithText(resText(R.string.offline_map_download_status_error)).assertIsDisplayed()
    }

    @Test
    fun downloadingStep_showsErrorMessage() {
        val progress =
            DownloadProgress(
                progress = 0.5f,
                completedResources = 50L,
                requiredResources = 100L,
                isComplete = false,
                errorMessage = UiMessage.Raw("Network error"),
            )

        composeTestRule.setContent {
            DownloadingStep(
                progress = progress,
                onCancel = {},
            )
        }

        composeTestRule.onNodeWithText("Network error").assertIsDisplayed()
    }

    @Test
    fun downloadingStep_cancelButtonVisibleDuringDownload() {
        val progress =
            DownloadProgress(
                progress = 0.5f,
                completedResources = 50L,
                requiredResources = 100L,
                isComplete = false,
                errorMessage = null,
            )

        composeTestRule.setContent {
            DownloadingStep(
                progress = progress,
                onCancel = {},
            )
        }

        composeTestRule.onNodeWithText(resText(R.string.offline_map_download_cancel)).assertIsDisplayed()
    }

    @Test
    fun downloadingStep_cancelButtonNotVisibleWhenComplete() {
        val progress =
            DownloadProgress(
                progress = 1.0f,
                completedResources = 100L,
                requiredResources = 100L,
                isComplete = true,
                errorMessage = null,
            )

        composeTestRule.setContent {
            DownloadingStep(
                progress = progress,
                onCancel = {},
            )
        }

        composeTestRule.onNodeWithText(resText(R.string.offline_map_download_cancel)).assertDoesNotExist()
    }

    @Test
    fun downloadingStep_cancelButtonNotVisibleOnError() {
        val progress =
            DownloadProgress(
                progress = 0.5f,
                completedResources = 50L,
                requiredResources = 100L,
                isComplete = false,
                errorMessage = UiMessage.Raw("Download failed"),
            )

        composeTestRule.setContent {
            DownloadingStep(
                progress = progress,
                onCancel = {},
            )
        }

        composeTestRule.onNodeWithText(resText(R.string.offline_map_download_cancel)).assertDoesNotExist()
    }

    @Test
    fun downloadingStep_cancelButtonCallsOnCancel() {
        var cancelCalled = false
        val progress =
            DownloadProgress(
                progress = 0.5f,
                completedResources = 50L,
                requiredResources = 100L,
                isComplete = false,
                errorMessage = null,
            )

        composeTestRule.setContent {
            DownloadingStep(
                progress = progress,
                onCancel = { cancelCalled = true },
            )
        }

        composeTestRule.onNodeWithText(resText(R.string.offline_map_download_cancel)).performClick()
        assert(cancelCalled) { "onCancel should have been called" }
    }

    // ========== SummaryRow Tests ==========

    @Test
    fun summaryRow_displaysLabelAndValue() {
        composeTestRule.setContent {
            SummaryRow(
                label = "Test Label",
                value = "Test Value",
            )
        }

        composeTestRule.onNodeWithText("Test Label").assertIsDisplayed()
        composeTestRule.onNodeWithText("Test Value").assertIsDisplayed()
    }

    @Test
    fun summaryRow_displaysNumericValue() {
        composeTestRule.setContent {
            SummaryRow(
                label = "Count",
                value = "12345",
            )
        }

        composeTestRule.onNodeWithText("Count").assertIsDisplayed()
        composeTestRule.onNodeWithText("12345").assertIsDisplayed()
    }

    // ==========================================================================
    // Issue 114 harness (layer B extension): the callbacks the tests above never
    // press, and the wizard's own ViewModel seam. Everything here drives a real
    // callback through the composable that declares it — no step body is stubbed.
    // ==========================================================================

    private val locationSets = mutableListOf<Pair<Double, Double>>()
    private val addressQueries = mutableListOf<String>()
    private val selectedResults = mutableListOf<AddressSearchResult>()
    private val radiusChanges = mutableListOf<RadiusOption>()
    private val zoomRanges = mutableListOf<Pair<Int, Int>>()
    private val nameChanges = mutableListOf<String>()
    private var searchFires = 0
    private var enableHttpFires = 0
    private var nextFires = 0

    private fun renderLocationStep(
        hasLocation: Boolean = false,
        latitude: Double? = null,
        longitude: Double? = null,
        addressQuery: String = "",
        addressSearchResults: List<AddressSearchResult> = emptyList(),
        httpEnabled: Boolean = true,
    ) {
        composeTestRule.setContent {
            LocationSelectionStep(
                hasLocation = hasLocation,
                latitude = latitude,
                longitude = longitude,
                isGeocoderAvailable = true,
                addressQuery = addressQuery,
                addressSearchResults = addressSearchResults,
                isSearchingAddress = false,
                addressSearchError = null,
                httpEnabled = httpEnabled,
                onLocationSet = { lat, lon -> locationSets += lat to lon },
                onCurrentLocationRequest = {},
                onAddressQueryChange = { addressQueries += it },
                onSearchAddress = { searchFires++ },
                onSelectAddressResult = { selectedResults += it },
                onEnableHttp = { enableHttpFires++ },
                onNext = { nextFires++ },
            )
        }
    }

    private fun renderRadiusStep(
        minZoom: Int = 0,
        maxZoom: Int = 14,
    ) {
        composeTestRule.setContent {
            RadiusSelectionStep(
                radiusOption = RadiusOption.MEDIUM,
                minZoom = minZoom,
                maxZoom = maxZoom,
                estimatedTileCount = 4321L,
                estimatedSize = "23 MB",
                onRadiusChange = { radiusChanges += it },
                onZoomRangeChange = { min, max -> zoomRanges += min to max },
                onNext = { nextFires++ },
                onBack = {},
            )
        }
    }

    private fun renderConfirmStep(
        name: String = "",
        httpEnabled: Boolean = true,
    ) {
        composeTestRule.setContent {
            ConfirmDownloadStep(
                latitude = 45.5122,
                longitude = -122.6587,
                radiusKm = 25,
                minZoom = 0,
                maxZoom = 14,
                estimatedTileCount = 4321L,
                estimatedSize = "23 MB",
                name = name,
                httpEnabled = httpEnabled,
                onNameChange = { nameChanges += it },
                onEnableHttp = { enableHttpFires++ },
                onStartDownload = { nextFires++ },
                onBack = {},
            )
        }
    }

    @Test
    fun locationStep_enabledNextPressCallsOnNext() {
        renderLocationStep(hasLocation = true, latitude = 45.5122, longitude = -122.6587)

        val next = composeTestRule.onNodeWithText(resText(R.string.offline_map_download_next))
        next.assertIsEnabled()
        next.performSemanticsAction(SemanticsActions.OnClick)

        assertEquals(1, nextFires)
    }

    @Test
    fun locationStep_bannerEnableActionCallsOnEnableHttp() {
        renderLocationStep(httpEnabled = false)

        composeTestRule
            .onNodeWithText(resText(R.string.offline_map_download_enable), substring = false)
            .performSemanticsAction(SemanticsActions.OnClick)

        assertEquals(1, enableHttpFires)
    }

    @Test
    fun locationStep_searchIconPressCallsOnSearchAddress() {
        renderLocationStep(addressQuery = "Portland")

        composeTestRule
            .onNodeWithContentDescription(resText(R.string.offline_map_download_search_cd))
            .performSemanticsAction(SemanticsActions.OnClick)

        assertEquals(1, searchFires)
    }

    @Test
    fun locationStep_keyboardSearchActionCallsOnSearchAddress() {
        renderLocationStep(addressQuery = "Portland")

        addressField().performImeAction()

        assertEquals(1, searchFires)
    }

    @Test
    fun locationStep_typingAddressQueryCallsOnAddressQueryChange() {
        renderLocationStep()

        addressField().performTextInput("Portland")

        assertEquals(listOf("Portland"), addressQueries)
    }

    @Test
    fun locationStep_selectingAResultSendsThatResultToTheCaller() {
        val portlandAustralia =
            AddressSearchResult(
                displayName = UiMessage.Raw("Portland, Victoria, Australia"),
                latitude = -38.3247,
                longitude = 141.6228,
            )
        renderLocationStep(
            addressQuery = "Portland",
            addressSearchResults =
                listOf(
                    AddressSearchResult(
                        displayName = UiMessage.Raw("Portland, Oregon, United States"),
                        latitude = 45.5122,
                        longitude = -122.6587,
                    ),
                    portlandAustralia,
                ),
        )

        composeTestRule
            .onNodeWithText("Portland, Victoria, Australia", substring = false)
            .performSemanticsAction(SemanticsActions.OnClick)

        assertEquals(listOf(portlandAustralia), selectedResults)
    }

    @Test
    fun locationStep_validGeohashSetsTheDecodedCenterAndRefillsTheCoordinateFields() {
        renderLocationStep()

        geohashField().performTextInput("9q8yy")

        val (lat, lon) = requireNotNull(locationSets.lastOrNull()) { "a decodable geohash must set the location" }
        // Center of the `9q8yy` cell per the geohash base32 spec, independent of the decoder here.
        assertEquals(GEOHASH_SF_LAT, lat, 1e-6)
        assertEquals(GEOHASH_SF_LON, lon, 1e-6)
        // And both coordinate fields must show that same center.
        assertEquals(
            "the latitude field must show the decoded cell centre",
            formatted(GEOHASH_SF_LAT),
            editableValue(resText(R.string.offline_map_download_latitude)),
        )
        assertEquals(
            "the longitude field must show the decoded cell centre",
            formatted(GEOHASH_SF_LON),
            editableValue(resText(R.string.offline_map_download_longitude)),
        )
    }

    @Test
    fun radiusStep_selectingTheLargestRadiusSendsThatOption() {
        renderRadiusStep()

        composeTestRule
            .onNodeWithText(RadiusOption.HUGE.label, substring = false)
            .performSemanticsAction(SemanticsActions.OnClick)

        assertEquals(listOf(RadiusOption.HUGE), radiusChanges)
    }

    @Test
    fun radiusStep_eachZoomSliderChangesOnlyItsOwnEndOfTheRange() {
        renderRadiusStep(minZoom = 0, maxZoom = 14)

        setSliderProgress(zoomSlider(current = 0f), 4f)
        setSliderProgress(zoomSlider(current = 14f), 8f)

        assertEquals(listOf(4 to 14, 0 to 8), zoomRanges)
    }

    @Test
    fun confirmStep_typingARegionNameCallsOnNameChange() {
        renderConfirmStep()

        coordinateField(resText(R.string.offline_map_download_region_name_label)).performTextInput("Home Area")

        assertEquals(listOf("Home Area"), nameChanges)
    }

    @Test
    fun confirmStep_namedRegionStillCannotDownloadWhileHttpIsDisabled() {
        renderConfirmStep(name = "Home Area", httpEnabled = false)

        composeTestRule.onNodeWithText(resText(R.string.offline_map_download_download_button)).assertIsNotEnabled()
        composeTestRule
            .onNodeWithText(resText(R.string.offline_map_download_enable), substring = false)
            .performSemanticsAction(SemanticsActions.OnClick)

        assertEquals(1, enableHttpFires)
    }

    /** The confirm step's banner Enable is the screen's own wiring, not only the step parameter. */
    @Test
    fun screen_confirmStepBannerEnableReachesTheViewModel() {
        renderWizard(
            OfflineMapDownloadState(step = DownloadWizardStep.CONFIRM, name = "Home Area", httpEnabled = false),
            actions =
                OfflineMapDownloadActions(
                    enableHttp = {
                        enableHttpFires++
                        wizardState.value = wizardState.value.copy(httpEnabled = true)
                    },
                ),
        )

        composeTestRule
            .onNodeWithText(resText(R.string.offline_map_download_enable), substring = false)
            .performSemanticsAction(SemanticsActions.OnClick)
        composeTestRule.waitForIdle()

        assertEquals(1, enableHttpFires)
        // HTTP on again is what the banner exists for, so the banner must have left with it.
        composeTestRule
            .onNodeWithText(resText(R.string.offline_map_download_http_required_title))
            .assertDoesNotExist()
    }

    @Test
    fun downloadingStep_showsPercentAndResourceCounters() {
        composeTestRule.setContent {
            DownloadingStep(
                progress =
                    DownloadProgress(
                        progress = 0.42f,
                        completedResources = 84L,
                        requiredResources = 200L,
                    ),
                onCancel = {},
            )
        }

        composeTestRule.onNodeWithText("42%", substring = false).assertIsDisplayed()
        composeTestRule
            .onNodeWithText(resText(R.string.offline_map_download_resources_progress, 84L, 200L))
            .assertIsDisplayed()
    }

    @Test
    fun downloadingStep_finalizationStatusReplacesTheDownloadingLabel() {
        composeTestRule.setContent {
            DownloadingStep(
                progress =
                    DownloadProgress(
                        progress = 1f,
                        completedResources = 200L,
                        requiredResources = 200L,
                        statusMessage = UiMessage.Raw("Caching map style"),
                    ),
                onCancel = {},
            )
        }

        composeTestRule.onNodeWithText("Caching map style").assertIsDisplayed()
        composeTestRule.onNodeWithText(resText(R.string.offline_map_download_status_downloading)).assertDoesNotExist()
    }

    // ========== Wizard seam: OfflineMapDownloadScreen <-> OfflineMapDownloadActions ==========

    private lateinit var wizardState: MutableState<OfflineMapDownloadState>

    /** Default recording actions: each callback appends to the step-level recorders below. */
    private fun wizardActions() =
        OfflineMapDownloadActions(
            initForUpdate = { initForUpdates += it },
            setLocation = { lat, lon -> locationSets += lat to lon },
            setLocationFromCurrent = {},
            setAddressQuery = { addressQueries += it },
            searchAddress = { searchFires++ },
            selectAddressResult = { selectedResults += it },
            enableHttp = { enableHttpFires++ },
            setRadiusOption = { radiusChanges += it },
            setZoomRange = { min, max -> zoomRanges += min to max },
            setName = { nameChanges += it },
            nextStep = { nextFires++ },
            clearError = { clearErrorFires++ },
            cancelDownload = { cancelDownloadFires++ },
        )

    private val initForUpdates = mutableListOf<Long>()
    private var clearErrorFires = 0
    private var cancelDownloadFires = 0

    private fun renderWizard(
        state: OfflineMapDownloadState,
        onNavigateBack: () -> Unit = {},
        onDownloadComplete: () -> Unit = {},
        updateRegionId: Long? = null,
        actions: OfflineMapDownloadActions = wizardActions(),
    ) {
        wizardState = mutableStateOf(state)
        composeTestRule.setContent {
            OfflineMapDownloadScreen(
                state = wizardState.value,
                actions = actions,
                onNavigateBack = onNavigateBack,
                onDownloadComplete = onDownloadComplete,
                updateRegionId = updateRegionId,
            )
        }
    }

    @Test
    fun screen_topBarTitleFollowsTheWizardStep() {
        renderWizard(OfflineMapDownloadState())

        composeTestRule
            .onNodeWithText(resText(R.string.offline_map_download_step_location), substring = false)
            .assertIsDisplayed()
        composeTestRule.onNodeWithText(resText(R.string.offline_map_download_step_area)).assertDoesNotExist()

        wizardState.value = OfflineMapDownloadState(step = DownloadWizardStep.CONFIRM, name = "Portland Metro")
        composeTestRule.waitForIdle()

        composeTestRule
            .onNodeWithText(resText(R.string.offline_map_download_step_confirm), substring = false)
            .assertIsDisplayed()
        composeTestRule
            .onNodeWithText(resText(R.string.offline_map_download_step_location), substring = false)
            .assertDoesNotExist()
    }

    @Test
    fun screen_navigationIconIsCancelOnlyWhileDownloading() {
        renderWizard(OfflineMapDownloadState())

        composeTestRule.onNodeWithContentDescription(resText(R.string.offline_map_download_cd_back)).assertExists()
        composeTestRule
            .onNodeWithContentDescription(resText(R.string.offline_map_download_cd_cancel))
            .assertDoesNotExist()

        wizardState.value = OfflineMapDownloadState(step = DownloadWizardStep.DOWNLOADING)
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithContentDescription(resText(R.string.offline_map_download_cd_cancel)).assertExists()
        composeTestRule.onNodeWithContentDescription(resText(R.string.offline_map_download_cd_back)).assertDoesNotExist()
    }

    @Test
    fun screen_locationStepNextAndBannerActionsReachTheViewModel() {
        renderWizard(
            OfflineMapDownloadState(
                centerLatitude = 45.5122,
                centerLongitude = -122.6587,
                httpEnabled = false,
            ),
        )

        composeTestRule
            .onNodeWithText(resText(R.string.offline_map_download_enable), substring = false)
            .performSemanticsAction(SemanticsActions.OnClick)
        composeTestRule
            .onNodeWithText(resText(R.string.offline_map_download_next))
            .performSemanticsAction(SemanticsActions.OnClick)

        assertEquals(1, enableHttpFires)
        assertEquals(1, nextFires)
        // assertExists, not assertIsDisplayed: this card sits below the fold of the scrolling body at
        // the rule's window size, and layer C is what pins that it can be scrolled to.
        composeTestRule
            .onNodeWithText(resText(R.string.offline_map_download_location_set, "45.5122", "-122.6587"))
            .assertExists()
    }

    @Test
    fun screen_radiusStepChoicesReachTheViewModelAndRedrawTheStep() {
        renderWizard(
            OfflineMapDownloadState(step = DownloadWizardStep.RADIUS),
            actions =
                OfflineMapDownloadActions(
                    setRadiusOption = { option ->
                        radiusChanges += option
                        wizardState.value = wizardState.value.copy(radiusOption = option)
                    },
                    setZoomRange = { min, max ->
                        zoomRanges += min to max
                        wizardState.value = wizardState.value.copy(minZoom = min, maxZoom = max)
                    },
                ),
        )

        composeTestRule
            .onNodeWithText(RadiusOption.HUGE.label, substring = false)
            .performSemanticsAction(SemanticsActions.OnClick)
        setSliderProgress(zoomSlider(current = 14f), 8f)
        composeTestRule.waitForIdle()

        // The wizard must also redraw what it was told to keep: that is the user-visible half.
        assertEquals(listOf(RadiusOption.HUGE), radiusChanges)
        assertEquals(listOf(0 to 8), zoomRanges)
        // assertExists, not assertIsDisplayed: at this window the zoom section is below the fold, and
        // the claim here is only that the redraw carries the value the ViewModel was told to keep.
        composeTestRule
            .onNodeWithText(resText(R.string.offline_map_download_max_zoom, 8))
            .assertExists()
    }

    @Test
    fun screen_confirmStepNameFeedsTheViewModelAndArmsDownload() {
        renderWizard(
            OfflineMapDownloadState(step = DownloadWizardStep.CONFIRM),
            actions =
                OfflineMapDownloadActions(
                    setName = { name ->
                        nameChanges += name
                        wizardState.value = wizardState.value.copy(name = name)
                    },
                    nextStep = { nextFires++ },
                ),
        )

        val download =
            composeTestRule.onNodeWithText(resText(R.string.offline_map_download_download_button), substring = false)
        download.assertIsNotEnabled()

        coordinateField(resText(R.string.offline_map_download_region_name_label)).performTextInput("Home Area")
        composeTestRule.waitForIdle()

        assertEquals(listOf("Home Area"), nameChanges)
        download.assertIsEnabled()
        download.performSemanticsAction(SemanticsActions.OnClick)

        assertEquals(1, nextFires)
    }

    @Test
    fun screen_addressSearchRoundTripsThroughTheViewModel() {
        val portland =
            AddressSearchResult(
                displayName = UiMessage.Raw("Portland, Oregon, United States"),
                latitude = 45.5122,
                longitude = -122.6587,
            )
        renderWizard(
            OfflineMapDownloadState(),
            actions =
                OfflineMapDownloadActions(
                    setAddressQuery = { query ->
                        addressQueries += query
                        wizardState.value = wizardState.value.copy(addressQuery = query)
                    },
                    searchAddress = {
                        searchFires++
                        wizardState.value = wizardState.value.copy(addressSearchResults = listOf(portland))
                    },
                    selectAddressResult = { result ->
                        selectedResults += result
                        wizardState.value =
                            wizardState.value.copy(
                                centerLatitude = result.latitude,
                                centerLongitude = result.longitude,
                                addressSearchResults = emptyList(),
                            )
                    },
                ),
        )

        addressField().performTextInput("Portland")
        composeTestRule
            .onNodeWithContentDescription(resText(R.string.offline_map_download_search_cd))
            .performSemanticsAction(SemanticsActions.OnClick)
        composeTestRule.waitForIdle()

        composeTestRule
            .onNodeWithText(portland.displayName.resolve(app()), substring = false)
            .performSemanticsAction(SemanticsActions.OnClick)
        composeTestRule.waitForIdle()

        assertEquals(listOf("Portland"), addressQueries)
        assertEquals(listOf(portland), selectedResults)
        composeTestRule
            .onNodeWithText(resText(R.string.offline_map_download_location_set, "45.5122", "-122.6587"))
            .assertExists()
    }

    @Test
    fun screen_updateRegionIdInitialisesTheWizardOnce() {
        renderWizard(
            OfflineMapDownloadState(),
            updateRegionId = 7L,
        )
        composeTestRule.waitForIdle()

        assertEquals(listOf(7L), initForUpdates)

        // A region id is a one-shot initialisation, not a subscription: had the screen kept calling
        // `initForUpdate` on every wizard-state change, this is where a user's in-progress edits would
        // be thrown away. The redraw below must therefore be observable while the count stays at one.
        wizardState.value = OfflineMapDownloadState(step = DownloadWizardStep.CONFIRM, name = "Edited Area")
        composeTestRule.waitForIdle()

        assertEquals(1, initForUpdates.size)
        composeTestRule.onNodeWithText(resText(R.string.offline_map_download_name_title)).assertIsDisplayed()
    }

    /** Plain entry has no region to update, so the wizard must not ask for one to be initialised. */
    @Test
    fun screen_plainEntryDoesNotInitialiseAnUpdate() {
        renderWizard(OfflineMapDownloadState())
        composeTestRule.waitForIdle()

        assertEquals(0, initForUpdates.size)
        composeTestRule
            .onNodeWithText(resText(R.string.offline_map_download_location_subtitle))
            .assertExists()
    }

    @Test
    fun screen_completionTellsTheCallerAndToastsTheDisabledHttpSource() {
        var completions = 0
        renderWizard(
            OfflineMapDownloadState(
                step = DownloadWizardStep.CONFIRM,
                isComplete = true,
                httpAutoDisabled = true,
            ),
            onDownloadComplete = { completions++ },
        )
        composeTestRule.waitForIdle()

        assertEquals(1, completions)
        assertEquals(
            resText(R.string.offline_map_download_toast_http_disabled_ready),
            ShadowToast.getTextOfLatestToast(),
        )
    }

    @Test
    fun screen_errorMessageIsSnackBarredAndClearedOnlyAfterItHasBeenShown() {
        renderWizard(
            OfflineMapDownloadState(errorMessage = UiMessage.Raw("Tile fetch failed")),
        )
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("Tile fetch failed").assertIsDisplayed()
        // `showSnackbar` suspends until the snackbar has left the screen, so while it is up the error
        // must still belong to the ViewModel: clearing it here would drop the message unseen.
        assertEquals(0, clearErrorFires)

        // SnackbarDuration.Short plus the snackbar's own enter and exit animations.
        val snackbarSettleMs = 6_000L
        composeTestRule.mainClock.advanceTimeBy(snackbarSettleMs)
        composeTestRule.waitForIdle()

        assertEquals(1, clearErrorFires)
    }

    @Test
    fun screen_cancelDialogContinueKeepsDownloadingAndConfirmCancelsAndExits() {
        var exits = 0
        renderWizard(
            OfflineMapDownloadState(
                step = DownloadWizardStep.DOWNLOADING,
                downloadProgress =
                    DownloadProgress(
                        progress = 0.5f,
                        completedResources = 100L,
                        requiredResources = 200L,
                    ),
            ),
            onNavigateBack = { exits++ },
        )

        openCancelDialog()
        composeTestRule
            .onNodeWithText(resText(R.string.offline_map_download_cancel_dialog_continue), substring = false)
            .performSemanticsAction(SemanticsActions.OnClick)
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText(resText(R.string.offline_map_download_cancel_dialog_title)).assertDoesNotExist()
        assertEquals(0, cancelDownloadFires)
        assertEquals(0, exits)

        openCancelDialog()
        composeTestRule
            .onNodeWithText(resText(R.string.offline_map_download_cancel_dialog_confirm), substring = false)
            .performSemanticsAction(SemanticsActions.OnClick)
        composeTestRule.waitForIdle()

        assertEquals(1, cancelDownloadFires)
        assertEquals(1, exits)
        composeTestRule.onNodeWithText(resText(R.string.offline_map_download_cancel_dialog_title)).assertDoesNotExist()
    }

    // ========== locators shared by the harness tests in this file ==========

    private fun app(): Application = ApplicationProvider.getApplicationContext()

    private fun openCancelDialog() {
        composeTestRule
            .onNodeWithContentDescription(resText(R.string.offline_map_download_cd_cancel))
            .performSemanticsAction(SemanticsActions.OnClick)
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText(resText(R.string.offline_map_download_cancel_dialog_title)).assertIsDisplayed()
    }

    private fun addressField(): SemanticsNodeInteraction =
        composeTestRule.onNode(
            hasSetTextAction() and hasText(resText(R.string.offline_map_download_search_label), substring = false),
        )

    private fun geohashField(): SemanticsNodeInteraction =
        composeTestRule.onNode(
            hasSetTextAction() and hasText(resText(R.string.offline_map_download_geohash_label), substring = false),
        )

    /** The text field labelled [label]; its typed value is readable with [editableValue]. */
    private fun coordinateField(label: String): SemanticsNodeInteraction =
        composeTestRule.onNode(hasSetTextAction() and hasText(label, substring = false))

    /** The text the editable field labelled [label] currently holds. */
    private fun editableValue(label: String): String {
        val field = composeTestRule
            .onNode(hasSetTextAction() and hasText(label, substring = false))
            .fetchSemanticsNode("no editable field labelled '$label'")
        return field.config.getOrNull(SemanticsProperties.EditableText)?.toString().orEmpty()
    }

    /** The zoom slider whose reported current value is [current] — 0 for min, 14 for max. */
    private fun zoomSlider(current: Float): SemanticsNodeInteraction {
        val sliders = composeTestRule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress))
        val ranges = sliders.fetchSemanticsNodes().map { it.config.getOrNull(SemanticsProperties.ProgressBarRangeInfo) }
        val index = ranges.indexOfFirst { it?.current == current }
        assertTrue("no slider reports current=$current; the step exposes $ranges", index >= 0)
        return sliders[index]
    }

    /**
     * Drives [slider] to [progress] through the same accessibility action TalkBack uses, and requires
     * the slider to report that it accepted the value.
     */
    private fun setSliderProgress(
        slider: SemanticsNodeInteraction,
        progress: Float,
    ) {
        val action = slider.fetchSemanticsNode("no SetProgress action to drive").config[SemanticsActions.SetProgress]
        assertTrue("the zoom slider refused SetProgress($progress)", action.action?.invoke(progress) == true)
        composeTestRule.waitForIdle()
    }

    private fun formatted(value: Double): String = String.format(Locale.US, "%.6f", value)

    companion object {
        /** Centre of the `9q8yy` geohash cell (San Francisco), from the base32 geohash spec. */
        private const val GEOHASH_SF_LAT = 37.77099609375
        private const val GEOHASH_SF_LON = -122.40966796875
    }
}
