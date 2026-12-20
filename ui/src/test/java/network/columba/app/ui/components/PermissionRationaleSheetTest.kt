package network.columba.app.ui.components

import android.app.Application
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bluetooth
import network.columba.app.test.RegisterComponentActivityRule
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B for [PermissionRationaleSheet]: the interaction contract.
 *
 * The sheet became a public cross-module API when its three consumer sheets
 * moved to `:ui` (the `:app`-resident [LocationPermissionBottomSheet] still
 * delegates here). These tests pin the callbacks each control fires and that
 * the pre-resolved strings reach the rendered tree.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@OptIn(ExperimentalMaterial3Api::class)
class PermissionRationaleSheetTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun `action button invokes onAction`() {
        var acted = false
        var dismissed = false

        composeRule.setContent {
            MaterialTheme {
                PermissionRationaleSheet(
                    icon = Icons.Filled.Bluetooth,
                    title = "Title",
                    rationale = "Rationale body",
                    notNowLabel = "Not Now",
                    actionLabel = "Do It",
                    onDismiss = { dismissed = true },
                    onAction = { acted = true },
                    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                )
            }
        }

        composeRule.onNodeWithText("Do It").performClick()
        composeRule.waitForIdle()

        assertTrue("Action must invoke onAction", acted)
        assertFalse("Action must not invoke onDismiss", dismissed)
    }

    @Test
    fun `not now button invokes onDismiss`() {
        var acted = false
        var dismissed = false

        composeRule.setContent {
            MaterialTheme {
                PermissionRationaleSheet(
                    icon = Icons.Filled.Bluetooth,
                    title = "Title",
                    rationale = "Rationale body",
                    notNowLabel = "Not Now",
                    actionLabel = "Do It",
                    onDismiss = { dismissed = true },
                    onAction = { acted = true },
                    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                )
            }
        }

        composeRule.onNodeWithText("Not Now").performClick()
        composeRule.waitForIdle()

        assertTrue("Not Now must invoke onDismiss", dismissed)
        assertFalse("Not Now must not invoke onAction", acted)
    }

    @Test
    fun `title and rationale render`() {
        composeRule.setContent {
            MaterialTheme {
                PermissionRationaleSheet(
                    icon = Icons.Filled.Bluetooth,
                    title = "Title",
                    rationale = "Rationale body",
                    notNowLabel = "Not Now",
                    actionLabel = "Do It",
                    onDismiss = {},
                    onAction = {},
                    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                )
            }
        }

        composeRule.onNodeWithText("Title").assertIsDisplayed()
        composeRule.onNodeWithText("Rationale body").assertIsDisplayed()
    }
}
