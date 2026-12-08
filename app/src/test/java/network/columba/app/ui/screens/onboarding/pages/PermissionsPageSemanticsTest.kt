package network.columba.app.ui.screens.onboarding.pages

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import network.columba.app.data.model.NotificationPrivacyLevel
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotTree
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
 * Layer A for [PermissionsPage] (`.scratch/ui-extraction-harness/plan-harness.md` §2):
 * the merged accessibility tree in the two key PermissionCard states — nothing
 * granted yet (both cards carry their Enable affordance) and both permissions
 * granted — plus a non-default message-privacy level in the granted state so
 * the [MessagePrivacySection] radio state lands in a golden too.
 *
 * Record mode follows the text-goldens convention: run the unit-test task with
 * `-PrecordTexts` to rewrite the files under `app/src/test/resources/semantics/`
 * instead of asserting against them.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class PermissionsPageSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun nothingGranted_matchesSemanticsSnapshot() {
        render(notificationsGranted = false, batteryOptimizationExempt = false)
        val tree = rootTree()
        assertSnapshot(
            name = "PermissionsPage-nothingGranted",
            state = "both PermissionCards ungranted (Enable affordance), message privacy at default FULL, Back/Continue",
            tree = tree,
        )
        assertTreeHasContent(
            tree,
            "Stay Connected",
            "New messages arrive",
            "Notifications",
            "Unrestricted Battery",
            "Message privacy",
            "Back",
            "Continue",
        )
    }

    @Test
    fun allGrantedNameOnlyPrivacy_matchesSemanticsSnapshot() {
        render(
            notificationsGranted = true,
            batteryOptimizationExempt = true,
            notificationPrivacyLevel = NotificationPrivacyLevel.NAME_ONLY,
        )
        val tree = rootTree()
        assertSnapshot(
            name = "PermissionsPage-allGrantedNameOnlyPrivacy",
            state = "both PermissionCards granted, message privacy switched to 'Name only'",
            tree = tree,
        )
        assertTreeHasContent(tree, "Name only", "Name and message")
    }

    private fun render(
        notificationsGranted: Boolean,
        batteryOptimizationExempt: Boolean,
        notificationPrivacyLevel: NotificationPrivacyLevel = NotificationPrivacyLevel.FULL,
    ) {
        composeRule.setContent {
            MaterialTheme {
                PermissionsPage(
                    notificationsGranted = notificationsGranted,
                    batteryOptimizationExempt = batteryOptimizationExempt,
                    notificationPrivacyLevel = notificationPrivacyLevel,
                    onEnableNotifications = {},
                    onEnableBatteryOptimization = {},
                    onNotificationPrivacyLevelChange = {},
                    onBack = {},
                    onContinue = {},
                )
            }
        }
        composeRule.waitForIdle()
    }

    /** The merged tree of the single rendered composition root. */
    private fun rootTree(): String = composeRule.onAllNodes(isRoot())[0].snapshotTree()

    /**
     * Guards against a snapshot that captured the wrong root: the tree must still
     * name the expected strings the state is supposed to expose, not just an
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
