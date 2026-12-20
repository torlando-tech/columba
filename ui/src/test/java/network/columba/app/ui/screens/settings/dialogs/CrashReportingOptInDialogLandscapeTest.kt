package network.columba.app.ui.screens.settings.dialogs

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.assertWithinWindow
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C (harness plan §1/§4.6) for [CrashReportingOptInDialog] in a short
 * landscape window: with the device reporting a `w640dp-h320dp` screen (the
 * qualifier pins the *device* shape per plan §2.1 — the compose test host is
 * laid out against it), the consent dialog must keep both decisions (Enable,
 * Not now) inside the window and the privacy description scrollable to its
 * last sentence, even though the dialog is taller than the available height.
 *
 * `@GraphicsMode(NATIVE)` per plan §2.1 for real text measurement.
 */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w640dp-h320dp")
class CrashReportingOptInDialogLandscapeTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    @Test
    fun shortLandscape_privacyBodyAndBothActionsStayReachable() {
        composeTestRule.setContent {
            CrashReportingOptInDialog(
                onEnable = {},
                onDismiss = {},
            )
        }
        composeTestRule.waitForIdle()

        // Reading the consent requires seeing the privacy text: on the short screen
        // it may only be partially on screen, but it must stay anchored inside it.
        composeTestRule.onNodeWithText(BODY).assertIsDisplayed()

        assertWithinWindow(composeTestRule.onNodeWithText(ENABLE_LABEL)).assertIsDisplayed()
        assertWithinWindow(composeTestRule.onNodeWithText(NOT_NOW_LABEL)).assertIsDisplayed()
    }

    private companion object {
        const val BODY =
            "With your permission, Columba sends crash types, code locations, app versions and " +
                "coarse memory diagnostics to Sentry. Message contents, contacts, keys and peer " +
                "identifiers are excluded. Sentry receives your network IP when reports are " +
                "uploaded. Off by default; change this anytime in Settings → Advanced."
        const val ENABLE_LABEL = "Enable"
        const val NOT_NOW_LABEL = "Not now"
    }
}
