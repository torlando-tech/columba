package network.columba.app.ui.screens

import android.app.Application
import android.bluetooth.BluetoothAdapter
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.createComposeRule
import network.columba.app.data.database.entity.InterfaceEntity
import network.columba.app.rns.host.manager.CurrentTransport
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotAllWindows
import network.columba.app.test.withWindowHeightDp
import network.columba.app.viewmodel.TransportInterfaceInfo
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
 * Layer A for `InterfaceManagementScreen.kt`
 * (`.scratch/ui-extraction-harness/plan-harness.md` §3): the merged accessibility trees of the
 * composables this file owns — the interface card in each of the status states its truth tables
 * produce, the empty view, the long-press context menu, the discovered-interface summary, the
 * shared-instance host group and the delete confirmation.
 *
 * **Why no tree of the screen itself:** [InterfaceManagementScreen] calls
 * `hiltViewModel<InterfaceImportViewModel>()` inside its body (line 133) rather than as a
 * defaulted parameter, so composing it outside a Hilt component graph throws
 * `IllegalStateException: Given component holder class androidx.activity.ComponentActivity does
 * not implement interface dagger.hilt.internal.GeneratedComponent` before the first frame.
 * Faking that in test code would be DI scaffolding, not characterization (plan §8), so the
 * screen-level golden is filed as a gap in `.scratch/ui-extraction-harness/findings/` and this
 * class pins the surfaces that DO compose.
 *
 * Every tree is taken with [snapshotAllWindows] rather than a single root: the context menu and
 * the dialogs are their own compose windows, and those are exactly the labels a `:ui` extraction
 * can silently lose.
 *
 * Each test asserts the meaningful strings alongside the file, so a golden that captured the
 * wrong (or an empty) root fails even when the recorded text is re-recorded over.
 *
 * Record mode follows the text-goldens convention: run the unit-test task with `-PrecordTexts`
 * to rewrite the files under `app/src/test/resources/semantics/` instead of asserting.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class InterfaceManagementScreenSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun onlineAutoInterfaceCard_matchesSemanticsSnapshot() {
        renderCard(
            AUTO,
            currentTransport = CurrentTransport.WIFI_LIKE,
            isOnline = true,
            peerCount = 3,
        )
        val tree = composeRule.snapshotAllWindows()
        assertSnapshot(
            name = "InterfaceManagementCard-onlineAutoInterface",
            state =
                "an enabled AutoInterface running on Wi-Fi: type label and group id under the " +
                    "name, the info-tone 'Wi-Fi only' restriction chip, 'Online' status, a " +
                    "'3 peers' count and an enabled checked switch",
            tree = tree,
        )
        assertTreeHasContent(
            tree,
            "Auto Home",
            "Auto Discovery",
            "columba-lan",
            "Wi-Fi only",
            "Online",
            "3 peers",
            "Auto Discovery interface",
        )
        assertTreeLacksContent(tree, "Offline", "Restricted", "Interface Offline", "Disabled")
    }

    @Test
    fun restrictedAutoInterfaceCard_matchesSemanticsSnapshot() {
        renderCard(
            AUTO,
            currentTransport = CurrentTransport.CELLULAR,
            isOnline = false,
            onErrorClick = {},
        )
        val tree = composeRule.snapshotAllWindows()
        assertSnapshot(
            name = "InterfaceManagementCard-restrictedAutoInterface",
            state =
                "the same Wi-Fi-only interface while the device is on cellular: the runtime " +
                    "filter dropped it, so the right column reads 'Restricted' (not 'Offline') " +
                    "and the paused restriction chip appears; the offline error line is present " +
                    "and clickable, because the card hands the reason to a detail dialog",
            tree = tree,
        )
        assertTreeHasContent(
            tree,
            "Auto Home",
            "Restricted",
            "Wi-Fi only · paused",
            "Interface Offline",
        )
        assertTreeLacksContent(tree, "Online", "Disabled", "Pairing required")
    }

    @Test
    fun blePairingRequiredCard_matchesSemanticsSnapshot() {
        renderCard(RNODE, isOnline = false, statusReason = "pairing_required")
        val tree = composeRule.snapshotAllWindows()
        assertSnapshot(
            name = "InterfaceManagementCard-blePairingRequired",
            state =
                "a Bluetooth-mode RNode whose pairing was lost: the 'Pairing required' chip replaces " +
                    "the generic 'Interface Offline' error text and carries the 'Repair' action the " +
                    "screen always wires, while the status column still reads 'Offline'",
            tree = tree,
        )
        assertTreeHasContent(
            tree,
            "RNode E517 BLE",
            "RNode LoRa",
            "BLE · RNode E517",
            "Pairing required",
            "Repair",
            "Offline",
        )
        assertTreeLacksContent(tree, "Interface Offline", "BLE permission required", "Bluetooth Off")
    }

    @Test
    fun noInterfaces_matchesSemanticsSnapshot() {
        render { EmptyInterfacesView() }
        val tree = composeRule.snapshotAllWindows()
        assertSnapshot(
            name = "InterfaceManagementEmpty-noInterfaces",
            state =
                "no interface rows at all: the headline and the hint that names the + button as " +
                    "the way out; no card, no switch, no menu",
            tree = tree,
        )
        assertTreeHasContent(
            tree,
            "No interfaces configured",
            "Tap + to add your first network interface",
        )
        assertTreeLacksContent(tree, "Online", "Interface Discovery", "More options")
    }

    @Test
    fun cardContextMenu_matchesSemanticsSnapshot() {
        render {
            Box {
                InterfaceCardContextMenu(
                    expanded = true,
                    onDismiss = {},
                    onEdit = {},
                    onDelete = {},
                    onCopyConfig = {},
                    onShareConfig = {},
                )
            }
        }
        val tree = composeRule.snapshotAllWindows()
        assertSnapshot(
            name = "InterfaceManagementCardContextMenu-open",
            state =
                "the long-press menu over a portable (TCP) interface: Edit, Copy config, Share " +
                    "config, a divider, then the error-toned Delete; the menu is its own window, " +
                    "so only snapshotAllWindows can see these labels",
            tree = tree,
        )
        assertTreeHasContent(
            tree,
            "Edit interface",
            "Copy config",
            "Share config",
            "Delete interface",
        )
    }

    @Test
    fun discoveredSummaryCard_matchesSemanticsSnapshot() {
        render {
            DiscoveredInterfacesSummaryCard(
                totalCount = 6,
                availableCount = 3,
                unknownCount = 2,
                staleCount = 1,
                isDiscoveryEnabled = true,
                onClick = {},
            )
        }
        val tree = composeRule.snapshotAllWindows()
        assertSnapshot(
            name = "InterfaceManagementDiscovered-populated",
            state =
                "discovery enabled with six found interfaces split 3 available / 2 unknown / " +
                    "1 stale, plus the 'View details' affordance on the chevron",
            tree = tree,
        )
        assertTreeHasContent(
            tree,
            "Interface Discovery",
            "6 interfaces found via RNS Discovery",
            "3 available",
            "2 unknown",
            "1 stale",
            "View details",
        )
        assertTreeLacksContent(tree, "Tap to configure RNS 1.1.x interface discovery")
    }

    @Test
    fun sharedInstanceGroup_matchesSemanticsSnapshot() {
        render {
            Column {
                SharedInstanceHostCard(host = SHARED_HOST, clientCount = 2)
                SpawnedPeerCard(info = SHARED_CLIENT)
            }
        }
        val tree = composeRule.snapshotAllWindows()
        assertSnapshot(
            name = "InterfaceManagementSharedInstance-hostAndClients",
            state =
                "the runtime shared-instance group: the host card naming its icon 'Shared " +
                    "Instance host' with its two connected apps, then one indented spawned-" +
                    "client row with its own Online label",
            tree = tree,
        )
        assertTreeHasContent(
            tree,
            "Shared Instance (host)",
            "2 apps connected",
            "Shared Instance (client:49213)",
            "Online",
        )
        assertTreeLacksContent(tree, "1 apps connected", "Tap + to add")
    }

    @Test
    fun deleteConfirmation_matchesSemanticsSnapshot() {
        render {
            DeleteConfirmationDialog(
                interfaceName = TCP.name,
                onConfirm = {},
                onDismiss = {},
            )
        }
        val tree = composeRule.snapshotAllWindows()
        assertSnapshot(
            name = "InterfaceManagementDeleteDialog-prompt",
            state =
                "the delete confirmation for a TCP client: the warning icon, the named " +
                    "cannot-be-undone body, and Delete / Cancel as separate actions",
            tree = tree,
        )
        assertTreeHasContent(
            tree,
            "Delete Interface?",
            "Are you sure you want to delete \"Laptop TCP\"?",
            "Delete",
            "Cancel",
        )
        assertTreeLacksContent(tree, "Edit interface", "Apply Changes")
    }

    // ========== Helpers ==========

    /**
     * One card in one explicit state. The defaults are the calm case — Bluetooth on, permissions
     * granted, no runtime reason — so each test states only what its state is about. Click and
     * long-click are wired as the screen wires them, which is what puts the merged card node (and
     * its accessibility actions) into the tree at all.
     */
    private fun renderCard(
        entity: InterfaceEntity,
        currentTransport: CurrentTransport = CurrentTransport.NONE,
        isOnline: Boolean? = null,
        peerCount: Int = 0,
        statusReason: String? = null,
        onErrorClick: (() -> Unit)? = null,
    ) {
        render {
            InterfaceCard(
                interfaceEntity = entity,
                onClick = {},
                onClickLabel = "View interface details",
                onLongClick = {},
                onLongClickLabel = "Interface actions",
                onToggle = {},
                bluetoothState = BluetoothAdapter.STATE_ON,
                blePermissionsGranted = true,
                currentTransport = currentTransport,
                isOnline = isOnline,
                statusReason = statusReason,
                peerCount = peerCount,
                onErrorClick = onErrorClick,
                // The screen wires repair unconditionally (InterfaceManagementScreen.kt:403), so the
                // harness wires it too: a golden without it would characterize an action no user sees.
                onRepairPairing = {},
            )
        }
    }

    private fun render(content: @Composable () -> Unit) {
        composeRule.setContent {
            MaterialTheme {
                withWindowHeightDp(800) { content() }
            }
        }
        composeRule.waitForIdle()
    }

    /**
     * Guards against a snapshot that captured the wrong root: the tree must still name the
     * [expected] strings the state is supposed to expose, not just an empty scaffold.
     */
    private fun assertTreeHasContent(
        tree: String,
        vararg expected: String,
    ) {
        for (needle in expected) {
            assertTrue("Semantics tree is missing '$needle':\n$tree", tree.contains(needle))
        }
    }

    private fun assertTreeLacksContent(
        tree: String,
        vararg forbidden: String,
    ) {
        for (needle in forbidden) {
            assertTrue("Semantics tree must not contain '$needle':\n$tree", !tree.contains(needle))
        }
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
        assertEquals(
            "Semantics tree differs from snapshot '$name' " +
                "(re-record with -PrecordTexts if the change is intentional)",
            file.readText(Charsets.UTF_8).trim(),
            contents.trim(),
        )
    }

    /** Same record switch as the text goldens: `-PrecordTexts` reaches the test JVM as `-DrecordTexts=true`. */
    private fun recordRequested(): Boolean {
        val value = System.getProperty("recordTexts").orEmpty()
        return value.isNotEmpty() && !value.equals("false", ignoreCase = true)
    }

    /** Resolves the snapshot dir from the repo root, whatever the test task's working dir is. */
    private fun snapshotFile(name: String): File {
        var dir = File("").absoluteFile
        while (!File(dir, "settings.gradle.kts").exists() && dir.parentFile != null) {
            dir = dir.parentFile
        }
        return File(dir, "app/src/test/resources/semantics/$name.txt")
    }

    companion object {
        /**
         * An AutoInterface defaults to `WIFI_ONLY` (see `parseRestrictionForEntity`), so one
         * entity is `Allowed` on Wi-Fi and `Blocked` on cellular — the two card goldens pin both
         * sides of that truth table without inventing a second fixture.
         */
        private val AUTO =
            InterfaceEntity(
                id = 1,
                name = "Auto Home",
                type = "AutoInterface",
                configJson = """{"group_id":"columba-lan","discovery_scope":"link","mode":"full"}""",
            )

        private val TCP =
            InterfaceEntity(
                id = 2,
                name = "Laptop TCP",
                type = "TCPClient",
                configJson = """{"target_host":"10.0.0.245","target_port":4242}""",
            )

        private val RNODE =
            InterfaceEntity(
                id = 3,
                name = "RNode E517 BLE",
                type = "RNode",
                configJson = """{"connection_mode":"ble","target_device_name":"RNode E517"}""",
            )

        /** Names match `PythonRnsTransportAdmin.labelLocalInterface()` output. */
        private val SHARED_HOST =
            TransportInterfaceInfo(
                name = "Shared Instance (host)",
                type = "SHARED_INSTANCE",
                isOnline = true,
                canSend = true,
                parentName = null,
            )

        private val SHARED_CLIENT =
            TransportInterfaceInfo(
                name = "Shared Instance (client:49213)",
                type = "SHARED_INSTANCE",
                isOnline = true,
                canSend = true,
                parentName = "Shared Instance (host)",
            )
    }
}
