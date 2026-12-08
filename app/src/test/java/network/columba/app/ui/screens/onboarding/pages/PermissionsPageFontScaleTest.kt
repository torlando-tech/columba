package network.columba.app.ui.screens.onboarding.pages

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import network.columba.app.data.model.NotificationPrivacyLevel
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.WithFontScale
import network.columba.app.test.assertWithinWindow
import network.columba.app.test.withWindowHeightDp
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C, font-scale variant for [PermissionsPage] (issue 056): at 2x font in
 * a phone-sized window the Continue button — the last content row and primary
 * action — and the battery card above it must both end up inside the harness
 * window after scrolling. `@GraphicsMode(NATIVE)` gives real text measurement
 * (the legacy renderer stubs glyph widths).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PermissionsPageFontScaleTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun largeFont_keepsPrimaryActionReachable() {
        composeRule.setContent {
            MaterialTheme {
                withWindowHeightDp(800) {
                    WithFontScale(2f) {
                        PermissionsPage(
                            notificationsGranted = false,
                            batteryOptimizationExempt = false,
                            notificationPrivacyLevel = NotificationPrivacyLevel.FULL,
                            onEnableNotifications = {},
                            onEnableBatteryOptimization = {},
                            onNotificationPrivacyLevelChange = {},
                            onBack = {},
                            onContinue = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val continueButton = composeRule.onNodeWithText("Continue")
        continueButton.performScrollTo()
        assertWithinWindow(continueButton)

        val battery = composeRule.onNodeWithText("Unrestricted Battery")
        battery.performScrollTo()
        assertWithinWindow(battery)
    }
}
