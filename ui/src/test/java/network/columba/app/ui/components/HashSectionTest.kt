package network.columba.app.ui.components

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import network.columba.app.ui.R
import network.columba.app.test.RegisterComponentActivityRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B (interaction contract) for [HashSection]: Robolectric over the real production composable
 * (`QrCodeComposables.kt:253-294`). The section is a title, a monospaced hash on a tinted surface, and one
 * copy button whose only behaviour is `onCopy`.
 *
 * `QrCodeComposablesTest` already pins the two headline facts - title and hash are rendered, tapping copy fires
 * `onCopy`. This file pins what those cannot see:
 *
 * - **The copy button is the whole click surface.** `HashSection` lives in a dialog where a mis-aimed tap is
 *   cheap, and the hash itself is selectable-looking text on a raised `Surface` (`:268-283`); if a refactor
 *   moved `onClick` up to the `Row` or the `Surface`, tapping anywhere in the line would write to the
 *   clipboard. Counting click targets catches that; "the button works" cannot.
 * - **One tap, one callback.** The callers wire `onCopy` to a clipboard write plus a toast; a double-fire is a
 *   duplicated toast on a screen whose only job is to hand over one string.
 * - **The empty value keeps its copy button.** Callers pass hashes that can be blank while an identity is still
 *   loading, and a `hash.isNotEmpty()` guard on the button would silently remove the affordance the user is
 *   waiting on.
 *
 * Title and hash are also required to be two separate nodes, because the title is `titleSmall` bold and the
 * hash is monospaced `bodySmall` - merged into one node, the hash loses the styling and the screen-reader
 * separation between "what this is" and "what to copy".
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class HashSectionTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    /** Live argument for the recomposition test; the other tests render constants. */
    private val liveHash = mutableStateOf(IDENTITY_HASH)

    private class Recorder {
        var copies = 0
    }

    // ========== Click surface ==========

    /** The section exposes exactly one clickable node: the copy button, not the hash line around it. */
    @Test
    fun theCopyButtonIsTheOnlyClickTargetInTheSection() {
        renderSection(hash = IDENTITY_HASH, recorder = Recorder())

        composeRule.onAllNodes(hasClickAction()).assertCountEquals(1)
    }

    /** Tapping the hash text is not tapping copy: the value is meant to be read, not copied by accident. */
    @Test
    fun tappingTheHashTextDoesNotFireOnCopy() {
        val recorder = Recorder()
        renderSection(hash = IDENTITY_HASH, recorder = recorder)

        composeRule.onNodeWithText(IDENTITY_HASH).performClick()

        assertEquals("tapping the hash must not copy it", 0, recorder.copies)
    }

    /** One tap fires `onCopy` once; callers pair it with a toast, so two is a visible defect. */
    @Test
    fun oneTapOnCopyFiresTheCallbackExactlyOnce() {
        val recorder = Recorder()
        renderSection(hash = IDENTITY_HASH, recorder = recorder)

        composeRule.onNodeWithContentDescription(COPY_DESCRIPTION).performClick()

        assertEquals(1, recorder.copies)
    }

    // ========== Content ==========

    /** Title and hash are separate nodes, each once, so the label cannot be read as part of the value. */
    @Test
    fun titleAndHashAreSeparateNodesShownOnceEach() {
        renderSection(hash = IDENTITY_HASH, recorder = Recorder())

        composeRule.onAllNodesWithText(TITLE).assertCountEquals(1)
        composeRule.onAllNodesWithText(IDENTITY_HASH).assertCountEquals(1)
    }

    /**
     * A blank value is a normal state while an identity is still resolving: the line loses its content but must
     * not lose the copy affordance, which is what the user taps once the value arrives.
     */
    @Test
    fun aBlankHashStillLeavesTheTitleAndACopyTarget() {
        renderSection(hash = "", recorder = Recorder())

        composeRule.onNodeWithText(TITLE).assertIsDisplayed()
        composeRule.onAllNodes(hasClickAction()).assertCountEquals(1)
    }

    // ========== Recomposition ==========

    /**
     * The dialogs that host this section re-render it with the real hash once the identity loads, inside one
     * composition. A section that latched its first value in `remember` would keep showing the placeholder, and
     * the copy callback the caller builds around that value would hand the placeholder to the clipboard, so the
     * callback records the hash its own composition rendered and the click has to report the replaced value.
     */
    @Test
    fun aReplacedHashIsTheValueShownAndTheValueCopiedInsideOneComposition() {
        liveHash.value = IDENTITY_HASH
        val copied = mutableListOf<String>()
        composeRule.setContent {
            MaterialTheme {
                val hash = liveHash.value
                HashSection(
                    title = TITLE,
                    hash = hash,
                    onCopy = { copied += hash },
                )
            }
        }
        composeRule.waitForIdle()

        liveHash.value = DESTINATION_HASH

        composeRule.onNodeWithText(DESTINATION_HASH).assertIsDisplayed()
        composeRule.onAllNodesWithText(IDENTITY_HASH).assertCountEquals(0)
        composeRule.onNodeWithContentDescription(COPY_DESCRIPTION).performClick()
        assertEquals(listOf(DESTINATION_HASH), copied)
    }

    // ========== Rig ==========

    private fun renderSection(
        hash: String,
        recorder: Recorder,
    ) {
        composeRule.setContent {
            MaterialTheme {
                HashSection(
                    title = TITLE,
                    hash = hash,
                    onCopy = { recorder.copies++ },
                )
            }
        }
        composeRule.waitForIdle()
    }

    companion object {
        private const val TITLE = "Identity Public Key"

        private const val IDENTITY_HASH = "8f3a1c0d9b2e47a6"

        private const val DESTINATION_HASH = "d41d8cd98f00b204"

        private val COPY_DESCRIPTION: String
            get() = ApplicationProvider.getApplicationContext<Application>().getString(R.string.qr_composables_copy)
    }
}
