package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import network.columba.app.data.repository.Conversation
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.TestFactories
import network.columba.app.ui.model.ChatCardThreadsUi
import network.columba.app.ui.model.ThreadMainRowUi
import network.columba.app.ui.model.ThreadRowUi
import network.columba.app.ui.model.ThreadSheetUiState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B (interaction contract) for [ConversationCard]: Robolectric over the real production composable
 * (`ChatsScreen.kt:709-980`), faked only at its seams — the card reads its conversation and an optional
 * [ChatCardThreadsUi] and does nothing but call `onClick`, `onLongPress`, `onStarClick`,
 * `onToggleExpand`, `onThreadRowClick(threadIdHex)` and `onViewAllThreads`.
 * `ChatsScreenTest` already pins the name, preview, unread badge and cap, the saved star's two content
 * descriptions and its non-leak into the card click, the long press, Main's own preview inside the
 * expanded card, the automatic thread title, that only unarchived threads are counted, and the
 * archive-only row's sheet/collapse routing.
 *
 * The six claims added here are the ones that carry a payload rather than a label, i.e. exactly what a
 * `:ui` extraction can lose while every existing assertion stays green:
 *
 *  - a draft replaces the stored preview instead of appending to it, and is one composed string with the
 *    localized `Draft: ` prefix (`:814-841`) — dropping either half shows a misleading or unlabelled row;
 *  - a thread row hands over **its own** `threadIdHex`, once, and nothing else (`:897-905`); the id is the
 *    only argument, so a card that passed the position, the title, or the conversation hash would open the
 *    wrong thread;
 *  - expansion shows at most two thread rows and the overflow is the `View all (N)` button, which belongs
 *    to `onViewAllThreads` and not to any thread (`:906-916`);
 *  - collapsed, the count row is the toggle (`:930-934`) — the same row that, archive-only, opens the
 *    sheet instead;
 *  - the Main row inside an expanded card is the *conversation* click, not a thread click (`:888-896`);
 *  - a thread bundle whose sheet is empty renders no toggle row at all (`:881`), so a conversation with no
 *    threads has no dead control on it.
 *
 * Cards are rendered inside a scrolling column and every node is scrolled into the rig's phone-sized
 * viewport before it is asserted or tapped, because an injected tap below the fold is a no-op there
 * (finding `robolectric-verticalscroll-scroll-execution.md`); that way a control that drifted out of
 * frame fails on the assertion instead of silently doing nothing.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ConversationCardTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    /** Every sink the card raises; [threadClicks] records the argument it hands over. */
    private class Recorder {
        var cardClicks = 0
        var longPresses = 0
        var starClicks = 0
        var toggles = 0
        var viewAll = 0
        val threadClicks = mutableListOf<String>()
    }

    /**
     * `draftText != null` swaps the preview for the italic draft line and nothing else: the stored
     * `lastMessage` must not also render, and the draft must carry the localized prefix so the row cannot
     * be mistaken for a delivered message.
     */
    @Test
    fun draftReplacesTheStoredPreviewWithItsOwnPrefixedLine() {
        renderCard(
            conversation = TestFactories.createConversation(lastMessage = "the delivered last message"),
            draftText = "unsent half a sentence",
        )

        composeRule.onNodeWithText("Draft: unsent half a sentence", substring = false).intoView()
        composeRule.onNodeWithText("the delivered last message").assertDoesNotExist()
    }

    /**
     * Tapping a thread row hands over that row's `threadIdHex` and nothing else — no card open, no
     * collapse, no jump to the sheet. The id is the only thing the caller can act on, so this is where a
     * card that swapped two rows' ids, or reused the conversation's hash, becomes visible.
     */
    @Test
    fun expandedThreadRowHandsOverItsOwnThreadIdAndFiresNoOtherSink() {
        val recorder = Recorder()
        renderCard(
            threadsUi =
                threads(
                    thread(idSuffix = "01", title = "First thread", preview = "preview of the first"),
                    thread(idSuffix = "02", title = "Second thread", preview = "preview of the second"),
                ),
            isExpanded = true,
            recorder = recorder,
        )
        composeRule.onNodeWithText("preview of the second").intoView().performClick()

        assertEquals(listOf("00000000000000000000000000000002"), recorder.threadClicks)
        assertEquals(0, recorder.cardClicks)
        assertEquals(0, recorder.toggles)
        assertEquals(0, recorder.viewAll)
        assertEquals(0, recorder.starClicks)
        assertEquals(0, recorder.longPresses)
    }

    /**
     * The expanded card reveals two thread rows (`nonArchived.take(2)`) and hands the rest to
     * `View all (3)` (`:897-916`): the third row must not be composed, and the button must open the sheet
     * rather than opening a thread or toggling the card.
     */
    @Test
    fun expandedCardShowsTwoThreadRowsAndRoutesTheOverflowToTheSheet() {
        val recorder = Recorder()
        renderCard(
            threadsUi =
                threads(
                    thread(idSuffix = "01", title = "First thread", preview = "preview of the first"),
                    thread(idSuffix = "02", title = "Second thread", preview = "preview of the second"),
                    thread(idSuffix = "03", title = "Third thread", preview = "preview of the third"),
                ),
            isExpanded = true,
            recorder = recorder,
        )

        composeRule.onNodeWithText("preview of the second").intoView()
        composeRule.onNodeWithText("preview of the third").assertDoesNotExist()

        composeRule.onNodeWithText("View all (3)").intoView().performClick()

        assertEquals(1, recorder.viewAll)
        assertEquals(emptyList<String>(), recorder.threadClicks)
        assertEquals(0, recorder.toggles)
        assertEquals(0, recorder.cardClicks)
    }

    /**
     * Collapsed with unarchived threads, the count row is the expander: it raises `onToggleExpand` alone
     * (the expand icon's description says so), and never `onViewAllThreads` — the sheet and the inline
     * rows are different destinations and the row is the only way to reach either from here.
     */
    @Test
    fun collapsedCountRowTogglesExpansionAndNeverOpensTheSheet() {
        val recorder = Recorder()
        renderCard(
            threadsUi = threads(thread(idSuffix = "01", title = "First thread", preview = "preview of the first")),
            recorder = recorder,
        )

        composeRule.onNodeWithText("1 thread").intoView().performClick()
        composeRule.onNodeWithContentDescription("Show threads").assertIsDisplayed()

        assertEquals(1, recorder.toggles)
        assertEquals(0, recorder.viewAll)
        assertEquals(0, recorder.cardClicks)
        assertEquals(emptyList<String>(), recorder.threadClicks)
    }

    /**
     * The expanded card's first row is Main, and Main is the conversation: its tap must land on the
     * card's own `onClick` (which the Chats screen turns into "open this conversation") and must not be
     * recorded as a thread tap with the Main row's id.
     */
    @Test
    fun expandedMainRowOpensTheConversationInsteadOfAThread() {
        val recorder = Recorder()
        renderCard(
            threadsUi = threads(thread(idSuffix = "01", title = "First thread", preview = "preview of the first")),
            isExpanded = true,
            recorder = recorder,
        )

        composeRule.onNodeWithText("Main conversation").intoView().performClick()

        assertEquals(1, recorder.cardClicks)
        assertEquals(emptyList<String>(), recorder.threadClicks)
        assertEquals(0, recorder.toggles)
        assertEquals(0, recorder.viewAll)
    }

    /**
     * A thread bundle whose sheet holds nothing adds no divider, no rows and no toggle (`:881`): the
     * caller passes the same [ChatCardThreadsUi] type for a conversation that has never seen a thread, and
     * the guard — not an empty label — is what keeps that card identical to a threadless one.
     */
    @Test
    fun emptyThreadSheetAddsNoToggleRowToTheCard() {
        renderCard(conversation = TestFactories.createConversation(peerName = "Ada"), threadsUi = ChatCardThreadsUi())

        composeRule.onNodeWithContentDescription("Show threads").assertDoesNotExist()
        composeRule.onNodeWithText("0 threads").assertDoesNotExist()
        composeRule.onNodeWithText("Ada").assertIsDisplayed()
    }

    private fun renderCard(
        conversation: Conversation = TestFactories.createConversation(),
        draftText: String? = null,
        threadsUi: ChatCardThreadsUi? = null,
        isExpanded: Boolean = false,
        recorder: Recorder = Recorder(),
    ) {
        composeRule.setContent {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                ConversationCard(
                    conversation = conversation,
                    draftText = draftText,
                    threadsUi = threadsUi,
                    isExpanded = isExpanded,
                    onClick = { recorder.cardClicks++ },
                    onLongPress = { recorder.longPresses++ },
                    onStarClick = { recorder.starClicks++ },
                    onToggleExpand = { recorder.toggles++ },
                    onThreadRowClick = { recorder.threadClicks += it },
                    onViewAllThreads = { recorder.viewAll++ },
                )
            }
        }
    }

    private fun threads(
        vararg active: ThreadRowUi,
        main: ThreadMainRowUi = ThreadMainRowUi(preview = "main line preview", timestamp = 2_000L, unreadCount = 0),
    ) = ChatCardThreadsUi(ThreadSheetUiState(active = active.toList(), main = main))

    private fun thread(
        idSuffix: String,
        title: String,
        preview: String,
    ) = ThreadRowUi(
        threadIdHex = idSuffix.padStart(32, '0'),
        title = title,
        autoTitle = null,
        preview = preview,
        timestamp = 1_000L,
        unreadCount = 0,
    )

    /** Bring this node into the rig's viewport and require it painted before it is tapped or asserted. */
    private fun SemanticsNodeInteraction.intoView(): SemanticsNodeInteraction {
        performScrollTo()
        composeRule.waitForIdle()
        return assertIsDisplayed()
    }
}
