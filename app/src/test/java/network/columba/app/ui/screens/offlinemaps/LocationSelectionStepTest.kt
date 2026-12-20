package network.columba.app.ui.screens.offlinemaps

import android.app.Application
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import network.columba.app.R
import network.columba.app.test.RecordingActivityResultRegistry
import network.columba.app.test.RecordingActivityResultRegistryOwner
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.viewmodel.AddressSearchResult
import network.columba.app.viewmodel.UiMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B (interaction contract) for [LocationSelectionStep] (issue 164, `plan-harness.md` §1).
 *
 * The screen-level suite covers this step's validation messages and its lat/lon happy path, which
 * leaves the step's other ways in and out unasserted: address search (the trailing icon *and* the
 * keyboard's search action both have to reach `onSearchAddress`, and picking one of two identically
 * named results has to report *that* one), geohash entry — which decodes into the callback arguments
 * and into the two coordinate fields at once — the guard that refuses to commit while only half of a
 * location is on screen and in range, the prominent-disclosure sheet that must explain before the
 * system prompt is asked for, and the HTTP-disabled banner, which the screen-level suite never mounts.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class LocationSelectionStepTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private val query = mutableStateOf("")
    private val hasLocation = mutableStateOf(false)
    private val locationSets = mutableListOf<Pair<Double, Double>>()
    private val queryChanges = mutableListOf<String>()
    private val chosenResults = mutableListOf<AddressSearchResult>()
    private var searchCount = 0
    private var enableHttpCount = 0
    private var nextCount = 0
    private var currentLocationCount = 0

    @Test
    fun tappingTheSearchIconRunsTheSearchForTheQueryOnScreen() {
        renderStep()

        composeRule
            .onNodeWithText(resText(R.string.offline_map_download_search_label))
            .performTextInput("Oslo")
        searchIcon().performClick()

        assertEquals(listOf("Oslo"), queryChanges)
        assertEquals(1, searchCount)
    }

    @Test
    fun theKeyboardsSearchActionRunsTheSearchToo() {
        renderStep()

        searchField().performTextInput("Bergen")
        searchField().performImeAction()

        assertEquals(
            "The keyboard's search action is the path most users take; it has to reach the ViewModel",
            1,
            searchCount,
        )
    }

    @Test
    fun choosingAResultReportsThatResultAndNotItsNeighbour() {
        val near = AddressSearchResult(UiMessage.Raw("Oslo, Norway"), 59.9139, 10.7522)
        val far = AddressSearchResult(UiMessage.Raw("Oslo, Minnesota"), 44.0953, -93.2487)
        renderStep(results = listOf(near, far))

        composeRule.onNodeWithText("Oslo, Minnesota").performScrollTo().performClick()

        assertEquals(1, chosenResults.size)
        assertEquals(far, chosenResults.single())
        assertEquals(-93.2487, chosenResults.single().longitude, COORDINATE_TOLERANCE)
    }

    @Test
    fun theSearchFieldShowsTheQueryTheViewModelAlreadyHolds() {
        renderStep(initialQuery = "Stavanger")

        // The query is the field's own text, so it is pinned through the editable value.
        composeRule.onNodeWithText("Stavanger").assertExists()
        assertTrue(
            "A query handed to the step is state, not a user edit",
            queryChanges.isEmpty(),
        )
    }

    @Test
    fun aGeohashSetsTheLocationAndFillsTheCoordinateFields() {
        renderStep()

        composeRule
            .onNodeWithText(resText(R.string.offline_map_download_geohash_label))
            .performTextInput("dqcjq")

        val committed = locationSets.last()
        assertEquals(
            "The geohash cell centre has to reach onLocationSet as (lat, lon)",
            GEOHASH_LATITUDE,
            committed.first,
            COORDINATE_TOLERANCE,
        )
        assertEquals(GEOHASH_LONGITUDE, committed.second, COORDINATE_TOLERANCE)
        composeRule.onNodeWithText("38.913574").assertExists()
        composeRule.onNodeWithText("-77.058105").assertExists()
    }

    @Test
    fun halfACoordinateNeverCommitsALocation() {
        renderStep()

        field(R.string.offline_map_download_latitude).performTextInput("42")
        assertTrue("A latitude alone is not a location, got $locationSets", locationSets.isEmpty())

        field(R.string.offline_map_download_longitude).performTextInput("999")
        composeRule.onNodeWithText(resText(R.string.offline_map_download_err_lon_range)).assertIsDisplayed()
        assertTrue(
            "An out-of-range longitude must not be committed either, got $locationSets",
            locationSets.isEmpty(),
        )

        field(R.string.offline_map_download_longitude).performTextClearance()
        field(R.string.offline_map_download_longitude).performTextInput("-71")

        assertEquals(1, locationSets.size)
        assertEquals(42.0, locationSets.single().first, COORDINATE_TOLERANCE)
        assertEquals(-71.0, locationSets.single().second, COORDINATE_TOLERANCE)
        composeRule.onNodeWithText(resText(R.string.offline_map_download_next)).assertIsEnabled()
    }

    @Test
    fun aDisabledHttpSourcePutsAnEnableActionOnTheStep() {
        renderStep(http = false)

        composeRule.onNodeWithText(resText(R.string.offline_map_download_http_required_title)).assertIsDisplayed()
        composeRule
            .onNodeWithText(resText(R.string.offline_map_download_enable))
            .performScrollTo()
            .performClick()

        assertEquals(1, enableHttpCount)
        assertEquals("Enabling HTTP must not walk the wizard forward", 0, nextCount)
    }

    @Test
    fun anEnabledHttpSourceHidesTheInternetWarning() {
        renderStep(http = true)

        composeRule.onNodeWithText(resText(R.string.offline_map_download_http_required_title)).assertDoesNotExist()
        composeRule.onNodeWithText(resText(R.string.offline_map_download_enable)).assertDoesNotExist()
    }

    @Test
    fun useCurrentLocationExplainsBeforeItAsksForPermission() {
        val launches = RecordingActivityResultRegistry()
        renderStep(registry = launches)

        composeRule
            .onNodeWithText(resText(R.string.offline_map_download_use_current_location))
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText(resText(R.string.offline_map_location_title)).assertIsDisplayed()
        composeRule.onNodeWithText(resText(R.string.offline_map_location_rationale)).assertIsDisplayed()
        assertNull(
            "The prominent-disclosure sheet has to come first, not the system prompt",
            launches.launchedContract,
        )
        assertEquals(0, currentLocationCount)

        composeRule.onNodeWithText(resText(R.string.loc_perm_not_now)).performClick()
        composeRule.waitForIdle()

        assertNull("Declining the explanation must not ask the system for anything", launches.launchedContract)
        assertEquals(0, currentLocationCount)
        composeRule
            .onAllNodesWithText(resText(R.string.offline_map_location_rationale))
            .assertCountEquals(0)
    }

    private fun searchField(): SemanticsNodeInteraction = composeRule.onNodeWithText(resText(R.string.offline_map_download_search_label))

    private fun searchIcon(): SemanticsNodeInteraction =
        composeRule
            .onNodeWithContentDescription(resText(R.string.offline_map_download_search_cd))
            .performScrollTo()

    private fun field(id: Int): SemanticsNodeInteraction = composeRule.onNodeWithText(resText(id))

    private fun renderStep(
        initialQuery: String = "",
        results: List<AddressSearchResult> = emptyList(),
        http: Boolean = true,
        registry: RecordingActivityResultRegistry? = null,
    ) {
        query.value = initialQuery
        val step: @Composable () -> Unit = {
            LocationSelectionStep(
                hasLocation = hasLocation.value,
                latitude = null,
                longitude = null,
                isGeocoderAvailable = true,
                addressQuery = query.value,
                addressSearchResults = results,
                isSearchingAddress = false,
                addressSearchError = null,
                httpEnabled = http,
                onLocationSet = { lat, lon ->
                    locationSets += lat to lon
                    hasLocation.value = true
                },
                onCurrentLocationRequest = { currentLocationCount++ },
                onAddressQueryChange = {
                    query.value = it
                    queryChanges += it
                },
                onSearchAddress = { searchCount++ },
                onSelectAddressResult = { chosenResults += it },
                onEnableHttp = { enableHttpCount++ },
                onNext = { nextCount++ },
            )
        }
        composeRule.setContent {
            if (registry == null) {
                step()
            } else {
                CompositionLocalProvider(
                    LocalActivityResultRegistryOwner provides RecordingActivityResultRegistryOwner(registry),
                    content = step,
                )
            }
        }
        composeRule.waitForIdle()
    }

    private fun resText(
        id: Int,
        vararg args: Any,
    ): String = ApplicationProvider.getApplicationContext<Application>().getString(id, *args)

    private companion object {
        // Centre of geohash cell "dqcjq", decoded independently of TileDownloadManager.
        const val GEOHASH_LATITUDE = 38.91357421875
        const val GEOHASH_LONGITUDE = -77.05810546875
        const val COORDINATE_TOLERANCE = 1e-9
    }
}
