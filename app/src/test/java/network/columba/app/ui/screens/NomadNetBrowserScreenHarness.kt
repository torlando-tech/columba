package network.columba.app.ui.screens

import android.app.Application
import android.os.Looper
import androidx.compose.runtime.Composable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import io.mockk.Runs
import io.mockk.clearAllMocks
import io.mockk.coEvery
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import network.columba.app.R
import network.columba.app.data.repository.AnnounceRepository
import network.columba.app.data.repository.ContactRepository
import network.columba.app.nomadnet.NomadNetImageCache
import network.columba.app.nomadnet.NomadNetPageCache
import network.columba.app.nomadnet.NomadNetSavedSite
import network.columba.app.repository.SettingsRepository
import network.columba.app.rns.api.RnsCore
import network.columba.app.rns.api.RnsNomadnet
import network.columba.app.rns.api.model.NetworkStatus
import network.columba.app.rns.api.model.NomadnetPageResult
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotTree
import network.columba.app.viewmodel.NomadNetAutoIdentifyViewModel
import network.columba.app.viewmodel.NomadNetBrowserViewModel
import network.columba.app.viewmodel.NomadNetSitesViewModel
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.rules.RuleChain
import org.robolectric.Shadows.shadowOf

/**
 * Shared rig for the `NomadNetBrowserScreen` UI-extraction harness
 * (`.scratch/ui-extraction-harness/plan-harness.md`, issue 089).
 *
 * Not a `*Test.kt` file on purpose (§0 rule 11): CI derives shard membership from files whose
 * name ends in `Test.kt`, so anything here would compile and never run. Each harness layer is
 * its own `Test` class extending this rig.
 *
 * The screen takes all three ViewModels as default parameters, so the rig builds the REAL
 * [NomadNetBrowserViewModel], [NomadNetAutoIdentifyViewModel] and [NomadNetSitesViewModel]
 * and fakes only the boundary the ViewModel tests already fake — [RnsNomadnet],
 * [NomadNetPageCache], [NomadNetImageCache], [SettingsRepository], [RnsCore] plus the two
 * repositories [NomadNetSitesViewModel] takes but this screen never reaches. Nothing inside
 * the UI is stubbed, so every interaction assertion lands on a production boundary call
 * (`requestNomadnetPage`, `clearSession`, `toggleNomadNetSavedSite`, …) rather than on a
 * mocked ViewModel method — the screen and its ViewModel wiring are characterized together.
 *
 * All mocks are strict. The block in [setUpBoundary] is the complete set of boundary calls the
 * reachable screen paths make; an unstubbed call fails the test instead of answering with a
 * default.
 */
abstract class NomadNetBrowserScreenHarness {
    protected val registerActivityRule = RegisterComponentActivityRule()
    protected val composeRule: ComposeContentTestRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    protected lateinit var protocol: RnsNomadnet
    protected lateinit var pageCache: NomadNetPageCache
    protected lateinit var imageCache: NomadNetImageCache
    protected lateinit var settingsRepository: SettingsRepository
    protected lateinit var rnsCore: RnsCore
    protected lateinit var viewModel: NomadNetBrowserViewModel
    protected lateinit var autoIdentifyViewModel: NomadNetAutoIdentifyViewModel
    protected lateinit var sitesViewModel: NomadNetSitesViewModel

    /**
     * The node set behind the identify dialog's "Always identify to this node" toggle. Setting
     * it is also how a test makes the browser treat the node as identified: the ViewModel marks
     * every flagged node identified as its page loads, exactly as on device.
     */
    protected lateinit var autoIdentifyNodesFlow: MutableStateFlow<Set<String>>

    /** Saved pages behind the sites VM; drives the top-bar bookmark icon's state. */
    protected lateinit var savedSitesFlow: MutableStateFlow<List<NomadNetSavedSite>>

    /**
     * A page request parked here keeps the screen in `Loading` (or the identify action in
     * progress) without a timer. [tearDownRig] cancels it so no IO coroutine outlives the test;
     * a test that wants a fetch to land completes it and waits for the resulting state.
     */
    protected val pageFetchGate = CompletableDeferred<Result<NomadnetPageResult>>()
    protected val identifyGate = CompletableDeferred<Result<Boolean>>()

