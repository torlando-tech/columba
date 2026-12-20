package network.columba.app.ui.components

import android.app.Application
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onChildren
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import network.columba.app.test.RegisterComponentActivityRule
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B (state contract) of the extraction-equivalence harness for
 * [Identicon] — `plan-harness.md` §3.
 *
 * [Identicon] has no callbacks and draws entirely on a `Canvas`, which is invisible
 * to the semantics tree — the only deterministic, non-tautological behavior to
 * pin is the semantics surface it contributes: exactly ONE node (the size-bounded
 * `Box`), carrying no content description and no text, on both the valid-hash
 * pattern path and the guarded short-hash fallback. An extraction that wraps the
 * identicon in an announcing container (or adds a `contentDescription`/`testTag`)
 * changes the node count or the properties and fails here.
 *
 * The pixel difference between the two branches (generated pattern vs flat gray
 * box) is NOT semantically observable and is deferred to the gated Phase-3
 * screenshot harness — see
 * `.scratch/ui-extraction-harness/findings/identicon-fallback-is-pixel-only.md`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class IdenticonTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    @Test
    fun validHash_contributesOneUnlabeledBoxNode() {
        composeTestRule.setContent {
            Identicon(hash = VALID_HASH, size = 48.dp)
        }
        composeTestRule.waitForIdle()

        assertContributesOneUnlabeledBox()
    }

    @Test
    fun shortHash_fallbackContributesOneUnlabeledBoxNode() {
        // Guarded path (hash < 6 bytes): same single, unlabeled box surface.
        composeTestRule.setContent {
            Identicon(hash = byteArrayOf(0x01, 0x02, 0x03), size = 48.dp)
        }
        composeTestRule.waitForIdle()

        assertContributesOneUnlabeledBox()
    }

    /**
     * The [Identicon] must appear as exactly one semantics node (the sized box)
     * that exposes neither a content description nor text. The Canvas pattern is
     * not part of the semantics tree, so the node count and the two absent
     * properties are the full observable contract.
     */
    private fun assertContributesOneUnlabeledBox() {
        val boxes = composeTestRule.onRoot().onChildren()
        boxes.assertCountEquals(1)
        val config = boxes[0].fetchSemanticsNode().config
        assertFalse(
            "Identicon must not expose a content description",
            config.contains(SemanticsProperties.ContentDescription),
        )
        assertFalse(
            "Identicon must not expose text",
            config.contains(SemanticsProperties.Text),
        )
        assertFalse(
            "Identicon must not expose a testTag",
            config.contains(SemanticsProperties.TestTag),
        )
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
