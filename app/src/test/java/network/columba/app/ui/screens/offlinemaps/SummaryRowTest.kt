package network.columba.app.ui.screens.offlinemaps

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import network.columba.app.test.RegisterComponentActivityRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B (interaction contract) for [SummaryRow]: Robolectric over the real production composable
 * (`OfflineMapDownloadScreen.kt:1004-1024`). The row is a summary line of the confirm-download step
 * (`:907-915` renders five: location, radius, zoom range, tile count, estimated size) and has no callbacks, so
 * its contract is spatial as well as textual: label at the reading edge, value at the opposite edge, both
 * verbatim, inside whatever width the caller hands it.
 *
 * Existing coverage (`OfflineMapDownloadScreenTest.summaryRow_*`) checks that both strings are on screen. What
 * it cannot see is the arrangement: those five rows are read as a two-column table, and the value column is the
 * one the user scans to weigh a tile count against an estimated size. With `Arrangement.Start` the values form a
 * ragged column right of their labels and the table read collapses, while every needle a presence test uses is
 * still present.
 *
 * The caller-modifier test pins the other half of the signature: `SummaryRow` applies its parameter as
 * `modifier.fillMaxWidth()` (`:1011`) - caller constraints first, fill second - which is what lets the download
 * step reflow the same row inside a narrower card. Swapping those two calls, or dropping the parameter (which
 * still compiles for every current caller), silently overrides the caller, so the width a row gets is measured
 * against a second row laid out in the same pass rather than assumed.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp", application = Application::class)
class SummaryRowTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    // ========== Content ==========

    /**
     * Label and value are two nodes, each matched by its exact full text, each shown once. The value carries a
     * space and a unit ("1.4 GB") so a truncated or re-formatted value cannot match the needle, and a single
     * concatenated `Text` would leave one of the two assertions without a node.
     */
    @Test
    fun labelAndValueAreSeparateNodesShownVerbatimOnceEach() {
        renderRow(LABEL, VALUE)

        composeRule.onAllNodesWithText(LABEL).assertCountEquals(1)
        composeRule.onAllNodesWithText(VALUE).assertCountEquals(1)
    }

    // ========== Arrangement ==========

    /**
     * The table read: the label is flush with the row's left edge and the value with its right edge, which is
     * what makes five stacked rows read as two columns. `Arrangement.Start` keeps both nodes on screen and
     * breaks exactly this.
     */
    @Test
    fun theLabelAnchorsTheLeftEdgeAndTheValueTheRightEdgeOfTheRow() {
        renderRow(label = LABEL, value = VALUE, modifier = Modifier.testTag(NARROW_ROW_TAG))

        val row = boundsOfTaggedRow(NARROW_ROW_TAG)
        val label = boundsOf(LABEL)
        val value = boundsOf(VALUE)

        assertEquals("label must start at the row's left edge", row.left, label.left, EDGE_TOLERANCE_PX)
        assertEquals("value must end at the row's right edge", row.right, value.right, EDGE_TOLERANCE_PX)
        assertTrue(
            "label and value must not overlap (label ends ${label.right}, value starts ${value.left})",
            label.right < value.left,
        )
    }

    // ========== Caller modifier ==========

    /**
     * Two rows in one composition, one asked for 120dp and one for 400dp: they must come out in the ratio that
     * was asked for, and each value must hug its own row's edge rather than the screen's. Both numbers are read
     * from the same layout pass, so no density constant is baked into the assertion - and if the row ignored its
     * `modifier`, both rows would come out the same width and the ratio would be 1.
     */
    @Test
    fun theCallersWidthIsHonouredAndTheValueFollowsTheNarrowerEdge() {
        composeRule.setContent {
            MaterialTheme {
                Column {
                    SummaryRow(
                        label = LABEL,
                        value = VALUE,
                        modifier = Modifier.width(CALLER_WIDTH_DP.dp).testTag(NARROW_ROW_TAG),
                    )
                    SummaryRow(
                        label = LABEL,
                        value = WIDE_VALUE,
                        modifier = Modifier.width(WIDER_WIDTH_DP.dp).testTag(WIDER_ROW_TAG),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val narrow = boundsOfTaggedRow(NARROW_ROW_TAG)
        val wide = boundsOfTaggedRow(WIDER_ROW_TAG)
        val askedRatio = CALLER_WIDTH_DP / WIDER_WIDTH_DP
        val actualRatio = narrow.width / wide.width
        assertEquals(
            "the ${CALLER_WIDTH_DP}dp row must be $askedRatio of the ${WIDER_WIDTH_DP}dp row, got $actualRatio",
            askedRatio,
            actualRatio,
            RATIO_TOLERANCE,
        )
        assertEquals(
            "the narrow row's value must hug its own edge",
            narrow.right,
            boundsOf(VALUE).right,
            EDGE_TOLERANCE_PX,
        )
        assertEquals(
            "the wide row's value must hug its own edge",
            wide.right,
            boundsOf(WIDE_VALUE).right,
            EDGE_TOLERANCE_PX,
        )
    }

    // ========== Rig ==========

    private fun renderRow(
        label: String,
        value: String,
        modifier: Modifier = Modifier,
    ) {
        composeRule.setContent {
            MaterialTheme {
                SummaryRow(
                    label = label,
                    value = value,
                    modifier = modifier,
                )
            }
        }
        composeRule.waitForIdle()
    }

    private fun boundsOf(text: String): Rect =
        composeRule
            .onNodeWithText(text)
            .fetchSemanticsNode("expected exactly one node showing \"$text\"")
            .boundsInRoot

    private fun boundsOfTaggedRow(tag: String): Rect =
        composeRule
            .onNodeWithTag(tag)
            .fetchSemanticsNode("the SummaryRow carrying tag $tag")
            .boundsInRoot

    companion object {
        private const val LABEL = "Estimated size"

        private const val VALUE = "1.4 GB"

        private const val WIDE_VALUE = "1842 tiles"

        private const val NARROW_ROW_TAG = "summary-row-narrow"

        private const val WIDER_ROW_TAG = "summary-row-wide"

        private const val CALLER_WIDTH_DP = 120f

        private const val WIDER_WIDTH_DP = 400f

        /** Two edges converted to px independently may differ by one pixel; nothing coarser is a pass. */
        private const val EDGE_TOLERANCE_PX = 1f

        private const val RATIO_TOLERANCE = 0.01f
    }
}
