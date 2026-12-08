package network.columba.app.ui.components

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import network.columba.app.audio.VoiceMessagePlayerState
import network.columba.app.test.RegisterComponentActivityRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B (interaction contract) for [VoiceMessageBubble] — the received voice note in the thread
 * (issue 169, `plan-harness.md` §1).
 *
 * `VoiceMessageComponentsTest` walks the bubble's static states one composition at a time: a
 * label renders, an error string shows, a play icon is 48dp. Two contracts stay invisible there.
 * First, the waveform's accessibility value is a *computed* fraction — probed duration over
 * effective duration, clamped — and nothing in the suite checks the fraction itself, so a bubble
 * that announced 6000/5000 as 1.2 or 0.8 would still pass. Second, play/pause is a single control
 * driven by `state.playing`; a migration that hard-codes the icon, or wires `onToggle` to a
 * second button, is not caught by asserting one icon exists in one mount. This file pins both,
 * plus the placeholder duration shown when neither the player nor the message knows how long the
 * note is.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class VoiceMessageBubbleTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun halfPlayedBubbleReportsTheSameFractionToAccessibility() {
        render(VoiceMessagePlayerState(progressMs = 2_500, durationMs = 5_000))

        composeRule.onNodeWithText(TITLE).assertIsDisplayed()
        composeRule.onNodeWithText("0:02 of 0:05").assertIsDisplayed()
        composeRule
            .onAllNodes(hasProgressBarRangeInfo(ProgressBarRangeInfo(0.5f, 0f..1f)))
            .assertCountEquals(1)
    }

    @Test
    fun progressRunningPastTheDurationClampsToAFullWaveform() {
        render(VoiceMessagePlayerState(progressMs = 6_000, durationMs = 5_000))

        composeRule
            .onAllNodes(hasProgressBarRangeInfo(ProgressBarRangeInfo(1f, 0f..1f)))
            .assertCountEquals(1)
        composeRule
            .onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo))
            .assertCountEquals(1)
    }

    @Test
    fun bubbleWithNoKnownDurationShowsAPlaceholderDuration() {
        render(VoiceMessagePlayerState())

        composeRule.onNodeWithText("0:00 of --:--").assertIsDisplayed()
        composeRule
            .onAllNodes(hasProgressBarRangeInfo(ProgressBarRangeInfo(0f, 0f..1f)))
            .assertCountEquals(1)
    }

    @Test
    fun unsupportedAudioHidesThePlaybackControlAlongWithTheWaveform() {
        var toggled = 0
        render(VoiceMessagePlayerState(error = "unsupported"), onToggle = { toggled++ })

        composeRule.onNodeWithText("Unsupported voice message").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Play voice message").assertDoesNotExist()
        composeRule
            .onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo))
            .assertCountEquals(0)
        assertEquals(0, toggled)
    }

    @Test
    fun theSameControlFlipsBetweenPauseAndPlayAsThePlayerChangesState() {
        val playing = mutableStateOf(true)
        var toggled = 0
        composeRule.setContent {
            MaterialTheme {
                VoiceMessageBubble(
                    title = TITLE,
                    state = VoiceMessagePlayerState(playing = playing.value, durationMs = 5_000),
                    onToggle = {
                        toggled++
                        playing.value = !playing.value
                    },
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithContentDescription("Pause voice message").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithContentDescription("Play voice message").performClick()
        composeRule.waitForIdle()

        assertEquals("Each tap must reach onToggle exactly once", 2, toggled)
        composeRule.onNodeWithContentDescription("Pause voice message").assertIsDisplayed()
    }

    private fun render(
        state: VoiceMessagePlayerState,
        onToggle: () -> Unit = {},
    ) {
        composeRule.setContent {
            MaterialTheme {
                VoiceMessageBubble(
                    title = TITLE,
                    state = state,
                    onToggle = onToggle,
                )
            }
        }
        composeRule.waitForIdle()
    }

    private companion object {
        /** Distinct from the `message_voice_bubble_title` resource, so a hard-coded title fails. */
        const val TITLE = "Sam's voice note"
    }
}
