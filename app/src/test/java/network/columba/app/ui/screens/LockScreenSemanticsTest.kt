package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import network.columba.app.R
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotTree
import network.columba.app.ui.theme.ColumbaTheme
import network.columba.app.viewmodel.AppUnlockViewModel
import network.columba.app.viewmodel.IdentityProtection
import io.mockk.coEvery
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import kotlinx.coroutines.flow.MutableStateFlow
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
 * Layer A for [LockScreen] (`.scratch/ui-extraction-harness/plan-harness.md` §1): the accessibility
 * tree of the real lock overlay per [IdentityProtection] verdict — the state that alone decides which
 * unlock affordances the screen offers.
 *
 * The lock screen is the app's privacy gate, and almost everything it communicates is plain text or an
 * affordance selection: a protected identity must see only the password path (plus the recovery escape
 * hatch), a device-credential identity must not see the password field, and the loading verdict must
 * offer nothing at all — a wrong affordance here is either a lock bypass (credential prompt on a
 * password-wrapped key) or a lockout (no path for a readable one). Renaming the subtitle, dropping the
 * wrong-password support line, or letting the loading state leak an affordance keeps every interaction
 * test green while breaking what a screen reader announces.
 *
 * Three goldens, one per [IdentityProtection] value. The recovery affordance is recorded in the
 * protected golden because the locked surface always hosts it when a recovery screen is available;
 * the device-credential auto-prompt is an Activity concern and is pinned nowhere (see
 * [LockScreenTest]'s class doc).
 *
 * Trees are single-window (`onAllNodes(isRoot())[0]`): the lock overlay hosts no dialog or sheet.
 *
 * Record mode follows the text-goldens convention: run the unit-test task with `-PrecordTexts` to
 * rewrite the files under `app/src/test/resources/semantics/` instead of asserting; compare runs must
 * omit the flag entirely (finding: `-PrecordTexts=false` still records).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class LockScreenSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private val viewModel = mockk<AppUnlockViewModel>()

    private fun resText(id: Int): String =
        ApplicationProvider.getApplicationContext<Application>().getString(id)

    private fun render(protection: IdentityProtection) {
        every { viewModel.protection } returns MutableStateFlow(protection)
        every { viewModel.refreshProtection() } just runs
        coEvery { viewModel.unlockWithPassword(any()) } coAnswers { false }
        composeRule.setContent {
            ColumbaTheme {
                LockScreen(
                    viewModel = viewModel,
                    onRecover = {},
                )
            }
        }
        composeRule.waitForIdle()
    }

    private fun tree(): String = composeRule.onAllNodes(isRoot())[0].snapshotTree()

    private fun textCount(text: String): Int =
        composeRule.onAllNodes(hasText(text), useUnmergedTree = true)
            .fetchSemanticsNodes().size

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
            "Semantics snapshot '${file.path}' is ${file.length()} bytes: an empty golden compares " +
                "against nothing and passes vacuously. Delete the file and re-record.",
            file.length() > 0L,
        )
        assertEquals(
            "Semantics tree differs from snapshot '$name' " +
                "(re-record with -PrecordTexts if the change is intentional)",
            file.readText(Charsets.UTF_8).trim(),
            contents.trim(),
        )
    }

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

    @Test
    fun loading_offersNoUnlockAffordance() {
        render(protection = IdentityProtection.LOADING)

        assertSnapshot(
            "LockScreen-loading",
            "verdict not read yet: the lock screen must offer no unlock path, so a stale or " +
                "in-flight read never launches the wrong credential UI",
            tree(),
        )
        assertEquals(0, textCount(resText(R.string.app_lock_unlock_button)))
    }

    @Test
    fun protected_offersThePasswordPathAndRecovery() {
        render(protection = IdentityProtection.PROTECTED)

        assertSnapshot(
            "LockScreen-protected",
            "password-wrapped key: the password field is the only unlock path, the wrong-password " +
                "line is absent until a failed attempt, and the recovery escape hatch is offered",
            tree(),
        )
        assertEquals(1, textCount(resText(R.string.app_lock_recover_identity)))
    }

    @Test
    fun notProtected_offersTheDeviceCredentialPath() {
        render(protection = IdentityProtection.NOT_PROTECTED)

        assertSnapshot(
            "LockScreen-notProtected",
            "device-only encrypted key: the credential unlock affordance replaces the password " +
                "field entirely",
            tree(),
        )
        assertEquals(0, textCount(resText(R.string.identity_password_old)))
    }
}
