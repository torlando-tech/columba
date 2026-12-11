package network.columba.app.ui.screens

import android.app.Application
import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.R
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.withWindowHeightDp
import network.columba.app.viewmodel.AppUnlockViewModel
import network.columba.app.viewmodel.IdentityProtection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B for [LockScreen] (`.scratch/ui-extraction-harness/plan-harness.md` §1): the
 * interaction contract of the lock overlay, rendered against an [AppUnlockViewModel] seam.
 *
 * Pinned here: protection state selects the unlock affordance (password field for a
 * password-wrapped key, security-settings escape hatch when no screen lock exists), Unlock
 * forwards the typed password to [AppUnlockViewModel.unlockWithPassword], a failed
 * verdict surfaces the wrong-password error until the next edit, and the identity-recovery
 * escape hatch renders only when the host offers it. The auto-launched device
 * credential prompt is an Activity concern (`context as? FragmentActivity` never matches the
 * compose host) and is pinned nowhere; the password verdict itself lives in
 * [AppUnlockViewModelTest].
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class LockScreenTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private val protectionFlow = MutableStateFlow(IdentityProtection.LOADING)

    private val viewModel = mockk<AppUnlockViewModel>()

    /** Password the VM received from the last [AppUnlockViewModel.unlockWithPassword] call. */
    private var submittedPassword: String? = null

    private val context: Context =
        androidx.test.core.app.ApplicationProvider.getApplicationContext()

    private fun render(
        protection: IdentityProtection,
        onRecover: (() -> Unit)? = null,
    ) {
        protectionFlow.value = protection
        every { viewModel.protection } returns protectionFlow
        every { viewModel.refreshProtection() } just Runs
        coEvery { viewModel.unlockWithPassword(any()) } coAnswers {
            submittedPassword = String(firstArg<CharArray>())
            false
        }
        composeRule.setContent {
            MaterialTheme {
                withWindowHeightDp(800) {
                    LockScreen(viewModel = viewModel, onRecover = onRecover)
                }
            }
        }
        composeRule.waitForIdle()
    }

    private fun unlockButton() =
        composeRule.onNodeWithText(context.getString(R.string.app_lock_unlock_button))

    private fun passwordField() = composeRule.onNode(hasSetTextAction())

    @Test
    fun `composition refreshes the cached protection state`() {
        render(protection = IdentityProtection.PROTECTED)

        // The refreshed verdict drives the affordance: a password-wrapped key shows the
        // password path, not the device-credential re-prompt.
        passwordField().assertIsDisplayed()
        composeRule.onAllNodes(
            hasClickAction() and hasText(context.getString(R.string.app_lock_unlock_button)),
        ).assertCountEquals(1)
        verify(exactly = 1) { viewModel.refreshProtection() }
    }

    @Test
    fun `password-protected identity offers the password path and forwards the typed password`() {
        render(protection = IdentityProtection.PROTECTED)

        // Only the password affordance: a second Unlock button for device credential would
        // suggest the credential can decrypt a password-wrapped key.
        unlockButton().assertIsDisplayed()
        composeRule.onAllNodesWithText(context.getString(R.string.app_lock_open_security_settings))
            .assertCountEquals(0)

        passwordField().performTextInput("hunter2")
        unlockButton().performClick()
        composeRule.waitForIdle()

        coVerify(exactly = 1) { viewModel.unlockWithPassword(any()) }
        assertEquals("hunter2", submittedPassword)
    }

    @Test
    fun `recovery affordance appears for a protected identity and invokes the host`() {
        var recoverRequested = false
        render(
            protection = IdentityProtection.PROTECTED,
            onRecover = { recoverRequested = true },
        )

        composeRule.onNodeWithText(context.getString(R.string.app_lock_recover_identity))
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()

        assertTrue(recoverRequested)
    }

    @Test
    fun `recovery affordance is absent without a recovery host`() {
        render(protection = IdentityProtection.PROTECTED)

        composeRule.onAllNodesWithText(context.getString(R.string.app_lock_recover_identity))
            .assertCountEquals(0)
    }

    @Test
    fun `failed verdict flags the field until the next edit`() {
        render(protection = IdentityProtection.PROTECTED)

        passwordField().performTextInput("nope")
        unlockButton().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText(context.getString(R.string.app_lock_wrong_password))
            .assertIsDisplayed()

        // Editing restarts the verdict: the stale error must not survive the next entry.
        passwordField().performTextInput("x")
        composeRule.onAllNodesWithText(context.getString(R.string.app_lock_wrong_password))
            .assertCountEquals(0)
    }

    @Test
    fun `device-credential identity never shows the password path`() {
        render(protection = IdentityProtection.NOT_PROTECTED)

        // The password field is the sole path for a password-wrapped key; a key that
        // decrypts with the device credential must not offer it.
        passwordField().assertDoesNotExist()
        composeRule.onNodeWithText(context.getString(R.string.app_lock_open_security_settings))
            .assertDoesNotExist()

        // The re-prompt button only re-launches the credential prompt; it must not run
        // the password verdict.
        composeRule.onNodeWithText(context.getString(R.string.app_lock_unlock_button))
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()

        coVerify(exactly = 0) { viewModel.unlockWithPassword(any()) }
    }

    @Test
    fun `loading state offers no password path and no verdict yet`() {
        render(protection = IdentityProtection.LOADING)

        passwordField().assertDoesNotExist()
        composeRule.onNodeWithText(context.getString(R.string.app_lock_open_security_settings))
            .assertDoesNotExist()

        // The credential button is gated on the NOT_PROTECTED verdict (the prompt
        // effect refuses to launch without one), so a still-loading verdict offers
        // no Unlock control at all — a dead button would be the one thing on screen.
        unlockButton().assertDoesNotExist()

        coVerify(exactly = 0) { viewModel.unlockWithPassword(any()) }
    }
}
