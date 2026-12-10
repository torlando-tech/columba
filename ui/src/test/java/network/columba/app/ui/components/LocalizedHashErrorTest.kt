package network.columba.app.ui.components

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.util.DestinationHashValidator.HashErrorReason
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B for `localizedHashErrorText`: the validator carries a reason enum plus
 * format args instead of English literals, and this helper is the single place
 * those resolve to display text, so the contract is "given this reason and these
 * args, the render site shows exactly this string".
 *
 * Each reason is rendered through a test-file host `Text`; the assertions read the
 * rendered node, never a string the test wrote itself.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class LocalizedHashErrorTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun `empty reason resolves to the empty-hash message`() {
        render(reason = HashErrorReason.EMPTY, args = emptyList())

        composeRule.onNodeWithText("Hash cannot be empty").assertExists()
    }

    @Test
    fun `length reason substitutes both counts into the message`() {
        render(reason = HashErrorReason.LENGTH, args = listOf(EXPECTED_LENGTH, ACTUAL_LENGTH))

        // Both numbers, in order: an argument dropped at the spread, or swapped,
        // renders a different string than the one the validator describes.
        composeRule.onNodeWithText("Hash must be 16 characters (got 8)").assertExists()
    }

    @Test
    fun `non-hex reason resolves to the hex-charset message`() {
        render(reason = HashErrorReason.NOT_HEX, args = emptyList())

        composeRule
            .onNodeWithText("Hash must contain only hex characters (0-9, a-f)")
            .assertExists()
    }

    @Test
    fun `each reason resolves to a distinct message`() {
        composeRule.setContent {
            MaterialTheme {
                HashErrorReason.entries.forEach { reason ->
                    HashErrorText(
                        reason = reason,
                        args = argsFor(reason),
                        tag = "hash-error-${reason.name}",
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val resolved = HashErrorReason.entries.map { renderedText("hash-error-${it.name}") }

        assertEquals(
            "Every reason must resolve to its own message, got $resolved",
            HashErrorReason.entries.size,
            resolved.toSet().size,
        )
    }

    /** The string the tagged host `Text` actually renders, read from its semantics node. */
    private fun renderedText(tag: String): String {
        val config = composeRule.onNodeWithTag(tag).fetchSemanticsNode().config
        return config[SemanticsProperties.Text].joinToString()
    }

    private fun argsFor(reason: HashErrorReason): List<Any> =
        when (reason) {
            HashErrorReason.LENGTH -> listOf(EXPECTED_LENGTH, ACTUAL_LENGTH)
            else -> emptyList()
        }

    private fun render(
        reason: HashErrorReason,
        args: List<Any>,
    ) {
        composeRule.setContent {
            MaterialTheme {
                HashErrorText(reason = reason, args = args)
            }
        }
        composeRule.waitForIdle()
    }

    private companion object {
        const val EXPECTED_LENGTH = 16

        const val ACTUAL_LENGTH = 8
    }
}

@Composable
private fun HashErrorText(
    reason: HashErrorReason,
    args: List<Any>,
    tag: String = HASH_ERROR_TEXT_TAG,
) {
    Text(
        text = localizedHashErrorText(reason = reason, args = args),
        modifier = Modifier.testTag(tag),
    )
}

private const val HASH_ERROR_TEXT_TAG = "localized-hash-error-text"
