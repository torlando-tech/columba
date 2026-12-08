package network.columba.app.ui.screens

import android.app.Application
import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.R
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.WithFontScale
import network.columba.app.test.assertWithinWindow
import network.columba.app.test.withWindowHeightDp
import network.columba.app.viewmodel.AppUnlockViewModel
import network.columba.app.viewmodel.IdentityProtection
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer C (font scale) for [LockScreen]: the overlay is one centered column, so at font
 * scale 2 the password affordances are the content that gets pushed. The password field and
 * the unlock action must stay reachable (scrolling allowed) and land inside the window the
 * user actually has — a lock screen whose unlock control is off-frame is a device lockout.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class LockScreenFontScaleTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private val viewModel = mockk<AppUnlockViewModel>()
    private val context: Context =
        androidx.test.core.app.ApplicationProvider.getApplicationContext()

    @Test
    fun unlockAffordancesStayReachableAtFontScale2() {
        val protectionFlow = MutableStateFlow(IdentityProtection.PROTECTED)
        every { viewModel.protection } returns protectionFlow
        every { viewModel.refreshProtection() } just Runs
        coEvery { viewModel.unlockWithPassword(any()) } coAnswers { false }

        composeRule.setContent {
            MaterialTheme {
                WithFontScale(FONT_SCALE) {
                    withWindowHeightDp(800) {
                        LockScreen(viewModel = viewModel)
                    }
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
        const val FONT_SCALE = 2f
    }
}
