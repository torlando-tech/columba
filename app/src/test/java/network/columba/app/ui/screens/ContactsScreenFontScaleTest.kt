package network.columba.app.ui.screens

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyChild
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToIndex
import network.columba.app.service.RelayInfo
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.TestFactories
import network.columba.app.test.WithFontScale
import network.columba.app.test.assertWithinWindow
import network.columba.app.viewmodel.AnnounceStreamViewModel
import network.columba.app.viewmodel.ContactGroups
import network.columba.app.viewmodel.ContactsState
import network.columba.app.viewmodel.ContactsViewModel
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer C of the UI extraction harness for [ContactsScreen]
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1): reachability at the largest
 * supported font scale.
 *
 * Above the list this screen stacks a top bar, a segmented tab row and - in portrait - a
 * filter-chip LazyRow; at font scale 2 every one of those grows, and the contact rows grow
 * with it. The top-bar add action, the Scaffold FAB and the tab row must stay inside the
 * window no matter how tall the stack above the list gets, and the last contact of the list
 * must remain reachable by scrolling the list itself. Layers A and B run at the default
 * scale, where everything fits, and `assertExists()` happily passes for rows no gesture can
 * bring on screen.
 *
 * The scroller is located by excluding the chip LazyRow (the only other scrollable) rather
 * than by position, so the test keeps scrolling the *list* even if chrome above it gains a
 * row.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ContactsScreenFontScaleTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    @Test
    fun fontScale2_chromeAndFabStayWithinWindow() {
        renderAtFontScale2()

        // Top-bar add entry and the FAB: the two ways to add a contact.
        val addNodes = composeTestRule.onAllNodesWithContentDescription(ADD_CD).fetchSemanticsNodes()
        assertEquals("top bar and FAB must both stay reachable", 2, addNodes.size)
        assertWithinWindow(composeTestRule.onAllNodesWithContentDescription(ADD_CD)[0])
        assertWithinWindow(composeTestRule.onAllNodesWithContentDescription(ADD_CD)[1])
        assertWithinWindow(composeTestRule.onNodeWithText(TAB_LABEL))

        // Portrait at font scale 2 is not compact-height: the filter row stays expanded.
        composeTestRule.onNodeWithContentDescription("Hide filters").assertExists()
        composeTestRule.onNodeWithText("Peers").assertExists()
    }

    @Test
    fun fontScale2_lastContactScrollsIntoWindow() {
        renderAtFontScale2()

        composeTestRule.onNode(listMatcher()).performScrollToIndex(LAST_INDEX)

        composeTestRule.onNodeWithText(LAST_CONTACT).assertIsDisplayed()
        assertWithinWindow(composeTestRule.onNodeWithText(LAST_CONTACT))
    }

    /** The contact list: the scrollable that is not the chip row (which carries "Peers"). */
    private fun listMatcher() = hasScrollAction().and(hasAnyChild(hasText("Peers")).not())

    private fun renderAtFontScale2() {
        val grouped =
            ContactGroups(
                relay = null,
                pinned =
                    listOf(
                        TestFactories.createEnrichedContact(destinationHash = "pin1", displayName = "Pinned One", isPinned = true),
                        TestFactories.createEnrichedContact(destinationHash = "pin2", displayName = "Pinned Two", isPinned = true),
                    ),
                all = (1..3).map { index -> TestFactories.createEnrichedContact(destinationHash = "all$index", displayName = "All $index") },
            )
        composeTestRule.setContent {
            WithFontScale(2f) {
                ContactsScreen(
                    viewModel = createMockContactsViewModel(grouped, contactCount = 5),
                    announceViewModel = createMockAnnounceStreamViewModel(),
                )
            }
        }
        composeTestRule.waitForIdle()
    }

    @Suppress("NoRelaxedMocks") // same boundary the existing ContactsScreenTest fakes
    private fun createMockContactsViewModel(grouped: ContactGroups, contactCount: Int): ContactsViewModel {
        val viewModel = mockk<ContactsViewModel>(relaxed = true)
        every { viewModel.contactsState } returns MutableStateFlow(ContactsState(groupedContacts = grouped))
        every { viewModel.contactCount } returns MutableStateFlow(contactCount)
        every { viewModel.searchQuery } returns MutableStateFlow("")
        every { viewModel.selectedContactTypes } returns MutableStateFlow(emptySet())
        every { viewModel.currentRelayInfo } returns MutableStateFlow<RelayInfo?>(null)
        coEvery { viewModel.decodeQrCode(any()) } returns null
        return viewModel
    }

    @Suppress("NoRelaxedMocks") // only the flows the screen collects are stubbed
    private fun createMockAnnounceStreamViewModel(): AnnounceStreamViewModel {
        val mock = mockk<AnnounceStreamViewModel>(relaxed = true)
        every { mock.isAnnouncing } returns MutableStateFlow(false)
        every { mock.announceSuccess } returns MutableStateFlow(false)
        every { mock.announceError } returns MutableStateFlow(null)
        every { mock.announceCount } returns MutableStateFlow(0)
        return mock
    }

    private companion object {
        const val ADD_CD = "Add contact"

        const val TAB_LABEL = "My Contacts (5)"

        const val LAST_CONTACT = "All 3"

        /** No relay: pinned header, 2 pinned, all-contacts header, 3 all -> last item index 6. */
        const val LAST_INDEX = 6
    }
}
