package network.columba.app.ui.components

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import network.columba.app.domain.model.SignatureStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B (harness plan §1) for [SignatureStatusChip]: which signature states are
 * surfaced and how. `VERIFIED` and `null` render nothing (the chip must stay out
 * of quiet message rows), each warning state shows its own label, and only
 * [SignatureStatus.INVALID] marks the node with TalkBack `Error` semantics.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SignatureStatusChipTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `signature status chip renders nothing for verified signatures`() {
        show(SignatureStatus.VERIFIED)
        assertRendersNoText()
    }

    @Test
    fun `signature status chip renders nothing for absent signatures`() {
        show(null)
        assertRendersNoText()
    }

    @Test
    fun `signature status chip labels unknown senders without error semantics`() {
        show(SignatureStatus.SOURCE_UNKNOWN)
        val node = composeRule.onNodeWithText(UNKNOWN_LABEL)
        node.assertIsDisplayed()
        assertFalse(node.hasErrorSemantics())
    }

    @Test
    fun `signature status chip labels unverified signatures without error semantics`() {
        show(SignatureStatus.UNVERIFIED)
        val node = composeRule.onNodeWithText(UNVERIFIED_LABEL)
        node.assertIsDisplayed()
        assertFalse(node.hasErrorSemantics())
    }

    @Test
    fun `signature status chip marks invalid signatures with error semantics`() {
        show(SignatureStatus.INVALID)
        val node = composeRule.onNodeWithText(INVALID_LABEL)
        node.assertIsDisplayed()
        assertTrue(node.hasErrorSemantics())
        assertEquals(VERIFICATION_ERROR, node.fetchErrorDescription())
    }

    private fun show(status: SignatureStatus?) {
        composeRule.setContent {
            SignatureStatusChip(status)
        }
    }

    /** No state may sneak in a label the component is not supposed to show. */
    private fun assertRendersNoText() {
        composeRule
            .onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text))
            .assertCountEquals(0)
    }

    private fun SemanticsNodeInteraction.hasErrorSemantics(): Boolean =
        fetchSemanticsNode().config.contains(SemanticsProperties.Error)

    private fun SemanticsNodeInteraction.fetchErrorDescription(): String =
        fetchSemanticsNode().config[SemanticsProperties.Error]

    private companion object {
        const val UNKNOWN_LABEL = "Sender identity unknown"
        const val UNVERIFIED_LABEL = "Signature not verified"
        const val INVALID_LABEL = "Invalid signature"
        const val VERIFICATION_ERROR = "Signature verification failed"
    }
}
