package network.columba.app.ui.screens

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.material3.windowsizeclass.ExperimentalMaterial3WindowSizeClassApi
import androidx.compose.material3.windowsizeclass.WindowSizeClass
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyChild
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import network.columba.app.service.RelayInfo
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.TestFactories
import network.columba.app.test.assertWithinWindow
import network.columba.app.test.withWindowHeightDp
import network.columba.app.ui.components.LocalWindowSize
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
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1): the short-landscape contract - a
 * 640x320 dp window, the height phone landscape gives you with the navigation bar taken.
 *
 * At 320 dp the window is compact-height, and that is not decoration: `ContactsScreen`
 * defaults `filtersExpanded` from `LocalWindowSize.current.heightSizeClass` - the filter
 * row collapses to a single `Show filters` toggle precisely so the list keeps the height
 * (GH issue #922's pattern, already pinned for `AnnounceStreamScreen`). If a refactor flips
 * that default, the chip row steals the fold and the last contact lands below the visible
 * edge, while every existing assertion at the default viewport stays green. The chrome the
 * screen must keep on screen regardless: the two add-contact entry points and the segmented
 * tab row; the list itself stays scrollable to its last row.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w640dp-h320dp", application = Application::class)
class ContactsScreenLandscapeTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    @Test
    fun shortLandscape_compactDefaultKeepsAllPrimaryActionsWithinWindow() {
        renderInShortLandscape()

        // Landscape default: the filter row is collapsed - the compact-height contract in force.
        composeTestRule.onNodeWithContentDescription("Show filters").assertIsDisplayed()

        val addNodes = composeTestRule.onAllNodesWithContentDescription(ADD_CD).fetchSemanticsNodes()
        assertEquals("top bar and FAB must both stay reachable", 2, addNodes.size)
        assertWithinWindow(composeTestRule.onAllNodesWithContentDescription(ADD_CD)[0])
        assertWithinWindow(composeTestRule.onAllNodesWithContentDescription(ADD_CD)[1])
        assertWithinWindow(composeTestRule.onNodeWithText(TAB_LABEL))
    }

    @Test
    fun shortLandscape_lastContactScrollsIntoWindow() {
        renderInShortLandscape()

        composeTestRule.onNode(listMatcher()).performScrollToIndex(LAST_INDEX)

        composeTestRule.onNodeWithText(LAST_CONTACT).assertIsDisplayed()
        assertWithinWindow(composeTestRule.onNodeWithText(LAST_CONTACT))
    }

    /** The contact list: the scrollable that is not the chip row (which carries "Peers"). */
    private fun listMatcher() = hasScrollAction().and(hasAnyChild(hasText("Peers")).not())

    @OptIn(ExperimentalMaterial3WindowSizeClassApi::class)
    private fun renderInShortLandscape() {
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
            withWindowHeightDp(WINDOW_HEIGHT_DP) {
                // Same classification MainActivity applies to the real window, so the screen
                // sees compact height here exactly as it would on a rotated phone.
                CompositionLocalProvider(
                    LocalWindowSize provides WindowSizeClass.calculateFromSize(DpSize(640.dp, WINDOW_HEIGHT_DP.dp)),
                ) {
                    ContactsScreen(
                        viewModel = createMockContactsViewModel(grouped, contactCount = 5),
                        announceViewModel = createMockAnnounceStreamViewModel(),
                    )
                }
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
        const val WINDOW_HEIGHT_DP = 320

        const val ADD_CD = "Add contact"

        const val TAB_LABEL = "My Contacts (5)"

        const val LAST_CONTACT = "All 3"

        /** No relay: pinned header, 2 pinned, all-contacts header, 3 all -> last item index 6. */
        const val LAST_INDEX = 6
    }
}
