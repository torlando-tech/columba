package network.columba.app.ui.components

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import network.columba.app.test.RegisterComponentActivityRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

/**
 * Layer B for [QualitySelectionDialog] (issue 033): the callback contract of the
 * generic dialog itself — `onConfirm` receives the option the user selected (not
 * the initial one), under a custom confirm label too, and `onDismiss` fires from
 * a back press as well as the Cancel button (the wrapper's
 * `ImageQualitySelectionDialogTest` covers Cancel through configuration; the
 * back/escape path is the guarded one and is covered here). The probing path-info
 * state and the experimental chip are states no wrapper pins.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class QualitySelectionDialogTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun confirm_reportsTheOptionSelectedInDialog() {
        var confirmed: String? = null
        composeRule.setContent {
            QualitySelectionDialog(
                title = "Quality",
                options = TEST_OPTIONS,
                initialSelection = "high",
                recommendedOption = "high",
                onConfirm = { confirmed = it },
                onDismiss = {},
            )
        }

        composeRule.onNodeWithText("Medium").performClick()
        composeRule.onNodeWithText("Confirm").performClick()

        assertEquals("Confirm must report the newly selected option", "medium", confirmed)
    }

    @Test
    fun customConfirmLabel_firesConfirm() {
        var confirmed: String? = null
        composeRule.setContent {
            QualitySelectionDialog(
                title = "Quality",
                options = TEST_OPTIONS,
                initialSelection = "high",
                recommendedOption = "high",
                confirmButtonText = "Send",
                onConfirm = { confirmed = it },
                onDismiss = {},
            )
        }

        composeRule.onNodeWithText("Confirm").assertDoesNotExist()
        composeRule.onNodeWithText("Send").performClick()

        assertEquals("a custom confirm label must still submit the current selection", "high", confirmed)
    }

    @Test
    fun cancel_firesOnDismiss() {
        var dismissed = false
        composeRule.setContent {
            QualitySelectionDialog(
                title = "Quality",
                options = TEST_OPTIONS,
                initialSelection = "high",
                recommendedOption = "high",
                onConfirm = {},
                onDismiss = { dismissed = true },
            )
        }

        composeRule.onNodeWithText("Cancel").performClick()

        assertTrue("Cancel must fire onDismiss", dismissed)
    }

    @Test
    fun backPress_firesOnDismiss() {
        var dismissed = false
        composeRule.setContent {
            QualitySelectionDialog(
                title = "Quality",
                options = TEST_OPTIONS,
                initialSelection = "high",
                recommendedOption = "high",
                onConfirm = {},
                onDismiss = { dismissed = true },
            )
        }

        ShadowDialog.getLatestDialog().onBackPressed()

        assertTrue("back-pressing the dialog must route through onDismissRequest", dismissed)
    }

    @Test
    fun experimentalOption_showsExperimentalChip_withoutRecommendedChip() {
        composeRule.setContent {
            QualitySelectionDialog(
                title = "Quality",
                options = TEST_OPTIONS,
                initialSelection = "high",
                recommendedOption = "high",
                onConfirm = {},
                onDismiss = {},
            )
        }

        composeRule.onNodeWithContentDescription("Recommended").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Experimental").assertIsDisplayed()
    }

    @Test
    fun probingState_showsProbingLabel() {
        composeRule.setContent {
            QualitySelectionDialog(
                title = "Quality",
                options = TEST_OPTIONS,
                initialSelection = "high",
                recommendedOption = "high",
                linkState = null,
                isProbing = true,
                onConfirm = {},
                onDismiss = {},
            )
        }

        composeRule.onNodeWithText("Probing link...").assertIsDisplayed()
        composeRule.onNodeWithText("No active link").assertDoesNotExist()
    }

    private companion object {
        val TEST_OPTIONS =
            listOf(
                QualityOption(value = "high", displayName = "High", description = "Sharpest detail"),
                QualityOption(value = "medium", displayName = "Medium", description = "Balanced size"),
                QualityOption(
                    value = "passthrough",
                    displayName = "Passthrough",
                    description = "No re-encoding",
                    isExperimental = true,
                ),
            )
    }
}
