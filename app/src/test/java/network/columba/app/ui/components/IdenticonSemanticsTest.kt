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
 * [Identicon] — `plan-harness.md` §3.
 *
 * [Identicon] draws a symmetric 5x5 grid on a `Canvas`, which is not an
 * accessibility node, so the contract this pins is that the component
 * contributes NO content description or text — just a single CircleShape-clipped,
 * size-bounded `Box`. An extraction must not add an accidental `testTag`/content
 * description or change that clip; the guard branch (a hash shorter than 6 bytes
 * renders a flat gray box instead of the Canvas) is pixel-only observable — the
 * Canvas is absent from the semantics tree, so both paths produce this identical
 * tree. See `.scratch/ui-extraction-harness/findings/identicon-fallback-is-pixel-only.md`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class IdenticonSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    @Test
    fun validHash_rendersRecordedSemanticsTree() {
        composeTestRule.setContent {
            Identicon(hash = VALID_HASH, size = 48.dp)
        }
        composeTestRule.waitForIdle()

        assertSnapshotMatches(
            name = "Identicon",
            state =
                "Identicon(hash=<16-byte valid hash>, size=48.dp): the 5x5 pattern path, a sized Box " +
                    "wrapping the Canvas; no content description or text exposed",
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
        val VALID_HASH =
            byteArrayOf(
                0x1A, 0x2B, 0x3C, 0x4D, 0x5E, 0x6F,
                0x7A.toByte(), 0x8B.toByte(), 0x9C.toByte(), 0xAD.toByte(),
                0xBE.toByte(), 0xCF.toByte(), 0xD0.toByte(), 0xE1.toByte(),
                0xF2.toByte(), 0x03,
            )
    }
}
