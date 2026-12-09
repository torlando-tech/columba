package network.columba.app.ui.components

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotAllWindows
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
 * Layer A for `rememberBluetoothPermissionController`
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1). The hook renders nothing of
 * its own (issue note): it hands back two click lambdas and, when Bluetooth
 * permissions are missing, drives a `BlePermissionBottomSheet`. The screen is
 * therefore characterized through a host composable declared here that wires the
 * lambdas to buttons, with `snapshotAllWindows` recording both the host and — the
 * part worth pinning — the sheet window the controller opens.
 *
 * What this pins for the `:ui` extraction: that a click with permissions missing opens
 * the rationale sheet labeled "Grant Permissions" while no request has been made yet,
 * and that the same sheet comes up labeled "Open Settings" once one has — the
 * `useAppSettings` routing is the only user-visible difference between those states.
 *
 * Record mode follows the text-goldens convention: run the unit-test task with
 * `-PrecordTexts` to rewrite the files under `app/src/test/resources/semantics/`
 * instead of asserting against them (omit the flag to compare; `-PrecordTexts=false`
 * recording anyway was fixed in #1375).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class BluetoothPermissionControllerSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun controllerHost_matchesSemanticsSnapshot() {
        renderHost()

        val tree = composeRule.snapshotAllWindows()
        assertSnapshot(
            name = "BluetoothPermissionController-host",
            state =
                "Host wiring the controller's two lambdas to buttons, Bluetooth permissions " +
                    "revoked and nothing clicked: no rationale sheet exists yet",
            tree = tree,
        )
        assertSnapshotHasContent(tree, HOST_ENABLE, HOST_SETTINGS)
        assertTrue(
            "The rationale sheet must not be open before a click; tree was:\n$tree",
            !tree.contains(SHEET_TITLE),
        )
    }

    @Test
    fun sheetOnFirstRequest_matchesSemanticsSnapshot() {
        renderHost()
        composeRule.onNodeWithText(HOST_ENABLE).performClick()
        composeRule.waitForIdle()

        val tree = composeRule.snapshotAllWindows()
        assertSnapshot(
            name = "BluetoothPermissionController-sheetFirstRequest",
            state =
                "Permissions revoked, 'enable' clicked with no earlier request: the rationale " +
                    "sheet with its primary action labeled 'Grant Permissions'",
            tree = tree,
        )
        assertSnapshotHasContent(tree, SHEET_TITLE, SHEET_DISMISS, ACTION_GRANT)
    }

    @Test
    fun sheetAfterEarlierDenial_matchesSemanticsSnapshot() {
        markPermissionsRequestedOnce()
        renderHost()
        composeRule.onNodeWithText(HOST_SETTINGS).performClick()
        composeRule.waitForIdle()

        val tree = composeRule.snapshotAllWindows()
        assertSnapshot(
            name = "BluetoothPermissionController-sheetAppSettings",
            state =
                "Permissions revoked, 'settings' clicked after an earlier request: the rationale " +
                    "sheet with its primary action switched to 'Open Settings'",
            tree = tree,
        )
        assertSnapshotHasContent(tree, SHEET_TITLE, SHEET_DISMISS, ACTION_SETTINGS)
        assertTrue(
            "The first-request label must be gone once a request was already made:\n$tree",
            !tree.contains(ACTION_GRANT),
        )
    }

    private fun renderHost() {
        composeRule.setContent {
            MaterialTheme {
                BluetoothPermissionHost(
                    onEnableRequested = {},
                    onOpenSettingsRequested = {},
                )
            }
        }
        composeRule.waitForIdle()
    }

    /** Guards against a snapshot of the wrong window: the tree must still name [expected]. */
    private fun assertSnapshotHasContent(
        tree: String,
        vararg expected: String,
    ) {
        val missing = expected.filterNot { tree.contains(it) }
        assertTrue(
            "Semantics snapshot is missing $missing; the captured tree was:\n$tree",
            missing.isEmpty(),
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
}

/**
 * Test-only screen: the controller has no output of its own, so its lambdas drive real
 * buttons and the sheet it opens becomes part of the observable screen.
 */
@Composable
private fun BluetoothPermissionHost(
    onEnableRequested: (Context) -> Unit,
    onOpenSettingsRequested: (Context) -> Unit,
) {
    val controller =
        rememberBluetoothPermissionController(
            onEnableRequested = onEnableRequested,
            onOpenSettingsRequested = onOpenSettingsRequested,
        )
    Column {
        Button(onClick = controller.onEnableClick) { Text(HOST_ENABLE) }
        Button(onClick = controller.onOpenSettingsClick) { Text(HOST_SETTINGS) }
    }
}

/** Bluetooth runtime permissions `BlePermissionManager` requires at the tested SDK. */
internal val BLE_REQUIRED_PERMISSIONS =
    arrayOf(
        Manifest.permission.BLUETOOTH_SCAN,
        Manifest.permission.BLUETOOTH_CONNECT,
        Manifest.permission.BLUETOOTH_ADVERTISE,
    )

/** The controller persists "we already asked" here, and routes to app settings after that. */
internal fun markPermissionsRequestedOnce() {
    permissionsPrefs().edit().putBoolean(KEY_REQUESTED_ONCE, true).apply()
}

internal fun clearPermissionsRequestedOnce() {
    permissionsPrefs().edit().remove(KEY_REQUESTED_ONCE).apply()
}

private fun permissionsPrefs(): SharedPreferences =
    ApplicationProvider
        .getApplicationContext<Application>()
        .getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)

internal const val PREFS_FILE = "bluetooth_permission_prefs"

internal const val KEY_REQUESTED_ONCE = "hasRequestedBluetoothPermissions"

private const val HOST_ENABLE = "host enable bluetooth"

private const val HOST_SETTINGS = "host open bluetooth settings"

internal const val SHEET_TITLE = "Bluetooth Permissions Required"

internal const val SHEET_DISMISS = "Not Now"

internal const val ACTION_GRANT = "Grant Permissions"

internal const val ACTION_SETTINGS = "Open Settings"
