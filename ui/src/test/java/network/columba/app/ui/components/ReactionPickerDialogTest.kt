package network.columba.app.ui.components

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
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
 * Layer B (interaction contract) for [ReactionPickerDialog], mounted alone rather than behind a
 * long-pressed bubble in `MessagingScreen` (issue 161, `plan-harness.md` §1).
 *
 * `ReactionComponentsTest` pins the quick row's six emojis, that one of them reports itself, and
 * that "+" opens the tray; `FullEmojiPickerDialog`'s own selection is pinned on the tray in
 * isolation. Unpinned was the dialog's two-state machine and who owns dismissal:
 * back from the quick row closes the picker, back from the tray only folds the tray away — the
 * picker must stay open for the user to pick a different emoji — and a tray selection has to travel
 * through this composable's `onReactionSelected`, since the two dialogs are wired together here and
 * nowhere else. Neither path may leak an emoji or a dismissal of its own.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    // Six 48dp emoji buttons plus "+" exceed the default 320dp Robolectric screen, which clips the
    // dialog's own window. Same qualifier as ReactionComponentsTest.
    qualifiers = "w480dp-h1040dp-xxxhdpi",
)
class ReactionPickerDialogTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private val selected = mutableListOf<String>()
    private var dismissals = 0

    @Test
    fun systemBackFromTheQuickRow_closesThePickerAndSelectsNothing() {
        mountPicker()

        pressBackOnLatestDialog()
        composeRule.waitForIdle()

        assertEquals("back must close the picker exactly once", 1, dismissals)
        assertEquals(emptyList<String>(), selected)
    }

    @Test
    fun moreButton_opensTheExtendedTrayAndChoosesNothing() {
        mountPicker()

        composeRule.onNodeWithContentDescription(resText(R.string.reaction_more_emojis)).performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText(resText(R.string.reaction_choose)).assertIsDisplayed()
        // The quick row is gone, so the only way to read this as the tray is the tray's own title.
        composeRule.onNodeWithContentDescription(resText(R.string.reaction_more_emojis)).assertDoesNotExist()
        assertEquals(emptyList<String>(), selected)
        assertEquals("opening the tray is not dismissing the picker", 0, dismissals)
    }

    @Test
    fun extendedTraySelection_travelsThroughOnReactionSelected() {
        mountPicker()
        composeRule.onNodeWithContentDescription(resText(R.string.reaction_more_emojis)).performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText(GRINNING).performClick()
        composeRule.waitForIdle()

        assertEquals(
            "the tray's emoji must reach the caller through this dialog, unchanged",
            listOf(GRINNING),
            selected,
        )
        assertEquals("the caller owns closing the picker", 0, dismissals)
    }

    @Test
    fun systemBackFromTheTray_returnsToTheQuickRowWithoutClosingThePicker() {
        mountPicker()
        composeRule.onNodeWithContentDescription(resText(R.string.reaction_more_emojis)).performClick()
        composeRule.waitForIdle()

        pressBackOnLatestDialog()
        composeRule.waitForIdle()

        composeRule.onNodeWithText(resText(R.string.reaction_choose)).assertDoesNotExist()
        composeRule.onNodeWithContentDescription(resText(R.string.reaction_more_emojis)).assertIsDisplayed()
        assertEquals("back from the tray folds the tray, it does not dismiss the picker", 0, dismissals)
        assertEquals(emptyList<String>(), selected)
    }


    private fun pressBackOnLatestDialog() {
        val dialog =
            requireNotNull(ShadowDialog.getLatestDialog()) {
                "the picker must own a platform window for back to reach onDismissRequest"
            }
        dialog.onBackPressed()
    }

    private fun mountPicker() {
        composeRule.setContent {
            MaterialTheme {
                ReactionPickerDialog(
                    onReactionSelected = { selected += it },
                    onDismiss = { dismissals++ },
                )
            }
        }
        composeRule.waitForIdle()
    }

    private fun resText(id: Int): String = ApplicationProvider.getApplicationContext<Application>().getString(id)

    private companion object {
        /** First entry of `EXTENDED_EMOJIS`, so it is composed in the tray's visible grid. */
        const val GRINNING = "\uD83D\uDE00"
    }
}
