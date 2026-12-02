package network.columba.app.ui.screens

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.test.ChatsScreenTestFixtures
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotAllWindows
import network.columba.app.viewmodel.BleConnectionsUiState
import network.columba.app.viewmodel.BleConnectionsViewModel
import network.columba.app.viewmodel.DebugInfo
import network.columba.app.viewmodel.DebugViewModel
import network.columba.app.viewmodel.InterfaceInfo
import network.columba.app.viewmodel.SettingsState
import network.columba.app.viewmodel.TestAnnounceResult
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File


/**
 * Layer A of the UI extraction harness for [IdentityScreen]
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1): the accessibility tree of the whole
 * debug screen as committed text, one golden per top-level state the screen can be in.
 *
 * This screen is five independently-stateful cards stacked in one scroll column (BLE
 * connections, Reticulum status, service control, interface list, test actions); each of its
 * six view-model flows can push a different card into a different branch, and the service
 * controls can be disabled by a *remote* condition (a shared Sideband instance) that no
 * button state of its own reveals. Today only the pure `InterfacesCardLogicTest` exists: a
 * refactor that drops the interface rows when the list grows, renames the manage action, or
 * silently loses the restart banner keeps every existing assertion green.
 *
 * The interface list lives in a `verticalScroll` column, not a `LazyColumn`: nothing recycles,
 * so the `default` golden (rendered with three interfaces - RNode online, TCP offline, Serial
 * failed) already pins the FULL list in one tree, as §2.1 requires; reachability below the
 * fold is pinned instead by the Layer C scroll tests.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class IdentityScreenSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    @Test
    fun default_recordsAllFiveCardsAndTheFullInterfaceList() {
        render(debugInfo = DebugInfo(isLoading = false, initialized = true, interfaces = INTERFACES))

        val tree = screenTree()
        assertSemanticsSnapshot(
            name = "IdentityScreen-default",
            state = "loaded, three interfaces (online/offline/failed), BLE success with no connections",
            tree = tree,
        )
        for (expected in DEFAULT_STRINGS) {
            assertTrue("screen node missing from the accessibility tree: $expected\n$tree", tree.contains(expected))
        }
    }

    @Test
    fun loading_recordsTheLoadingBranch() {
        render(debugInfo = DebugInfo(isLoading = true))

        val tree = screenTree()
        assertSemanticsSnapshot(
            name = "IdentityScreen-loading",
            state = "first frame while debugInfo is still loading",
            tree = tree,
        )
        for (expected in LOADING_STRINGS) {
            assertTrue("loading branch must say what it is doing: $expected\n$tree", tree.contains(expected))
        }
    }

    @Test
    fun testAnnounceResult_recordsTheSuccessReceiptWithHash() {
        render(
            debugInfo = DebugInfo(isLoading = false, initialized = true),
            testResult = TestAnnounceResult(success = true, hexHash = "abcd1234"),
        )

        val tree = screenTree()
        assertSemanticsSnapshot(
            name = "IdentityScreen-announceResult",
            state = "test announce returned success with a hex hash: receipt + Dismiss path",
            tree = tree,
        )
        for (expected in ANNOUNCE_RESULT_STRINGS) {
            assertTrue("announce receipt missing from the accessibility tree: $expected\n$tree", tree.contains(expected))
        }
    }

    @Test
    fun sharedInstance_recordsTheDisabledServiceAndBleGuard() {
        render(
            debugInfo = DebugInfo(isLoading = false, initialized = true),
            sharedReticulum = true,
        )

        val tree = screenTree()
        assertSemanticsSnapshot(
            name = "IdentityScreen-sharedInstance",
            state = "online shared Reticulum instance: service control and BLE both explain why they are off",
            tree = tree,
        )
        for (expected in SHARED_STRINGS) {
            assertTrue("shared-instance guard copy missing from the tree: $expected\n$tree", tree.contains(expected))
        }
    }

    // ========== Helpers ==========

    private fun render(
        debugInfo: DebugInfo,
        testResult: TestAnnounceResult? = null,
        sharedReticulum: Boolean = false,
    ) {
        val settingsViewModel = ChatsScreenTestFixtures.settingsViewModel()
        if (sharedReticulum) {
            every { settingsViewModel.state } returns
                MutableStateFlow(SettingsState(isSharedInstance = true, sharedInstanceOnline = true))
        }
        composeTestRule.setContent {
            IdentityScreen(
                settingsViewModel = settingsViewModel,
                viewModel = createMockDebugViewModel(debugInfo, testResult),
                bleConnectionsViewModel = createMockBleViewModel(),
            )
        }
        composeTestRule.waitForIdle()
    }

    @Suppress("NoRelaxedMocks") // DebugViewModel's surface is far wider than the flows these goldens read
    private fun createMockDebugViewModel(
        debugInfo: DebugInfo,
        testResult: TestAnnounceResult?,
    ): DebugViewModel {
        val viewModel = mockk<DebugViewModel>(relaxed = true)
        every { viewModel.debugInfo } returns MutableStateFlow(debugInfo)
        every { viewModel.networkStatus } returns MutableStateFlow("Unknown")
        every { viewModel.testAnnounceResult } returns MutableStateFlow(testResult)
        every { viewModel.isRestarting } returns MutableStateFlow(false)
        coEvery { viewModel.findInterfaceIdByName(any()) } returns 42L
        return viewModel
    }

    @Suppress("NoRelaxedMocks") // the screen only reads uiState; the permission paths stay unmocked boundaries
    private fun createMockBleViewModel(): BleConnectionsViewModel {
        val viewModel = mockk<BleConnectionsViewModel>(relaxed = true)
        every { viewModel.uiState } returns
            MutableStateFlow(
                BleConnectionsUiState.Success(
                    connections = emptyList(),
                    totalConnections = 0,
                    centralConnections = 0,
                    peripheralConnections = 0,
                ),
            )
        return viewModel
    }

    /** The merged tree - what a screen reader actually walks. */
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
        org.junit.Assert.assertEquals(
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
        /** Online RNode (stats chevron), offline TCP (tap-for-details), failed Serial. */
        val INTERFACES =
            listOf(
                InterfaceInfo(name = "RNode LoRa", type = "ColumbaRNodeInterface", online = true),
                InterfaceInfo(name = "TCP Client", type = "TCPClientInterface", online = false),
                InterfaceInfo(name = "Serial Port", type = "SerialInterface", online = false, error = "EACCES"),
            )

        /** All five card headers + the interface count + both service actions. */
        val DEFAULT_STRINGS =
            listOf(
                "Text = '[BLE Connections]'",
                "Text = '[Reticulum Status]'",
                "Text = '[Service Control]'",
                "Text = '[Test Actions]'",
                "Network Interfaces (3)",
                "RNode LoRa",
                "TCP Client",
                "Serial Port",
                "Send Test Announce",
                "Shutdown",
                "Restart",
            )

        val LOADING_STRINGS =
            listOf(
                "Text = '[Loading...]'",
            )

        val ANNOUNCE_RESULT_STRINGS =
            listOf(
                "Test announce sent!",
                "Hash: abcd1234",
                "Dismiss",
            )

        /** The remote-disable must explain itself twice: service control and BLE each. */
        val SHARED_STRINGS =
            listOf(
                "Service control is disabled while using a shared Reticulum instance",
                "BLE connections are not available while using a shared Reticulum instance",
            )
    }
}
