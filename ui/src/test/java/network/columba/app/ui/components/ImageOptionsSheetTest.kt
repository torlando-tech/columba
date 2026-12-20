package network.columba.app.ui.components

import android.app.Application
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import network.columba.app.test.RegisterComponentActivityRule
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

/**
 * UI tests for ImageOptionsSheet composable.
 * Tests display and interaction behavior for image save/share options.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ImageOptionsSheetTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    private var saveCallbackInvoked = false
    private var shareCallbackInvoked = false
    private var dismissCallbackInvoked = false

    @Before
    fun setUp() {
        saveCallbackInvoked = false
        shareCallbackInvoked = false
        dismissCallbackInvoked = false
    }

    // ========== Display Tests ==========

    @Test
    fun `displays Image title`() {
        composeTestRule.setContent {
            ImageOptionsSheet(
                onSaveToDevice = {},
                onShare = {},
                onDismiss = {},
            )
        }

        composeTestRule.onNodeWithText("Image").assertIsDisplayed()
    }

    @Test
    fun `displays Save to device option`() {
        composeTestRule.setContent {
            ImageOptionsSheet(
                onSaveToDevice = {},
                onShare = {},
                onDismiss = {},
            )
        }

        composeTestRule.onNodeWithText("Save to device").assertIsDisplayed()
    }

    @Test
    fun `displays Save to device description`() {
        composeTestRule.setContent {
            ImageOptionsSheet(
                onSaveToDevice = {},
                onShare = {},
                onDismiss = {},
            )
        }

        composeTestRule.onNodeWithText("Save to a folder on your device").assertIsDisplayed()
    }

    @Test
    fun `displays Share option`() {
        composeTestRule.setContent {
            ImageOptionsSheet(
                onSaveToDevice = {},
                onShare = {},
                onDismiss = {},
            )
        }

        composeTestRule.onNodeWithText("Share").assertIsDisplayed()
    }

    @Test
    fun `displays Share description`() {
        composeTestRule.setContent {
            ImageOptionsSheet(
                onSaveToDevice = {},
                onShare = {},
                onDismiss = {},
            )
        }

        composeTestRule.onNodeWithText("Share via another app").assertIsDisplayed()
    }

    // ========== Interaction Tests ==========

    @Test
    fun `tap Save to device invokes onSaveToDevice callback`() {
        composeTestRule.setContent {
            ImageOptionsSheet(
                onSaveToDevice = { saveCallbackInvoked = true },
                onShare = {},
                onDismiss = {},
            )
        }

        composeTestRule.onNodeWithText("Save to device").performClick()

        assertTrue("onSaveToDevice callback should be invoked", saveCallbackInvoked)
        assertFalse("onShare callback should not be invoked", shareCallbackInvoked)
    }

    @Test
    fun `tap Share invokes onShare callback`() {
        composeTestRule.setContent {
            ImageOptionsSheet(
                onSaveToDevice = {},
                onShare = { shareCallbackInvoked = true },
                onDismiss = {},
            )
        }

        composeTestRule.onNodeWithText("Share").performClick()

        assertTrue("onShare callback should be invoked", shareCallbackInvoked)
        assertFalse("onSaveToDevice callback should not be invoked", saveCallbackInvoked)
    }

    @Test
    fun `tap Save description also invokes onSaveToDevice callback`() {
        composeTestRule.setContent {
            ImageOptionsSheet(
                onSaveToDevice = { saveCallbackInvoked = true },
                onShare = {},
                onDismiss = {},
            )
        }

        // Click on the description text
        composeTestRule.onNodeWithText("Save to a folder on your device").performClick()

        assertTrue("onSaveToDevice callback should be invoked", saveCallbackInvoked)
    }

    @Test
    fun `tap Share description also invokes onShare callback`() {
        composeTestRule.setContent {
            ImageOptionsSheet(
                onSaveToDevice = {},
                onShare = { shareCallbackInvoked = true },
                onDismiss = {},
            )
        }

        // Click on the description text
        composeTestRule.onNodeWithText("Share via another app").performClick()

        assertTrue("onShare callback should be invoked", shareCallbackInvoked)
    }

    // ========== Multiple Interactions ==========

    @Test
    fun `both options are independently clickable`() {
        var saveCount = 0
        var shareCount = 0

        composeTestRule.setContent {
            ImageOptionsSheet(
                onSaveToDevice = { saveCount++ },
                onShare = { shareCount++ },
                onDismiss = {},
            )
        }

        // Click save
        composeTestRule.onNodeWithText("Save to device").performClick()
        // Click share
        composeTestRule.onNodeWithText("Share").performClick()

        // Both should have been invoked once
        assertTrue("Save should be invoked once", saveCount == 1)
        assertTrue("Share should be invoked once", shareCount == 1)
    }

    // ========== Dismiss Contract ==========

    @Test
    fun `tap scrim invokes onDismiss callback`() {
        composeTestRule.setContent {
            ImageOptionsSheet(
                onSaveToDevice = { saveCallbackInvoked = true },
                onShare = { shareCallbackInvoked = true },
                onDismiss = { dismissCallbackInvoked = true },
            )
        }

        // Material3 publishes the modal sheet's scrim as a "Close sheet" node. The scrim
        // spans the whole screen, so a pointer tap at its centre lands on the sheet that
        // covers it - the dismiss is dispatched through the node's own click action, which
        // is also what an accessibility service performs.
        composeTestRule
            .onNodeWithContentDescription("Close sheet")
            .performSemanticsAction(SemanticsActions.OnClick)
        settleSheetDismissal()

        assertTrue("onDismiss callback should be invoked when the scrim is tapped", dismissCallbackInvoked)
        assertFalse("the scrim must not save on the way out", saveCallbackInvoked)
        assertFalse("the scrim must not share on the way out", shareCallbackInvoked)
    }

    @Test
    fun `back press invokes onDismiss callback`() {
        composeTestRule.setContent {
            ImageOptionsSheet(
                onSaveToDevice = { saveCallbackInvoked = true },
                onShare = { shareCallbackInvoked = true },
                onDismiss = { dismissCallbackInvoked = true },
            )
        }

        // The sheet hosts its content in a dialog window, so system back lands on that
        // window and must reach onDismissRequest instead of escaping the screen behind.
        ShadowDialog.getLatestDialog().onBackPressed()
        settleSheetDismissal()

        assertTrue("onDismiss callback should be invoked on back press", dismissCallbackInvoked)
        assertFalse("back must not save on the way out", saveCallbackInvoked)
        assertFalse("back must not share on the way out", shareCallbackInvoked)
    }

    /**
     * A modal sheet reports dismissal only after it has animated out, so the tap (or the
     * back press) alone does not land the callback: run the composition and the test clock
     * until that hand-back arrives.
     */
    private fun settleSheetDismissal() {
        composeTestRule.waitForIdle()
        composeTestRule.mainClock.advanceTimeBy(SHEET_HIDE_MS)
        composeTestRule.waitForIdle()
    }

    private companion object {
        /** Generous upper bound for the sheet's hide animation. */
        const val SHEET_HIDE_MS = 2_000L
    }
}
