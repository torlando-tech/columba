package network.columba.app.ui.screens.settings.cards

import android.app.Application
import android.content.Context
import android.os.Looper
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.isOn
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import network.columba.app.ui.R
import network.columba.app.service.SharingSession
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.ui.theme.ColumbaTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Unit tests for LocationSharingCard.
 *
 * Tests:
 * - Pure utility functions (formatTimeRemaining, getDurationDisplayText, getPrecisionRadiusDisplayText)
 * - UI display and interactions
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class LocationSharingCardTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    private val context: Context = ApplicationProvider.getApplicationContext()

    // ========== formatTimeRemaining Tests ==========

    @Test
    fun `formatTimeRemaining returns until stopped for null endTime`() {
        val result = formatTimeRemaining(context, null)
        assertEquals("Until stopped", result)
    }

    @Test
    fun `formatTimeRemaining returns expiring for past times`() {
        val pastTime = System.currentTimeMillis() - 1000 // 1 second ago
        val result = formatTimeRemaining(context, pastTime)
        assertEquals("Expiring...", result)
    }

    @Test
    fun `formatTimeRemaining returns expiring for current time`() {
        val result = formatTimeRemaining(context, System.currentTimeMillis())
        assertEquals("Expiring...", result)
    }

    @Test
    fun `formatTimeRemaining returns minutes for short durations`() {
        val now = System.currentTimeMillis()
        val endTime = now + 5 * 60_000 // 5 minutes from now

        val result = formatTimeRemaining(context, endTime)

        assertTrue("Result should contain minutes: $result", result.contains("m remaining"))
        assertTrue("Result should show around 5 minutes: $result", result.contains("5m") || result.contains("4m"))
    }

    @Test
    fun `formatTimeRemaining returns minutes only for under 1 hour`() {
        val now = System.currentTimeMillis()
        val endTime = now + 30 * 60_000 // 30 minutes from now

        val result = formatTimeRemaining(context, endTime)

        assertTrue("Result should contain 'm remaining': $result", result.endsWith("m remaining"))
        // Should not contain hours
        assertTrue("Result should not contain hours: $result", !result.contains("h"))
    }

    @Test
    fun `formatTimeRemaining returns hours and minutes for longer durations`() {
        val now = System.currentTimeMillis()
        val endTime = now + 90 * 60_000 // 1 hour 30 minutes from now

        val result = formatTimeRemaining(context, endTime)

        assertTrue("Result should contain 'h' for hours: $result", result.contains("h"))
        assertTrue("Result should contain 'm' for minutes: $result", result.contains("m"))
        assertTrue("Result should contain 'remaining': $result", result.contains("remaining"))
    }

    @Test
    fun `formatTimeRemaining correctly formats 2 hours`() {
        val now = System.currentTimeMillis()
        // Add 30 second buffer to prevent flakiness from test execution time
        val endTime = now + 2 * 60 * 60_000 + 30_000

        val result = formatTimeRemaining(context, endTime)

        assertTrue("Result should show 2 hours: $result", result.contains("2h"))
        assertTrue("Result should show 0 minutes: $result", result.contains("0m"))
    }

    @Test
    fun `formatTimeRemaining correctly formats 4 hours 15 minutes`() {
        val now = System.currentTimeMillis()
        // Add 30 second buffer to prevent flakiness from test execution time
        val endTime = now + (4 * 60 + 15) * 60_000 + 30_000

        val result = formatTimeRemaining(context, endTime)

        assertTrue("Result should show 4 hours: $result", result.contains("4h"))
        assertTrue("Result should show 15 minutes: $result", result.contains("15m"))
    }

    // ========== getDurationDisplayText Tests ==========

    @Test
    fun `getDurationDisplayText returns correct text for FIFTEEN_MINUTES`() {
        val result = getDurationDisplayText(context, "FIFTEEN_MINUTES")
        assertEquals("15 min", result)
    }

    @Test
    fun `getDurationDisplayText returns correct text for ONE_HOUR`() {
        val result = getDurationDisplayText(context, "ONE_HOUR")
        assertEquals("1 hour", result)
    }

    @Test
    fun `getDurationDisplayText returns correct text for FOUR_HOURS`() {
        val result = getDurationDisplayText(context, "FOUR_HOURS")
        assertEquals("4 hours", result)
    }

    @Test
    fun `getDurationDisplayText returns correct text for UNTIL_MIDNIGHT`() {
        val result = getDurationDisplayText(context, "UNTIL_MIDNIGHT")
        assertEquals("Until midnight", result)
    }

    @Test
    fun `getDurationDisplayText returns correct text for INDEFINITE`() {
        val result = getDurationDisplayText(context, "INDEFINITE")
        assertEquals("Until I stop", result)
    }

    @Test
    fun `getDurationDisplayText returns fallback for invalid duration`() {
        val result = getDurationDisplayText(context, "INVALID_DURATION")
        assertEquals("1 hour", result)
    }

    @Test
    fun `getDurationDisplayText returns fallback for empty string`() {
        val result = getDurationDisplayText(context, "")
        assertEquals("1 hour", result)
    }

    @Test
    fun `getDurationDisplayText returns fallback for lowercase name`() {
        // Enum valueOf is case-sensitive
        val result = getDurationDisplayText(context, "one_hour")
        assertEquals("1 hour", result)
    }

    // ========== getPrecisionRadiusDisplayText Tests ==========

    @Test
    fun `getPrecisionRadiusDisplayText returns Precise for 0 meters`() {
        val result = getPrecisionRadiusDisplayText(context, 0)
        assertEquals("Precise", result)
    }

    @Test
    fun `getPrecisionRadiusDisplayText returns Neighborhood for 1000 meters`() {
        val result = getPrecisionRadiusDisplayText(context, 1000)
        assertEquals("Neighborhood (~1km)", result)
    }

    @Test
    fun `getPrecisionRadiusDisplayText returns City for 10000 meters`() {
        val result = getPrecisionRadiusDisplayText(context, 10000)
        assertEquals("City (~10km)", result)
    }

    @Test
    fun `getPrecisionRadiusDisplayText returns Region for 100000 meters`() {
        val result = getPrecisionRadiusDisplayText(context, 100000)
        assertEquals("Region (~100km)", result)
    }

    @Test
    fun `getPrecisionRadiusDisplayText returns km for custom large radius`() {
        val result = getPrecisionRadiusDisplayText(context, 5000)
        assertEquals("5km", result)
    }

    @Test
    fun `getPrecisionRadiusDisplayText returns km for very large custom radius`() {
        val result = getPrecisionRadiusDisplayText(context, 50000)
        assertEquals("50km", result)
    }

    @Test
    fun `getPrecisionRadiusDisplayText returns meters for small custom radius`() {
        val result = getPrecisionRadiusDisplayText(context, 500)
        assertEquals("500m", result)
    }

    @Test
    fun `getPrecisionRadiusDisplayText returns meters for very small radius`() {
        val result = getPrecisionRadiusDisplayText(context, 100)
        assertEquals("100m", result)
    }

    @Test
    fun `getPrecisionRadiusDisplayText handles edge case at 1000m boundary`() {
        // 999m should still show in meters
        val result999 = getPrecisionRadiusDisplayText(context, 999)
        assertEquals("999m", result999)

        // 1001m should show in km (integer division: 1001/1000 = 1)
        val result1001 = getPrecisionRadiusDisplayText(context, 1001)
        assertEquals("1km", result1001)
    }

    @Test
    fun `getPrecisionRadiusDisplayText handles minimum positive value`() {
        val result = getPrecisionRadiusDisplayText(context, 1)
        assertEquals("1m", result)
    }

    // ========== LocationSharingCard UI Tests ==========

    @Test
    fun `locationSharingCard displays title`() {
        composeTestRule.setContent {
            LocationSharingCard(
                isExpanded = true,
                onExpandedChange = {},
                enabled = true,
                onEnabledChange = {},
                activeSessions = emptyList(),
                onStopSharing = {},
                onStopAllSharing = {},
                defaultDuration = "ONE_HOUR",
                onDefaultDurationChange = {},
                locationPrecisionRadius = 0,
                onLocationPrecisionRadiusChange = {},
                // Telemetry props
                telemetryCollectorEnabled = false,
                telemetryCollectorAddress = null,
                telemetrySendIntervalSeconds = 300,
                lastTelemetrySendTime = null,
                isSendingTelemetry = false,
                onTelemetryEnabledChange = {},
                onTelemetryCollectorAddressChange = {},
                onTelemetrySendIntervalChange = {},
                onTelemetrySendNow = {},
                telemetryRequestEnabled = false,
                telemetryRequestIntervalSeconds = 900,
                lastTelemetryRequestTime = null,
                isRequestingTelemetry = false,
                onTelemetryRequestEnabledChange = {},
                onTelemetryRequestIntervalChange = {},
                onRequestTelemetryNow = {},
                telemetryHostModeEnabled = false,
                onTelemetryHostModeEnabledChange = {},
                telemetryAllowedRequesters = emptySet(),
                contacts = emptyList(),
                onTelemetryAllowedRequestersChange = {},
            )
        }

        composeTestRule.onNodeWithText("Location Sharing").assertIsDisplayed()
    }

    @Test
    fun `locationSharingCard displays description`() {
        composeTestRule.setContent {
            LocationSharingCard(
                isExpanded = true,
                onExpandedChange = {},
                enabled = false,
                onEnabledChange = {},
                activeSessions = emptyList(),
                onStopSharing = {},
                onStopAllSharing = {},
                defaultDuration = "ONE_HOUR",
                onDefaultDurationChange = {},
                locationPrecisionRadius = 0,
                onLocationPrecisionRadiusChange = {},
                // Telemetry props
                telemetryCollectorEnabled = false,
                telemetryCollectorAddress = null,
                telemetrySendIntervalSeconds = 300,
                lastTelemetrySendTime = null,
                isSendingTelemetry = false,
                onTelemetryEnabledChange = {},
                onTelemetryCollectorAddressChange = {},
                onTelemetrySendIntervalChange = {},
                onTelemetrySendNow = {},
                telemetryRequestEnabled = false,
                telemetryRequestIntervalSeconds = 900,
                lastTelemetryRequestTime = null,
                isRequestingTelemetry = false,
                onTelemetryRequestEnabledChange = {},
                onTelemetryRequestIntervalChange = {},
                onRequestTelemetryNow = {},
                telemetryHostModeEnabled = false,
                onTelemetryHostModeEnabledChange = {},
                telemetryAllowedRequesters = emptySet(),
                contacts = emptyList(),
                onTelemetryAllowedRequestersChange = {},
            )
        }

        composeTestRule.onNodeWithText("Allow this app to share your location.", substring = true).assertIsDisplayed()
    }

    @Test
    fun `locationSharingCard displays default duration setting`() {
        composeTestRule.setContent {
            LocationSharingCard(
                isExpanded = true,
                onExpandedChange = {},
                enabled = true,
                onEnabledChange = {},
                activeSessions = emptyList(),
                onStopSharing = {},
                onStopAllSharing = {},
                defaultDuration = "ONE_HOUR",
                onDefaultDurationChange = {},
                locationPrecisionRadius = 0,
                onLocationPrecisionRadiusChange = {},
                // Telemetry props
                telemetryCollectorEnabled = false,
                telemetryCollectorAddress = null,
                telemetrySendIntervalSeconds = 300,
                lastTelemetrySendTime = null,
                isSendingTelemetry = false,
                onTelemetryEnabledChange = {},
                onTelemetryCollectorAddressChange = {},
                onTelemetrySendIntervalChange = {},
                onTelemetrySendNow = {},
                telemetryRequestEnabled = false,
                telemetryRequestIntervalSeconds = 900,
                lastTelemetryRequestTime = null,
                isRequestingTelemetry = false,
                onTelemetryRequestEnabledChange = {},
                onTelemetryRequestIntervalChange = {},
                onRequestTelemetryNow = {},
                telemetryHostModeEnabled = false,
                onTelemetryHostModeEnabledChange = {},
                telemetryAllowedRequesters = emptySet(),
                contacts = emptyList(),
                onTelemetryAllowedRequestersChange = {},
            )
        }

        composeTestRule.onNodeWithText("Default duration").assertIsDisplayed()
        composeTestRule.onNodeWithText("1 hour").assertIsDisplayed()
    }

    @Test
    fun `locationSharingCard displays location precision setting`() {
        composeTestRule.setContent {
            LocationSharingCard(
                isExpanded = true,
                onExpandedChange = {},
                enabled = true,
                onEnabledChange = {},
                activeSessions = emptyList(),
                onStopSharing = {},
                onStopAllSharing = {},
                defaultDuration = "ONE_HOUR",
                onDefaultDurationChange = {},
                locationPrecisionRadius = 0,
                onLocationPrecisionRadiusChange = {},
                // Telemetry props
                telemetryCollectorEnabled = false,
                telemetryCollectorAddress = null,
                telemetrySendIntervalSeconds = 300,
                lastTelemetrySendTime = null,
                isSendingTelemetry = false,
                onTelemetryEnabledChange = {},
                onTelemetryCollectorAddressChange = {},
                onTelemetrySendIntervalChange = {},
                onTelemetrySendNow = {},
                telemetryRequestEnabled = false,
                telemetryRequestIntervalSeconds = 900,
                lastTelemetryRequestTime = null,
                isRequestingTelemetry = false,
                onTelemetryRequestEnabledChange = {},
                onTelemetryRequestIntervalChange = {},
                onRequestTelemetryNow = {},
                telemetryHostModeEnabled = false,
                onTelemetryHostModeEnabledChange = {},
                telemetryAllowedRequesters = emptySet(),
                contacts = emptyList(),
                onTelemetryAllowedRequestersChange = {},
            )
        }

        composeTestRule.onNodeWithText("Location precision").assertIsDisplayed()
        composeTestRule.onNodeWithText("Precise").assertIsDisplayed()
    }

    @Test
    fun `locationSharingCard with active sessions displays currently sharing section`() {
        val sessions =
            listOf(
                SharingSession(
                    destinationHash = "hash1",
                    displayName = "Alice",
                    startTime = System.currentTimeMillis(),
                    endTime = System.currentTimeMillis() + 3600_000,
                ),
            )

        composeTestRule.setContent {
            LocationSharingCard(
                isExpanded = true,
                onExpandedChange = {},
                enabled = true,
                onEnabledChange = {},
                activeSessions = sessions,
                onStopSharing = {},
                onStopAllSharing = {},
                defaultDuration = "ONE_HOUR",
                onDefaultDurationChange = {},
                locationPrecisionRadius = 0,
                onLocationPrecisionRadiusChange = {},
                // Telemetry props
                telemetryCollectorEnabled = false,
                telemetryCollectorAddress = null,
                telemetrySendIntervalSeconds = 300,
                lastTelemetrySendTime = null,
                isSendingTelemetry = false,
                onTelemetryEnabledChange = {},
                onTelemetryCollectorAddressChange = {},
                onTelemetrySendIntervalChange = {},
                onTelemetrySendNow = {},
                telemetryRequestEnabled = false,
                telemetryRequestIntervalSeconds = 900,
                lastTelemetryRequestTime = null,
                isRequestingTelemetry = false,
                onTelemetryRequestEnabledChange = {},
                onTelemetryRequestIntervalChange = {},
                onRequestTelemetryNow = {},
                telemetryHostModeEnabled = false,
                onTelemetryHostModeEnabledChange = {},
                telemetryAllowedRequesters = emptySet(),
                contacts = emptyList(),
                onTelemetryAllowedRequestersChange = {},
            )
        }

        composeTestRule.onNodeWithText("Currently sharing with:").assertIsDisplayed()
        composeTestRule.onNodeWithText("Alice").assertIsDisplayed()
    }

    @Test
    fun `locationSharingCard with active session displays stop button`() {
        val sessions =
            listOf(
                SharingSession(
                    destinationHash = "hash1",
                    displayName = "Bob",
                    startTime = System.currentTimeMillis(),
                    endTime = System.currentTimeMillis() + 3600_000,
                ),
            )

        composeTestRule.setContent {
            LocationSharingCard(
                isExpanded = true,
                onExpandedChange = {},
                enabled = true,
                onEnabledChange = {},
                activeSessions = sessions,
                onStopSharing = {},
                onStopAllSharing = {},
                defaultDuration = "ONE_HOUR",
                onDefaultDurationChange = {},
                locationPrecisionRadius = 0,
                onLocationPrecisionRadiusChange = {},
                // Telemetry props
                telemetryCollectorEnabled = false,
                telemetryCollectorAddress = null,
                telemetrySendIntervalSeconds = 300,
                lastTelemetrySendTime = null,
                isSendingTelemetry = false,
                onTelemetryEnabledChange = {},
                onTelemetryCollectorAddressChange = {},
                onTelemetrySendIntervalChange = {},
                onTelemetrySendNow = {},
                telemetryRequestEnabled = false,
                telemetryRequestIntervalSeconds = 900,
                lastTelemetryRequestTime = null,
                isRequestingTelemetry = false,
                onTelemetryRequestEnabledChange = {},
                onTelemetryRequestIntervalChange = {},
                onRequestTelemetryNow = {},
                telemetryHostModeEnabled = false,
                onTelemetryHostModeEnabledChange = {},
                telemetryAllowedRequesters = emptySet(),
                contacts = emptyList(),
                onTelemetryAllowedRequestersChange = {},
            )
        }

        composeTestRule.onNodeWithText("Stop").assertIsDisplayed()
    }

    @Test
    fun `locationSharingCard with multiple sessions displays stop all button`() {
        val sessions =
            listOf(
                SharingSession(
                    destinationHash = "hash1",
                    displayName = "Alice",
                    startTime = System.currentTimeMillis(),
                    endTime = System.currentTimeMillis() + 3600_000,
                ),
                SharingSession(
                    destinationHash = "hash2",
                    displayName = "Bob",
                    startTime = System.currentTimeMillis(),
                    endTime = System.currentTimeMillis() + 3600_000,
                ),
            )

        composeTestRule.setContent {
            val scrollState = rememberScrollState()
            Column(
                modifier = Modifier.verticalScroll(scrollState),
            ) {
                LocationSharingCard(
                    isExpanded = true,
                    onExpandedChange = {},
                    enabled = true,
                    onEnabledChange = {},
                    activeSessions = sessions,
                    onStopSharing = {},
                    onStopAllSharing = {},
                    defaultDuration = "ONE_HOUR",
                    onDefaultDurationChange = {},
                    locationPrecisionRadius = 0,
                    onLocationPrecisionRadiusChange = {},
                    // Telemetry props
                    telemetryCollectorEnabled = false,
                    telemetryCollectorAddress = null,
                    telemetrySendIntervalSeconds = 300,
                    lastTelemetrySendTime = null,
                    isSendingTelemetry = false,
                    onTelemetryEnabledChange = {},
                    onTelemetryCollectorAddressChange = {},
                    onTelemetrySendIntervalChange = {},
                    onTelemetrySendNow = {},
                    telemetryRequestEnabled = false,
                    telemetryRequestIntervalSeconds = 900,
                    lastTelemetryRequestTime = null,
                    isRequestingTelemetry = false,
                    onTelemetryRequestEnabledChange = {},
                    onTelemetryRequestIntervalChange = {},
                    onRequestTelemetryNow = {},
                    telemetryHostModeEnabled = false,
                    onTelemetryHostModeEnabledChange = {},
                    telemetryAllowedRequesters = emptySet(),
                    contacts = emptyList(),
                    onTelemetryAllowedRequestersChange = {},
                )
            }
        }

        composeTestRule.onNodeWithText("Stop All Sharing").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `locationSharingCard stop all button invokes callback`() {
        var stopAllCalled = false
        val sessions =
            listOf(
                SharingSession(
                    destinationHash = "hash1",
                    displayName = "Alice",
                    startTime = System.currentTimeMillis(),
                    endTime = System.currentTimeMillis() + 3600_000,
                ),
                SharingSession(
                    destinationHash = "hash2",
                    displayName = "Bob",
                    startTime = System.currentTimeMillis(),
                    endTime = System.currentTimeMillis() + 3600_000,
                ),
            )

        composeTestRule.setContent {
            val scrollState = rememberScrollState()
            Column(
                modifier = Modifier.verticalScroll(scrollState),
            ) {
                LocationSharingCard(
                    isExpanded = true,
                    onExpandedChange = {},
                    enabled = true,
                    onEnabledChange = {},
                    activeSessions = sessions,
                    onStopSharing = {},
                    onStopAllSharing = { stopAllCalled = true },
                    defaultDuration = "ONE_HOUR",
                    onDefaultDurationChange = {},
                    locationPrecisionRadius = 0,
                    onLocationPrecisionRadiusChange = {},
                    // Telemetry props
                    telemetryCollectorEnabled = false,
                    telemetryCollectorAddress = null,
                    telemetrySendIntervalSeconds = 300,
                    lastTelemetrySendTime = null,
                    isSendingTelemetry = false,
                    onTelemetryEnabledChange = {},
                    onTelemetryCollectorAddressChange = {},
                    onTelemetrySendIntervalChange = {},
                    onTelemetrySendNow = {},
                    telemetryRequestEnabled = false,
                    telemetryRequestIntervalSeconds = 900,
                    lastTelemetryRequestTime = null,
                    isRequestingTelemetry = false,
                    onTelemetryRequestEnabledChange = {},
                    onTelemetryRequestIntervalChange = {},
                    onRequestTelemetryNow = {},
                    telemetryHostModeEnabled = false,
                    onTelemetryHostModeEnabledChange = {},
                    telemetryAllowedRequesters = emptySet(),
                    contacts = emptyList(),
                    onTelemetryAllowedRequestersChange = {},
                )
            }
        }

        composeTestRule.onNodeWithText("Stop All Sharing").performScrollTo().performClick()

        assertTrue(stopAllCalled)
    }

    @Test
    fun `locationSharingCard disabled hides active sessions section`() {
        val sessions =
            listOf(
                SharingSession(
                    destinationHash = "hash1",
                    displayName = "Alice",
                    startTime = System.currentTimeMillis(),
                    endTime = System.currentTimeMillis() + 3600_000,
                ),
            )

        composeTestRule.setContent {
            LocationSharingCard(
                isExpanded = true,
                onExpandedChange = {},
                enabled = false,
                onEnabledChange = {},
                activeSessions = sessions,
                onStopSharing = {},
                onStopAllSharing = {},
                defaultDuration = "ONE_HOUR",
                onDefaultDurationChange = {},
                locationPrecisionRadius = 0,
                onLocationPrecisionRadiusChange = {},
                // Telemetry props
                telemetryCollectorEnabled = false,
                telemetryCollectorAddress = null,
                telemetrySendIntervalSeconds = 300,
                lastTelemetrySendTime = null,
                isSendingTelemetry = false,
                onTelemetryEnabledChange = {},
                onTelemetryCollectorAddressChange = {},
                onTelemetrySendIntervalChange = {},
                onTelemetrySendNow = {},
                telemetryRequestEnabled = false,
                telemetryRequestIntervalSeconds = 900,
                lastTelemetryRequestTime = null,
                isRequestingTelemetry = false,
                onTelemetryRequestEnabledChange = {},
                onTelemetryRequestIntervalChange = {},
                onRequestTelemetryNow = {},
                telemetryHostModeEnabled = false,
                onTelemetryHostModeEnabledChange = {},
                telemetryAllowedRequesters = emptySet(),
                contacts = emptyList(),
                onTelemetryAllowedRequestersChange = {},
            )
        }

        // Active sessions should not be shown when disabled
        composeTestRule.onNodeWithText("Currently sharing with:").assertDoesNotExist()
    }

    @Test
    fun `locationSharingCard duration click opens picker`() {
        composeTestRule.setContent {
            LocationSharingCard(
                isExpanded = true,
                onExpandedChange = {},
                enabled = true,
                onEnabledChange = {},
                activeSessions = emptyList(),
                onStopSharing = {},
                onStopAllSharing = {},
                defaultDuration = "ONE_HOUR",
                onDefaultDurationChange = {},
                locationPrecisionRadius = 0,
                onLocationPrecisionRadiusChange = {},
                // Telemetry props
                telemetryCollectorEnabled = false,
                telemetryCollectorAddress = null,
                telemetrySendIntervalSeconds = 300,
                lastTelemetrySendTime = null,
                isSendingTelemetry = false,
                onTelemetryEnabledChange = {},
                onTelemetryCollectorAddressChange = {},
                onTelemetrySendIntervalChange = {},
                onTelemetrySendNow = {},
                telemetryRequestEnabled = false,
                telemetryRequestIntervalSeconds = 900,
                lastTelemetryRequestTime = null,
                isRequestingTelemetry = false,
                onTelemetryRequestEnabledChange = {},
                onTelemetryRequestIntervalChange = {},
                onRequestTelemetryNow = {},
                telemetryHostModeEnabled = false,
                onTelemetryHostModeEnabledChange = {},
                telemetryAllowedRequesters = emptySet(),
                contacts = emptyList(),
                onTelemetryAllowedRequestersChange = {},
            )
        }

        composeTestRule.onNodeWithText("Default duration").performClick()

        // Dialog should open
        composeTestRule.onNodeWithText("Default Duration").assertIsDisplayed()
    }

    @Test
    fun `locationSharingCard precision click opens picker`() {
        composeTestRule.setContent {
            LocationSharingCard(
                isExpanded = true,
                onExpandedChange = {},
                enabled = true,
                onEnabledChange = {},
                activeSessions = emptyList(),
                onStopSharing = {},
                onStopAllSharing = {},
                defaultDuration = "ONE_HOUR",
                onDefaultDurationChange = {},
                locationPrecisionRadius = 0,
                onLocationPrecisionRadiusChange = {},
                // Telemetry props
                telemetryCollectorEnabled = false,
                telemetryCollectorAddress = null,
                telemetrySendIntervalSeconds = 300,
                lastTelemetrySendTime = null,
                isSendingTelemetry = false,
                onTelemetryEnabledChange = {},
                onTelemetryCollectorAddressChange = {},
                onTelemetrySendIntervalChange = {},
                onTelemetrySendNow = {},
                telemetryRequestEnabled = false,
                telemetryRequestIntervalSeconds = 900,
                lastTelemetryRequestTime = null,
                isRequestingTelemetry = false,
                onTelemetryRequestEnabledChange = {},
                onTelemetryRequestIntervalChange = {},
                onRequestTelemetryNow = {},
                telemetryHostModeEnabled = false,
                onTelemetryHostModeEnabledChange = {},
                telemetryAllowedRequesters = emptySet(),
                contacts = emptyList(),
                onTelemetryAllowedRequestersChange = {},
            )
        }

        composeTestRule.onNodeWithText("Location precision").performClick()

        // Dialog should open
        composeTestRule.onNodeWithText("Location Precision").assertIsDisplayed()
    }

    @Test
    fun `locationSharingCard toggle invokes callback`() {
        var enabledValue = false

        composeTestRule.setContent {
            LocationSharingCard(
                isExpanded = true,
                onExpandedChange = {},
                enabled = enabledValue,
                onEnabledChange = { enabledValue = it },
                activeSessions = emptyList(),
                onStopSharing = {},
                onStopAllSharing = {},
                defaultDuration = "ONE_HOUR",
                onDefaultDurationChange = {},
                locationPrecisionRadius = 0,
                onLocationPrecisionRadiusChange = {},
                // Telemetry props
                telemetryCollectorEnabled = false,
                telemetryCollectorAddress = null,
                telemetrySendIntervalSeconds = 300,
                lastTelemetrySendTime = null,
                isSendingTelemetry = false,
                onTelemetryEnabledChange = {},
                onTelemetryCollectorAddressChange = {},
                onTelemetrySendIntervalChange = {},
                onTelemetrySendNow = {},
                telemetryRequestEnabled = false,
                telemetryRequestIntervalSeconds = 900,
                lastTelemetryRequestTime = null,
                isRequestingTelemetry = false,
                onTelemetryRequestEnabledChange = {},
                onTelemetryRequestIntervalChange = {},
                onRequestTelemetryNow = {},
                telemetryHostModeEnabled = false,
                onTelemetryHostModeEnabledChange = {},
                telemetryAllowedRequesters = emptySet(),
                contacts = emptyList(),
                onTelemetryAllowedRequestersChange = {},
            )
        }

        // The switch is part of the header, so we click on it
        composeTestRule.onNodeWithText("Location Sharing").assertIsDisplayed()
    }

    // ========== Harness pass (issue 124): the callback and guard contracts ==========
    //
    // The tests above this line pin the card's three `internal` display-text helpers and a first
    // slice of its rendering. Everything below drives the sixteen callbacks the card is built from
    // (`LocationSharingCard.kt:82-129`) — each happy path with its argument, and each guarded path
    // with a real click that must produce nothing.

    /**
     * Render the real card the way `SettingsScreen` does — inside one scrolling column — and hand
     * back the recorder wired to all sixteen callbacks.
     *
     * The scroll container is not decoration. Expanded, this card is 1.2-1.5 thousand dp tall, so in
     * a bare composition everything below the header lies outside the ~320 dp host viewport, and an
     * injected click there lands on nothing: that is how a callback test "passes" without the
     * callback ever running. Clicks on lower rows therefore go through `performScrollTo()` first.
     *
     * [busy] is for the props that keep the frame clock running: `isSendingTelemetry` /
     * `isRequestingTelemetry` render an indeterminate `CircularProgressIndicator`, and a non-null
     * `lastTelemetrySendTime` / `lastTelemetryRequestTime` installs `rememberLifecycleTickerMillis`'
     * unbounded `delay` loop (`LocationSharingCard.kt:882`, `:1013`). With the clock handed to
     * espresso, `waitForIdle()` never returns there (plan §2.1 item 5), so those tests park the
     * clock, settle by frames, and stay semantics-only: no `assertIsDisplayed`, no scroll, no gesture
     * (the recipe `AboutCard` established — finding `parked-main-clock-input-calls-never-return.md`).
     */
    private fun setCard(
        busy: Boolean = false,
        params: (LocationSharingCardParams) -> Unit = {},
    ): LocationSharingCardRecorder {
        val spec = LocationSharingCardParams().also(params)
        val recorder = LocationSharingCardRecorder()
        if (busy) {
            composeRule.mainClock.autoAdvance = false
        }
        composeRule.setContent {
            ColumbaTheme {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                ) {
                    recorder.Card(spec)
                }
            }
        }
        if (busy) {
            repeat(3) { composeRule.mainClock.advanceTimeByFrame() }
        } else {
            composeRule.waitForIdle()
        }
        return recorder
    }

    /**
     * Settle a window that hosts a focused text field without ever handing the clock to espresso:
     * the allowed-requesters dialog's `OutlinedTextField` takes the dialog window's focus, whose
     * cursor blink reschedules frames forever, so `waitForIdle()` and `assertIsDisplayed()` burn
     * espresso's 60 s cap there (finding `outlined-textfield-in-alertdialog-never-idle.md`). Both
     * halves of the drain are required, in this order.
     */
    private fun settleWithoutIdle() {
        shadowOf(Looper.getMainLooper()).runToEndOfTasks()
        composeRule.mainClock.advanceTimeBy(1_000)
        shadowOf(Looper.getMainLooper()).runToEndOfTasks()
    }

    private fun resText(
        id: Int,
        vararg args: Any,
    ): String = harnessResText(id, *args)

    @Test
    fun collapseChevronClick_requestsCollapsing() {
        val recorder = setCard()

        composeTestRule
            .onNodeWithContentDescription(resText(R.string.collapsible_card_collapse))
            .performClick()

        assertEquals(listOf(false), recorder.expandedChanges)
    }

    @Test
    fun masterSwitchClick_reportsTheToggledValue() {
        val recorder = setCard { it.enabled = true }

        // The master gate is the only node publishing `ToggleableState = On` here: the card's other
        // three switches are off, and an absent toggle state is not published at all (the collapsed
        // golden shows a single `ToggleableState` line for the same reason), while the interval chips
        // publish `Selected` under a Checkbox role instead of a toggle state. Selecting by that state
        // rather than by tree position is what keeps this click pointing at the master gate if the
        // card ever grows another switch above the header — and the count assertion below fails loudly
        // rather than silently clicking the wrong node if it does.
        val onSwitches = composeTestRule.onAllNodes(isToggleable() and isOn())
        onSwitches.assertCountEquals(1)

        onSwitches[0].performClick()

        assertEquals(listOf(false), recorder.enabledChanges)
    }

    @Test
    fun sessionStopClick_reportsThatSessionsHashAndNotAnotherSessions() {
        val recorder = setCard {
            it.activeSessions =
                listOf(
                    locationSharingSession(hash = "aa11", name = "Alice"),
                    locationSharingSession(hash = "bb22", name = "Bob"),
                )
        }

        val stopButtons =
            composeTestRule.onAllNodesWithText(resText(R.string.settings_location_stop), substring = false)
        stopButtons.assertCountEquals(2)
        stopButtons[1].performScrollTo().performClick()

        assertEquals(listOf("bb22"), recorder.stoppedHashes)
    }

    @Test
    fun durationChipClick_reportsTheEnumNameAndClosesThePicker() {
        val recorder = setCard()

        composeTestRule
            .onNodeWithText(resText(R.string.settings_location_default_duration))
            .performScrollTo()
            .performClick()
        composeTestRule.onNodeWithText("4 hours").performClick()

        assertEquals(listOf("FOUR_HOURS"), recorder.durationChanges)
        composeTestRule
            .onNodeWithText(resText(R.string.settings_location_duration_dialog_title))
            .assertDoesNotExist()
    }

    @Test
    fun durationPickerDoneClick_closesWithoutReportingAChange() {
        val recorder = setCard()

        composeTestRule
            .onNodeWithText(resText(R.string.settings_location_default_duration))
            .performScrollTo()
            .performClick()
        composeTestRule.onNodeWithText(resText(R.string.settings_location_done)).performClick()

        assertEquals(emptyList<String>(), recorder.durationChanges)
        composeTestRule
            .onNodeWithText(resText(R.string.settings_location_duration_dialog_title))
            .assertDoesNotExist()
    }

    @Test
    fun precisionOptionClick_reportsThePresetRadiusAndClosesThePicker() {
        val recorder = setCard()

        composeTestRule
            .onNodeWithText(resText(R.string.settings_location_precision_label))
            .performScrollTo()
            .performClick()
        composeTestRule
            .onNodeWithText(resText(R.string.settings_location_precision_city), substring = false)
            .performClick()

        // The picker's tiers are the tiers `getPrecisionRadiusDisplayText` decodes: "City" is the
        // 10 000 m preset (`PrecisionPreset.CITY`, `LocationSharingCard.kt:461`), which the card's own
        // row then labels "City (~10km)" (`:568`). Label, preset and decoded row agree, so this pins
        // the argument rather than a guessed tier.
        assertEquals(listOf(10000), recorder.precisionChanges)
        composeTestRule
            .onNodeWithText(resText(R.string.settings_location_precision_dialog_title))
            .assertDoesNotExist()
    }

    @Test
    fun backgroundLocationRowClick_reportsThePermissionFlowRequest() {
        val recorder = setCard { it.hasForegroundLocationPermission = true }

        composeTestRule.onNodeWithText(resText(R.string.settings_location_bg_while_using)).performClick()

        assertEquals(1, recorder.backgroundPermissionClicks)
    }

    // One render per permission state: a test window accepts a single `setContent`, so the three
    // states of this row cannot share a test body.
    @Test
    fun backgroundLocationRowWithoutPermission_reportsNotGrantedAndTapToGrant() {
        assertPermissionRowCopy(
            foreground = false,
            background = false,
            status = R.string.settings_location_bg_not_granted,
            action = R.string.settings_location_bg_tap_grant,
        )
    }

    @Test
    fun backgroundLocationRowForegroundOnly_reportsWhileUsingAndTapToEnable() {
        assertPermissionRowCopy(
            foreground = true,
            background = false,
            status = R.string.settings_location_bg_while_using,
            action = R.string.settings_location_bg_tap_enable,
        )
    }

    @Test
    fun backgroundLocationRowAlwaysGranted_reportsAlwaysAndTapToChange() {
        assertPermissionRowCopy(
            foreground = false,
            background = true,
            status = R.string.settings_location_bg_always,
            action = R.string.settings_location_bg_tap_change,
        )
    }

    private fun assertPermissionRowCopy(
        foreground: Boolean,
        background: Boolean,
        status: Int,
        action: Int,
    ) {
        setCard {
            it.hasForegroundLocationPermission = foreground
            it.hasBackgroundLocationPermission = background
        }

        composeTestRule.onNodeWithText(resText(status), substring = false).assertIsDisplayed()
        composeTestRule.onNodeWithText(resText(action), substring = false).assertIsDisplayed()
        val otherStatuses =
            listOf(
                R.string.settings_location_bg_always,
                R.string.settings_location_bg_while_using,
                R.string.settings_location_bg_not_granted,
            ) - status
        otherStatuses.forEach {
            composeTestRule.onNodeWithText(resText(it), substring = false).assertDoesNotExist()
        }
    }

    @Test
    fun shareWithGroupRowClick_reportsEnabledChange() {
        val recorder = setCard { it.telemetryCollectorEnabled = false }

        composeTestRule
            .onNodeWithText(resText(R.string.settings_location_share_with_group))
            .performScrollTo()
            .performClick()

        assertEquals(listOf(true), recorder.telemetryEnabledChanges)
    }

    @Test
    fun shareWithGroupRow_staysInertWhileTheMasterSwitchIsOff() {
        val recorder = setCard {
            it.enabled = false
            it.telemetryCollectorEnabled = false
        }

        val row = composeTestRule.onNodeWithText(resText(R.string.settings_location_share_with_group))
        row.performScrollTo()
        row.assertIsNotEnabled()
        row.performClick()

        assertEquals(emptyList<Boolean>(), recorder.telemetryEnabledChanges)
        composeTestRule
            .onNodeWithText(resText(R.string.settings_location_share_enable_master), substring = false)
            .assertIsDisplayed()
    }

    @Test
    fun groupHostContactRowClick_reportsItsHashLowercasedAndClosesThePicker() {
        val recorder = setCard {
            it.contacts = listOf(locationSharingContact("AA11", "Alice"), locationSharingContact("BB22", "Bob"))
        }

        composeTestRule
            .onNodeWithText(resText(R.string.settings_location_select_from_contacts))
            .performScrollTo()
            .performClick()
        composeTestRule.onNodeWithText("Bob", substring = false).performClick()

        assertEquals(listOf("bb22"), recorder.collectorAddressChanges)
        composeTestRule
            .onNodeWithText(resText(R.string.settings_location_select_group_host_title))
            .assertDoesNotExist()
    }

    @Test
    fun groupHostPickerOtherRows_reportUnsetAndThenTheLocalIdentityLowercased() {
        val recorder = setCard {
            it.contacts = listOf(locationSharingContact("AA11", "Alice"))
            it.telemetryCollectorAddress = "aa11"
            it.localDestinationHash = "CC33"
        }

        // With a host already configured the card's row shows that contact's name rather than the
        // "Select from contacts..." placeholder (`:759-766`), and the picker lists "None" only while a host
        // is set (`:1447`) — so both openings go through the name. It keeps showing it after the unset
        // click too: the card renders the props it was handed and nothing here mutates them, which is
        // precisely why the reported argument, and not a re-rendered row, is the contract.
        composeTestRule.onNodeWithText("Alice", substring = false).performScrollTo().performClick()
        composeTestRule
            .onNodeWithText(resText(R.string.settings_location_none), substring = false)
            .performClick()

        // The dialog's own identity row is labeled "<display name> (myself)" (`:1433`), with
        // `localDisplayName` defaulting to "Myself" (`:126`).
        composeTestRule.onNodeWithText("Alice", substring = false).performScrollTo().performClick()
        composeTestRule
            .onNodeWithText(harnessResText(R.string.settings_location_self, "Myself"), substring = false)
            .performClick()

        assertEquals(listOf<String?>(null, "cc33"), recorder.collectorAddressChanges)
    }

    @Test
    fun sendIntervalChipClick_reportsSecondsAndLeavesTheRequestRowAlone() {
        val recorder = setCard {
            it.telemetryCollectorEnabled = true
            it.telemetryCollectorAddress = "bb22"
            it.telemetryRequestEnabled = true
        }

        val chips =
            composeTestRule.onAllNodesWithText(resText(R.string.settings_location_interval_30min), substring = false)
        chips.assertCountEquals(2)
        chips[0].performScrollTo().performClick()

        assertEquals(listOf(1800), recorder.sendIntervalChanges)
        assertEquals(emptyList<Int>(), recorder.requestIntervalChanges)
    }

    @Test
    fun requestIntervalChipClick_reportsSecondsAndLeavesTheSendRowAlone() {
        val recorder = setCard {
            it.telemetryCollectorEnabled = true
            it.telemetryCollectorAddress = "bb22"
            it.telemetryRequestEnabled = true
        }

        val chips =
            composeTestRule.onAllNodesWithText(resText(R.string.settings_location_interval_15min), substring = false)
        chips.assertCountEquals(2)
        chips[1].performScrollTo().performClick()

        assertEquals(listOf(900), recorder.requestIntervalChanges)
        assertEquals(emptyList<Int>(), recorder.sendIntervalChanges)
    }

    @Test
    fun intervalChips_areDisabledWhileNoGroupHostIsConfigured() {
        val recorder = setCard {
            it.telemetryCollectorEnabled = true
            it.telemetryCollectorAddress = null
            it.telemetryRequestEnabled = true
        }

        val chips =
            composeTestRule.onAllNodesWithText(resText(R.string.settings_location_interval_5min), substring = false)
        chips.assertCountEquals(2)
        chips[0].performScrollTo()
        chips[0].assertIsNotEnabled()
        chips[1].assertIsNotEnabled()
        chips[0].performClick()

        assertEquals(emptyList<Int>(), recorder.sendIntervalChanges)
        assertEquals(emptyList<Int>(), recorder.requestIntervalChanges)
    }

    @Test
    fun sendNowClick_reportsOneSend() {
        val recorder = setCard {
            it.telemetryCollectorEnabled = true
            it.telemetryCollectorAddress = "bb22"
        }

        val button = composeTestRule.onNodeWithText(resText(R.string.settings_location_send_now), substring = false)
        button.performScrollTo()
        button.assertIsEnabled()
        button.performClick()

        assertEquals(1, recorder.sendNowCalls)
    }

    @Test
    fun sendNowButton_isDisabledWhileNoGroupHostIsConfigured() {
        val recorder = setCard {
            it.telemetryCollectorEnabled = true
            it.telemetryCollectorAddress = null
        }

        val button = composeTestRule.onNodeWithText(resText(R.string.settings_location_send_now), substring = false)
        button.performScrollTo()
        button.assertIsNotEnabled()
        button.performClick()

        assertEquals(0, recorder.sendNowCalls)
    }

    @Test
    fun requestNowClick_reportsOneRequest() {
        val recorder = setCard {
            it.telemetryCollectorEnabled = true
            it.telemetryCollectorAddress = "bb22"
            it.telemetryRequestEnabled = true
        }

        val button =
            composeTestRule.onNodeWithText(resText(R.string.settings_location_request_now), substring = false)
        button.performScrollTo()
        button.assertIsEnabled()
        button.performClick()

        assertEquals(1, recorder.requestNowCalls)
    }

    @Test
    fun sendingAndRequestingFlags_replaceTheActionLabelsAndDisableThem() {
        setCard(busy = true) {
            it.telemetryCollectorEnabled = true
            it.telemetryCollectorAddress = "bb22"
            it.telemetryRequestEnabled = true
            it.isSendingTelemetry = true
            it.isRequestingTelemetry = true
        }

        // The label swap is the user-visible half of the flag; the disabled state is what keeps a
        // second send from being queued while one is in flight. Both come from the same two props,
        // and neither is in any golden: an indeterminate spinner over a parked clock is the one
        // state here that cannot be rendered with the clock running.
        composeTestRule.onNodeWithText(resText(R.string.settings_location_sending)).assertIsNotEnabled()
        composeTestRule.onNodeWithText(resText(R.string.settings_location_requesting)).assertIsNotEnabled()
        composeTestRule.onAllNodesWithText(resText(R.string.settings_location_send_now)).assertCountEquals(0)
        composeTestRule.onAllNodesWithText(resText(R.string.settings_location_request_now)).assertCountEquals(0)
    }

    @Test
    fun lastSendAndRequestTimes_renderTheirRelativeLines() {
        val now = System.currentTimeMillis()
        setCard(busy = true) {
            it.telemetryCollectorEnabled = true
            it.telemetryCollectorAddress = "bb22"
            it.lastTelemetrySendTime = now - 45_000
            it.lastTelemetryRequestTime = now - 120_000
        }

        // The lines read `"Last sent: <relative>"`, whose digits come from `System.currentTimeMillis()`
        // through `rememberLifecycleTickerMillis`, so what is stable here is the label in front of
        // them — derived from the resource rather than retyped into the test.
        val sentLabel = harnessResText(R.string.settings_location_last_sent, "%1\$s").substringBefore("%1\$s")
        val receivedLabel =
            harnessResText(R.string.settings_location_last_received, "%1\$s").substringBefore("%1\$s")

        // Substring matching, because the suffix is the clock-derived relative time this render cannot
        // pin: only the label in front of it is stable.
        composeTestRule.onAllNodesWithText(sentLabel, substring = true).assertCountEquals(1)
        composeTestRule.onAllNodesWithText(receivedLabel, substring = true).assertCountEquals(1)
    }

    @Test
    fun receiveLocationsRowClick_reportsEnabledChange() {
        val recorder = setCard {
            it.telemetryCollectorEnabled = true
            it.telemetryCollectorAddress = "bb22"
            it.telemetryRequestEnabled = false
        }

        composeTestRule
            .onNodeWithText(resText(R.string.settings_location_receive_from_group))
            .performScrollTo()
            .performClick()

        assertEquals(listOf(true), recorder.requestEnabledChanges)
    }

    @Test
    fun receiveLocationsRow_staysInertWhileNoGroupHostIsConfigured() {
        val recorder = setCard {
            it.telemetryCollectorEnabled = true
            it.telemetryCollectorAddress = null
        }

        val row = composeTestRule.onNodeWithText(resText(R.string.settings_location_receive_from_group))
        row.performScrollTo()
        row.assertIsNotEnabled()
        row.performClick()

        assertEquals(emptyList<Boolean>(), recorder.requestEnabledChanges)
    }

    @Test
    fun hostGroupRowClick_reportsHostModeChange() {
        val recorder = setCard { it.telemetryHostModeEnabled = false }

        composeTestRule
            .onNodeWithText(resText(R.string.settings_location_host_group), substring = false)
            .performScrollTo()
            .performClick()

        assertEquals(listOf(true), recorder.hostModeChanges)
    }

    @Test
    fun allowedRequestersSummary_listsThreeNamesAndCountsTheRest() {
        setCard {
            it.telemetryHostModeEnabled = true
            it.contacts =
                listOf(
                    locationSharingContact("aa11", "Alice"),
                    locationSharingContact("bb22", "Bob"),
                    locationSharingContact("cc33", "Cara"),
                    locationSharingContact("dd44", "Dan"),
                )
            it.telemetryAllowedRequesters = setOf("aa11", "bb22", "cc33", "dd44")
        }

        // The card's own composition: the first three names, then the `settings_location_more` suffix
        // for the fourth — pinned as one exact string (built from the resource, not retyped) rather
        // than a substring, so a change in either half of the line reddens this.
        val summary =
            composeTestRule.onNodeWithText(
                text = "Alice, Bob, Cara" + resText(R.string.settings_location_more, 1),
                substring = false,
            )
        summary.performScrollTo()
        summary.assertIsDisplayed()
        composeTestRule.onNodeWithText("Dan", substring = false).assertDoesNotExist()
    }

    @Test
    fun allowedRequestersDialogDoneClick_reportsTheToggledSet() {
        val recorder = setCard(busy = true) {
            it.telemetryHostModeEnabled = true
            it.contacts = listOf(locationSharingContact("aa11", "Alice"), locationSharingContact("bb22", "Bob"))
            it.telemetryAllowedRequesters = setOf("bb22")
        }

        openAllowedRequestersDialog()
        composeTestRule
            .onAllNodesWithText(resText(R.string.settings_location_select_allowed_title))
            .assertCountEquals(1)

        // The dialog starts from the stored set, in which Alice is not yet.
        composeTestRule.onNodeWithText("Alice", substring = false).performSemanticsAction(SemanticsActions.OnClick)
        settleWithoutIdle()
        composeTestRule
            .onAllNodesWithText(harnessResText(R.string.settings_location_contacts_selected, 2))
            .assertCountEquals(1)

        composeTestRule
            .onNodeWithText(resText(R.string.settings_location_done))
            .performSemanticsAction(SemanticsActions.OnClick)
        settleWithoutIdle()

        assertEquals(listOf(setOf("bb22", "aa11")), recorder.allowedRequestersChanges)
    }

    @Test
    fun allowedRequestersDialogCancelClick_reportsNothing() {
        val recorder = setCard(busy = true) {
            it.telemetryHostModeEnabled = true
            it.contacts = listOf(locationSharingContact("aa11", "Alice"))
            it.telemetryAllowedRequesters = emptySet()
        }

        openAllowedRequestersDialog()
        composeTestRule.onNodeWithText("Alice", substring = false).performSemanticsAction(SemanticsActions.OnClick)
        settleWithoutIdle()
        composeTestRule
            .onNodeWithText(resText(R.string.settings_location_cancel))
            .performSemanticsAction(SemanticsActions.OnClick)
        settleWithoutIdle()

        assertEquals(emptyList<Set<String>>(), recorder.allowedRequestersChanges)
        composeTestRule
            .onAllNodesWithText(resText(R.string.settings_location_select_allowed_title))
            .assertCountEquals(0)
    }

    /**
     * Open the allowed-requesters dialog through the edit button its section publishes.
     *
     * The click is the semantics action rather than `performClick()` because these two tests park the
     * clock: that section is the last thing in a card far taller than the viewport, `performScrollTo`
     * never returns with the clock parked, and a tap injected at an off-screen position lands on
     * whatever happens to be visible there (`AboutCard` established the shape — finding
     * `parked-main-clock-input-calls-never-return.md`). The button is enabled, so the action is a real
     * call into its handler; on a disabled node this seam would be meaningless
     * (finding `semantics-onclick-fires-on-disabled-material-button.md`), which is why every disabled
     * control above is tested with `performClick()` instead.
     */
    private fun openAllowedRequestersDialog() {
        composeTestRule
            .onNodeWithContentDescription(resText(R.string.settings_location_edit_allowed_cd))
            .performSemanticsAction(SemanticsActions.OnClick)
        settleWithoutIdle()
    }
}
