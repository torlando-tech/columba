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
 * Layer B (interaction contract) for [ContactContextMenu]: Robolectric over the real production
 * composable (`ContactsScreen.kt:1306-1411`), faked only at its seams — a long-pressed row's menu has
 * no state and no ViewModel of its own, so its entire observable effect is which of `onPin`,
 * `onEditNickname`, `onViewDetails`, `onRemove`, `onLocateOnMap` and `onDismiss` the tap lands on.
 * `ContactsScreenTest` already pins the fully-expanded item list, the pin/unpin and remove/unset label
 * swaps, and the happy path of `onPin` / `onEditNickname` / `onViewDetails` / `onRemove`.
 *
 * The gaps pinned here are the two the extraction can break without any existing assertion moving:
 *
 *  - `expanded` is the menu's only visibility switch. With `expanded = false` the composable still
 *    enters composition, so a refactor that renders the items unconditionally (or hoists them out of the
 *    `DropdownMenu` into the row) leaves every existing test — which always passes `expanded = true` —
 *    green while the app shows a menu that never goes away.
 *  - `hasLocation` / `onLocateOnMap` (`:1358-1373`) are not covered anywhere else in the suite: the item
 *    must appear only for a contact with a known location, and its tap must reach `onLocateOnMap` alone.
 *
 * The relay case is re-pinned as a *routing* claim rather than a label claim: renaming the destructive
 * item to "Unset as Relay" must not move it off `onRemove` or onto any of the other four sinks, since
 * the Contacts screen treats both labels as the same confirm-and-delete flow.
 *
 * `onDismiss` is deliberately not asserted: the only way to raise it is M3's own popup scrim or system
 * back, neither of which this composable implements, so a test could only be pinning Material3.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ContactContextMenuTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    /** Every sink the menu can raise, counted independently so a cross-wired tap is visible. */
    private class Recorder {
        var pins = 0
        var edits = 0
        var views = 0
        var removes = 0
        var locates = 0
        var dismisses = 0
    }

    /** `expanded = false` composes nothing: the row's long-press must not leave a menu behind. */
    @Test
    fun collapsedMenuComposesNoItemsAtAll() {
        renderMenu(expanded = false, recorder = Recorder())

        composeRule.onNodeWithText("Pin Contact").assertDoesNotExist()
        composeRule.onNodeWithText("View Peer Details").assertDoesNotExist()
        composeRule.onNodeWithText("Edit Nickname").assertDoesNotExist()
        composeRule.onNodeWithText("Remove from Contacts").assertDoesNotExist()
    }

    /**
     * A contact with a known location gets the map route, and tapping it raises `onLocateOnMap` and
     * nothing else — the map screen is opened from that callback alone, so a tap that also pinned or
     * removed the contact would navigate and mutate at once.
     */
    @Test
    fun contactWithLocationGetsTheMapRouteAndItFiresNoOtherSink() {
        val recorder = Recorder()
        renderMenu(expanded = true, hasLocation = true, recorder = recorder)

        composeRule.onNodeWithText("Locate on Map").assertIsDisplayed().performClick()

        assertEquals(1, recorder.locates)
        assertEquals(0, recorder.pins)
        assertEquals(0, recorder.edits)
        assertEquals(0, recorder.views)
        assertEquals(0, recorder.removes)
        assertEquals(0, recorder.dismisses)
    }

    /**
     * The default for `hasLocation` is false (`:1317`), and the vast majority of contacts have no
     * location: an unconditional item would put a dead route on every menu, so the item's absence is the
     * contract for that caller, not an untested accident.
     */
    @Test
    fun contactWithoutLocationGetsNoMapRoute() {
        renderMenu(expanded = true, recorder = Recorder())

        composeRule.onNodeWithText("Locate on Map").assertDoesNotExist()
    }

    /**
     * For a relay the destructive row reads "Unset as Relay" and "Remove from Contacts" is gone, but the
     * tap still belongs to `onRemove` (`:1394-1409`) — the label swap lives in the `Text`, not in the
     * `onClick`, and a menu that swapped the sink along with the label would silently delete or keep the
     * relay depending on which wording the caller rendered.
     */
    @Test
    fun relayContactRenamedDestructiveItemStillRoutesToRemove() {
        val recorder = Recorder()
        renderMenu(expanded = true, isRelay = true, recorder = recorder)

        composeRule.onNodeWithText("Unset as Relay").assertIsDisplayed().performClick()
        composeRule.onNodeWithText("Remove from Contacts").assertDoesNotExist()

        assertEquals(1, recorder.removes)
        assertEquals(0, recorder.pins)
        assertEquals(0, recorder.edits)
        assertEquals(0, recorder.views)
        assertEquals(0, recorder.locates)
    }

    private fun renderMenu(
        expanded: Boolean,
        recorder: Recorder,
        isPinned: Boolean = false,
        isRelay: Boolean = false,
        hasLocation: Boolean = false,
    ) {
        composeRule.setContent {
            ContactContextMenu(
                expanded = expanded,
                onDismiss = { recorder.dismisses++ },
                isPinned = isPinned,
                isRelay = isRelay,
                contactName = "Relay One",
                onPin = { recorder.pins++ },
                onEditNickname = { recorder.edits++ },
                onViewDetails = { recorder.views++ },
                onRemove = { recorder.removes++ },
                hasLocation = hasLocation,
                onLocateOnMap = { recorder.locates++ },
            )
        }
    }
}
