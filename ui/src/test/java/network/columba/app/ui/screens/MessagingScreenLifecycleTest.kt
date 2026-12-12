package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.testing.TestLifecycleOwner
import network.columba.app.test.RecompositionChurn
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.churn
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B for [ConversationVisibilityEffect] and the input-panel helpers in
 * `MessagingScreenLifecycle.kt` (issue 084).
 *
 * Layers A and C do not apply to this file and are recorded as not-applicable rather than
 * missing: the only composable here is a side-effect host with no emitted nodes (no text, no
 * click targets, nothing to snapshot and nothing to check against a window) — the same shape
 * `MapPollingLifecycleBindingTest` already handles for the map screen. What has to survive an
 * extraction is the behavioural contract: when the visibility signal fires, with which
 * argument, how often, and that it stops when the conversation leaves composition.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class MessagingScreenLifecycleTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    /**
     * Deterministic recomposition trigger the composed effect host reads; see
     * [RecompositionChurn]. Churn between lifecycle steps (the default) or
     * suppress with `churnState.withoutChurn { }`.
     */
    private val churnState = RecompositionChurn()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    // ========== ConversationVisibilityEffect ==========

    @Test
    fun `resumed conversation reports itself visible with its own hash`() {
        val owner = TestLifecycleOwner(initialState = Lifecycle.State.RESUMED)
        val reported = mutableListOf<String>()

        composeRule.setContent {
            // Read so a churn bump recomposes the effect host with the same
            // arguments — the shape of an ordinary caller recomposition.
            @Suppress("UNUSED_EXPRESSION")
            churnState.tick
            CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                ConversationVisibilityEffect(destinationHash = "hash-a") { reported += it }
            }
        }

        composeRule.churn(churnState) // forced recomposition between interactions (recompositional transparency)
        composeRule.runOnIdle { assertEquals(listOf("hash-a"), reported) }
    }

    @Test
    fun `switching to another conversation reports the new hash`() {
        val owner = TestLifecycleOwner(initialState = Lifecycle.State.RESUMED)
        val hash = mutableStateOf("hash-a")
        val reported = mutableListOf<String>()

        composeRule.setContent {
            // Read so a churn bump recomposes the effect host with the same
            // arguments — the shape of an ordinary caller recomposition.
            @Suppress("UNUSED_EXPRESSION")
            churnState.tick
            CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                ConversationVisibilityEffect(destinationHash = hash.value) { reported += it }
            }
        }

        composeRule.runOnIdle {
            assertEquals(listOf("hash-a"), reported)
            hash.value = "hash-b"
        }
        composeRule.churn(churnState) // forced recomposition between interactions (recompositional transparency)
        composeRule.runOnIdle { assertEquals(listOf("hash-a", "hash-b"), reported) }
    }

    @Test
    fun `returning to the screen reports the conversation visible again`() {
        val owner = TestLifecycleOwner(initialState = Lifecycle.State.RESUMED)
        val reported = mutableListOf<String>()

        composeRule.setContent {
            // Read so a churn bump recomposes the effect host with the same
            // arguments — the shape of an ordinary caller recomposition.
            @Suppress("UNUSED_EXPRESSION")
            churnState.tick
            CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                ConversationVisibilityEffect(destinationHash = "hash-a") { reported += it }
            }
        }

        composeRule.runOnIdle {
            assertEquals(listOf("hash-a"), reported)
            owner.currentState = Lifecycle.State.STARTED
        }
        composeRule.churn(churnState) // forced recomposition between interactions (recompositional transparency)
        composeRule.runOnIdle {
            assertEquals(listOf("hash-a"), reported)
            owner.currentState = Lifecycle.State.RESUMED
        }
        composeRule.churn(churnState) // forced recomposition between interactions (recompositional transparency)
        composeRule.runOnIdle { assertEquals(listOf("hash-a", "hash-a"), reported) }
    }

    @Test
    fun `disposed composition stops reporting visibility`() {
        val owner = TestLifecycleOwner(initialState = Lifecycle.State.RESUMED)
        val isShown = mutableStateOf(true)
        val reported = mutableListOf<String>()

        composeRule.setContent {
            // Read so a churn bump recomposes the effect host with the same
            // arguments — the shape of an ordinary caller recomposition.
            @Suppress("UNUSED_EXPRESSION")
            churnState.tick
            if (isShown.value) {
                CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                    ConversationVisibilityEffect(destinationHash = "hash-a") { reported += it }
                }
            }
        }

        composeRule.runOnIdle {
            assertEquals(listOf("hash-a"), reported)
            isShown.value = false
        }
        composeRule.churn(churnState) // forced recomposition between interactions (recompositional transparency)
        composeRule.runOnIdle {
            assertEquals(listOf("hash-a"), reported)
            owner.currentState = Lifecycle.State.STARTED
            owner.currentState = Lifecycle.State.RESUMED
        }
        composeRule.churn(churnState) // forced recomposition between interactions (recompositional transparency)
        composeRule.runOnIdle { assertEquals(listOf("hash-a"), reported) }
    }

    // ========== inputPanelModeAfterSend ==========

    @Test
    fun `a voice send leaves the open panel untouched`() {
        assertEquals(
            InputPanelMode.PANEL,
            inputPanelModeAfterSend(InputPanelMode.PANEL, wasVoiceMessage = true, imeIsVisible = false),
        )
        assertEquals(
            "a voice send must not close the keyboard either",
            InputPanelMode.KEYBOARD,
            inputPanelModeAfterSend(InputPanelMode.KEYBOARD, wasVoiceMessage = true, imeIsVisible = false),
        )
    }

    @Test
    fun `voice wins over a visible ime`() {
        assertEquals(
            InputPanelMode.PANEL,
            inputPanelModeAfterSend(InputPanelMode.PANEL, wasVoiceMessage = true, imeIsVisible = true),
        )
    }

    @Test
    fun `a visible ime keeps keyboard mode after a text send`() {
        assertEquals(
            InputPanelMode.KEYBOARD,
            inputPanelModeAfterSend(InputPanelMode.NONE, wasVoiceMessage = false, imeIsVisible = true),
        )
    }

    @Test
    fun `a hidden ime closes the panel after a text send`() {
        assertEquals(
            InputPanelMode.NONE,
            inputPanelModeAfterSend(InputPanelMode.PANEL, wasVoiceMessage = false, imeIsVisible = false),
        )
    }
}
