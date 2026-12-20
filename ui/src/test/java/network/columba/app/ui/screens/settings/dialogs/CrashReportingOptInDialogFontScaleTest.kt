package network.columba.app.ui.screens.settings.dialogs

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.WithFontScale
import network.columba.app.test.assertWithinWindow
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C (harness plan §1/§4.6) for [CrashReportingOptInDialog]: at the
 * accessibility font-scale condition (`WithFontScale(2f)` — an effective ~1.7x
 * through Android's non-linear font-scale table) the consent dialog must stay
 * operable: both decisions — Enable and Not now — remain inside the user's
 * window, and the privacy description's final sentence can be scrolled to.
 * Consent text a user has to read (and act on) that becomes unreachable at
 * large type is exactly what this class turns into a build failure.
 *
 * `@GraphicsMode(NATIVE)` per plan §2.1: text measurement (and therefore what
 * overflows) is unobservable under Robolectric's legacy text stubs.
 */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class CrashReportingOptInDialogFontScaleTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    @Test
    fun fontScale2_privacyBodyAndBothActionsStayReachable() {
        composeTestRule.setContent {
            WithFontScale(2f) {
                CrashReportingOptInDialog(
                    onEnable = {},
                    onDismiss = {},
                )
            }
        }
        composeTestRule.waitForIdle()

        // Reading the consent requires seeing the privacy text: at 2x it may only
        // be partially on screen, but it must stay anchored inside the window.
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
