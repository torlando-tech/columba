package network.columba.app.ui.components

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.viewmodel.DiscoveredInterfacesSortMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B (interaction contract) of the extraction-equivalence harness for
 * [SortModeSelector] — `plan-harness.md` §3.
 *
 * `SmallChromeTextGoldenTest` only pins these labels as text; the actual
 * `onModeSelected` contract and the `hasUserLocation` disable guard were never
 * exercised. These tests pin both: each segment fires [SortModeSelector]'s
 * callback with the matching [DiscoveredInterfacesSortMode], and the Proximity
 * segment is inert when there is no user location.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SortModeSelectorTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    @Test
    fun clickingQuality_firesOnModeSelectedWithAvailabilityAndQuality() {
        var selected: DiscoveredInterfacesSortMode? = null
        composeTestRule.setContent {
            SortModeSelector(
                currentMode = DiscoveredInterfacesSortMode.PROXIMITY,
                hasUserLocation = true,
                onModeSelected = { selected = it },
            )
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("Quality").performClick()

        assertEquals(DiscoveredInterfacesSortMode.AVAILABILITY_AND_QUALITY, selected)
    }

    @Test
    fun clickingProximity_whenLocationAvailable_firesOnModeSelectedWithProximity() {
        var selected: DiscoveredInterfacesSortMode? = null
        composeTestRule.setContent {
            SortModeSelector(
                currentMode = DiscoveredInterfacesSortMode.AVAILABILITY_AND_QUALITY,
                hasUserLocation = true,
                onModeSelected = { selected = it },
            )
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("Proximity").performClick()

        assertEquals(DiscoveredInterfacesSortMode.PROXIMITY, selected)
    }

    @Test
    fun proximitySegment_whenNoLocation_isDisplayedButClickDoesNotFire() {
        var selected: DiscoveredInterfacesSortMode? = null
        composeTestRule.setContent {
            SortModeSelector(
                currentMode = DiscoveredInterfacesSortMode.AVAILABILITY_AND_QUALITY,
                hasUserLocation = false,
                onModeSelected = { selected = it },
            )
        }
        composeTestRule.waitForIdle()

        // The segment still renders (its absence is a different failure) but is
        // disabled, so a tap must not change the sort mode.
        composeTestRule.onNodeWithText("Proximity").assertIsDisplayed()
        composeTestRule.onNodeWithText("Proximity").performClick()

        assertNull("Proximity must not fire onModeSelected when there is no user location", selected)
    }
}
