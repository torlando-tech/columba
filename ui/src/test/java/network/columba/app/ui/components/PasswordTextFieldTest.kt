package network.columba.app.ui.components

import android.app.Application
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.platform.testTag
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import network.columba.app.test.RegisterComponentActivityRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer-B interaction contract for [PasswordTextField]: state in -> UI out.
 * Every call site shares this composable, so the password IME/masking
 * ergonomics are pinned here once instead of per screen.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class PasswordTextFieldTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun passwordTextField_typing_firesOnValueChange() {
        var latest by mutableStateOf("")

        composeRule.setContent {
            PasswordTextField(
                value = latest,
                onValueChange = { latest = it },
                label = { Text("Password") },
            )
        }

        composeRule.onNodeWithText("Password").performTextInput("hunter2")
        assertEquals("hunter2", latest)
    }

    @Test
    fun passwordTextField_isError_showsSupportingText() {
        composeRule.setContent {
            PasswordTextField(
                value = "",
                onValueChange = {},
                label = { Text("Password") },
                isError = true,
                supportingText = { Text("Incorrect password") },
            )
        }

        composeRule.onNodeWithText("Incorrect password").assertExists()
    }

    @Test
    fun passwordTextField_trailingIcon_firesItsOwnClick() {
        var toggles = 0

        composeRule.setContent {
            PasswordTextField(
                value = "",
                onValueChange = {},
                label = { Text("Password") },
                trailingIcon = {
                    TextButton(
                        onClick = { toggles++ },
                        modifier = androidx.compose.ui.Modifier.testTag("toggle"),
                    ) { Text("Show") }
                },
            )
        }

        composeRule.onNodeWithText("Show").performClick()
        composeRule.onNodeWithTag("toggle").performClick()
        assertEquals(2, toggles)
    }

    @Test
    fun passwordTextField_visible_false_masksInput() {
        composeRule.setContent {
            PasswordTextField(
                value = "hunter2",
                onValueChange = {},
                label = { Text("Password") },
                visible = false,
            )
        }

        // Masked: the accessibility text carries the bullets, never the
        // characters typed.
        composeRule.onNodeWithText("•••••••")
            .assertExists()
            .assertTextContains("•••••••")
    }
}
