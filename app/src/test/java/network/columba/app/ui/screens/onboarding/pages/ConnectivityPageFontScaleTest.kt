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
 * Layer C, font-scale variant for [ConnectivityPage] (issue 053): at 2x font in
 * a phone-sized window the Continue button — the last content row and primary
 * action — and Back must both end up inside the harness window after one
 * scroll. `@GraphicsMode(NATIVE)` gives real text measurement (the legacy
 * renderer stubs glyph widths).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ConnectivityPageFontScaleTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun largeFont_keepsNavigationReachable() {
        composeRule.setContent {
            MaterialTheme {
                withWindowHeightDp(800) {
                    WithFontScale(2f) {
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
        }
        composeRule.waitForIdle()

        val continueButton = composeRule.onNodeWithText("Continue")
        continueButton.performScrollTo()
        assertWithinWindow(continueButton)

        val backButton = composeRule.onNodeWithText("Back")
        backButton.performScrollTo()
        assertWithinWindow(backButton)
    }
}
