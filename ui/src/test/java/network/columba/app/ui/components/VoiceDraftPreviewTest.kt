package network.columba.app.ui.components

import android.app.Application
import androidx.compose.material3.MaterialTheme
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
 * Layer B (interaction contract) for [VoiceDraftPreview] — the recording preview the composer
 * shows before a voice message is sent (issue 169, `plan-harness.md` §1).
 *
 * `VoiceMessageComponentsTest` already proves the preview's labels exist and that both its icons
 * reach a callback. What it never varies is *which duration* the preview prints: the composable
 * prefers the player's probed duration and only falls back to the duration the recorder reported,
 * and its progress bar exists in one of three shapes (indeterminate while loading, determinate
 * once a duration is known, absent while no duration is known). Those three branches drive what
 * the user believes they are about to send, so a migration that drops the fallback or the
 * loading/duration split would be invisible to every existing assertion. This file pins them,
 * plus which icon routes to which callback.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class VoiceDraftPreviewTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun probedPlayerDurationWinsOverTheRecordedFallback() {
        render(
            recordedDurationMillis = 65_000L,
            state = VoiceMessagePlayerState(durationMs = 30_000, progressMs = 1_000),
        )

        composeRule.onNodeWithText("0:01 of 0:30").assertIsDisplayed()
        composeRule.onNodeWithText("0:01 of 1:05").assertDoesNotExist()
        composeRule
            .onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo(PROBED_PROGRESS / PROBED_DURATION, 0f..1f)))
            .assertIsDisplayed()
    }

    @Test
    fun recordedDurationFillsInWhileThePlayerHasProbedNone() {
        render(
            recordedDurationMillis = 65_000L,
            state = VoiceMessagePlayerState(),
        )

        composeRule.onNodeWithText("0:00 of 1:05").assertIsDisplayed()
        composeRule
            .onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo))
            .assertCountEquals(0)
    }

    @Test
    fun loadingDraftReplacesTheFractionWithAnIndeterminateBarAndKeepsBothActions() {
        var toggled = 0
        var removed = 0
        render(
            recordedDurationMillis = RECORDED_DURATION_MILLIS,
            state = VoiceMessagePlayerState(loading = true, durationMs = RECORDED_DURATION_INT),
            onToggle = { toggled++ },
            onRemove = { removed++ },
        )

        composeRule
            .onAllNodes(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate))
            .assertCountEquals(1)
        composeRule.onNodeWithContentDescription("Play voice message").performClick()
        composeRule.onNodeWithContentDescription("Remove recording").performClick()

        assertEquals("Loading must not disable playback", 1, toggled)
        assertEquals(1, removed)
    }

    @Test
    fun onlyTheRemoveActionDiscardsTheDraft() {
        var toggled = 0
        var removed = 0
        render(
            recordedDurationMillis = RECORDED_DURATION_MILLIS,
            state = VoiceMessagePlayerState(playing = true, progressMs = 3_000, durationMs = RECORDED_DURATION_INT),
            onToggle = { toggled++ },
            onRemove = { removed++ },
        )

        composeRule.onNodeWithText("0:03 of 0:05").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Pause voice message").performClick()
        assertEquals("Pausing must not discard the recording", 0, removed)

        composeRule.onNodeWithContentDescription("Remove recording").performClick()
        assertEquals(1, removed)
        assertEquals("The remove affordance must not double as play/pause", 1, toggled)
    }

    private fun render(
        recordedDurationMillis: Long,
        state: VoiceMessagePlayerState,
        onToggle: () -> Unit = {},
        onRemove: () -> Unit = {},
    ) {
        composeRule.setContent {
            MaterialTheme {
                VoiceDraftPreview(
                    durationMillis = recordedDurationMillis,
                    state = state,
                    onToggle = onToggle,
                    onRemove = onRemove,
                )
            }
        }
        composeRule.waitForIdle()
    }

    private companion object {
        const val RECORDED_DURATION_MILLIS = 5_000L
        const val RECORDED_DURATION_INT = 5_000
        const val PROBED_PROGRESS = 1_000f
        const val PROBED_DURATION = 30_000f
    }
}
