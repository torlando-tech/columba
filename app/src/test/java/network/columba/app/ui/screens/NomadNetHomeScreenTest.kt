package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.core.content.pm.ShortcutManagerCompat
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import network.columba.app.nomadnet.DEFAULT_PAGE_PATH
import network.columba.app.nomadnet.NomadNetSavedSite
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.viewmodel.NomadNetSitesViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B for the NomadNet tab home ([NomadNetHomeScreen], issue 090).
 *
 * The first four tests pin the saved-sites row menu in isolation: every action is reachable
 * and fires exactly once. The rest render the whole screen over a strict-mocked
 * [NomadNetSitesViewModel] — the screen's only seam, exposed as a default `hiltViewModel()`
 * parameter, so the production composable is what runs — and pin its callbacks, the guarded
 * address parse, the Continue fallback path and the remove/undo round trip.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class NomadNetHomeScreenTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private var opened = 0
    private var pinned = 0
    private var removed = 0

    @Test
    fun menuListsOpenAddToHomeScreenAndRemove() {
        composeRule.setContent { Menu() }

        composeRule.onNodeWithText("Open").assertIsDisplayed()
        composeRule.onNodeWithText("Add to home screen").assertIsDisplayed()
        composeRule.onNodeWithText("Remove").assertIsDisplayed()
    }

    @Test
    fun openingAPageInvokesOnlyTheOpenCallback() {
        composeRule.setContent { Menu() }

        composeRule.onNodeWithText("Open").performClick()

        assertEquals(1, opened)
        assertEquals(0, pinned)
        assertEquals(0, removed)
    }

    @Test
    fun pinningAPageInvokesOnlyThePinCallback() {
        composeRule.setContent { Menu() }

        composeRule.onNodeWithText("Add to home screen").performClick()

        assertEquals(0, opened)
        assertEquals(1, pinned)
        assertEquals(0, removed)
    }

    @Test
    fun removingAPageInvokesOnlyTheRemoveCallback() {
        composeRule.setContent { Menu() }

        composeRule.onNodeWithText("Remove").performClick()

        assertEquals(0, opened)
        assertEquals(0, pinned)
        assertEquals(1, removed)
    }

    // ---- Screen-level contract (issue 090) -------------------------------------------------
    //
    // Everything above exercises the menu with hand-rolled counters; none of it renders the
    // screen. The tests below do, and they capture what the navigation callbacks are handed,
    // because the tab home exists to turn a tap or a typed address into an `onOpenPage` /
    // `onContinuePage` / `onOpenConversation` call.

    private val pageOpens = mutableListOf<Triple<String, String, String?>>()
    private val continueOpens = mutableListOf<Pair<String, String>>()
    private val conversationsOpened = mutableListOf<String>()

    @Test
    fun keyboardGoOnATypedPageAddressOpensThatPage() {
        renderHome(sitesViewModel(savedSites = emptyList()))

        // The parser lowercases page hashes for lookup, so the input is deliberately mixed.
        composeRule.onNode(hasSetTextAction()).performTextInput(NODE_PAGE.uppercase() + ":/page/forum/index.mu")
        composeRule.onNode(hasSetTextAction()).performImeAction()

        assertEquals(listOf(Triple(NODE_PAGE, "/page/forum/index.mu", null)), pageOpens)
        assertTrue(continueOpens.isEmpty() && conversationsOpened.isEmpty())
    }

    @Test
    fun goOnABlankAddressOpensNothing() {
        renderHome(sitesViewModel(savedSites = emptyList()))

        composeRule.onNodeWithContentDescription("Go").performClick()

        assertTrue(
            "A blank address must not navigate: page=$pageOpens continue=$continueOpens conversation=$conversationsOpened",
            pageOpens.isEmpty() && continueOpens.isEmpty() && conversationsOpened.isEmpty(),
        )
        composeRule.onNodeWithText(ADDRESS_HINT).assertIsDisplayed()
    }

    @Test
    fun goOnAnLxmfAddressOpensTheConversationInsteadOfAPage() {
        renderHome(sitesViewModel(savedSites = emptyList()))

        composeRule.onNode(hasSetTextAction()).performTextInput("lxmf@$NODE_PAGE")
        composeRule.onNodeWithContentDescription("Go").performClick()

        assertEquals(listOf(NODE_PAGE), conversationsOpened)
        assertTrue(pageOpens.isEmpty() && continueOpens.isEmpty())
    }

    @Test
    fun tappingTheContinueRowOpensTheLastPageAndSuppliesTheDefaultPath() {
        renderHome(
            viewModel = sitesViewModel(savedSites = emptyList()),
            lastPageNodeHash = NODE_PAGE,
            lastPagePath = null,
        )

        composeRule.onNodeWithText("Continue").assertIsDisplayed()
        // Nothing announced a name for the node, so the row is named by its short hash, and
        // the path the row shows is the fallback the callback must repeat.
        composeRule.onNodeWithText(DEFAULT_PAGE_PATH, substring = false).assertIsDisplayed()
        composeRule.onNodeWithText(SHORT_PAGE).performClick()

        assertEquals(listOf(NODE_PAGE to DEFAULT_PAGE_PATH), continueOpens)
        assertTrue(pageOpens.isEmpty() && conversationsOpened.isEmpty())
    }

    @Test
    fun tappingASavedRowReopensItWithTheRequestDataItWasSavedWith() {
        renderHome(sitesViewModel(savedSites = listOf(SITE_HOME)))

        composeRule.onNodeWithText("Home Page · /page/index.mu").assertIsDisplayed()
        composeRule.onNodeWithText(SHORT_HOME).performClick()

        assertEquals(listOf(Triple(NODE_HOME, "/page/index.mu", REQUEST_DATA)), pageOpens)
        assertTrue(continueOpens.isEmpty() && conversationsOpened.isEmpty())
    }

    @Test
    fun longPressingASavedRowOpensItsMenu() {
        renderHome(sitesViewModel(savedSites = listOf(SITE_HOME)))

        composeRule.onNodeWithText(SHORT_HOME).performTouchInput { longClick() }

        composeRule.onNodeWithText("Open").assertIsDisplayed()
        composeRule.onNodeWithText("Add to home screen").assertIsDisplayed()
        composeRule.onNodeWithText("Remove").assertIsDisplayed()
    }

    @Test
    fun removingASavedSiteRemovesItAtOnceAndUndoPutsItBack() {
        val viewModel = sitesViewModel(savedSites = listOf(SITE_HOME))
        renderHome(viewModel)

        composeRule.onNodeWithContentDescription("Menu").performClick()
        composeRule.onNodeWithText("Remove").performClick()

        verify(exactly = 1) { viewModel.removeSaved(SITE_HOME) }
        composeRule.onNodeWithText("Removed from saved sites").assertIsDisplayed()
        // The menu is the row's own state: an action must dismiss it.
        composeRule.onNodeWithText("Add to home screen").assertDoesNotExist()
        verify(exactly = 0) { viewModel.restoreSaved(any()) }

        composeRule.onNodeWithText("Undo").performClick()

        verify(exactly = 1) { viewModel.restoreSaved(SITE_HOME) }
        composeRule.onNodeWithText("Removed from saved sites").assertDoesNotExist()
    }

    @Test
    fun pinningFromTheRowMenuReportsALauncherThatCannotPin() {
        renderHome(sitesViewModel(savedSites = listOf(SITE_HOME)))

        // Robolectric's shortcut manager reports that pinning IS supported, so the unsupported
        // answer is forced at that system boundary — the same seam
        // NomadNetShortcutPinnerTest fakes. What is characterized here is the screen's own
        // contract: tell the user instead of failing silently.
        mockkStatic(ShortcutManagerCompat::class)
        try {
            every { ShortcutManagerCompat.isRequestPinShortcutSupported(any()) } returns false

            composeRule.onNodeWithContentDescription("Menu").performClick()
            composeRule.onNodeWithText("Add to home screen").performClick()

            composeRule.onNodeWithText("Your launcher does not support home screen shortcuts").assertIsDisplayed()
            composeRule.onNodeWithText("Open").assertDoesNotExist()
        } finally {
            unmockkStatic(ShortcutManagerCompat::class)
        }
    }

    /** Strict mock of the screen's only seam: the two reads and the two writes it makes. */
    private fun sitesViewModel(savedSites: List<NomadNetSavedSite>): NomadNetSitesViewModel {
        val viewModel = mockk<NomadNetSitesViewModel>()
        every { viewModel.savedSites } returns MutableStateFlow(savedSites)
        every { viewModel.nodeSummary(any()) } returns flowOf(null)
        every { viewModel.removeSaved(any()) } just Runs
        every { viewModel.restoreSaved(any()) } just Runs
        return viewModel
    }

    private fun renderHome(
        viewModel: NomadNetSitesViewModel,
        lastPageNodeHash: String? = null,
        lastPagePath: String? = null,
    ) {
        composeRule.setContent {
            MaterialTheme {
                NomadNetHomeScreen(
                    lastPageNodeHash = lastPageNodeHash,
                    lastPagePath = lastPagePath,
                    onOpenPage = { hash, path, requestData -> pageOpens += Triple(hash, path, requestData) },
                    onContinuePage = { hash, path -> continueOpens += hash to path },
                    onOpenConversation = { hash -> conversationsOpened += hash },
                    viewModel = viewModel,
                )
            }
        }
        composeRule.waitForIdle()
    }

    @Composable
    private fun Menu() {
        val expanded = mutableStateOf(true)
        DropdownMenu(expanded = expanded.value, onDismissRequest = { expanded.value = false }) {
            NomadNetSavedSiteMenu(
                onOpen = { opened++ },
                onPinToHomeScreen = { pinned++ },
                onRemove = { removed++ },
            )
        }
    }

    private companion object {
        const val NODE_PAGE = "a1b2c3d4e5f60718293a4b5c6d7e8f90"
        const val NODE_HOME = "9e8d7c6b5a4938271605f4e3d2c1b0af"

        /** `NodeRow`'s fallback headline: first 8 characters of the hash. */
        const val SHORT_PAGE = "a1b2c3d4"
        const val SHORT_HOME = "9e8d7c6b"

        const val ADDRESS_HINT = "<hash>:/page/index.mu"
        const val REQUEST_DATA = "{\"q\":\"columba\"}"

        val SITE_HOME =
            NomadNetSavedSite(
                nodeHash = NODE_HOME,
                persistPath = "/page/index.mu",
                label = "Home Page",
                savedAt = 1_700_000_001_000,
                requestData = REQUEST_DATA,
            )
    }
}
