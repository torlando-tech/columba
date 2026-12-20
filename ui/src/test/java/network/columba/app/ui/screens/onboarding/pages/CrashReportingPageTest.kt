package network.columba.app.ui.screens.onboarding.pages

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import network.columba.app.test.RegisterComponentActivityRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B for the crash-reporting onboarding page
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1): the page owns no state — the
 * consent value is passed in and every user decision leaves through a callback, which
 * is where persistence happens upstream. So the contract is exactly which callback
 * fires with which value, and that rendering alone fires nothing.
 *
 * The switch is reached through its semantics (no test tags in production), and the
 * state tests pin both directions, since "toggle reports the *requested* value" is
 * trivially satisfiable in one direction only.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class CrashReportingPageTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private val toggled = mutableListOf<Boolean>()
    private var backCalls = 0
    private var continueCalls = 0

    @Test
    fun `toggling an off page requests opt-in`() {
        renderPage(crashReportingEnabled = false)

        clickSwitch()

        assertEquals(listOf(true), toggled)
        assertEquals(0, backCalls)
        assertEquals(0, continueCalls)
    }

    @Test
    fun `toggling an on page requests opt-out`() {
        renderPage(crashReportingEnabled = true)

        clickSwitch()

        assertEquals(listOf(false), toggled)
        assertEquals(0, backCalls)
        assertEquals(0, continueCalls)
    }

    @Test
    fun `an off page shows the switch off`() {
        renderPage(crashReportingEnabled = false)

        composeRule.onAllNodes(isToggleable()).onFirst().assertIsOff()
    }

    @Test
    fun `an on page shows the switch on`() {
        renderPage(crashReportingEnabled = true)

        composeRule.onAllNodes(isToggleable()).onFirst().assertIsOn()
    }

    @Test
    fun `back reports the navigation and decides nothing`() {
        renderPage(crashReportingEnabled = false)

        composeRule.onNodeWithText(BACK).performClick()

        assertEquals(1, backCalls)
        assertEquals(0, continueCalls)
        assertEquals(emptyList<Boolean>(), toggled)
    }

    @Test
    fun `continue reports the navigation and decides nothing`() {
        renderPage(crashReportingEnabled = false)

        composeRule.onNodeWithText(CONTINUE).performClick()

        assertEquals(1, continueCalls)
        assertEquals(0, backCalls)
        assertEquals(emptyList<Boolean>(), toggled)
    }

    @Test
    fun `rendering the page decides nothing by itself`() {
        renderPage(crashReportingEnabled = true)

        assertEquals(emptyList<Boolean>(), toggled)
        assertEquals(0, backCalls)
        assertEquals(0, continueCalls)
    }

    private fun renderPage(crashReportingEnabled: Boolean) {
        composeRule.setContent {
            MaterialTheme {
                CrashReportingPage(
                    crashReportingEnabled = crashReportingEnabled,
                    onCrashReportingToggle = { toggled += it },
                    onBack = { backCalls++ },
                    onContinue = { continueCalls++ },
                )
            }
        }
        composeRule.waitForIdle()
    }

    private fun clickSwitch() {
        composeRule.onAllNodes(isToggleable()).onFirst().performClick()
        composeRule.waitForIdle()
    }

    private companion object {
        const val BACK = "Back"

        const val CONTINUE = "Continue"
    }
}
