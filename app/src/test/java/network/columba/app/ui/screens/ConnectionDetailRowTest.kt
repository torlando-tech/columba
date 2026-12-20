package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.ui.theme.ColumbaTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer B (interaction contract) for [ConnectionDetailRow]: Robolectric over the real production composable
 * (`BleConnectionStatusScreen.kt:686-707`) rendered inside a fixed-width frame. The row has no callbacks, so its
 * whole observable surface is what it publishes and where: exactly the two strings it was given, the heading at
 * the row's start and the value pinned to the opposite edge by `Arrangement.SpaceBetween`, and the value
 * published verbatim.
 *
 * Geometry is the load-bearing part. Every card in the app is a column of these rows (`ConnectionCard` renders
 * five, `IdentityScreen`'s `InfoRow` is a near-copy), so the property that survives extraction and matters to a
 * user is that a long value cannot collide with its heading and that the value does not creep next to the label
 * when the arrangement changes from `SpaceBetween` to a spacing. Both are measured against the frame the row was
 * given, not against the harness window — `createComposeRule` centres content, so absolute coordinates mean
 * nothing here.
 *
 * `monospace` is characterized by what it does to layout rather than by what it does to text (`:703`): the flag
 * selects a `FontFamily`, Compose publishes no font information through semantics, and the different glyph
 * advances are visible only as the value's own width — so the honest statement is that both arms publish the same
 * two strings in the same two nodes with the heading's start and the value's end still pinned to the frame. A
 * test that "asserted monospace was applied" here would be reading a constant off the test, not the app, and one
 * that demanded equal widths would praise a card that dropped the flag. `@GraphicsMode(NATIVE)` is required for
 * the measurements at all: Robolectric's legacy renderer records no real glyph widths, so every text node would
 * measure identically regardless of what it says.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp", application = Application::class)
class ConnectionDetailRowTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    /** The row's `monospace` arm, observable so one composition can be measured in both of them. */
    private val monospaceState = mutableStateOf(false)

    @Test
    fun rowPublishesExactlyTheTwoStringsItWasGivenAndNothingElse() {
        renderRow(label = HEADING, value = VALUE)

        composeRule.onNodeWithText(HEADING).assertIsDisplayed()
        composeRule.onNodeWithText(VALUE).assertIsDisplayed()
        composeRule.onAllNodes(SEMANTICS_HAS_TEXT).assertCountEquals(2)
    }

    /**
     * `Arrangement.SpaceBetween` in a width-filling row means the heading starts where the row starts and the
     * value ends where the row ends (`:691-694`). Measured against the tagged frame rather than the harness
     * window, because the compose rule centres its content and absolute coordinates are meaningless there. A
     * row rebuilt with `Arrangement.Start`, or with the value wrapped so it hugs the heading, fails the second
     * and third assertions.
     */
    @Test
    fun rowStartsWithItsHeadingAndPinsTheValueToTheOppositeEdgeOfTheFrame() {
        renderRow(label = HEADING, value = VALUE)

        val frame = composeRule.onNodeWithTag(FRAME_TAG, useUnmergedTree = true).getBoundsInRoot()
        val headingBounds = composeRule.onNode(hasText(HEADING), useUnmergedTree = true).getBoundsInRoot()
        val valueBounds = composeRule.onNode(hasText(VALUE), useUnmergedTree = true).getBoundsInRoot()

        assertTrue(
            "Heading should start at the frame's left edge (frame=${frame.left}, heading=${headingBounds.left})",
            driftIsWithinTolerance(headingBounds.left - frame.left),
        )
        assertTrue(
            "Value should end at the frame's right edge (frame=${frame.right}, value=${valueBounds.right})",
            driftIsWithinTolerance(valueBounds.right - frame.right),
        )
    }

    /**
     * A long heading and a long value must still not collide — the two are pushed apart by the arrangement, and
     * the empty space between them is the only thing keeping the pair readable at large font scales.
     */
    @Test
    fun longHeadingAndLongValueStayApartOnTheSameRow() {
        val longHeading = "Connection duration since pairing"
        val longValue = "1234:5678:9ABC:DEF0:2345:6789"

        renderRow(label = longHeading, value = longValue)

        val headingBounds = composeRule.onNode(hasText(longHeading), useUnmergedTree = true).getBoundsInRoot()
        val valueBounds = composeRule.onNode(hasText(longValue), useUnmergedTree = true).getBoundsInRoot()

        assertTrue(
            "Heading (${headingBounds.right}) and value (${valueBounds.left}) overlapped horizontally",
            headingBounds.right <= valueBounds.left,
        )
        composeRule.onAllNodes(SEMANTICS_HAS_TEXT).assertCountEquals(2)
    }

    /**
     * The value reaches the user exactly as the caller passed it — a card that called `trim()` or uppercased the
     * value for layout would look tidy and change what the row says (the "-40 dBm"-style readings, hashes, and
     * byte counts all come from other components' formatting).
     */
    @Test
    fun valueIsPublishedVerbatimWithItsSurroundingWhitespaceIntact() {
        val paddedValue = "   $VALUE   "

        renderRow(label = HEADING, value = paddedValue)

        composeRule.onNodeWithText(paddedValue).assertIsDisplayed()
        composeRule.onNodeWithText(VALUE).assertDoesNotExist()
    }

    /**
     * `monospace` chooses a `FontFamily` (`:703`) and nothing else: the same two strings remain in the same two
     * nodes, the heading still starts at the frame's left edge and the value still ends at its right edge. The
     * value's own width is deliberately not compared — a monospace face is meant to change the glyph advances,
     * and demanding equality there would fail the production code for being correct. What must not move is the
     * pair of edges `Arrangement.SpaceBetween` pins, because that is what every card stacking these rows relies
     * on: a dropped label, a swapped pair, or a value allowed to creep inward all land here.
     */
    @Test
    fun monospaceFlagKeepsBothStringsAndBothPinnedEdgesUntouched() {
        renderRow(label = HEADING, value = VALUE, monospace = false)
        val proportional = pinnedEdgesOf(HEADING, VALUE)

        monospaceState.value = true
        composeRule.waitForIdle()
        val monospaced = pinnedEdgesOf(HEADING, VALUE)

        assertEquals(proportional, monospaced)
    }

    // ========== Rig ==========

    private fun renderRow(
        label: String,
        value: String,
        monospace: Boolean = false,
    ) {
        monospaceState.value = monospace
        composeRule.setContent {
            ColumbaTheme {
                Box(modifier = Modifier.width(FRAME_WIDTH_DP.dp).testTag(FRAME_TAG)) {
                    ConnectionDetailRow(label = label, value = value, monospace = monospaceState.value)
                }
            }
        }
        composeRule.waitForIdle()
    }

    /**
     * The row's two nodes located by the text they publish and reduced to the edge `Arrangement.SpaceBetween`
     * pins for each: the heading's start relative to the frame's left edge, the value's end relative to the
     * frame's right. A node that stopped publishing its string is not found at all, so the lookup carries the
     * presence check.
     */
    private fun pinnedEdgesOf(
        heading: String,
        value: String,
    ): List<String> {
        val frame = composeRule.onNodeWithTag(FRAME_TAG, useUnmergedTree = true).getBoundsInRoot()
        val headingStart = composeRule.onNode(hasText(heading), useUnmergedTree = true).getBoundsInRoot().left - frame.left
        val valueEnd = frame.right - composeRule.onNode(hasText(value), useUnmergedTree = true).getBoundsInRoot().right
        return listOf("$heading@start=$headingStart", "$value@end=$valueEnd")
    }

    /**
     * How far a measured edge may sit from where the arrangement puts it. `getBoundsInRoot()` reports `Dp`, so the
     * tolerance is a `Dp` too and the comparison never mixes unit systems.
     */
    private fun driftIsWithinTolerance(drift: Dp): Boolean = drift >= (-TOLERANCE_DP).dp && drift <= TOLERANCE_DP.dp

    companion object {
        private const val HEADING = "MAC Address"
        private const val VALUE = "AA:BB:CC:DD:EE:FF"
        private const val FRAME_TAG = "detail-row-frame"
        private const val FRAME_WIDTH_DP = 320
        private const val TOLERANCE_DP = 1f

        private val SEMANTICS_HAS_TEXT = SemanticsMatcher.keyIsDefined(SemanticsProperties.Text)
    }
}
