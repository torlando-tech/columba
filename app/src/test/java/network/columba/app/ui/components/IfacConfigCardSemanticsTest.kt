package network.columba.app.ui.components

import android.app.Application
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotTree
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Layer A (semantics snapshot) for [IfacConfigCard].
 *
 * The card is the shared IFAC (network access) credential block used by the TCP
 * Client wizard, the RNode wizard and the interface-config dialog, so its
 * characterization is what keeps those three call sites identical after the `:ui`
 * extraction. Every string here is copied verbatim from `values/strings.xml`; the
 * masked-passphrase glyphs come from Compose's own `PasswordVisualTransformation`.
 *
 * Four states, one per thing the signature can vary:
 *  - [defaultState]: filled fields, masked passphrase, no errors - the tree pins
 *    the plaintext absent from the accessibility node and the dots present, so a
 *    leaked credential on screen fails;
 *  - [passphraseVisible]: plaintext renders and the eye icon flips to
 *    "Hide passphrase";
 *  - [withErrors]: both `…Error` arguments set, so each field gains its supporting
 *    text and error state;
 *  - [wizardCopy]: a wizard-specific `description` replaces the shared one.
 *
 * Re-record a golden with `./gradlew :app:testNoSentryKotlinBackendDebugUnitTest
 * --tests '<this class>' -PrecordTexts`, review the diff, then run without the flag
 * again. See `.scratch/ui-extraction-harness/plan-harness.md` §2.3.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xhdpi", application = Application::class)
class IfacConfigCardSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun snapshot_defaultState() {
        setContent(
            networkName = "columba-net",
            passphrase = "hunter2-passphrase",
            passphraseVisible = false,
        )
        composeRule.waitForIdle()

        val tree = composeRule.onAllNodes(isRoot())[0].snapshotTree()
        // Guard: the snapshot is only meaningful if it carries the card's own text.
        listOf(
            "IFAC (Network Access)",
            "Network Name",
            "Passphrase",
            "Show passphrase",
        ).forEach { entry -> assertTrue("snapshot lost '$entry'", tree.contains(entry)) }
        // Masked rendering is the credential-disclosure contract: what the user sees is
        // `EditableText`, and it must be bullets. Compose additionally publishes
        // `InputText` with the unmasked value (autofill/accessibility), which the golden
        // pins so an extraction cannot quietly widen or lose it - see
        // .scratch/ui-extraction-harness/findings/harness-wave1-019-ifac-inputtext-plaintext.md
        assertTrue(
            "the passphrase field must render as 18 bullets for the 18-character value",
            tree.contains("EditableText = '••••••••••••••••••'"),
        )
        assertTrue(
            "the masked value must not leak into the visible text of the passphrase field",
            tree.lineSequence()
                .filter { it.contains("hunter2-passphrase") }
                .all { it.trimStart().startsWith("InputText") },
        )
        assertGolden("IfacConfigCard", tree)
    }

    @Test
    fun snapshot_passphraseVisible() {
        setContent(
            networkName = "columba-net",
            passphrase = "hunter2-passphrase",
            passphraseVisible = true,
        )
        composeRule.waitForIdle()

        val tree = composeRule.onAllNodes(isRoot())[0].snapshotTree()
        listOf(
            "hunter2-passphrase",
            "Hide passphrase",
        ).forEach { entry -> assertTrue("snapshot lost '$entry'", tree.contains(entry)) }
        assertGolden("IfacConfigCard-passphraseVisible", tree)
    }

    @Test
    fun snapshot_withErrors() {
        setContent(
            networkName = "way-too-long-ifac-network-name",
            passphrase = "x",
            passphraseVisible = false,
            networkNameError = "Network name must be shorter",
            passphraseError = "Passphrase too short",
        )
        composeRule.waitForIdle()

        val tree = composeRule.onAllNodes(isRoot())[0].snapshotTree()
        listOf(
            "Network name must be shorter",
            "Passphrase too short",
        ).forEach { entry -> assertTrue("snapshot lost the error text '$entry'", tree.contains(entry)) }
        assertGolden("IfacConfigCard-withErrors", tree)
    }

    @Test
    fun snapshot_wizardCopy() {
        setContent(
            networkName = "",
            passphrase = "",
            passphraseVisible = false,
            description = "Only interfaces with matching credentials can communicate",
        )
        composeRule.waitForIdle()

        val tree = composeRule.onAllNodes(isRoot())[0].snapshotTree()
        assertTrue(
            "snapshot lost the wizard-specific description",
            tree.contains("Only interfaces with matching credentials can communicate"),
        )
        // The shared copy must be gone, not appended: only one description renders.
        assertTrue(
            "the default description leaked alongside the wizard copy: $tree",
            !tree.contains("Leave blank unless the remote interface requires"),
        )
        assertGolden("IfacConfigCard-wizardCopy", tree)
    }

    private fun setContent(
        networkName: String,
        passphrase: String,
        passphraseVisible: Boolean,
        description: String? = null,
        networkNameError: String? = null,
        passphraseError: String? = null,
    ) {
        composeRule.setContent {
            IfacConfigCard(
                networkName = networkName,
                passphrase = passphrase,
                passphraseVisible = passphraseVisible,
                onNetworkNameChange = {},
                onPassphraseChange = {},
                onPassphraseVisibilityToggle = {},
                description = description,
                networkNameError = networkNameError,
                passphraseError = passphraseError,
            )
        }
    }

    private fun assertGolden(
        name: String,
        tree: String,
    ) {
        val file = goldenFile(name)
        val normalized = tree.normalized()
        if (recording) {
            file.parentFile?.mkdirs()
            file.writeText(normalized)
            return
        }
        assertTrue(
            "Semantics snapshot '$name' is missing - record it with " +
                "./gradlew :app:testNoSentryKotlinBackendDebugUnitTest --tests " +
                "'${javaClass.name}' -PrecordTexts, review the recorded tree, and re-run.",
            file.exists(),
        )
        val expected = file.readText().normalized()
        assertTrue(
            "Semantics tree differs from snapshot '$name'\n" +
                "--- expected (${file.path}) ---\n$expected\n--- actual ---\n$normalized",
            normalized == expected,
        )
    }

    // printToString() renders some property values with Object.toString(), which
    // carries a per-JVM identity hash; fold it so a golden recorded in one test JVM
    // does not drift in the next with no screen change. Local copy until the central
    // fix lands in ComposeUiHarness (`.scratch/ui-extraction-harness/findings/
    // harness-wave1-006-007-013.md` 1).
    private fun String.normalized(): String = replace(identityHash) { "${it.groupValues[1]}@<id>" }

    private fun goldenFile(name: String): File {
        val workingDir = File(System.getProperty("user.dir"))
        val candidates =
            listOf(
                File(workingDir, "src/test/resources/semantics/$name.txt"),
                File(workingDir, "app/src/test/resources/semantics/$name.txt"),
            )
        return candidates.firstOrNull { it.exists() } ?: candidates.first()
    }

    companion object {
        private val recording: Boolean
            get() =
                System.getProperty("recordTexts")?.toBooleanStrictOrNull() ?:
                    System.getenv("RECORD_TEXTS")?.toBooleanStrictOrNull() ?:
                    false

        private val identityHash = Regex("""([A-Z][A-Za-z0-9_$.]*)@([0-9a-fA-F]{1,8})(?=')""")
    }
}
