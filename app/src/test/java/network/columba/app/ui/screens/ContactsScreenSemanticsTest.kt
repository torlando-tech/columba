package network.columba.app.ui.screens

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasAnyChild
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import network.columba.app.service.RelayInfo
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.TestFactories
import network.columba.app.test.snapshotAllWindows
import network.columba.app.viewmodel.AnnounceStreamViewModel
import network.columba.app.viewmodel.ContactGroups
import network.columba.app.viewmodel.ContactsState
import network.columba.app.viewmodel.ContactsViewModel
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Layer A of the UI extraction harness for [ContactsScreen]
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1): the accessibility tree of the whole
 * screen as committed text, one golden per top-level state the screen can be in.
 *
 * `ContactsScreenTest` asserts individual nodes exist ("Alice is displayed", "the sheet
 * appeared") but never the tree those assertions live in. On this screen that is almost the
 * whole contract: the section labels (`MY RELAY` / `PINNED` / `ALL CONTACTS`) are the only
 * thing separating a relay, a favourite and the rest for a screen reader, the segmented tab
 * row is the only way to reach the Network tab, and every icon in a [ContactListItem] passes
 * `contentDescription = null` - a contact row's meaning is its text list alone. A refactor
 * that merges the section headers, renames a tab or drops the search/filter chrome keeps
 * every existing assertion green while the tab becomes an unlabelled pile of rows.
 *
 * The goldens are the screen's mutually exclusive `when` branches over
 * `contactsState` (loading, empty, list) plus the add-contact sheet - the one modal the
 * screen itself owns - rendered over the list state.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ContactsScreenSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    @Test
    fun loading_recordsSpinnerTreeWithoutSectionsOrFabActions() {
        render(isLoading = true)

        val tree = screenTree()
        assertSemanticsSnapshot(
            name = "ContactsScreen-loading",
            state = "first frame with no contacts yet: spinner message, tab row, no list",
            tree = tree,
        )
        assertTrue(
            "the loading branch must say what it is doing:\n$tree",
            tree.contains("Text = '[Loading contacts...]'"),
        )
        for (absent in listOf("MY RELAY", "PINNED", "ALL CONTACTS", "No contacts yet")) {
            assertTrue(
                "the loading state must not pre-announce the state it replaces ($absent):\n$tree",
                !tree.contains(absent),
            )
        }
    }

    @Test
    fun empty_recordsEmptyAddressBookWithAddChrome() {
        render()

        val tree = screenTree()
        assertSemanticsSnapshot(
            name = "ContactsScreen-empty",
            state = "loaded, no contacts: empty-address-book copy plus the add-contact entry points",
            tree = tree,
        )
        for (expected in EMPTY_STRINGS) {
            assertTrue("screen node missing from the accessibility tree: $expected\n$tree", tree.contains(expected))
        }
    }

    @Test
    fun populated_recordsRelayPinnedAndAllSections() {
        render(
            groupedContacts =
                ContactGroups(
                    relay =
                        TestFactories.createEnrichedContact(
                            destinationHash = "relay1",
                            displayName = "Relay One",
                            isMyRelay = true,
                        ),
                    pinned =
                        listOf(
                            TestFactories.createEnrichedContact(
                                destinationHash = "pin1",
                                displayName = "Pinned One",
                                isPinned = true,
                            ),
                        ),
                    all =
                        listOf(
                            TestFactories.createEnrichedContact(
                                destinationHash = "all1",
                                displayName = "All One",
                            ),
                        ),
                ),
            contactCount = 3,
        )

        val tree = screenTree()
        assertSemanticsSnapshot(
            name = "ContactsScreen-populated",
            state = "relay section, tabs and filter chrome above the list (list viewport top)",
            tree = tree,
        )
        for (expected in POPULATED_TOP_STRINGS) {
            assertTrue("screen node missing from the accessibility tree: $expected\n$tree", tree.contains(expected))
        }

        // The LazyColumn composes only what fits the window: the pinned and all-contacts
        // sections exist (rowCount) but land below the fold, so the tail is snapshotted
        // after scrolling - the same scroll every reader must perform to reach them.
        composeTestRule
            .onNode(hasScrollAction().and(hasAnyChild(hasText("Peers")).not()))
            .performScrollToIndex(LAST_INDEX)
        val scrolled = screenTree()
        assertSemanticsSnapshot(
            name = "ContactsScreen-populatedScrolled",
            state = "same list scrolled to its last row: pinned and all-contacts sections",
            tree = scrolled,
        )
        for (expected in POPULATED_BOTTOM_STRINGS) {
            assertTrue("list tail missing from the scrolled tree: $expected\n$scrolled", scrolled.contains(expected))
        }
    }

    @Test
    fun addSheetOpen_recordsSheetOverTheList() {
        render(
            groupedContacts =
                ContactGroups(
                    relay = null,
                    pinned = emptyList(),
                    all = listOf(TestFactories.createEnrichedContact(displayName = "All One")),
                ),
            contactCount = 1,
        )
        composeTestRule.onAllNodesWithContentDescription("Add contact")[0].performClick()
        composeTestRule.waitForIdle()

        val tree = screenTree()
        assertSemanticsSnapshot(
            name = "ContactsScreen-addSheetOpen",
            state = "add-contact sheet over a one-contact list: both acquisition paths as text rows",
            tree = tree,
        )
        for (expected in ADD_SHEET_STRINGS) {
            assertTrue("sheet node missing from the accessibility tree: $expected\n$tree", tree.contains(expected))
        }
    }

    // ========== Helpers ==========

    private fun render(
        groupedContacts: ContactGroups = ContactGroups(null, emptyList(), emptyList()),
        contactCount: Int = 0,
        isLoading: Boolean = false,
    ) {
        composeTestRule.setContent {
            ContactsScreen(
                viewModel = createMockContactsViewModel(groupedContacts, contactCount, isLoading),
                announceViewModel = createMockAnnounceStreamViewModel(),
            )
        }
        composeTestRule.waitForIdle()
    }

    @Suppress("NoRelaxedMocks") // same fixture as ContactsScreenTest: the VM surface here is far wider than what the goldens touch
    private fun createMockContactsViewModel(
        groupedContacts: ContactGroups,
        contactCount: Int,
        isLoading: Boolean,
    ): ContactsViewModel {
        val viewModel = mockk<ContactsViewModel>(relaxed = true)
        every { viewModel.contactsState } returns
            MutableStateFlow(ContactsState(groupedContacts = groupedContacts, isLoading = isLoading))
        every { viewModel.contactCount } returns MutableStateFlow(contactCount)
        every { viewModel.searchQuery } returns MutableStateFlow("")
        every { viewModel.selectedContactTypes } returns MutableStateFlow(emptySet())
        every { viewModel.currentRelayInfo } returns MutableStateFlow<RelayInfo?>(null)
        coEvery { viewModel.decodeQrCode(any()) } returns null
        return viewModel
    }

    @Suppress("NoRelaxedMocks") // same boundary the existing ContactsScreenTest fakes; only the flows the screen collects are stubbed
    private fun createMockAnnounceStreamViewModel(): AnnounceStreamViewModel {
        val mock = mockk<AnnounceStreamViewModel>(relaxed = true)
        every { mock.isAnnouncing } returns MutableStateFlow(false)
        every { mock.announceSuccess } returns MutableStateFlow(false)
        every { mock.announceError } returns MutableStateFlow(null)
        every { mock.announceCount } returns MutableStateFlow(0)
        every { mock.selectedNodeTypes } returns MutableStateFlow(emptySet())
        every { mock.showAudioAnnounces } returns MutableStateFlow(true)
        every { mock.searchQuery } returns MutableStateFlow("")
        return mock
    }

    /** The merged tree, including the sheet window - what a screen reader actually walks. */
    private fun screenTree(): String = composeTestRule.snapshotAllWindows()

    private fun assertSemanticsSnapshot(
        name: String,
        state: String,
        tree: String,
    ) {
        val file = File(semanticsDir(), "$name.txt")
        val rendered = "# $state\n${tree.trim()}\n"
        if (!file.exists()) {
            file.parentFile?.mkdirs()
            file.writeText(rendered)
            throw AssertionError(
                "Recorded new semantics snapshot ${file.path}. Review that it carries the " +
                    "texts, click labels and states you expect, then re-run.",
            )
        }
        assertEquals(
            "Semantics drift in $name (recorded in ${file.path}; re-record only for an " +
                "intentional change):\n$rendered",
            file.readText(),
            rendered,
        )
    }

    private fun semanticsDir(): File {
        var dir = File("").absoluteFile
        while (dir.parentFile != null && !File(dir, "settings.gradle.kts").exists()) {
            dir = dir.parentFile
        }
        return File(dir, "app/src/test/resources/semantics")
    }

    private companion object {
        /**
         * Title + tab row + the empty copy + both add entry points; a screen reader must be
         * able to learn the tab is empty *and* start adding from the same tree.
         */
        val EMPTY_STRINGS =
            listOf(
                "Text = '[Contacts]'",
                "Text = '[My Contacts (0)]'",
                "Text = '[No contacts yet]'",
                "ContentDescription = '[Add contact]'",
            )

        /** What the unscrolled window must carry: the relay section and the tab row. */
        val POPULATED_TOP_STRINGS =
            listOf(
                "MY RELAY",
                "Relay One",
                "Text = '[My Contacts (3)]'",
            )

        /**
         * What must appear once the reader scrolls to the list tail. Only the tail is
         * asserted: the LazyColumn composes a couple of rows, so the pinned section has
         * recycled out by the time the last row is on screen (the golden shows it).
         */
        val POPULATED_BOTTOM_STRINGS =
            listOf(
                "ALL CONTACTS",
                "All One",
            )

        /** relay header, relay, pinned header, pinned, all header, all -> last item index 5. */
        const val LAST_INDEX = 5

        /** The sheet's acquisition paths as plain text rows - no icons carry their meaning. */
        val ADD_SHEET_STRINGS =
            listOf(
                "Add Contact",
                "Scan QR Code",
                "Manual Entry",
            )
    }
}
