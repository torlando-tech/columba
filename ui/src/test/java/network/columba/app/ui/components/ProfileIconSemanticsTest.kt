package network.columba.app.ui.components

import android.app.Application
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotTree
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Layer A (semantics snapshot) of the extraction-equivalence harness for
 * [ProfileIcon] — `plan-harness.md` §3.
 *
 * [ProfileIcon] has two render branches and both are pinned here: the Material
 * Design Icon branch (all three params present + a recognized name), which
 * renders a `Box` carrying the "Profile icon" content description wrapping the
 * MDI glyph; and the Identicon-fallback branch (a null/missing param), which
 * renders no content description at all. The branch selection and every
 * parameter combination are asserted in [ProfileIconTest]; these goldens fix the
 * exact semantics each branch produces so a structure/semantics regression in
 * either branch shows up as a golden drift.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ProfileIconSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    @Test
    fun mdiBranch_rendersRecordedSemanticsTree() {
        composeTestRule.setContent {
            ProfileIcon(
                iconName = "account",
                foregroundColor = "FFFFFF",
                backgroundColor = "1E88E5",
                size = 48.dp,
                fallbackHash = TEST_HASH,
            )
        }
        composeTestRule.waitForIdle()

        assertSnapshotMatches(
            name = "ProfileIconMdi",
            state =
                "ProfileIcon(iconName='account', fg='FFFFFF', bg='1E88E5', size=48.dp): a Box " +
                    "carrying the 'Profile icon' content description, wrapping the MDI glyph",
            tree = composeTestRule.onRoot().snapshotTree(),
        )
    }

    @Test
    fun identiconFallback_rendersRecordedSemanticsTree() {
        // A null iconName short-circuits to the Identicon fallback, which exposes
        // no content description — pinning that the fallback branch contributes no
        // accessibility semantics the MDI branch would otherwise add.
        composeTestRule.setContent {
            ProfileIcon(
                iconName = null,
                foregroundColor = "FFFFFF",
                backgroundColor = "1E88E5",
                size = 48.dp,
                fallbackHash = TEST_HASH,
            )
        }
        composeTestRule.waitForIdle()

        assertSnapshotMatches(
            name = "ProfileIconFallback",
            state =
                "ProfileIcon(iconName=null, size=48.dp, fallbackHash=<16-byte hash>): the Identicon " +
                    "fallback, no 'Profile icon' content description",
            tree = composeTestRule.onRoot().snapshotTree(),
        )
    }

    private fun assertSnapshotMatches(
        name: String,
        state: String,
        tree: String,
    ) {
        val dir = semanticsDir()
        dir.mkdirs()
        val file = File(dir, "$name.txt")
        val expected = "# State: $state\n\n$tree\n"
        if (!file.exists() || file.readText() == "") {
            file.writeText(expected)
            fail(
                "Recorded a new semantics snapshot for '$name' at ${file.path}. " +
                    "Review the recorded tree for the meaningful nodes (texts, content " +
                    "descriptions, states), commit it, and re-run to assert stability.",
            )
        }
        val golden = file.readText()
        if (golden != expected) {
            fail(
                "Semantics snapshot for '$name' no longer matches the committed golden.\n" +
                    "--- committed ---\n$golden\n--- this run ---\n$expected",
            )
        }
    }

    private fun semanticsDir(): File {
        val cwd = File(System.getProperty("user.dir"))
        val moduleRelative = File(cwd, "src/test/resources/semantics")
        val repoRelative = File(cwd, "app/src/test/resources/semantics")
        return when {
            moduleRelative.isDirectory -> moduleRelative
            repoRelative.isDirectory -> repoRelative
            else -> moduleRelative
        }
    }

    private companion object {
        val TEST_HASH =
            byteArrayOf(
                0x1A, 0x2B, 0x3C, 0x4D, 0x5E, 0x6F,
                0x7A.toByte(), 0x8B.toByte(), 0x9C.toByte(), 0xAD.toByte(),
                0xBE.toByte(), 0xCF.toByte(), 0xD0.toByte(), 0xE1.toByte(),
                0xF2.toByte(), 0x03,
            )
    }
}