    @Before
    fun setUpBoundary() {
        protocol = mockk()
        pageCache = mockk()
        imageCache = mockk()
        settingsRepository = mockk()
        rnsCore = mockk()
        autoIdentifyNodesFlow = MutableStateFlow(emptySet())
        savedSitesFlow = MutableStateFlow(emptyList())

        every { rnsCore.networkStatus } returns MutableStateFlow(NetworkStatus.READY)
        every { protocol.nomadnetRequestStatusFlow } returns MutableStateFlow("idle")
        every { protocol.nomadnetDownloadProgressFlow } returns MutableStateFlow(0f)
        coEvery { protocol.cancelNomadnetPageRequest() } just Runs
        coEvery { protocol.getNomadnetRequestStatus() } returns ""
        coEvery { protocol.getNomadnetLinkStats(any()) } returns null
        coEvery { protocol.getNomadnetDownloadProgress() } returns 0f
        coEvery { protocol.setIdentifyOnConnectNodes(any()) } just Runs
        coEvery { protocol.requestNomadnetPage(any(), any(), any(), any()) } coAnswers { pageFetchGate.await() }
        coEvery { protocol.identifyNomadnetLink(any()) } coAnswers { identifyGate.await() }

        every { pageCache.get(any(), any()) } returns null
        every { pageCache.put(any(), any(), any(), any()) } just Runs
        every { pageCache.putSession(any(), any(), any(), any(), any(), any()) } just Runs
        every { pageCache.putSessionSnapshot(any()) } just Runs
        every { pageCache.getSessionSnapshot(any(), any()) } returns null
        every { pageCache.clearSession() } just Runs

        every { imageCache.clear() } just Runs
        every { imageCache.get(any()) } returns null

        every { settingsRepository.nomadNetRenderingModeFlow } returns flowOf(null)
        every { settingsRepository.nomadNetImageLoadingModeFlow } returns flowOf(null)
        every { settingsRepository.nomadNetAutoIdentifyNodesFlow } returns autoIdentifyNodesFlow
        every { settingsRepository.nomadNetSavedSitesFlow } returns savedSitesFlow
        coEvery { settingsRepository.saveNomadNetRenderingMode(any()) } just Runs
        coEvery { settingsRepository.saveNomadNetImageLoadingMode(any()) } just Runs
        coEvery { settingsRepository.saveNomadNetLastNodeHash(any(), any(), any()) } just Runs
        coEvery { settingsRepository.clearNomadNetLastNodeHash() } just Runs
        coEvery { settingsRepository.setNomadNetAutoIdentifyNode(any(), any()) } just Runs
        coEvery { settingsRepository.toggleNomadNetSavedSite(any(), any(), any(), any()) } returns true

        viewModel = NomadNetBrowserViewModel(protocol, pageCache, imageCache, settingsRepository, rnsCore)
        autoIdentifyViewModel = NomadNetAutoIdentifyViewModel(settingsRepository)
        sitesViewModel =
            NomadNetSitesViewModel(
                settingsRepository,
                mockk<ContactRepository>(),
                mockk<AnnounceRepository>(),
            )
    }

    @After
    fun tearDownRig() {
        // Release anything parked on a gate before dropping the mocks it references.
        pageFetchGate.cancel()
        identifyGate.cancel()
        clearAllMocks()
    }

    protected fun resText(id: Int): String = ApplicationProvider.getApplicationContext<Application>().getString(id)

    /** Serve [source] for exactly this node + path, so a load of it completes without the network. */
    protected fun stubCachedPage(
        path: String = INDEX_PATH,
        source: String = PAGE_SOURCE,
    ) {
        every { pageCache.get(NODE_HASH, path) } returns source
    }

