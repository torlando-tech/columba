package network.columba.app.ui.components

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import network.columba.app.ui.R
import network.columba.app.test.RegisterComponentActivityRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

/**
 * Layer B (interaction contract) for [FullEmojiPickerDialog] (issue 173, `plan-harness.md` §1).
 *
 * `ReactionComponentsTest` renders the tray and taps one emoji from the top of the grid;
 * `ReactionPickerDialogTest` pins that a tray choice travels out through the quick picker. What
 * was pinned nowhere is the tray's own contract: the emoji it reports must be the emoji under the
 * finger, for every cell and not just the first composed row — the grid is lazy over 155 emojis, so
 * an item lambda bound to the wrong entry is invisible unless a cell past the viewport is chosen —
 * and choosing must not close anything, since the caller owns the dialog. Dismissal is the other
 * half: back reaches `onDismiss` and selects nothing.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    // Same window as ReactionComponentsTest / ReactionPickerDialogTest: the tray is a 7-column
    // grid inside a 300dp viewport, and the default 320dp Robolectric screen clips the dialog.
    qualifiers = "w480dp-h1040dp-xxxhdpi",
)
class FullEmojiPickerDialogTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private val selected = mutableListOf<String>()
    private var dismissals = 0

    @Test
    fun eachTappedCell_reportsItsOwnEmojiAndNothingCloses() {
        mountTray()

        composeRule.onNodeWithText(EXTENDED_EMOJIS[FIRST]).performClick()
        composeRule.onNodeWithText(EXTENDED_EMOJIS[SECOND]).performClick()
        composeRule.waitForIdle()

        assertEquals(
            "the reported emoji has to be the one under the finger, in tap order",
            listOf(EXTENDED_EMOJIS[FIRST], EXTENDED_EMOJIS[SECOND]),
            selected,
        )
        assertEquals("the caller owns closing the tray", 0, dismissals)
    }

    @Test
    fun anEmojiBeyondTheComposedWindow_reportsItselfOnceScrolledTo() {
        val deepIn = EXTENDED_EMOJIS[LAST]
        mountTray()

        // Lazy: only the viewport's worth of cells is composed, so this one is not reachable yet.
        composeRule.onNodeWithText(deepIn).assertDoesNotExist()

        composeRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(deepIn))
        composeRule.onNodeWithText(deepIn).performClick()
        composeRule.waitForIdle()

        assertEquals(listOf(deepIn), selected)
    }

    @Test
    fun backingOutOfTheTray_requestsDismissAndChoosesNothing() {
        mountTray()

        val tray =
            requireNotNull(ShadowDialog.getLatestDialog()) {
                "the tray is a Dialog; back must reach its onDismissRequest"
            }
        tray.onBackPressed()
        composeRule.waitForIdle()

        assertEquals(1, dismissals)
        assertEquals(emptyList<String>(), selected)
    }

    private fun mountTray() {
        composeRule.setContent {
            MaterialTheme {
                FullEmojiPickerDialog(
                    onEmojiSelected = { selected += it },
                    onDismiss = { dismissals++ },
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText(resText(R.string.reaction_choose)).assertIsDisplayed()
    }

    private fun resText(id: Int): String = ApplicationProvider.getApplicationContext<Application>().getString(id)

    private companion object {
        /** Two cells of the first row: distinct emojis, both composed without scrolling. */
        const val FIRST = 0
        const val SECOND = 3

        /** The final entry: the far end of the lazy grid, and unique within it. */
        val LAST = EXTENDED_EMOJIS.lastIndex
    }
}
