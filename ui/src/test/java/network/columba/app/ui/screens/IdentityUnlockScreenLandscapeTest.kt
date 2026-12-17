package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import network.columba.app.test.IdentityUnlockTestFixtures
import network.columba.app.viewmodel.IdentityUnlockUiState
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.assertWithinWindow
import network.columba.app.test.withWindowHeightDp
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C (short landscape) for [IdentityUnlockScreen]: rendered in a wide but short window, the
 * restore prompt's headline, body and identity row consume the viewport, and the two recovery
 * actions plus the final "Why did this happen?" row live below it. Scrolling must bring each of
 * them inside the frame — a user in this orientation recovers their identity or they don't.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    qualifiers = "w800dp-h400dp",
)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class IdentityUnlockScreenLandscapeTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun recoveryActionsAndLastRowReachableInShortLandscape() {
        composeRule.setContent {
            withWindowHeightDp(SHORT_WINDOW_DP) {
                IdentityUnlockScreen(
                    onResolved = {},
                    uiState = IdentityUnlockUiState.Idle,
                    activeIdentityName = "Work",
                    activeIdentityHash = IdentityUnlockTestFixtures.ACTIVE_HASH,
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
        const val SHORT_WINDOW_DP = 400
        const val TITLE = "Restore your identity"
        const val IMPORT_ACTION = "Import identity file"
        const val FRESH_ACTION = "Start fresh"
        const val WHY_ACTION = "Why did this happen?"
    }
}