    /**
     * Render the real production composable over the rig's real ViewModels.
     *
     * [settleToIdle] must be `false` for any state containing an indeterminate progress
     * indicator (plan §2.1 note 5): its infinite animation means `waitForIdle()` never settles.
     * One frame composes the state, and [awaitNode] drives further frames.
     *
     * The rig always opens the node's index path without session restore: [stubCachedPage]
     * serves that page from the faked cache, so the first composed frame is already the page.
     */
    protected fun renderBrowser(
        destinationHash: String = NODE_HASH,
        onCloseSite: (() -> Unit)? = null,
        onBackClick: () -> Unit = {},
        onOpenConversation: (String) -> Unit = {},
        // Layer-C wrappers (font scale, a themed host) around the screen.
        wrapper: @Composable (@Composable () -> Unit) -> Unit = { content -> content() },
        settleToIdle: Boolean = true,
    ) {
        if (!settleToIdle) {
            composeRule.mainClock.autoAdvance = false
        }
        composeRule.setContent {
            wrapper {
                NomadNetBrowserScreen(
                    destinationHash = destinationHash,
                    initialPath = INDEX_PATH,
                    restoreSession = false,
                    onBackClick = onBackClick,
                    onCloseSite = onCloseSite,
                    onOpenConversation = onOpenConversation,
                    viewModel = viewModel,
                    autoIdentifyViewModel = autoIdentifyViewModel,
                    sitesViewModel = sitesViewModel,
                )
            }
        }
        if (settleToIdle) {
            composeRule.waitForIdle()
        } else {
            composeRule.mainClock.advanceTimeByFrame()
        }
    }

    protected fun clickAction(description: String) {
        composeRule.onNodeWithContentDescription(description).performClick()
        composeRule.waitForIdle()
    }

    protected fun clickText(label: String) {
        composeRule.onNodeWithText(label).performClick()
        composeRule.waitForIdle()
    }

    /**
     * Click an overflow-menu item that may sit below the fold at this window size: touch injection
     * would land on whatever is on screen, so the click goes through the item's own onClick
     * semantics action. Reachability of the menu itself is a Layer C concern.
     */
    protected fun clickMenuAction(label: String) {
        awaitNode(hasText(label), "menu item '$label'").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
    }

    /**
     * Tap a micron link. `ClickableText` handles taps through `pointerInput`, so it exposes no
     * Click semantics action, and a page line is laid out wider than its label — `performClick`
     * would press in the empty padding past the text. Press near the line's origin, where the
     * label is actually rendered (same recipe as `MicronPageContentSelectionTest`).
     */
    protected fun clickMicronLink(label: String) {
        composeRule.onNodeWithText(label).performTouchInput {
            down(Offset(2f, 2f))
            up()
        }
        composeRule.waitForIdle()
    }

