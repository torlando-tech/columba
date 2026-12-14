package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import network.columba.app.test.IdentityUnlockTestFixtures
import network.columba.app.viewmodel.IdentityUnlockUiState
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.WithFontScale
import network.columba.app.test.assertWithinWindow
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C (font scale) for [IdentityUnlockScreen]: the screen is one scrolling column of text
 * above two fixed-height actions and a text button, so at font scale 2 the actions are the content
 * that gets pushed away. Both recovery actions and the final "Why did this happen?" row must still
 * be reachable by scrolling, and land inside the window the user actually has.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class IdentityUnlockScreenFontScaleTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun recoveryActionsStayReachableAtFontScale2() {
        composeRule.setContent {
            WithFontScale(FONT_SCALE) {
                IdentityUnlockScreen(
                    onResolved = {},
                    uiState = IdentityUnlockUiState.Idle,
                    activeIdentityName = null,
                    activeIdentityHash = null,
                    startFreshRequiresPassword = false,
                    onImportIdentityFile = { },
                    onDismissError = { },
                    onCancelHashMismatch = { },
                    onContinuePortableImport = { _, _ -> },
                    onStartFresh = { },
                    onConfirmStartFresh = { },
                )
            }
        }
        composeRule.waitForIdle()

        assertWithinWindow(composeRule.onNodeWithText(TITLE))

        // Each action must be reachable by scrolling, and land inside the window the user has.
        composeRule.onNodeWithText(IMPORT_ACTION).performScrollTo().assertIsDisplayed()
        assertWithinWindow(composeRule.onNodeWithText(IMPORT_ACTION))
        composeRule.onNodeWithText(FRESH_ACTION).performScrollTo().assertIsDisplayed()
        assertWithinWindow(composeRule.onNodeWithText(FRESH_ACTION))
        composeRule.onNodeWithText(WHY_ACTION).performScrollTo().assertIsDisplayed()
        assertWithinWindow(composeRule.onNodeWithText(WHY_ACTION))
    }

    private companion object {
        const val FONT_SCALE = 2f
        const val TITLE = "Restore your identity"
        const val IMPORT_ACTION = "Import identity file"
        const val FRESH_ACTION = "Start fresh"
        const val WHY_ACTION = "Why did this happen?"
    }
}
