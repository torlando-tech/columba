package network.columba.app.ui.screens

import android.app.Application
import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.ui.R
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.assertWithinWindow
import network.columba.app.test.withWindowHeightDp
import network.columba.app.viewmodel.IdentityProtection
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer C (short landscape) for [LockScreen]: rendered in a wide but short window, the
 * centered lock column must still expose the unlock action inside the frame — a user in
 * this orientation must be able to unlock (scrolling allowed) or the device is a lockout.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    qualifiers = "w800dp-h400dp",
)
class LockScreenLandscapeTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private val context: Context =
        androidx.test.core.app.ApplicationProvider.getApplicationContext()

    @Test
    fun unlockActionReachableInShortLandscape() {

        composeRule.setContent {
            MaterialTheme {
                withWindowHeightDp(SHORT_WINDOW_DP) {
                    LockScreen(
                            protection = IdentityProtection.PROTECTED,
                            onRefreshProtection = {},
                            unlockWithPassword = { false },
                        )
                }
            }
        }
        composeRule.waitForIdle()

        assertWithinWindow(
            composeRule.onNodeWithText(context.getString(R.string.app_lock_unlock_button))
                .performScrollTo(),
        )
        composeRule.onNodeWithText(context.getString(R.string.app_lock_unlock_button))
            .assertIsDisplayed()
    }

    private companion object {
        const val SHORT_WINDOW_DP = 400
    }
}
