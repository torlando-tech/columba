package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.viewmodel.ChatsSegment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B (interaction contract) for [ChatsSegmentSelector]: Robolectric over the real production
 * composable (`VoiceHistoryContent.kt:61-85`). The selector has one parameter pair — the selected
 * [ChatsSegment] and `onSelected` — and one job: render the two segments of the Chats screen and hand the
 * tapped one to the caller, which swaps between the conversation list and the call history.
 * `VoiceHistoryContentTest` pins the single happy path of that hand-over (VOICE tapped while TEXT is
 * selected); `ChatsScreenSemanticsTest` sees the selector's labels inside the whole-screen goldens.
 *
 * What is pinned here is the rest of the contract, the part an extraction re-derives by hand:
 *
 *  - `selected` is *rendered*, not only read on tap: the selected segment carries the
 *    `Selected = true` semantics and the other one does not, in both orientations, because the caller
 *    holds the state and the selector is the only thing the user can see (`:73`).
 *  - the segments are laid out in `ChatsSegment.entries` order with TEXT first (`:71`), which is what the
 *    `itemShape(index, size)` rounding and the user's muscle memory both depend on — a reordered row keeps
 *    every tap and every label assertion green.
 *  - tapping the segment that is already selected reports it again: production has no de-dup guard, the
 *    lambda is `onClick = { onSelected(segment) }` unconditionally (`:74`). That redundancy is
 *    characterized behavior — the caller ignores a repeat, and a future "optimization" inside the
 *    component would be a decision about which taps matter, made in the wrong layer.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ChatsSegmentSelectorTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    /** TEXT selected: TEXT carries the selected state and VOICE is rendered as an unselected option. */
    @Test
    fun selectedTextSegmentIsMarkedSelectedAndVoiceIsNot() {
        composeRule.setContent {
            ChatsSegmentSelector(selected = ChatsSegment.TEXT, onSelected = {})
        }

        composeRule.onNodeWithText("Text").assertIsSelected()
        composeRule.onNodeWithText("Voice").assertIsNotSelected()
    }

    /** The same rendering from the other caller state, so neither orientation is a default that happens to pass. */
    @Test
    fun selectedVoiceSegmentIsMarkedSelectedAndTextIsNot() {
        composeRule.setContent {
            ChatsSegmentSelector(selected = ChatsSegment.VOICE, onSelected = {})
        }

        composeRule.onNodeWithText("Voice").assertIsSelected()
        composeRule.onNodeWithText("Text").assertIsNotSelected()
    }

    /**
     * The row is generated from `ChatsSegment.entries` with `itemShape(index, …)`, so TEXT must sit on the
     * left of VOICE: the same two labels and the same tap behaviour would survive a reversed row, whose
     * rounded ends and left-to-right order would then disagree with the enum the caller persists.
     */
    @Test
    fun segmentsRenderInDeclarationOrderWithTextToTheLeftOfVoice() {
        composeRule.setContent {
            ChatsSegmentSelector(selected = ChatsSegment.TEXT, onSelected = {})
        }

        val textLeft = composeRule.onNodeWithText("Text").getBoundsInRoot().left
        val voiceLeft = composeRule.onNodeWithText("Voice").getBoundsInRoot().left

        assertTrue(
            "TEXT segment must be laid out first: its left edge ($textLeft) should be left of VOICE " +
                "($voiceLeft), matching ChatsSegment.entries order",
            textLeft < voiceLeft,
        )
    }

    /**
     * Re-tapping the selected segment reports it again, once: the component forwards every tap and leaves
     * de-duplication to the caller.
     */
    @Test
    fun tappingTheAlreadySelectedSegmentReportsItAgain() {
        val reported = mutableListOf<ChatsSegment>()
        composeRule.setContent {
            ChatsSegmentSelector(selected = ChatsSegment.TEXT, onSelected = { reported += it })
        }

        composeRule.onNodeWithText("Text").performClick()

        assertEquals(listOf(ChatsSegment.TEXT), reported)
    }
}
