package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.R
import network.columba.app.data.model.BleConnectionInfo
import network.columba.app.data.model.ConnectionType
import network.columba.app.test.BleTestFixtures
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotTree
import network.columba.app.viewmodel.BleConnectionsUiState
import network.columba.app.viewmodel.BleConnectionsViewModel
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.TimeZone

/**
 * Layer A for [BleConnectionStatusScreen]
 * (`.scratch/ui-extraction-harness/plan-harness.md` §2): the merged accessibility
 * tree of the real screen over a ViewModel seam pinned to one
 * [BleConnectionsUiState] per key state — the populated list with one BOTH
 * peer (performance metrics, Excellent signal, live duration, GMT-formatted
 * fixed seen-stamps), the Bluetooth-disabled branch, and the permissions-required
 * branch. The disabled and permissions branches had never been rendered by any
 * test before this class.
 *
 * Timestamps in the tree are pinned two ways: `firstSeen`/`lastSeen` are fixed
 * epochs formatted with the device timezone, so the class pins that timezone to
 * GMT before rendering, and `connectedAt` is a relative hour ago so the
 * hour-granular live duration renders as `1h 0m` regardless of when the run
 * happens.
 *
 * Record mode follows the text-goldens convention: run the unit-test task with
 * `-PrecordTexts` to rewrite the files under `app/src/test/resources/semantics/`
 * instead of asserting against them.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class BleConnectionStatusScreenSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private var defaultTimeZoneBeforePin: TimeZone? = null

    /**
     * `ConnectionCard` formats `firstSeen`/`lastSeen` with
     * `SimpleDateFormat(..., Locale.getDefault())`, which resolves the JVM
     * default timezone at render time. Pin it so one golden holds on every
     * host, and restore it afterwards so the pin cannot leak into other test
     * classes sharing this test JVM.
     */
    @Before
    fun pinDefaultTimezone() {
        defaultTimeZoneBeforePin = TimeZone.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone("GMT"))
    }

    @After
    fun restoreDefaultTimezone() {
        defaultTimeZoneBeforePin?.let(TimeZone::setDefault)
    }

    @Test
    fun successWithConnections_matchesSemanticsSnapshot() {
        val alpha =
            goldenConnection(
                peerName = "RNS-GoldenAlpha",
                currentMac = "AA:BB:CC:DD:EE:01",
                connectionType = ConnectionType.BOTH,
                rssi = -45,
                mtu = 247,
                withPerformance = true,
            )
        render(
            BleConnectionsUiState.Success(
                connections = listOf(alpha),
                totalConnections = 1,
                centralConnections = 1,
                peripheralConnections = 1,
            ),
        )
        val tree = rootTree()
        assertSnapshot(
            name = "BleConnectionStatusScreen-successWithConnections",
            state =
                "one BOTH peer, RSSI -45 (Excellent), MTU 247, performance section " +
                    "with 2.05 KB sent / 1.02 KB received / 95% success, live duration " +
                    "1h 0m, GMT-formatted fixed first/last-seen stamps",
            tree = tree,
        )
        assertTreeHasContent(
            tree,
            "BLE Connections",
            "RNS-GoldenAlpha",
            "AA:BB:CC:DD:EE:01",
            "1h 0m",
            "247 bytes",
            "Nov 14, 22:13:20",
            "Excellent",
            "-45 dBm",
            "Disconnect",
        )
    }

    @Test
    fun bluetoothDisabled_matchesSemanticsSnapshot() {
        render(BleConnectionsUiState.BluetoothDisabled)
        val tree = rootTree()
        assertSnapshot(
            name = "BleConnectionStatusScreen-bluetoothDisabled",
            state = "BluetoothDisabled branch: title, hint, full-width 'Turn ON' action, explanation card",
            tree = tree,
        )
        assertTreeHasContent(
            tree,
            "BLE Connections",
            "Bluetooth is turned off",
            "Turn on Bluetooth to see BLE connections",
            "Turn ON",
            "Enable Bluetooth to discover and connect to nearby BLE peers.",
        )
    }

    @Test
    fun permissionsRequired_matchesSemanticsSnapshot() {
        render(BleConnectionsUiState.PermissionsRequired)
        val tree = rootTree()
        assertSnapshot(
            name = "BleConnectionStatusScreen-permissionsRequired",
            state = "PermissionsRequired branch: PermissionDeniedCard with default permanently-denied message and settings action",
            tree = tree,
        )
        assertTreeHasContent(tree, resText(R.string.perm_denied_title), resText(R.string.perm_denied_default_message))
        assertTreeLacksContent(tree, "Bluetooth is turned off")
    }

    /**
     * A [BleConnectionInfo] whose every tree-visible timestamp is fixed:
     * `connectedAt` a full hour ago (the hour-granular formatter renders
     * `1h 0m` for a few seconds of run overhead), first/last seen a fixed epoch
     * (`Nov 14, 22:13:20` under the GMT pin).
     */
    private fun goldenConnection(
        peerName: String,
        currentMac: String,
        connectionType: ConnectionType,
        rssi: Int,
        mtu: Int,
        withPerformance: Boolean,
    ): BleConnectionInfo =
        BleTestFixtures.createBleConnectionInfo(
            peerName = peerName,
            currentMac = currentMac,
            connectionType = connectionType,
            rssi = rssi,
            mtu = mtu,
            connectedAt = System.currentTimeMillis() - 3_600_000L,
            firstSeen = 1_700_000_000_000L,
            lastSeen = 1_700_000_000_000L,
            bytesSent = if (withPerformance) 2_048L else 0L,
            bytesReceived = if (withPerformance) 1_024L else 0L,
            successRate = if (withPerformance) 0.95 else 0.0,
        )

    private fun render(state: BleConnectionsUiState) {
        val viewModel =
            mockk<BleConnectionsViewModel>().apply {
                every { this@apply.uiState } returns MutableStateFlow(state)
                every { refresh() } just Runs
                every { disconnectPeer(any()) } just Runs
                every { startPeriodicRefresh() } just Runs
                every { stopPeriodicRefresh() } just Runs
            }
        composeRule.setContent {
            BleConnectionStatusScreen(
                onBackClick = {},
                viewModel = viewModel,
            )
        }
        composeRule.waitForIdle()
    }

    /** The merged tree of the single rendered composition root. */
    private fun rootTree(): String = composeRule.onAllNodes(isRoot())[0].snapshotTree()

    private fun resText(id: Int): String = ApplicationProvider.getApplicationContext<Application>().getString(id)

    /**
     * Guards against a snapshot that captured the wrong root: the tree must still
     * name the [expected] strings the state is supposed to expose, not just an
     * empty scaffold.
     */
    private fun assertTreeHasContent(
        tree: String,
        vararg expected: String,
    ) {
        val missing = expected.filterNot { tree.contains(it) }
        assertTrue(
            "Semantics snapshot is missing $missing; the captured tree was:\n$tree",
            missing.isEmpty(),
        )
    }

    private fun assertTreeLacksContent(
        tree: String,
        vararg forbidden: String,
    ) {
        val present = forbidden.filter { tree.contains(it) }
        assertTrue(
            "Semantics snapshot must not contain $present; the captured tree was:\n$tree",
            present.isEmpty(),
        )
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
        val recorded = file.readText(Charsets.UTF_8)
        assertTrue(
            "Semantics tree differs from snapshot '$name' " +
                "(re-record with -PrecordTexts if the change is intentional):\n" +
                differenceReport(recorded, contents),
            recorded.trim() == contents.trim(),
        )
    }

    /** Same record switch as the text goldens: `-PrecordTexts` reaches the test JVM as `-DrecordTexts=true`. */
    private fun recordRequested(): Boolean {
        val value = System.getProperty("recordTexts").orEmpty()
        return value.isNotEmpty() && !value.equals("false", ignoreCase = true)
    }

    /** First differing line pair, so a drift failure points at the node that moved. */
    private fun differenceReport(
        recorded: String,
        actual: String,
    ): String {
        val recordedLines = recorded.trim().lines()
        val actualLines = actual.trim().lines()
        val index =
            (0 until maxOf(recordedLines.size, actualLines.size))
                .firstOrNull { i -> recordedLines.getOrNull(i) != actualLines.getOrNull(i) }
                ?: return "<files equal after trim>"
        return "first difference at line ${index + 1}:\n" +
            "  recorded: ${recordedLines.getOrNull(index) ?: "<eof>"}\n" +
            "  actual:   ${actualLines.getOrNull(index) ?: "<eof>"}"
    }

    /** Resolves the snapshot dir from the repo root, whatever the test task's working dir is. */
    private fun snapshotFile(name: String): File {
        var dir = File("").absoluteFile
        while (!File(dir, "settings.gradle.kts").exists() && dir.parentFile != null) {
            dir = dir.parentFile
        }
        return File(dir, "app/src/test/resources/semantics/$name.txt")
    }
}
