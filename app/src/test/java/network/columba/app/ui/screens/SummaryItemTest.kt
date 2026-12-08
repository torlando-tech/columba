package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import network.columba.app.test.RegisterComponentActivityRule
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B (interaction contract) for [SummaryItem]: Robolectric over the real production composable
 * (`BleConnectionStatusScreen.kt:416-442`). The item is a value, a caption, and a decorative icon in a
 * centered column; it has no callbacks, so everything it can get wrong is what a screen reader and a
 * squinting user make of those three parts.
 *
 * Two of those failure modes are invisible to "both strings are on screen":
 *
 * - Merging or concatenating the two `Text`s (`:430-440`) into one node. The value is the number the user
 *   is hunting for and the caption is what says which kind of connection it is; joined into one node the
 *   announcement becomes "12 Central" for one item and "Central 12" for another, depending on argument
 *   order. Pinned by requiring each needle to be exactly one node, and the whole item to be exactly two
 *   text nodes.
 * - The icon (`:423-428`) starting to announce itself. Its `contentDescription` is deliberately `null`:
 *   the three glyphs differ only by shape, so a spoken "bluetooth" in front of every count adds no
 *   information the labels do not already carry. A default-`Icon` refactor would give it one, and that is
 *   the mutation this file is the guard for.
 *
 * The vertical order is pinned too - number above caption - because the item is called three times side by
 * side in the summary card and the number is what the eye compares.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp", application = Application::class)
class SummaryItemTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    // ========== The two lines ==========

    /** Value and caption are two separate nodes, each shown exactly once. */
    @Test
    fun valueAndCaptionAreTwoSeparateNodesShownExactlyOnceEach() {
        renderItem(value = "12", label = "Central")

        composeRule.onAllNodesWithText("12").assertCountEquals(1)
        composeRule.onAllNodesWithText("Central").assertCountEquals(1)
    }

    /**
     * Exactly two announced nodes in the whole item: a merged pair, or a third node made of the icon, changes
     * what a screen reader reads out for the summary row.
     */
    @Test
    fun theItemAnnouncesOnlyItsValueAndItsCaption() {
        renderItem(value = "12", label = "Central")

        composeRule.onAllNodes(TEXT_NODE).assertCountEquals(2)
    }

    /** The number is the line the eye compares across the three items, so it is the top line. */
    @Test
    fun theValueIsRenderedAboveItsCaption() {
        renderItem(value = "12", label = "Central")

        val value = boundsOf("12")
        val label = boundsOf("Central")
        assertTrue(
            "expected the value above the caption, got value ${value.top}..${value.bottom} and caption ${label.top}..${label.bottom}",
            value.bottom <= label.top,
        )
    }

    // ========== The decorative icon ==========

    /**
     * The icon carries no announcement (`contentDescription = null`, `:425`): the three glyphs are
     * indistinguishable when spoken, and the caption already names the connection kind.
     */
    @Test
    fun theIconAddsNoAccessibilityAnnouncement() {
        renderItem(value = "12", label = "Central")

        composeRule.onAllNodes(ANY_CONTENT_DESCRIPTION).assertCountEquals(0)
    }

    /**
     * The icon is silent but not gone: with an empty caption the value is still pushed down by the whole icon
     * (`Modifier.size(32.dp)`, `:426`), so the item does not collapse into a bare number sitting at the top of
     * the card. Measured against the icon's own height rather than "anything above the value": the 4dp spacer
     * at `:429` alone would satisfy a bare `valueTop > boxTop` even with the glyph deleted.
     */
    @Test
    fun anEmptyCaptionStillLeavesTheIconSlotAboveTheValue() {
        renderItem(value = "7", label = "")

        composeRule.onNodeWithText("7").assertIsDisplayed()
        val gapPx = boundsOf("7").top - boundsOfTag(BOX_TAG).top
        val iconHeightPx = ICON_SIZE_DP * density
        assertTrue(
            "the icon must be what holds the value down: gap $gapPx px, icon $iconHeightPx px",
            gapPx >= iconHeightPx,
        )
    }

    // ========== Rig ==========

    private fun renderItem(
        value: String,
        label: String,
    ) {
        composeRule.setContent {
            MaterialTheme {
                Box(modifier = Modifier.testTag(BOX_TAG)) {
                    SummaryItem(
                        label = label,
                        value = value,
                        icon = Icons.Default.Bluetooth,
                    )
                }
            }
        }
        composeRule.waitForIdle()
    }

    private fun boundsOf(text: String): Rect =
        composeRule
            .onNodeWithText(text)
            .fetchSemanticsNode("expected exactly one node showing \"$text\"")
            .boundsInRoot

    private fun boundsOfTag(tag: String): Rect =
        composeRule
            .onNodeWithTag(tag)
            .fetchSemanticsNode("expected exactly one node tagged \"$tag\"")
            .boundsInRoot

    /** The density Compose resolves `32.dp` against, i.e. the one the host activity reports. */
    private val density: Float
        get() =
            ApplicationProvider
                .getApplicationContext<Application>()
                .resources
                .displayMetrics
                .density

    companion object {
        /** Frame the item is measured against; not used to assert anything about the item itself. */
        private const val BOX_TAG = "summary-item-test-frame"

        /** The production icon size (`Modifier.size(32.dp)`, `:426`), in dp. */
        private const val ICON_SIZE_DP = 32f

        private val TEXT_NODE = SemanticsMatcher.keyIsDefined(SemanticsProperties.Text)

        /** Any node that announces itself, whatever the text is. */
        private val ANY_CONTENT_DESCRIPTION = SemanticsMatcher.keyIsDefined(SemanticsProperties.ContentDescription)
    }
}
