package network.columba.app.ui.screens.onboarding.pages

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.assertWithinWindow
import network.columba.app.test.withWindowHeightDp
import network.columba.app.ui.screens.onboarding.OnboardingInterfaceType
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer C, short-landscape variant for [ConnectivityPage] (issue 053): in a
 * 640x320 window the page scrolls; after one scroll the Continue button (last
 * content row) must sit inside the harness window, and the denied-status line
 * mid-page must be reachable by scrolling back. The short-screen *device*
 * shape is pinned with the class-level qualifier per
 * `ComposeUiHarness.withWindowHeightDp`'s Robolectric caveat.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w640dp-h320dp")
class ConnectivityPageLandscapeTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun shortLandscape_keepsNavigationReachable() {
        composeRule.setContent {
            MaterialTheme {
                withWindowHeightDp(320) {
                    ConnectivityPage(
                        selectedInterfaces = setOf(OnboardingInterfaceType.AUTO),
                        onInterfaceToggle = {},
                        blePermissionsGranted = false,
                        blePermissionsDenied = true,
                        onBack = {},
                        onContinue = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val continueButton = composeRule.onNodeWithText("Continue")
        continueButton.performScrollTo()
        assertWithinWindow(continueButton)

        val status = composeRule.onNodeWithText("Permissions denied")
        status.performScrollTo()
        assertWithinWindow(status)
    }
}
