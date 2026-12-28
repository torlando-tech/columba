package network.columba.app.ui.screens

import android.app.Application
import android.os.Looper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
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
import io.mockk.clearAllMocks
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import network.columba.app.ui.R
import network.columba.app.micron.MicronParser
import network.columba.app.nomadnet.ImageLoadingMode
import network.columba.app.nomadnet.NomadNetSavedSite
import network.columba.app.nomadnet.NomadNetShortcutSpec
import network.columba.app.nomadnet.PageImageState
import network.columba.app.nomadnet.PartialManager
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotTree
import network.columba.app.viewmodel.BrowserState
import network.columba.app.viewmodel.DownloadState
import network.columba.app.viewmodel.NavigationEvent
import network.columba.app.viewmodel.RenderingMode
import network.columba.app.viewmodel.UiMessage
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
 * The screen takes state + callbacks only (its ViewModels stay :app-resident and are wired at
 * the navigation call site), so the rig drives the hoisted state parameters with
 * `MutableStateFlow`-backed holders and records every action callback. Nothing inside the UI is
 * stubbed, so every interaction assertion lands on a recorded production action (`onGoBack`,
 * `onToggleSaved`, `onPinShortcut`, …) — the screen's rendering and callback contract is what is
 * characterized here. ViewModel-internal behavior (page history, session snapshots, repository
 * writes) is covered by `NomadNetBrowserViewModelTest`, which stays in :app with the ViewModel.
 *
 * The rendered state is real: a page is a real `MicronDocument` parsed from the same sources the
 * pre-extraction harness served through the page cache, so semantics goldens are unchanged.
 *
 * All state holders are flows; mutate `.value` mid-test and the recomposition follows.
 */
abstract class NomadNetBrowserScreenHarness {
    protected val registerActivityRule = RegisterComponentActivityRule()
    protected val composeRule: ComposeContentTestRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    // ---- state (mutate `.value`, also mid-test) ----
    val browserStateFlow = MutableStateFlow<BrowserState>(BrowserState.Initial)
    val formFieldsFlow = MutableStateFlow<Map<String, String>>(emptyMap())
    val renderingModeFlow = MutableStateFlow(RenderingMode.MONOSPACE_SCROLL)
    val isIdentifiedFlow = MutableStateFlow(false)
    val identifyInProgressFlow = MutableStateFlow(false)
    val identifyErrorFlow = MutableStateFlow<UiMessage?>(null)
    val autoIdentifyNodesFlow = MutableStateFlow<Set<String>>(emptySet())
    val partialStatesFlow = MutableStateFlow<Map<String, PartialManager.PartialState>>(emptyMap())
    val imageStatesFlow = MutableStateFlow<Map<String, PageImageState>>(emptyMap())
    val imageLoadingModeFlow = MutableStateFlow(ImageLoadingMode.AUTO)
    val isPullRefreshingFlow = MutableStateFlow(false)
    val savedPageKeysFlow = MutableStateFlow<Set<String>>(emptySet())
    val canGoBackFlow = MutableStateFlow(false)
    val downloadStateFlow = MutableStateFlow(DownloadState())
    private val navigationEventsList = MutableStateFlow<List<NavigationEvent>>(emptyList())

    /** The navigation-event flow the screen collects; set [navigationEventsList].value mid-test. */
    val navigationEvents: kotlinx.coroutines.flow.Flow<NavigationEvent> =
        navigationEventsList
            .map { it.lastOrNull() }
            .filterNotNull()

