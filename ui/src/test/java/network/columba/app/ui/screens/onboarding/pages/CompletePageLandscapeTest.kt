package network.columba.app.ui.screens.onboarding.pages

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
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
 * Layer C, short-landscape variant for [CompletePage] (issue 052): in a
 * 640x320 window the page scrolls; after one scroll the primary
 * "Start Messaging" button (last content row) must sit inside the harness
 * window, and the QR button must still be reachable by scrolling back. The
 * short-screen *device* shape is pinned with the class-level qualifier per
 * `ComposeUiHarness.withWindowHeightDp`'s Robolectric caveat.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w640dp-h320dp")
class CompletePageLandscapeTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun shortLandscape_keepsPrimaryActionReachable() {
        composeRule.setContent {
            MaterialTheme {
                withWindowHeightDp(320) {
                    CompletePage(
                        displayName = "Test User",
                        selectedInterfaces = setOf(OnboardingInterfaceType.AUTO),
                        notificationsEnabled = true,
                        batteryOptimizationExempt = false,
                        isSaving = false,
                        onStartMessaging = {},
                        qrCodeData = "lxst://test-identity-hash",
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val primary = composeRule.onNodeWithText("Start Messaging")
        primary.performScrollTo()
        primary.assertIsDisplayed()
        assertWithinWindow(primary)

        val qrButton = composeRule.onNodeWithText("Show QR Code")
        qrButton.performScrollTo()
        assertWithinWindow(qrButton)
    }
}
