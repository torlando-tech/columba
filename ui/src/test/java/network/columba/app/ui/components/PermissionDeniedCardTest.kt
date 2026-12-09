package network.columba.app.ui.components

import android.app.Application
import android.provider.Settings
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import network.columba.app.ui.R
import network.columba.app.test.RegisterComponentActivityRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Layer B (interaction contract) of the extraction-equivalence harness for
 * [PermissionDeniedCard] — `plan-harness.md` §3.
 *
 * The card owns one user-triggered action: "Open Settings", which must take the
 * user to this app's system permissions page — the only place a permanently
 * denied permission can still be granted. Its guarded form is
 * `showSettingsButton = false`, where the card explains and must start nothing.
 * `PermissionTextGoldenTest` pins the strings; behaviour is pinned only here.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class PermissionDeniedCardTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    @Test
    fun defaultState_rendersTitleDefaultMessageAndSettingsButton() {
        showCard { PermissionDeniedCard() }

        composeTestRule.onNodeWithText(string(R.string.perm_denied_title)).assertIsDisplayed()
        composeTestRule.onNodeWithText(string(R.string.perm_denied_default_message)).assertIsDisplayed()
        composeTestRule.onNodeWithText(string(R.string.perm_denied_open_settings)).assertIsDisplayed()
    }

    @Test
    fun customMessage_replacesTheDefaultText() {
        showCard { PermissionDeniedCard(message = CUSTOM_MESSAGE) }

        composeTestRule.onNodeWithText(CUSTOM_MESSAGE).assertIsDisplayed()
        composeTestRule.onNodeWithText(string(R.string.perm_denied_default_message)).assertDoesNotExist()
    }

    @Test
    fun withoutSettingsButton_keepsTheExplanationAndHidesTheAction() {
        showCard { PermissionDeniedCard(showSettingsButton = false) }

        composeTestRule.onNodeWithText(string(R.string.perm_denied_title)).assertIsDisplayed()
        composeTestRule.onNodeWithText(string(R.string.perm_denied_default_message)).assertIsDisplayed()
        composeTestRule.onNodeWithText(string(R.string.perm_denied_open_settings)).assertDoesNotExist()
    }

    @Test
    fun openSettings_clickLaunchesThisAppsSystemPermissionsPage() {
        showCard { PermissionDeniedCard() }

        composeTestRule.onNodeWithText(string(R.string.perm_denied_open_settings)).performClick()
        composeRule.waitForIdle()

        val started = shadowOf(application()).nextStartedActivity
        assertNotNull("'Open Settings' must leave the app for system settings", started)
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, started.action)
        assertEquals("package:${application().packageName}", started.dataString)
    }

    @Test
    fun withoutSettingsButton_startsNoActivity() {
        showCard { PermissionDeniedCard(showSettingsButton = false) }

        assertEquals(
            "An explanatory-only card must not start an activity on its own",
            null,
            shadowOf(application()).nextStartedActivity,
        )
    }

    private fun showCard(content: @Composable () -> Unit) {
        composeRule.setContent {
            MaterialTheme {
                content()
            }
        }
        composeRule.waitForIdle()
    }

    private fun application() = ApplicationProvider.getApplicationContext<Application>()

    private fun string(resId: Int): String = application().getString(resId)

    private companion object {
        const val CUSTOM_MESSAGE = "Location access was permanently denied."
    }
}
