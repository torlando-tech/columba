package network.columba.app.ui.screens.onboarding.pages

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.WithFontScale
import network.columba.app.test.assertWithinWindow
import network.columba.app.test.withWindowHeightDp
import network.columba.app.ui.screens.onboarding.OnboardingInterfaceType
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C, font-scale variant for [CompletePage] (issue 052): at 2x font in a
 * phone-sized window the QR button must be reachable by a scroll and the
 * primary "Start Messaging" button — the last content row — must end up
 * inside the harness window after one scroll. `@GraphicsMode(NATIVE)` gives
 * real text measurement (the legacy renderer stubs glyph widths).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CompletePageFontScaleTest {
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
        }
        composeRule.waitForIdle()

        val qrButton = composeRule.onNodeWithText("Show QR Code")
        qrButton.performScrollTo()
        assertWithinWindow(qrButton)

        val primary = composeRule.onNodeWithText("Start Messaging")
        primary.performScrollTo()
        assertWithinWindow(primary)
    }
}
