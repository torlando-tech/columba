package network.columba.app.ui.components

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import network.columba.app.ui.R
import network.columba.app.test.RegisterComponentActivityRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B (interaction contract) for [InlineReactionBar], mounted alone rather than through
 * `MessagingScreen` (issue 161, `plan-harness.md` §1).
 *
 * The bar is a fixed set of quick reactions plus one "+" button, so the contract worth pinning is
 * that it is exactly that set — one control per entry of the reaction list, in the list's own
 * order — and that a tap hands back the emoji it showed, never its neighbour.
 * `ReactionComponentsTest` covers one tap on one emoji and that "+" requests the full picker; the
 * size of the set, the rendered order, and "only the tapped callback fires" were uncovered.
 *
 * Haptic feedback is deliberately not asserted: it has no semantics node, and pinning it would
 * need a fake `LocalHapticFeedback`, which plan §0.5 forbids on the surface under test.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    // Six 48dp emoji buttons plus the "+" button exceed the default 320dp Robolectric screen, so
    // the bar would be clipped and its left-to-right order unreadable. Same qualifier as
    // ReactionComponentsTest, which renders the same bars.
    qualifiers = "w480dp-h1040dp-xxxhdpi",
)
class InlineReactionBarTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private val selected = mutableListOf<String>()
    private var fullPickerRequests = 0

    @Test
    fun quickRowOffersOneControlPerReactionPlusTheMoreButton() {
        mountBar()

        assertEquals(
            "every quick reaction and the + button must be exactly one tappable control each",
            REACTION_EMOJIS.size + 1,
            composeRule.onAllNodes(hasClickAction()).fetchSemanticsNodes().size,
        )
        composeRule.onAllNodesWithContentDescription(resText(R.string.reaction_more_emojis)).assertCountEquals(1)
        REACTION_EMOJIS.forEach { emoji -> composeRule.onNodeWithText(emoji).assertIsDisplayed() }
    }

    @Test
    fun tappingEachQuickReaction_handsBackTheEmojiItShowed() {
        mountBar()

        REACTION_EMOJIS.forEach { emoji -> composeRule.onNodeWithText(emoji).performClick() }

        assertEquals(
            "a tap must report the emoji on the button that was tapped, in tap order",
            REACTION_EMOJIS,
            selected,
        )
        assertEquals("tapping a quick reaction must not also open the full picker", 0, fullPickerRequests)
    }

    @Test
    fun quickReactionsLayOutInTheOrderOfTheReactionList() {
        mountBar()

        val centers =
            REACTION_EMOJIS.map { emoji ->
                composeRule.onNodeWithText(emoji).fetchSemanticsNode().boundsInRoot.center.x
            }
        for (i in 1 until centers.size) {
            assertTrue(
                "${REACTION_EMOJIS[i]} sits at x=${centers[i]}, left of ${REACTION_EMOJIS[i - 1]} at " +
                    "${centers[i - 1]}: the bar renders reactions in another order than the list",
                centers[i] > centers[i - 1],
            )
        }
    }

    @Test
    fun oneTapOnOneReaction_firesThatReactionOnceAndNothingElse() {
        mountBar()

        composeRule.onNodeWithText(HEART).performClick()
        composeRule.waitForIdle()

        assertEquals(listOf(HEART), selected)
        assertEquals(0, fullPickerRequests)
    }

    @Test
    fun moreEmojisButton_opensTheFullPickerAndSelectsNothing() {
        mountBar()

        composeRule.onNodeWithContentDescription(resText(R.string.reaction_more_emojis)).performClick()
        composeRule.waitForIdle()

        assertEquals("the + button must request the tray exactly once", 1, fullPickerRequests)
        assertEquals("the + button is not itself a reaction", emptyList<String>(), selected)
    }

    private fun mountBar() {
        composeRule.setContent {
            MaterialTheme {
                InlineReactionBar(
                    onReactionSelected = { selected += it },
                    onShowFullPicker = { fullPickerRequests++ },
                )
            }
        }
        composeRule.waitForIdle()
    }

    private fun resText(id: Int): String = ApplicationProvider.getApplicationContext<Application>().getString(id)

    private companion object {
        const val HEART = "\u2764\uFE0F"
    }
}
