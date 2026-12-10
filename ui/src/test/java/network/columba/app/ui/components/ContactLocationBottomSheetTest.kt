package network.columba.app.ui.components

import android.app.Application
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ResolveInfo
import android.location.Location
import android.net.Uri
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import network.columba.app.ui.R
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.ui.model.ContactMarker
import network.columba.app.ui.model.MarkerState
import network.columba.app.viewmodel.UiMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast

/**
 * Unit tests for ContactLocationBottomSheet.
 *
 * Tests:
 * - Pure utility functions (bearingToDirection, formatDistanceAndDirection, formatUpdatedTime)
 * - UI display and interactions
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@OptIn(ExperimentalMaterial3Api::class)
class ContactLocationBottomSheetTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    // ========== bearingToDirection Tests ==========

    @Test
    fun `bearingToDirection returns north for 0 degrees`() {
        assertEquals(R.string.contact_loc_dir_north, bearingToDirection(0f))
    }

    @Test
    fun `bearingToDirection returns north for 360 degrees`() {
        // 360 is same as 0
        assertEquals(R.string.contact_loc_dir_north, bearingToDirection(360f))
    }

    @Test
    fun `bearingToDirection returns north for small positive angles`() {
        assertEquals(R.string.contact_loc_dir_north, bearingToDirection(10f))
        assertEquals(R.string.contact_loc_dir_north, bearingToDirection(22f))
    }

    @Test
    fun `bearingToDirection returns north for angles near 360`() {
        assertEquals(R.string.contact_loc_dir_north, bearingToDirection(350f))
        assertEquals(R.string.contact_loc_dir_north, bearingToDirection(338f))
    }

    @Test
    fun `bearingToDirection returns northeast for angles 22_5 to 67_5`() {
        assertEquals(R.string.contact_loc_dir_northeast, bearingToDirection(23f))
        assertEquals(R.string.contact_loc_dir_northeast, bearingToDirection(45f))
        assertEquals(R.string.contact_loc_dir_northeast, bearingToDirection(67f))
    }

    @Test
    fun `bearingToDirection returns east for angles 67_5 to 112_5`() {
        assertEquals(R.string.contact_loc_dir_east, bearingToDirection(68f))
        assertEquals(R.string.contact_loc_dir_east, bearingToDirection(90f))
        assertEquals(R.string.contact_loc_dir_east, bearingToDirection(112f))
    }

    @Test
    fun `bearingToDirection returns southeast for angles 112_5 to 157_5`() {
        assertEquals(R.string.contact_loc_dir_southeast, bearingToDirection(113f))
        assertEquals(R.string.contact_loc_dir_southeast, bearingToDirection(135f))
        assertEquals(R.string.contact_loc_dir_southeast, bearingToDirection(157f))
    }

    @Test
    fun `bearingToDirection returns south for angles 157_5 to 202_5`() {
        assertEquals(R.string.contact_loc_dir_south, bearingToDirection(158f))
        assertEquals(R.string.contact_loc_dir_south, bearingToDirection(180f))
        assertEquals(R.string.contact_loc_dir_south, bearingToDirection(202f))
    }

    @Test
    fun `bearingToDirection returns southwest for angles 202_5 to 247_5`() {
        assertEquals(R.string.contact_loc_dir_southwest, bearingToDirection(203f))
        assertEquals(R.string.contact_loc_dir_southwest, bearingToDirection(225f))
        assertEquals(R.string.contact_loc_dir_southwest, bearingToDirection(247f))
    }

    @Test
    fun `bearingToDirection returns west for angles 247_5 to 292_5`() {
        assertEquals(R.string.contact_loc_dir_west, bearingToDirection(248f))
        assertEquals(R.string.contact_loc_dir_west, bearingToDirection(270f))
        assertEquals(R.string.contact_loc_dir_west, bearingToDirection(292f))
    }

    @Test
    fun `bearingToDirection returns northwest for angles 292_5 to 337_5`() {
        assertEquals(R.string.contact_loc_dir_northwest, bearingToDirection(293f))
        assertEquals(R.string.contact_loc_dir_northwest, bearingToDirection(315f))
        assertEquals(R.string.contact_loc_dir_northwest, bearingToDirection(337f))
    }

    @Test
    fun `bearingToDirection handles negative angles`() {
        // -90 should normalize to 270 (west)
        assertEquals(R.string.contact_loc_dir_west, bearingToDirection(-90f))
        // -180 should normalize to 180 (south)
        assertEquals(R.string.contact_loc_dir_south, bearingToDirection(-180f))
    }

    @Test
    fun `bearingToDirection handles angles greater than 360`() {
        // 450 should normalize to 90 (east)
        assertEquals(R.string.contact_loc_dir_east, bearingToDirection(450f))
        // 720 should normalize to 0 (north)
        assertEquals(R.string.contact_loc_dir_north, bearingToDirection(720f))
    }

    // ========== formatDistanceAndDirection Tests ==========

    @Test
    fun `formatDistanceAndDirection returns unknown when userLocation is null`() {
        lateinit var result: String
        composeTestRule.setContent { result = formatDistanceAndDirection(null, 37.7749, -122.4194) }
        assertEquals("Location unknown", result)
    }

    @Test
    fun `formatDistanceAndDirection formats meters for short distances`() {
        // San Francisco coordinates
        val userLocation = createTestLocation(37.7749, -122.4194)

        // Location very close (~500m away)
        lateinit var result: String
        composeTestRule.setContent { result = formatDistanceAndDirection(userLocation, 37.7799, -122.4194) }

        // Should contain "m" for meters
        assertTrue("Result should contain meters: $result", result.contains("m"))
        // Should contain a direction
        assertTrue(
            "Result should contain a direction: $result",
            result.contains("north") ||
                result.contains("south") ||
                result.contains("east") ||
                result.contains("west"),
        )
    }

    @Test
    fun `formatDistanceAndDirection formats kilometers for long distances`() {
        val userLocation = createTestLocation(37.7749, -122.4194) // San Francisco

        // Location ~10km away
        lateinit var result: String
        composeTestRule.setContent { result = formatDistanceAndDirection(userLocation, 37.8749, -122.4194) }

        // Should contain "km" for kilometers
        assertTrue("Result should contain kilometers: $result", result.contains("km"))
    }

    @Test
    fun `formatDistanceAndDirection includes direction`() {
        val userLocation = createTestLocation(37.7749, -122.4194)

        // Location to the east
        lateinit var result: String
        composeTestRule.setContent { result = formatDistanceAndDirection(userLocation, 37.7749, -122.3194) }

        // Should contain a direction word
        val directions = listOf("north", "northeast", "east", "southeast", "south", "southwest", "west", "northwest")
        assertTrue(
            "Result should contain a direction: $result",
            directions.any { result.contains(it) },
        )
    }

    // ========== formatUpdatedTime Tests ==========

    @Test
    fun `formatUpdatedTime returns just now for recent timestamps`() {
        val now = System.currentTimeMillis()
        lateinit var result: String
        composeTestRule.setContent { result = formatUpdatedTime(now - 5_000) } // 5 seconds ago

        assertEquals("Updated just now", result)
    }

    @Test
    fun `formatUpdatedTime returns seconds for timestamps under 1 minute`() {
        val now = System.currentTimeMillis()
        lateinit var result: String
        composeTestRule.setContent { result = formatUpdatedTime(now - 30_000) } // 30 seconds ago

        assertTrue("Result should contain seconds: $result", result.contains("s ago"))
        assertTrue("Result should start with Updated: $result", result.startsWith("Updated"))
    }

    @Test
    fun `formatUpdatedTime returns minutes for timestamps under 1 hour`() {
        val now = System.currentTimeMillis()
        lateinit var result: String
        composeTestRule.setContent { result = formatUpdatedTime(now - 5 * 60_000) } // 5 minutes ago

        assertTrue("Result should contain minutes: $result", result.contains("m ago"))
    }

    @Test
    fun `formatUpdatedTime returns hours for timestamps under 1 day`() {
        val now = System.currentTimeMillis()
        lateinit var result: String
        composeTestRule.setContent { result = formatUpdatedTime(now - 3 * 3600_000) } // 3 hours ago

        assertTrue("Result should contain hours: $result", result.contains("h ago"))
    }

    @Test
    fun `formatUpdatedTime returns days for old timestamps`() {
        val now = System.currentTimeMillis()
        lateinit var result: String
        composeTestRule.setContent { result = formatUpdatedTime(now - 2L * 86400_000L) } // 2 days ago

        assertTrue("Result should contain days: $result", result.contains("d ago"))
    }

    @Test
    fun `formatUpdatedTime handles very old timestamps`() {
        val now = System.currentTimeMillis()
        lateinit var result: String
        composeTestRule.setContent { result = formatUpdatedTime(now - 30L * 86400_000L) } // 30 days ago

        assertTrue("Result should contain days: $result", result.contains("d ago"))
    }

    // ========== ContactLocationBottomSheet UI Tests ==========

    @Test
    fun `contactLocationBottomSheet displays contact name`() {
        val marker = createTestMarker("Alice", MarkerState.FRESH)

        composeTestRule.setContent {
            ContactLocationBottomSheet(
                marker = marker,
                userLocation = null,
                onDismiss = {},
                onSendMessage = {},
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            )
        }

        composeTestRule.onNodeWithText("Alice").assertIsDisplayed()
    }

    @Test
    fun `contactLocationBottomSheet displays directions button`() {
        val marker = createTestMarker("Bob", MarkerState.FRESH)

        composeTestRule.setContent {
            ContactLocationBottomSheet(
                marker = marker,
                userLocation = null,
                onDismiss = {},
                onSendMessage = {},
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            )
        }

        composeTestRule.onNodeWithText("Directions").assertIsDisplayed()
    }

    @Test
    fun `contactLocationBottomSheet displays message button`() {
        val marker = createTestMarker("Carol", MarkerState.FRESH)

        composeTestRule.setContent {
            ContactLocationBottomSheet(
                marker = marker,
                userLocation = null,
                onDismiss = {},
                onSendMessage = {},
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            )
        }

        composeTestRule.onNodeWithText("Message").assertIsDisplayed()
    }

    @Test
    fun `contactLocationBottomSheet message button invokes callback`() {
        var messageCalled = false
        val marker = createTestMarker("Dave", MarkerState.FRESH)

        composeTestRule.setContent {
            ContactLocationBottomSheet(
                marker = marker,
                userLocation = null,
                onDismiss = {},
                onSendMessage = { messageCalled = true },
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            )
        }

        composeTestRule.onNodeWithText("Message").performClick()

        assertTrue(messageCalled)
    }

    @Test
    fun `contactLocationBottomSheet displays location unknown when no user location`() {
        val marker = createTestMarker("Eve", MarkerState.FRESH)

        composeTestRule.setContent {
            ContactLocationBottomSheet(
                marker = marker,
                userLocation = null,
                onDismiss = {},
                onSendMessage = {},
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            )
        }

        composeTestRule.onNodeWithText("Location unknown").assertIsDisplayed()
    }

    @Test
    fun `contactLocationBottomSheet displays updated time`() {
        val marker = createTestMarker("Frank", MarkerState.FRESH, timestamp = System.currentTimeMillis())

        composeTestRule.setContent {
            ContactLocationBottomSheet(
                marker = marker,
                userLocation = null,
                onDismiss = {},
                onSendMessage = {},
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            )
        }

        composeTestRule.onNodeWithText("Updated just now").assertIsDisplayed()
    }

    @Test
    fun `contactLocationBottomSheet stale marker shows stale badge`() {
        val marker = createTestMarker("Grace", MarkerState.STALE)

        composeTestRule.setContent {
            ContactLocationBottomSheet(
                marker = marker,
                userLocation = null,
                onDismiss = {},
                onSendMessage = {},
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            )
        }

        composeTestRule.onNodeWithText("Stale").assertIsDisplayed()
    }

    @Test
    fun `contactLocationBottomSheet expired marker shows last known badge`() {
        val marker = createTestMarker("Henry", MarkerState.EXPIRED_GRACE_PERIOD)

        composeTestRule.setContent {
            ContactLocationBottomSheet(
                marker = marker,
                userLocation = null,
                onDismiss = {},
                onSendMessage = {},
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            )
        }

        composeTestRule.onNodeWithText("Last known").assertIsDisplayed()
    }

    @Test
    fun `contactLocationBottomSheet fresh marker does not show remove button`() {
        val marker = createTestMarker("Iris", MarkerState.FRESH)

        composeTestRule.setContent {
            ContactLocationBottomSheet(
                marker = marker,
                userLocation = null,
                onDismiss = {},
                onSendMessage = {},
                onRemoveMarker = {},
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            )
        }

        composeTestRule.onNodeWithText("Remove from map").assertDoesNotExist()
    }

    @Test
    fun `contactLocationBottomSheet stale marker shows remove button`() {
        val marker = createTestMarker("Jack", MarkerState.STALE)

        composeTestRule.setContent {
            ContactLocationBottomSheet(
                marker = marker,
                userLocation = null,
                onDismiss = {},
                onSendMessage = {},
                onRemoveMarker = {},
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            )
        }

        composeTestRule.onNodeWithText("Remove from map").assertIsDisplayed()
    }

    @Test
    fun `contactLocationBottomSheet expired marker shows remove button`() {
        val marker = createTestMarker("Kate", MarkerState.EXPIRED_GRACE_PERIOD)

        composeTestRule.setContent {
            ContactLocationBottomSheet(
                marker = marker,
                userLocation = null,
                onDismiss = {},
                onSendMessage = {},
                onRemoveMarker = {},
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            )
        }

        composeTestRule.onNodeWithText("Remove from map").assertIsDisplayed()
    }

    @Test
    fun `contactLocationBottomSheet remove button invokes callback`() {
        var removeCalled = false
        val marker = createTestMarker("Leo", MarkerState.STALE)

        composeTestRule.setContent {
            ContactLocationBottomSheet(
                marker = marker,
                userLocation = null,
                onDismiss = {},
                onSendMessage = {},
                onRemoveMarker = { removeCalled = true },
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            )
        }

        composeTestRule.onNodeWithText("Remove from map").performClick()

        assertTrue(removeCalled)
    }

    // ========== Directions button / openDirectionsInMaps Tests ==========

    @Test
    fun `directions button launches google maps when it is installed`() {
        val baseContext = ApplicationProvider.getApplicationContext<Context>()
        val launched = mutableListOf<Intent>()
        val googleMapsIntent =
            Intent(
                Intent.ACTION_VIEW,
                Uri.parse("google.navigation:q=$MARKER_LAT,$MARKER_LNG&mode=w"),
            )
        shadowOf(baseContext.packageManager)
            .addResolveInfoForIntent(googleMapsIntent, mapsAppResolveInfo())

        setSheetWithExternalContext(
            createTestMarker("Mia", MarkerState.FRESH),
            object : ContextWrapper(baseContext) {
                override fun startActivity(intent: Intent) {
                    launched += intent
                }
            },
        )

        composeTestRule.onNodeWithText("Directions").performClick()

        assertEquals("only the chosen launch is issued: $launched", 1, launched.size)
        assertEquals(Intent.ACTION_VIEW, launched[0].action)
        assertEquals(
            "Google Maps navigation must be preferred over the generic geo fallback",
            "google.navigation:q=$MARKER_LAT,$MARKER_LNG&mode=w",
            launched[0].data?.toString(),
        )
    }

    @Test
    fun `directions button falls back to geo uri when google maps is absent`() {
        val baseContext = ApplicationProvider.getApplicationContext<Context>()
        val launched = mutableListOf<Intent>()
        // Nothing registered for any intent: resolveActivity() returns null and the
        // generic geo URI has to carry the request.
        setSheetWithExternalContext(
            createTestMarker("Noa", MarkerState.FRESH),
            object : ContextWrapper(baseContext) {
                override fun startActivity(intent: Intent) {
                    launched += intent
                }
            },
        )

        composeTestRule.onNodeWithText("Directions").performClick()

        assertEquals("only the chosen launch is issued: $launched", 1, launched.size)
        assertEquals(Intent.ACTION_VIEW, launched[0].action)
        assertEquals(
            "without Google Maps the generic geo URI must still be offered",
            "geo:$MARKER_LAT,$MARKER_LNG?q=$MARKER_LAT,$MARKER_LNG",
            launched[0].data?.toString(),
        )
    }

    @Test
    fun `directions button toasts when no activity can handle the launch`() {
        val baseContext = ApplicationProvider.getApplicationContext<Context>()
        var launchAttempts = 0
        setSheetWithExternalContext(
            createTestMarker("Pam", MarkerState.FRESH),
            object : ContextWrapper(baseContext) {
                override fun startActivity(intent: Intent) {
                    launchAttempts += 1
                    throw ActivityNotFoundException("no maps application")
                }
            },
        )

        composeTestRule.onNodeWithText("Directions").performClick()

        assertEquals(1, launchAttempts)
        assertEquals("No maps application found", ShadowToast.getTextOfLatestToast())
    }

    // ========== Helper Functions ==========

    private fun createTestLocation(
        lat: Double,
        lng: Double,
    ): Location =
        Location("test").apply {
            latitude = lat
            longitude = lng
        }

    /**
     * Renders the sheet with [context] published as `LocalContext`, so the Directions
     * button's `openDirectionsInMaps` call runs against the recording/throwing seam -
     * the same seam `AboutCardTest` establishes for external launches.
     */
    private fun setSheetWithExternalContext(
        marker: ContactMarker,
        context: Context,
    ) {
        composeTestRule.setContent {
            CompositionLocalProvider(LocalContext provides context) {
                ContactLocationBottomSheet(
                    marker = marker,
                    userLocation = null,
                    onDismiss = {},
                    onSendMessage = {},
                    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                )
            }
        }
    }

    private fun mapsAppResolveInfo(): ResolveInfo =
        ResolveInfo().apply {
            activityInfo =
                ActivityInfo().apply {
                    packageName = "com.google.android.apps.maps"
                    name = "com.google.android.maps.driveDirections"
                }
        }

    private fun createTestMarker(
        name: String,
        state: MarkerState,
        timestamp: Long = System.currentTimeMillis(),
    ): ContactMarker =
        ContactMarker(
            destinationHash = "hash_$name",
            displayName = UiMessage.Raw(name),
            latitude = MARKER_LAT,
            longitude = MARKER_LNG,
            timestamp = timestamp,
            state = state,
            approximateRadius = 0,
        )
}

/** The single marker coordinate pair every fixture here shares. */
private const val MARKER_LAT = 37.7749
private const val MARKER_LNG = -122.4194
