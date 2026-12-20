package network.columba.app.ui.screens.settings.dialogs

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import network.columba.app.test.RegisterComponentActivityRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

/**
 * Layer B (harness plan §1) for [CrashReportingOptInDialog]: the interaction
 * contract — "Enable" fires [CrashReportingOptInDialog.onEnable] and nothing
 * else (consent granted), "Not now" fires [CrashReportingOptInDialog.onDismiss]
 * and nothing else (consent declined, never enabled as a side effect), and the
 * dialog's own dismiss request (system back) also fires `onDismiss` only —
 * both choices mark the prompt seen, so neither path may silently flip the
 * other callback.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class CrashReportingOptInDialogTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    @Test
    fun rendersConsentTitlePrivacyBodyAndBothActions() {
        renderDialog(onEnable = {}, onDismiss = {})

        composeTestRule.onNodeWithText(TITLE).assertIsDisplayed()
        composeTestRule.onNodeWithText(BODY).assertIsDisplayed()
        composeTestRule.onNodeWithText(ENABLE_LABEL).assertIsDisplayed()
        composeTestRule.onNodeWithText(NOT_NOW_LABEL).assertIsDisplayed()
    }

    @Test
    fun enableButtonClick_firesOnEnableOnly() {
        val events = mutableListOf<String>()
        renderDialog(
            onEnable = { events += "enable" },
            onDismiss = { events += "dismiss" },
        )

        composeTestRule.onNodeWithText(ENABLE_LABEL).performClick()

        assertEquals(
            "Enable must grant consent (onEnable) and must not also fire onDismiss",
            listOf("enable"),
            events,
        )
    }

    @Test
    fun notNowButtonClick_firesOnDismissOnly() {
        val events = mutableListOf<String>()
        renderDialog(
            onEnable = { events += "enable" },
            onDismiss = { events += "dismiss" },
        )

        composeTestRule.onNodeWithText(NOT_NOW_LABEL).performClick()

        assertEquals(
            "Not now must decline consent (onDismiss) and must never fire onEnable",
            listOf("dismiss"),
            events,
        )
    }

    @Test
    fun dialogBackPress_firesOnDismissOnly() {
        val events = mutableListOf<String>()
        renderDialog(
            onEnable = { events += "enable" },
            onDismiss = { events += "dismiss" },
        )

        // The dialog's own dismiss request (system back / outside tap) is a
        // second path to onDismiss, distinct from the Not now button; it must
        // decline consent, never grant it.
        val dialog = ShadowDialog.getLatestDialog()
        assertTrue("Expected an alert dialog window to dismiss", dialog != null)
        dialog!!.onBackPressed()
        composeTestRule.waitForIdle()

        assertEquals(
            "Back-pressing the consent dialog must fire onDismiss only",
            listOf("dismiss"),
            events,
        )
    }

    private fun renderDialog(
        onEnable: () -> Unit,
        onDismiss: () -> Unit,
    ) {
        composeTestRule.setContent {
            CrashReportingOptInDialog(
                onEnable = onEnable,
                onDismiss = onDismiss,
            )
        }
        composeTestRule.waitForIdle()
    }

    private companion object {
        const val TITLE = "Help improve Columba?"
        const val BODY =
            "With your permission, Columba sends crash types, code locations, app versions and " +
                "coarse memory diagnostics to Sentry. Message contents, contacts, keys and peer " +
                "identifiers are excluded. Sentry receives your network IP when reports are " +
                "uploaded. Off by default; change this anytime in Settings → Advanced."
        const val ENABLE_LABEL = "Enable"
        const val NOT_NOW_LABEL = "Not now"
    }
}
