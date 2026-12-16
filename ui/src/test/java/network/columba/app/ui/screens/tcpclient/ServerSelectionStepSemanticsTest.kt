package network.columba.app.ui.screens.tcpclient

import android.app.Application
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import network.columba.app.ui.R
import network.columba.app.data.model.TcpCommunityServer
import network.columba.app.test.TcpClientWizardTestFixtures
import network.columba.app.test.snapshotTree
import network.columba.app.viewmodel.TcpClientWizardState
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Layer A (semantics snapshot) for `ServerSelectionStep.kt` (issue 138): the merged accessibility tree of the
 * real step over the strict ViewModel seam of [ServerSelectionStepHarnessRig], one pinned state per thing the
 * signature can vary.
 *
 * The frame is 411 dp wide — the width both layer-C runners certify, so the recorded line wrapping is the
 * wrapping a phone shows — and 1600 dp tall on purpose. A `LazyColumn` composes only what its viewport shows,
 * so a golden taken in a phone-tall frame would silently characterize the visible prefix and call it the step
 * (plan §2.1 item 4). With the frame taller than the content every row composes: [assertEveryRowOf] is the
 * check that says so, because a row the list never composed is a row whose name and `host:port` are absent
 * from the tree. The wizard's title bar and bottom bar are switched off here (rig's `renderHostChrome`): the
 * goldens pin the step, and `TcpClientWizardScreen` has its own issue.
 *
 * Four states:
 *  - [nothingSelected]: the catalog rendered with no selection anywhere — the list order, both labels of every
 *    row, and the absence of the selection indicator, which is the only feedback the step gives;
 *  - [serverSelected]: a community server selected, so that one row carries the `Selected` icon and its text
 *    turns bold — a card's selection is asserted in the golden, plus one explicit count so a bug that marked
 *    every row selected cannot hide in a tree that merely grew;
 *  - [customModeSelected]: custom entry selected instead, which puts the indicator on the custom card;
 *  - [emptyServerList]: `getCommunityServers()` empty, the path that must keep the manual entry usable.
 *
 * Re-record with `./gradlew :app:testNoSentryKotlinBackendDebugUnitTest --tests
 * 'network.columba.app.ui.screens.tcpclient.ServerSelectionStepSemanticsTest' -PrecordTexts`, review the diff,
 * then run again with the flag omitted (a comparison run that carries the flag records, and so proves
 * nothing).
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    qualifiers = "w411dp-h891dp-xhdpi",
)
class ServerSelectionStepSemanticsTest : ServerSelectionStepHarnessRig() {
    override val windowWidthDp: Dp = GOLDEN_FRAME_WIDTH_DP

    override val windowHeightDp: Dp = GOLDEN_FRAME_HEIGHT_DP

    override val renderHostChrome: Boolean = false

    @Test
    fun nothingSelected_matchesSemanticsSnapshot() {
        render(TcpClientWizardTestFixtures.serverSelectionState(), COMMUNITY_SERVERS)

        val tree = snapshot()
        assertSnapshot(
            name = "ServerSelectionStep-nothingSelected",
            state =
                "the community catalog with nothing selected: header title and description, then the " +
                    "custom-entry card followed by one card per server (name plus host:port), then the " +
                    "spacing row; no Selected indicator anywhere",
            tree = tree,
        )
        assertTreeHasContent(tree, headerTexts())
        assertEveryRowOf(tree, COMMUNITY_SERVERS)
        assertSelectionIndicators(0)
    }

    @Test
    fun serverSelected_matchesSemanticsSnapshot() {
        val selected = COMMUNITY_SERVERS[SELECTED_ROW]
        render(TcpClientWizardTestFixtures.serverSelectionState(selectedServer = selected), COMMUNITY_SERVERS)

        val tree = snapshot()
        assertSnapshot(
            name = "ServerSelectionStep-serverSelected",
            state =
                "community server '${selected.name}' (${selected.host}:${selected.port}) selected: that one " +
                    "row carries the Selected icon and its name is bold, every other row and the custom-entry " +
                    "card are unselected",
            tree = tree,
        )
        assertEveryRowOf(tree, COMMUNITY_SERVERS)
        assertSelectionIndicators(1)
    }

    @Test
    fun customModeSelected_matchesSemanticsSnapshot() {
        render(TcpClientWizardTestFixtures.serverSelectionState(isCustomMode = true), COMMUNITY_SERVERS)

        val tree = snapshot()
        assertSnapshot(
            name = "ServerSelectionStep-customModeSelected",
            state =
                "custom entry selected: the custom-entry card carries the Selected icon and every community " +
                    "server row is unselected, which is the state the user reaches from the card's own tap",
            tree = tree,
        )
        assertTreeHasContent(
            tree,
            listOf(resText(R.string.tcp_wizard_custom), resText(R.string.tcp_wizard_custom_desc)),
        )
        assertEveryRowOf(tree, COMMUNITY_SERVERS)
        assertSelectionIndicators(1)
    }

    @Test
    fun emptyServerList_matchesSemanticsSnapshot() {
        render(TcpClientWizardTestFixtures.serverSelectionState(), emptyList())

        val tree = snapshot()
        assertSnapshot(
            name = "ServerSelectionStep-emptyServerList",
            state =
                "no community servers at all: header, description and the custom-entry card, then only the " +
                    "spacing row; the manual path stays reachable and the step renders no placeholder",
            tree = tree,
        )
        assertTreeHasContent(tree, headerTexts())
        assertEveryRowOf(tree, emptyList())
        assertSelectionIndicators(0)
    }