    /**
     * Wait for a node produced by work off the main thread (a fetch landing, a snackbar) and
     * return it. Not `waitUntil`: the states reached that way include the ones rendered with
     * `autoAdvance = false` (indeterminate progress), where only this frame pump advances
     * composition.
     */
    protected fun awaitNode(
        matcher: SemanticsMatcher,
        label: String,
    ): SemanticsNodeInteraction {
        val deadline = System.currentTimeMillis() + ASYNC_SETTLE_TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            composeRule.mainClock.advanceTimeByFrame()
            if (composeRule.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()) {
                return composeRule.onAllNodes(matcher)[0]
            }
            Thread.sleep(FRAME_POLL_INTERVAL_MS)
        }
        throw AssertionError("Timed out after $ASYNC_SETTLE_TIMEOUT_MS ms waiting for $label.")
    }

    /**
     * The node's whole box inside the window, and non-empty.
     *
     * The shared `assertWithinWindow` accepts any overlap, which lets a control clipped to a
     * sliver at the window edge pass — see
     * `.scratch/ui-extraction-harness/findings/assert-within-window-only-requires-overlap.md`.
     * `ComposeUiHarness.kt` is Phase-0-owned (§0.1), so the strict version lives here.
     */
    protected fun assertFullyWithinWindow(
        node: SemanticsNodeInteraction,
        label: String,
    ) {
        // `boundsInRoot` (px, clipped at ancestor clip boundaries) is the only bounds surface
        // compose-ui-test 1.11.2 exposes: `unclippedBoundsInRoot` there is a private file-level
        // extension on SemanticsNode. Non-vacuity therefore comes from the published scroll
        // extent asserted in [assertBrowserReachable], which proves content outside the viewport.
        val bounds = node.fetchSemanticsNode("$label containment target").boundsInRoot
        val window = composeRule.onRoot().fetchSemanticsNode("harness window").boundsInRoot
        val insideWindow =
            bounds.left >= window.left &&
                bounds.top >= window.top &&
                bounds.right <= window.right &&
                bounds.bottom <= window.bottom
        assertTrue(
            "The $label at $bounds is not fully inside the window $window (a zero-area box is rejected too):",
            bounds.right > bounds.left && bounds.bottom > bounds.top && insideWindow,
        )
    }

    /**
     * The reachability contract both layer-C classes pin: every top-bar action (back, bookmark,
     * identify, refresh, overflow) sits fully inside the window without scrolling, and the last row
     * of a page taller than the window is bringable into view by the page's own scroll.
     */
    protected fun assertBrowserReachable(lastRowText: String) {
        assertFullyWithinWindow(composeRule.onNodeWithContentDescription(resText(R.string.back)), "back action")
        assertFullyWithinWindow(
            composeRule.onNodeWithContentDescription(resText(R.string.nomadnet_identify_cd)),
            "identify action",
        )
        assertFullyWithinWindow(
            composeRule.onNodeWithContentDescription(resText(R.string.nomadnet_refresh_cd)),
            "refresh action",
        )
        assertFullyWithinWindow(
            composeRule.onNodeWithContentDescription(resText(R.string.nomadnet_menu_cd)),
            "overflow menu action",
        )
        assertFullyWithinWindow(
            composeRule.onNodeWithContentDescription(resText(R.string.nomadnet_bookmark_add_cd)),
            "bookmark action",
        )
        // The page must genuinely overflow the window, or containing the last row after scrolling
        // would be vacuous.
        assertTrue(
            "the page must overflow the window for the scroll contract to have a subject",
            verticalScrollExtentPx() > 0,
        )
        val lastRow = composeRule.onNodeWithText(lastRowText)
        lastRow.performScrollTo()
        assertFullyWithinWindow(lastRow, "last content row")
    }

    /**
     * The page column's published scroll extent in px. Under Robolectric 4.16.1 injected swipes
     * do not move a `verticalScroll` column
     * (findings/robolectric-verticalscroll-scroll-execution.md), so layer C pins the extent the
     * column publishes instead of driving one: remove `.verticalScroll(...)` and this reads 0.
     */
    protected fun verticalScrollExtentPx(): Float =
        SCROLL_EXTENT
            .find(composeRule.onAllNodes(isRoot())[0].snapshotTree())
            ?.groupValues
            ?.get(1)
            ?.toFloatOrNull()
            ?: 0f

    companion object {
        const val NODE_HASH = "0d1ddfcc8a820d2fe2fe1d4c895e18fc"
        const val INDEX_PATH = "/page/index.mu"
        const val ABOUT_PATH = "/page/about.mu"
        const val SUBMIT_PATH = "/page/submit"
        const val LXMF_HASH = "11111111111111111111111111111111"

        /** What the address bar shows while the index page is displayed. */
        const val INDEX_URL = "$NODE_HASH:$INDEX_PATH"

        /** Field name and seeded value of the [PAGE_SOURCE] form field. */
        const val FIELD_NAME = "handle"
        const val FIELD_DEFAULT = "preset"

        /** Heading, divider, text, two links and a form field: every interactive shape a page has. */
        val PAGE_SOURCE =
            """
            >Test Node
            -
            Index of the harness node.
            `[About`$ABOUT_PATH]
            `[Message host`lxmf@$LXMF_HASH]
            `<|$FIELD_NAME`$FIELD_DEFAULT>
            `[Submit`$SUBMIT_PATH`$FIELD_NAME]
            """.trimIndent()

        /** Body of the [ABOUT_PATH] page: distinct from the index, so navigation is observable. */
        const val ABOUT_CONTENT = "About this node."

        const val TALL_PAGE_ROWS = 60

        /** Tall enough to overflow both layer-C windows, so the scroll contract has a subject. */
        val TALL_PAGE_SOURCE: String =
            buildString {
                appendLine(">Long Page")
                for (row in 1..TALL_PAGE_ROWS) {
                    appendLine("Row $row of the long page")
                }
            }

        const val LAST_TALL_ROW = "Row $TALL_PAGE_ROWS of the long page"

        private val SCROLL_EXTENT =
            Regex("""VerticalScrollAxisRange = 'ScrollAxisRange\(value=[0-9.]+, maxValue=([0-9.]+)""")

        private const val ASYNC_SETTLE_TIMEOUT_MS = 10_000L
        private const val FRAME_POLL_INTERVAL_MS = 5L
    }
}
