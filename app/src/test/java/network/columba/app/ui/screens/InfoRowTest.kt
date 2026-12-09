package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import network.columba.app.test.RegisterComponentActivityRule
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
 * Layer B (interaction contract) for [InfoRow]: Robolectric over the real production composable
 * (`IdentityScreen.kt:755-777`). The row is a label and a value with no callbacks, and it has exactly one
 * parameter that changes anything visible: `monospace`, which the Identity card sets for the destination hash
 * (`:735-743`). Everything here binds to that parameter.
 *
 * Text width is the observable, which means [GraphicsMode.Mode.NATIVE]: under Robolectric's legacy renderer
 * `Paint.measureText` is stubbed, so `FontFamily.Monospace` and `FontFamily.Default` would measure identically
 * and a mutation that drops the font switch entirely would still be green. Both rows being compared are always
 * rendered in one composition, so the comparison cannot be disturbed by display configuration.
 *
 * `AboutCard.kt:307` has its own `private fun InfoRow` with a different body. It is a separate composable and
 * deliberately not what this file tests - the public one here is what `IdentityCard` renders.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp", application = Application::class)
class InfoRowTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    /** Live argument for the recomposition test; the other tests render constants. */
    private val liveMonospace = mutableStateOf(false)

    // ========== Content ==========

    /** Label and value are two separate nodes, each once; a merged node would lose the table read. */
    @Test
    fun labelAndValueAreSeparateNodesShownOnceEach() {
        renderRow(label = "Name", value = "Relay Node", monospace = false)

        composeRule.onAllNodesWithText("Name").assertCountEquals(1)
        composeRule.onAllNodesWithText("Relay Node").assertCountEquals(1)
    }

    /** The font choice must not add, drop, or merge announcements: still exactly the two strings. */
    @Test
    fun aMonospaceValueAnnouncesTheSameTwoNodesAsAnyOtherValue() {
        renderRow(label = "Destination hash", value = MONOSPACE_PROBE, monospace = true)

        composeRule.onAllNodes(TEXT_NODE).assertCountEquals(2)
        composeRule.onAllNodesWithText(MONOSPACE_PROBE).assertCountEquals(1)
    }

    // ========== The monospace switch ==========

    /**
     * Two rows, one asked for the monospace value and one for the default, both rendering the same string in one
     * composition. The lower row is the monospace one (the `Column` renders them in order, so the tie between a
     * measured node and its row is its `top`, not an assumption about tree indices): a monospace advance is
     * wider than the proportional one for a narrow glyph run, and the text size is unchanged.
     *
     * This is the assertion that fails if `monospace` stops reaching the `fontFamily` at `:773` - which is a
     * one-line change to `FontFamily.Default` that no text-presence test can see.
     */
    @Test
    fun aMonospaceValueMeasuresWiderThanTheDefaultValueForTheSameString() {
        composeRule.setContent {
            MaterialTheme {
                Column {
                    InfoRow(
                        label = "Default font",
                        value = MONOSPACE_PROBE,
                        monospace = false,
                    )
                    InfoRow(
                        label = "Monospace font",
                        value = MONOSPACE_PROBE,
                        monospace = true,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val measured = composeRule.onAllNodesWithText(MONOSPACE_PROBE).fetchSemanticsNodes().map { it.boundsInRoot }
        assertEquals("both rows must render their value", 2, measured.size)
        val (defaultValue, monoValue) =
            if (measured[0].top <= measured[1].top) {
                measured[0] to measured[1]
            } else {
                measured[1] to measured[0]
            }

        assertTrue(
            "the monospace value (${monoValue.width}px) must measure wider than the default value " +
                "(${defaultValue.width}px) for the same string",
            monoValue.width > defaultValue.width * MONOSPACE_MIN_WIDTH_RATIO,
        )
        assertEquals(
            "the font switch must not change the text size",
            defaultValue.height,
            monoValue.height,
            SIZE_TOLERANCE_PX,
        )
    }

    /**
     * Omitting `monospace` must be the same as asking for `false` (`monospace: Boolean = false`, `:759`): every
     * Identity-card row that shows a plain string relies on that default, and a flipped default would render the
     * whole card in monospace while every needle stayed on screen.
     */
    @Test
    fun omittingTheMonospaceArgumentRendersTheValueLikeAnExplicitDefault() {
        composeRule.setContent {
            MaterialTheme {
                Column {
                    InfoRow(
                        label = "Explicit default",
                        value = MONOSPACE_PROBE,
                        monospace = false,
                    )
                    InfoRow(
                        label = "Implicit default",
                        value = MONOSPACE_PROBE,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val measured = composeRule.onAllNodesWithText(MONOSPACE_PROBE).fetchSemanticsNodes().map { it.boundsInRoot }
        assertEquals("both rows must render their value", 2, measured.size)
        assertEquals(
            "the default must be the non-monospace font",
            measured[0].width,
            measured[1].width,
            SIZE_TOLERANCE_PX,
        )
    }

    /**
     * Toggling the flag inside one composition re-measures the same node. The Identity screen rebuilds this card
     * from live state, so a font that latched the first composition's value would keep the wrong family for the
     * rest of the visit while all the text stayed correct.
     */
    @Test
    fun turningMonospaceOnInsideOneCompositionWidensTheValueWithoutChangingItsText() {
        liveMonospace.value = false
        composeRule.setContent {
            MaterialTheme {
                InfoRow(
                    label = "Destination hash",
                    value = MONOSPACE_PROBE,
                    monospace = liveMonospace.value,
                )
            }
        }
        composeRule.waitForIdle()

        val before = boundsOf(MONOSPACE_PROBE)

        liveMonospace.value = true

        val after = boundsOf(MONOSPACE_PROBE)
        assertTrue(
            "the value must widen when monospace is turned on (${before.width}px -> ${after.width}px)",
            after.width > before.width * MONOSPACE_MIN_WIDTH_RATIO,
        )
        composeRule.onAllNodesWithText(MONOSPACE_PROBE).assertCountEquals(1)
    }

    // ========== Rig ==========

    private fun renderRow(
        label: String,
        value: String,
        monospace: Boolean,
    ) {
        composeRule.setContent {
            MaterialTheme {
                InfoRow(
                    label = label,
                    value = value,
                    monospace = monospace,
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

    companion object {
        /**
         * A run of the narrowest proportional glyph: Roboto advances about a quarter em per `i`, a monospace
         * family a fixed half-em or more, so the two families cannot measure the same here.
         */
        private const val MONOSPACE_PROBE = "iiiiiiiii"

        /** Comfortable margin over "different at all", so anti-aliasing or hinting drift cannot flip it. */
        private const val MONOSPACE_MIN_WIDTH_RATIO = 1.3f

        private const val SIZE_TOLERANCE_PX = 1f

        private val TEXT_NODE = SemanticsMatcher.keyIsDefined(SemanticsProperties.Text)
    }
}
