package network.columba.app.ui.screens.tcpclient

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.R
import network.columba.app.data.model.TcpCommunityServer
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.TcpClientWizardTestFixtures
import network.columba.app.test.WithFontScale
import network.columba.app.ui.components.WizardBottomBar
import network.columba.app.ui.theme.ColumbaTheme
import network.columba.app.viewmodel.TcpClientWizardStep
import network.columba.app.viewmodel.TcpClientWizardViewModel
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.rules.RuleChain

/**
 * The render seam shared by every harness test for `ServerSelectionStep.kt` (issue 138).
 *
 * The step is a wizard step, not a screen: `TcpClientWizardScreen` renders it inside a `Scaffold` whose
 * `TopAppBar` and `WizardBottomBar` are subtracted from the window through `paddingValues`
 * (`TcpClientWizardScreen.kt:85-168`). Rendering the step bare would measure it against vertical space the
 * user never has — an action pushed under the bottom bar would still pass — so the harness frame reproduces
 * that chrome with the production `WizardBottomBar` and the same `TopAppBar`, and each runner pins the
 * device shape with its own `@Config` qualifier.
 *
 * The frame itself is a `requiredSize` box carrying the reserved harness window tag, never a `fillMaxSize`
 * box, which reports whatever the host handed out. [assertFrameIsWindow] proves that box measures the width
 * and height the runner states and that it coincides with the composition root, so every number the
 * reachability claims print describes the window the rule actually shows (the root of a
 * `w411dp-h891dp` run measures 411x835 dp, 56 dp shorter than the qualifier asks for).
 *
 * The ViewModel is a strict mock: the step reads exactly `state` and `getCommunityServers()` and calls
 * exactly `selectServer(server)` / `enableCustomMode()`, so those four are the only seams stubbed, by
 * [stubStepSeams]. The composable under test is always the production one.
 */
abstract class ServerSelectionStepHarnessRig {
    protected val registerActivityRule = RegisterComponentActivityRule()
    protected val composeRule: ComposeContentTestRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    /** Width of the window this variant renders in, as its device qualifier yields it. */
    protected abstract val windowWidthDp: Dp

    /** Height of the window this variant renders in, as the same qualifier yields it. */
    protected abstract val windowHeightDp: Dp

    /**
     * Whether the frame adds the wizard's `TopAppBar` and [WizardBottomBar]. Layer A turns it off: its
     * goldens characterize the step, and the screen that hosts it has its own issue.
     */
    protected open val renderHostChrome: Boolean = true

    protected val viewModel: TcpClientWizardViewModel = mockk()

    /** The step's state: mutable so a test can push a new state through the same seam after rendering. */
    protected val stateFlow = MutableStateFlow(TcpClientWizardTestFixtures.serverSelectionState())

    /**
     * Stub exactly the four members `ServerSelectionStep.kt` touches, and nothing else: reading anything
     * else off this mock throws, which is how a step that grew a new dependency fails instead of silently
     * rendering a default.
     */
    protected fun stubStepSeams(servers: List<TcpCommunityServer>) {
        every { viewModel.state } returns stateFlow
        every { viewModel.getCommunityServers() } returns servers
        every { viewModel.selectServer(any()) } just Runs
        every { viewModel.enableCustomMode() } just Runs
    }

    /**
     * Render the production step in this variant's frame. [wrapper] lets a runner re-wrap it (the
     * font-scale variant wraps the whole chrome, because a device font scale applies to the bars too).
     */
    protected fun renderStep(
        wrapper: @Composable (@Composable () -> Unit) -> Unit = { content -> content() },
    ) {
        composeRule.setContent {
            HarnessWindow {
                if (renderHostChrome) {
                    WizardChrome { wrapper { ServerSelectionStep(viewModel = viewModel) } }
                } else {
                    wrapper { ServerSelectionStep(viewModel = viewModel) }
                }
            }
        }
        composeRule.waitForIdle()
    }

