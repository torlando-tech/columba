package network.columba.app.ui.components

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import network.columba.app.test.RegisterComponentActivityRule
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B for `MessageStatusIndicator`: the icon renderer's contract is which node
 * each raw delivery-status string produces. Status strings arrive from the message
 * model, so both the glyph statuses and the two relay statuses (whose icons carry a
 * localized `contentDescription` and no text) are pinned, together with the guard
 * that an unrecognized status renders nothing at all.
 *
 * Which `ImageVector` a relay status picks is deliberately not pinned here: the ink of
 * `Icons.Default.CloudUpload` and `Icons.Default.CloudDone` rasterizes identically under
 * Robolectric, so neither a semantics snapshot nor a captured frame can tell the two
 * apart. A swap of the two vectors while their labels stay put is covered only by the
 * on-device screenshot suites, not by this harness — see
 * `.scratch/ui-extraction-harness/findings/relay-icon-choice-is-pixel-only.md`.
 *
 * The mapping itself (`getMessageStatusIndicator`) is already pinned by
 * `MessageStatusIconTest`; these tests cover what the composable renders for it —
 * no duplication of the mapping table.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class MessageStatusIndicatorModelTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun `pending status renders the open-circle glyph`() {
        render("pending")

        composeRule.onNodeWithText(GLYPH_PENDING).assertExists()
    }

    @Test
    fun `sent status renders the single check glyph`() {
        render("sent")

        composeRule.onNodeWithText(GLYPH_SENT).assertExists()
    }

    @Test
    fun `delivered status renders the double check glyph`() {
        render("delivered")

        composeRule.onNodeWithText(GLYPH_DELIVERED).assertExists()
    }

    @Test
    fun `failed status renders the exclamation glyph`() {
        render("failed")

        composeRule.onNodeWithText(GLYPH_FAILED).assertExists()
    }

    @Test
    fun `retrying-propagated status renders the uploading relay icon`() {
        render("retrying_propagated")

        composeRule.onNodeWithContentDescription(SENDING_LABEL).assertExists()
    }

    @Test
    fun `propagated status renders the stored relay icon`() {
        render("propagated")

        composeRule.onNodeWithContentDescription(STORED_LABEL).assertExists()
    }

    @Test
    fun `unrecognized status renders nothing`() {
        render("draft")

        // The guard branch must produce no node at all: neither a glyph, nor a relay
        // icon, nor even an empty slot inside the wrapper.
        val stray =
            composeRule
                .onAllNodes(
                    hasText(GLYPH_PENDING) or
                        hasText(GLYPH_SENT) or
                        hasText(GLYPH_DELIVERED) or
                        hasText(GLYPH_FAILED) or
                        hasContentDescription(SENDING_LABEL) or
                        hasContentDescription(STORED_LABEL),
                ).fetchSemanticsNodes()
        assertTrue("An unrecognized status rendered $stray", stray.isEmpty())

        val slot = composeRule.onNodeWithTag(SLOT_TAG).fetchSemanticsNode()
        assertTrue(
            "An unrecognized status still rendered ${slot.children.size} node(s) inside its slot",
            slot.children.isEmpty(),
        )
    }

    private fun render(status: String) {
        composeRule.setContent {
            MaterialTheme {
                Box(modifier = Modifier.testTag(SLOT_TAG)) {
                    MessageStatusIndicator(status = status, color = Color.Black)
                }
            }
        }
        composeRule.waitForIdle()
    }

    private companion object {
        const val SLOT_TAG = "message-status-slot"

        const val GLYPH_PENDING = "○"

        const val GLYPH_SENT = "✓"

        const val GLYPH_DELIVERED = "✓✓"

        const val GLYPH_FAILED = "!"

        const val SENDING_LABEL = "Sending to relay network"

        const val STORED_LABEL = "Stored on relay network"
    }
}