    private fun render(
        state: TcpClientWizardState,
        servers: List<TcpCommunityServer>,
    ) {
        stubStepSeams(servers)
        viewModel.state.value = state
        renderStep()
    }

    private fun snapshot(): String = composeRule.onRoot().snapshotTree()

    /**
     * Every row of [servers] present exactly once, and no row of the pinned catalog that is *not* in
     * [servers] present at all. This is the anti-truncation check: an uncomposed `LazyColumn` row is missing
     * text rather than marked invisible, so comparing the whole catalog against the tree is what proves the
     * golden describes the step and not the first screenful of it.
     */
    private fun assertEveryRowOf(
        tree: String,
        servers: List<TcpCommunityServer>,
    ) {
        val missing =
            servers
                .flatMap { server -> listOf(server.name, "${server.host}:${server.port}") }
                .filterNot { tree.contains(it) }
        assertTrue("the snapshot is missing $missing; the captured tree was:\n$tree", missing.isEmpty())
        val unexpected =
            COMMUNITY_SERVERS
                .filterNot { servers.contains(it) }
                .flatMap { server -> listOf(server.name, "${server.host}:${server.port}") }
                .filter { tree.contains(it) }
        assertTrue("the snapshot contains rows it should not: $unexpected; the tree was:\n$tree", unexpected.isEmpty())
    }

    /**
     * How many rows report themselves selected. A characterization test that only compared text would still
     * pass if a regression drew the indicator on every card, so the count is asserted on the accessibility
     * tree directly: the step's `if (isSelected)` branches (`ServerSelectionStep.kt:87-163`) are the behavior.
     */
    private fun assertSelectionIndicators(expected: Int) {
        val found = composeRule.onAllNodes(hasContentDescription(resText(R.string.tcp_wizard_selected)))
        val nodes = found.fetchSemanticsNodes().size
        assertTrue(
            "expected $expected selected indicator(s) in the accessibility tree, found $nodes; the captured " +
                "tree was:\n${snapshot()}",
            nodes == expected,
        )
    }

    /** The step's own fixed header block: title, description, and the custom-entry card's two labels. */
    private fun headerTexts(): List<String> =
        listOf(
            resText(R.string.tcp_wizard_choose_server),
            resText(R.string.tcp_wizard_choose_server_desc),
            resText(R.string.tcp_wizard_custom),
            resText(R.string.tcp_wizard_custom_desc),
        )

    private fun assertTreeHasContent(
        tree: String,
        expected: List<String>,
    ) {
        val missing = expected.filterNot { tree.contains(it) }
        assertTrue("Semantics snapshot is missing $missing; the captured tree was:\n$tree", missing.isEmpty())
    }

    private fun assertSnapshot(
        name: String,
        state: String,
        tree: String,
    ) {
        val file = snapshotFile(name)
        val contents = "# $state\n${tree.trimEnd()}\n"
        if (recordRequested()) {
            file.parentFile?.mkdirs()
            file.writeText(contents, Charsets.UTF_8)
            return
        }
        assertTrue(
            "Semantics snapshot '${file.path}' is missing. Re-run with -PrecordTexts to record it.",
            file.exists(),
        )
        assertTrue(
            "Semantics tree differs from snapshot '${file.path}' " +
                "(re-record with -PrecordTexts if the change is intentional)\n" +
                "--- expected ---\n${file.readText(Charsets.UTF_8)}\n--- actual ---\n$contents",
            file.readText(Charsets.UTF_8).trim() == contents.trim(),
        )
    }

    /** Same record switch as the text goldens: `-PrecordTexts` reaches the test JVM as `-DrecordTexts=true`. */
    private fun recordRequested(): Boolean {
        val value = System.getProperty("recordTexts").orEmpty()
        return value.isNotEmpty() && !value.equals("false", ignoreCase = true)
    }

    /** `ui/src/test/resources/semantics`, resolved from either the module or the repo root. */
    private fun snapshotFile(name: String): File = File(semanticsDir(), "$name.txt")

    private fun semanticsDir(): File {
        val cwd = File("").absoluteFile
        listOf("src/test/resources/semantics", "ui/src/test/resources/semantics")
            .map { File(cwd, it) }
            .firstOrNull { it.isDirectory }
            ?.let { return it }
        var dir = cwd
        while (!File(dir, "settings.gradle.kts").exists() && dir.parentFile != null) {
            dir = dir.parentFile
        }
        return File(dir, "ui/src/test/resources/semantics")
    }

    private companion object {
        /**
         * The golden frame: the certified layer-C width, tall enough that the pinned catalog composes in full
         * (the catalog plus header plus the 100 dp clearance fits in well under this), so the recorded tree is
         * the whole step rather than whatever a phone-height viewport happened to show.
         */
        private val GOLDEN_FRAME_WIDTH_DP = 411.dp

        private val GOLDEN_FRAME_HEIGHT_DP = 1600.dp

        /** Which pinned server the `serverSelected` golden selects: not the first, so per-row selection is pinned. */
        private const val SELECTED_ROW = 3
    }
}