    /**
     * One frame, two copies of the step stacked at equal height: the upper unscaled, the lower scaled by
     * [scale]. The rule allows one `setContent` per test, so this is how a font-scale runner proves its
     * wrapper changed anything — both copies share the frame's width, which is what makes the comparison
     * about the text rather than about the box.
     */
    protected fun renderStepTwice(scale: Float) {
        composeRule.setContent {
            HarnessWindow {
                WizardChrome {
                    Column(modifier = Modifier.fillMaxSize()) {
                        Box(modifier = Modifier.weight(1f)) { ServerSelectionStep(viewModel = viewModel) }
                        Box(modifier = Modifier.weight(1f)) {
                            WithFontScale(scale) { ServerSelectionStep(viewModel = viewModel) }
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()
    }

    /**
     * The measured window, before any reachability claim: the tagged frame must be present exactly once,
     * must measure the size this variant states, and must coincide with the composition root. Without this
     * the containment checks below could measure a box its parent coerced to another size — or a box taller
     * than the window the rule shows — and a control stranded off-screen would still lie "inside the window".
     */
    protected fun assertFrameIsWindow() {
        val frame = composeRule.onNodeWithTag(HARNESS_WINDOW_TAG).getUnclippedBoundsInRoot()
        val root = composeRule.onNode(isRoot()).getUnclippedBoundsInRoot()
        assertTrue(
            "the harness window measured ${(frame.right - frame.left)}x${frame.bottom - frame.top}, not the " +
                "${windowWidthDp}x$windowHeightDp this variant claims (root $root): the reachability numbers " +
                "below would describe a different screen than the qualifier asks for",
            dpNear(frame.right - frame.left, windowWidthDp) && dpNear(frame.bottom - frame.top, windowHeightDp),
        )
        assertTrue(
            "the harness window $frame does not coincide with the composition root $root, so assertions " +
                "against it are not assertions about the window the rule shows",
            dpNear(frame.left, root.left) &&
                dpNear(frame.top, root.top) &&
                dpNear(frame.right, root.right) &&
                dpNear(frame.bottom, root.bottom),
        )
    }

    /**
     * The step's `LazyColumn` (ServerSelectionStep.kt:70-91): the one list, asserted to be the only one, so
     * a claim about "the" band cannot be a claim about whichever viewport the framework happened to expose.
     */
    protected fun requireSingleLazyList(): SemanticsNodeInteraction {
        val lists = composeRule.onAllNodes(hasScrollToIndexAction())
        val found = lists.fetchSemanticsNodes().size
        assertTrue(
            "expected the step to offer exactly one scrolling list, found $found: the reachability checks " +
                "below would not know which viewport to measure against",
            found == 1,
        )
        return lists[0]
    }

    /** Reveal the list item at [index] and let the composition settle. */
    protected fun revealRow(
        list: SemanticsNodeInteraction,
        index: Int,
    ) {
        list.performScrollToIndex(index)
        composeRule.waitForIdle()
    }

    /**
     * The band list content can actually rest in: the tagged window narrowed to the list's own box. A row
     * that slips past the list's top edge — behind the wizard's title bar in this rig — is neither readable
     * nor pressable, and the window alone cannot see that.
     */
    protected fun reachableBand(): DpRect {
        val window = composeRule.onNodeWithTag(HARNESS_WINDOW_TAG).getUnclippedBoundsInRoot()
        val list = requireSingleLazyList().getUnclippedBoundsInRoot()
        return DpRect(
            left = maxOf(window.left, list.left),
            top = maxOf(window.top, list.top),
            right = minOf(window.right, list.right),
            bottom = minOf(window.bottom, list.bottom),
        )
    }

    /**
     * How much of the list's content lies below its viewport, in dp: `maxValue - value` of the published
     * axis, converted through the display density. A list whose content fits its viewport publishes no
     * extent, which measures as none remaining.
     */
    protected fun remainingScrollDp(list: SemanticsNodeInteraction): Dp {
        val axis = axisOf(list) ?: return 0.dp
        return (axis.maxValue - axis.value).dp / density()
    }

    /** The axis as the list published it, for failure messages; says so when there is no axis. */
    protected fun axisText(list: SemanticsNodeInteraction): String {
        val axis = axisOf(list) ?: return "no VerticalScrollAxisRange published"
        return "axis at ${axis.value} of ${axis.maxValue} px"
    }

    protected fun density(): Float =
        ApplicationProvider
            .getApplicationContext<Application>()
            .resources.displayMetrics.density

    protected fun resText(id: Int): String = ApplicationProvider.getApplicationContext<Application>().getString(id)

    protected fun dpNear(
        actual: Dp,
        expected: Dp,
    ): Boolean = kotlin.math.abs((actual - expected).value) <= CONTAINMENT_TOLERANCE_DP.value

    /** True when [bounds] lies wholly inside [container], within [CONTAINMENT_TOLERANCE_DP] on every edge. */
    protected fun containedBy(
        container: DpRect,
        bounds: DpRect,
    ): Boolean =
        bounds.left >= container.left - CONTAINMENT_TOLERANCE_DP &&
            bounds.top >= container.top - CONTAINMENT_TOLERANCE_DP &&
            bounds.right <= container.right + CONTAINMENT_TOLERANCE_DP &&
            bounds.bottom <= container.bottom + CONTAINMENT_TOLERANCE_DP

    private fun axisOf(list: SemanticsNodeInteraction): Axis? {
        val config = list.fetchSemanticsNode("the step's server list").config
        // `SemanticsConfiguration` has `get`/`contains` but no `getOrNull`, and reading a key the list does
        // not publish throws — which would turn "this list does not scroll" into a confusing crash.
        if (!config.contains(SemanticsProperties.VerticalScrollAxisRange)) return null
        val range = config[SemanticsProperties.VerticalScrollAxisRange]
        return Axis(range.value(), range.maxValue())
    }

    private data class Axis(
        val value: Float,
        val maxValue: Float,
    )

    @Composable
    private fun HarnessWindow(content: @Composable () -> Unit) {
        // `darkTheme` pinned rather than inherited from the host: the goldens and the measured boxes must not
        // depend on which system skin the machine running the build happens to report.
        ColumbaTheme(darkTheme = false) {
            Box(modifier = Modifier.requiredSize(windowWidthDp, windowHeightDp).testTag(HARNESS_WINDOW_TAG)) {
                content()
            }
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun WizardChrome(content: @Composable () -> Unit) {
        Scaffold(
            topBar = {
                TopAppBar(title = { Text(resText(R.string.tcp_wizard_choose_server)) })
            },
            bottomBar = {
                WizardBottomBar(
                    currentStepIndex = TcpClientWizardStep.SERVER_SELECTION.ordinal,
                    totalSteps = TcpClientWizardStep.entries.size,
                    buttonText = resText(R.string.tcp_wizard_next),
                    // Nothing is selected at first paint, which is the state every test here renders; the
                    // bar measures the same height with the button enabled, so this is fidelity, not a lever.
                    canProceed = false,
                    isSaving = false,
                    onButtonClick = {},
                )
            },
        ) { innerPadding ->
            Box(modifier = Modifier.fillMaxSize().padding(innerPadding)) { content() }
        }
    }

    companion object {
        /**
         * The community-server catalog every harness test pins, in list order: the step's `items()` block
         * keys rows by `"$host:$port"`, so these hosts must stay unique. Six rows is enough that the list
         * genuinely overflows both certified windows — the claim layer C makes is about reaching a row that
         * is not on screen, so a catalog that fits would make every check vacuous.
         */
        internal val COMMUNITY_SERVERS: List<TcpCommunityServer> =
            listOf(
                TcpCommunityServer(name = "Aurora Relay", host = "aurora.relay.example", port = 4242),
                TcpCommunityServer(name = "Basalt Hub", host = "basalt.hub.example", port = 4965),
                TcpCommunityServer(name = "Cinder Node", host = "cinder.node.example", port = 9034),
                TcpCommunityServer(name = "Dunmore Gateway", host = "dunmore.gw.example", port = 44860),
                TcpCommunityServer(name = "Ember Transport", host = "ember.tx.example", port = 4242),
                TcpCommunityServer(name = "Flint Point", host = "flint.point.example", port = 6969),
            )

        /** Row index of the custom-entry card: the `items` block is preceded by one `item {}` block. */
        internal const val CUSTOM_ROW_INDEX = 0

        /** Row index of the first community card: the `items` block is preceded by one `item {}` block. */
        internal const val FIRST_SERVER_ROW_INDEX = CUSTOM_ROW_INDEX + 1

        internal val LAST_SERVER_ROW_INDEX = COMMUNITY_SERVERS.size

        /** `ComposeUiHarness`'s reserved window-frame tag; private there, so restated here. */
        internal const val HARNESS_WINDOW_TAG = "columba-ui-harness-window"

        /** Slack for edge rounding, mirroring compose-ui-test's own bounds-assertion tolerance. */
        internal val CONTAINMENT_TOLERANCE_DP = 0.5.dp
    }
}
