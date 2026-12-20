package network.columba.app.ui.screens

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import network.columba.app.test.RegisterComponentActivityRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B (interaction contract) for [ConversationContextMenu]: Robolectric over the real production
 * composable (`ChatsScreen.kt:1034-1161`), faked only at its seams — a long-pressed card's menu holds no
 * state and calls nothing but `onSaveToContacts` / `onRemoveFromContacts` / `onMarkAsUnread` /
 * `onDeleteConversation` / `onViewDetails` / `onLocateOnMap` / `onDismiss`. `ChatsScreenTest` already pins
 * the expanded item list, both save/remove labels and the happy path of save, remove, mark-unread,
 * view-details and delete.
 *
 * The claims added here are the ones those tests cannot see:
 *
 *  - `expanded` gates the whole menu (`:1048-1053`): every existing assertion passes `expanded = true`, so
 *    a refactor that renders the `DropdownMenuItem`s outside the menu — or that ignores the flag — would
 *    leave a permanently open menu and a green suite;
 *  - `hasLocation` / `onLocateOnMap` (`:1106-1121`) are untested elsewhere for this menu, in either
 *    direction: the row appears only for a conversation whose peer has a known location, and its tap must
 *    raise `onLocateOnMap` alone;
 *  - `onBlockUser` (`:1143-1159`) is only ever reached through the whole screen in the existing suite, so
 *    nothing pins that the component's own `onBlockUser` parameter is what the row calls — a menu wired to
 *    a captured local instead of the parameter would break extraction while the screen tests kept passing;
 *  - the save/remove branch inside the first row's `onClick` (`:1067-1073`) routes by `isSaved`: tapping
 *    the row of a saved conversation must reach `onRemoveFromContacts` and never `onSaveToContacts`, which
 *    is the direction a label-only test cannot distinguish.
 *
 * `onDismiss` is deliberately not asserted: it is raised by Material3's popup scrim or system back, both
 * of which belong to the `DropdownMenu` implementation, so asserting it would pin the library rather than
 * this composable.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ConversationContextMenuTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    /** Every sink the menu can raise, counted separately so one cross-wired tap cannot hide in a total. */
    private class Recorder {
        var saves = 0
        var removes = 0
        var marksUnread = 0
        var deletes = 0
        var views = 0
        var locates = 0
        var blocks = 0
        var dismisses = 0
    }

    /** With `expanded = false` the composable renders nothing at all, so a closed menu leaves no rows. */
    @Test
    fun collapsedMenuComposesNoItemsAtAll() {
        renderMenu(expanded = false, recorder = Recorder())

        composeRule.onNodeWithText("Save to Contacts").assertDoesNotExist()
        composeRule.onNodeWithText("Mark as Unread").assertDoesNotExist()
        composeRule.onNodeWithText("Delete Conversation").assertDoesNotExist()
        composeRule.onNodeWithText("Block User").assertDoesNotExist()
    }

    /**
     * The destructive block row belongs to `onBlockUser` and to no other sink: the Chats screen opens a
     * confirmation dialog from it, so a tap that also deleted the conversation would destroy the history
     * the user was only meaning to block.
     */
    @Test
    fun blockUserRowFiresBlockAndNoOtherSink() {
        val recorder = Recorder()
        renderMenu(expanded = true, recorder = recorder)

        composeRule.onNodeWithText("Block User").assertIsDisplayed().performClick()

        assertEquals(1, recorder.blocks)
        assertEquals(0, recorder.deletes)
        assertEquals(0, recorder.saves)
        assertEquals(0, recorder.removes)
        assertEquals(0, recorder.marksUnread)
        assertEquals(0, recorder.views)
        assertEquals(0, recorder.locates)
        assertEquals(0, recorder.dismisses)
    }

    /**
     * A conversation with a known location gets the map route, and its tap raises `onLocateOnMap` alone
     * (`:1106-1121`).
     */
    @Test
    fun conversationWithLocationGetsTheMapRouteAndItFiresNoOtherSink() {
        val recorder = Recorder()
        renderMenu(expanded = true, hasLocation = true, recorder = recorder)

        composeRule.onNodeWithText("Locate on Map").assertIsDisplayed().performClick()

        assertEquals(1, recorder.locates)
        assertEquals(0, recorder.blocks)
        assertEquals(0, recorder.deletes)
        assertEquals(0, recorder.saves)
        assertEquals(0, recorder.removes)
        assertEquals(0, recorder.views)
        assertEquals(0, recorder.dismisses)
    }

    /** The default is no location (`:1044`), and for that caller the map row must not exist. */
    @Test
    fun conversationWithoutLocationGetsNoMapRoute() {
        renderMenu(expanded = true, recorder = Recorder())

        composeRule.onNodeWithText("Locate on Map").assertDoesNotExist()
    }

    /**
     * The first row's `onClick` branches on `isSaved`: for a saved conversation the same physical row that
     * read "Save to Contacts" for an unsaved one now reads "Remove from Contacts" and must reach
     * `onRemoveFromContacts` only. Pinning the other sink at zero is what stops an extraction from calling
     * both, or from keeping the label branch and dropping the routing branch.
     */
    @Test
    fun savedConversationRowRoutesToRemoveAndNeverToSave() {
        val recorder = Recorder()
        renderMenu(expanded = true, isSaved = true, recorder = recorder)

        composeRule.onNodeWithText("Remove from Contacts").assertIsDisplayed().performClick()

        assertEquals(1, recorder.removes)
        assertEquals(0, recorder.saves)
        assertEquals(0, recorder.blocks)
        assertEquals(0, recorder.deletes)
    }

    private fun renderMenu(
        expanded: Boolean,
        recorder: Recorder,
        isSaved: Boolean = false,
        hasLocation: Boolean = false,
    ) {
        composeRule.setContent {
            ConversationContextMenu(
                expanded = expanded,
                onDismiss = { recorder.dismisses++ },
                isSaved = isSaved,
                onSaveToContacts = { recorder.saves++ },
                onRemoveFromContacts = { recorder.removes++ },
                onMarkAsUnread = { recorder.marksUnread++ },
                onDeleteConversation = { recorder.deletes++ },
                onViewDetails = { recorder.views++ },
                hasLocation = hasLocation,
                onLocateOnMap = { recorder.locates++ },
                onBlockUser = { recorder.blocks++ },
            )
        }
    }
}