    // ---- recorded actions ----
    val loadPageCalls = mutableListOf<Triple<String, Pair<String, String>, Pair<Boolean, String?>>>()
    val goBackCalls = mutableListOf<Unit>()
    val refreshCalls = mutableListOf<Unit>()
    val cancelLoadingCalls = mutableListOf<Unit>()
    val retryCalls = mutableListOf<Unit>()
    val navigateToUrlCalls = mutableListOf<String>()
    val navigateToLinkCalls = mutableListOf<Pair<String, List<String>>>()
    val updateFieldCalls = mutableListOf<Pair<String, String>>()
    val retryPageImageCalls = mutableListOf<String>()
    val identifyToNodeCalls = mutableListOf<Unit>()
    val clearIdentifyErrorCalls = mutableListOf<Unit>()
    val setAutoIdentifyCalls = mutableListOf<Pair<String, Boolean>>()
    val setRenderingModeCalls = mutableListOf<RenderingMode>()
    val setImageLoadingModeCalls = mutableListOf<ImageLoadingMode>()
    val loadPageImagesCalls = mutableListOf<Boolean>()
    val clearImageCacheCalls = mutableListOf<Unit>()
    val closeSiteCalls = mutableListOf<Unit>()
    val clearDownloadCalls = mutableListOf<Unit>()
    val cancelDownloadCalls = mutableListOf<Unit>()
    val toggleSavedCalls = mutableListOf<ToggleSavedCall>()
    val pinShortcutCalls = mutableListOf<NomadNetShortcutSpec>()

    /**
     * What the back action reports for in-page history. Tests override it (and read
     * [goBackCalls]) to pin that Back drives in-page history before leaving the screen.
     */
    var goBackAnswer: () -> Boolean = { false }

    /**
     * What pinning reports. Tests override it to pin the unsupported-launcher path;
     * [pinShortcutCalls] records every spec regardless.
     */
    var pinShortcutAnswer: (NomadNetShortcutSpec) -> Boolean = { true }

    @Before
    fun setUpRig() {
        // In-page history is the canGoBack holder: the screen asks it before leaving.
        goBackAnswer = { canGoBackFlow.value }
        pinShortcutAnswer = { true }
    }

    @After
    fun tearDownRig() {
        clearAllMocks()
    }

    protected fun resText(id: Int): String = ApplicationProvider.getApplicationContext<Application>().getString(id)

    /** Serve [source] for exactly this node + path, so the composed frame is the loaded page. */
    protected fun stubCachedPage(
        path: String = INDEX_PATH,
        source: String = PAGE_SOURCE,
    ) {
        browserStateFlow.value =
            BrowserState.PageLoaded(
                document = MicronParser.parse(source),
                path = path,
                nodeHash = NODE_HASH,
                fieldTokens = emptyList(),
                requestData = null,
            )
    }

    /**
     * Render the production composable over the rig's state flows and recorded actions.
     *
     * [settleToIdle] must be `false` for any state containing an indeterminate progress
     * indicator (plan §2.1 note 5): its infinite animation means `waitForIdle()` never settles.
     * One frame composes the state, and [awaitNode] drives further frames.
     */
    protected fun renderBrowser(
        destinationHash: String = NODE_HASH,
        onCloseSite: (() -> Unit)? = null,
        onBackClick: () -> Unit = {},
        onOpenConversation: (String) -> Unit = {},
        onOpenUrl: (String) -> Unit = {},
        // Layer-C wrappers (font scale, a themed host) around the screen.
        wrapper: @Composable (@Composable () -> Unit) -> Unit = { content -> content() },
        settleToIdle: Boolean = true,
    ) {
        if (!settleToIdle) {
            composeRule.mainClock.autoAdvance = false
        }
        composeRule.setContent {
            wrapper {
                RigScreen(destinationHash, onCloseSite, onBackClick, onOpenConversation, onOpenUrl)
            }
        }
        if (settleToIdle) {
            composeRule.waitForIdle()
        } else {
            composeRule.mainClock.advanceTimeByFrame()
        }
    }

    /** The production screen over the rig's state holders and recorded actions. */
    @Composable
    private fun RigScreen(
        destinationHash: String,
        onCloseSite: (() -> Unit)?,
        onBackClick: () -> Unit,
        onOpenConversation: (String) -> Unit,
        onOpenUrl: (String) -> Unit,
    ) {
        val browserState by browserStateFlow.collectAsState()
        val formFields by formFieldsFlow.collectAsState()
        val renderingMode by renderingModeFlow.collectAsState()
        val isIdentified by isIdentifiedFlow.collectAsState()
        val identifyInProgress by identifyInProgressFlow.collectAsState()
        val identifyError by identifyErrorFlow.collectAsState()
        val autoIdentifyNodes by autoIdentifyNodesFlow.collectAsState()
        val partialStates by partialStatesFlow.collectAsState()
        val imageStates by imageStatesFlow.collectAsState()
        val imageLoadingMode by imageLoadingModeFlow.collectAsState()
        val isPullRefreshing by isPullRefreshingFlow.collectAsState()
        val savedPageKeys by savedPageKeysFlow.collectAsState()
        val canGoBack by canGoBackFlow.collectAsState()
        val downloadState by downloadStateFlow.collectAsState()
        NomadNetBrowserScreen(
        destinationHash = destinationHash,
        initialPath = INDEX_PATH,
        restoreSession = false,
        onBackClick = onBackClick,
        onCloseSite = onCloseSite,
        onOpenConversation = onOpenConversation,
        onOpenUrl = onOpenUrl,
        browserState = browserState,
        formFields = formFields,
        renderingMode = renderingMode,
        isIdentified = isIdentified,
        identifyInProgress = identifyInProgress,
        identifyError = identifyError,
        autoIdentifyNodes = autoIdentifyNodes,
        partialStates = partialStates,
        imageStates = imageStates,
        navigationEvents = navigationEvents,
        imageLoadingMode = imageLoadingMode,
        isPullRefreshing = isPullRefreshing,
        savedPageKeys = savedPageKeys,
        canGoBack = canGoBack,
        downloadState = downloadState,
        onLoadPage = { hash, path, restore, requestData ->
            loadPageCalls += Triple(hash, path to "", restore to requestData)
        },
        onGoBack = {
            goBackCalls += Unit
            goBackAnswer()
        },
        onRefresh = { refreshCalls += Unit },
        onCancelLoading = { cancelLoadingCalls += Unit },
        onRetry = { retryCalls += Unit },
        onNavigateToUrl = { navigateToUrlCalls += it },
        onNavigateToLink = { destination, fieldNames ->
            navigateToLinkCalls += destination to fieldNames
            // An lxmf or http(s) destination never reaches the page loader: the
            // ViewModel answers with a navigation event instead.
            if (destination.startsWith("lxmf@")) {
                navigationEventsList.value += NavigationEvent.OpenConversation(destination.removePrefix("lxmf@"))
            } else if (
                destination.startsWith("http://", ignoreCase = true) ||
                    destination.startsWith("https://", ignoreCase = true)
            ) {
                navigationEventsList.value += NavigationEvent.OpenUrl(destination)
            }
        },
        onUpdateField = { name, value ->
            updateFieldCalls += name to value
            // A form field write must be observable to later link taps, exactly as
            // the ViewModel's formFields map is: model the write here.
            formFieldsFlow.value = formFieldsFlow.value + (name to value)
        },
        onRetryPageImage = { retryPageImageCalls += it },
        onIdentifyToNode = { identifyToNodeCalls += Unit },
        onClearIdentifyError = { clearIdentifyErrorCalls += Unit },
        onSetAutoIdentifyForNode = { hash, enabled -> setAutoIdentifyCalls += hash to enabled },
        onSetRenderingMode = { mode ->
            setRenderingModeCalls += mode
            // The mode must drive the body the user sees immediately.
            renderingModeFlow.value = mode
        },
        onSetImageLoadingMode = { mode ->
            setImageLoadingModeCalls += mode
            imageLoadingModeFlow.value = mode
        },
        onLoadPageImages = { loadPageImagesCalls += it },
        onClearImageCache = { clearImageCacheCalls += Unit },
        onCloseSiteAction = {
            closeSiteCalls += Unit
            // The ViewModel clears the session and the last-node binding; the state
            // the screen is handed is the empty prompt again.
            browserStateFlow.value = BrowserState.Initial
            canGoBackFlow.value = false
        },
        onClearDownload = { clearDownloadCalls += Unit },
        onCancelDownload = { cancelDownloadCalls += Unit },
        onToggleSaved = { hash, persistPath, label, requestData ->
            toggleSavedCalls += ToggleSavedCall(hash, persistPath, label, requestData)
        },
        onPinShortcut = { spec ->
            pinShortcutCalls += spec
            pinShortcutAnswer(spec)
        },
    )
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
        /** One bookmark toggle: the four arguments the screen passes through. */
        data class ToggleSavedCall(
            val nodeHash: String,
            val persistPath: String,
            val label: String?,
            val requestData: String?,
        )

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
