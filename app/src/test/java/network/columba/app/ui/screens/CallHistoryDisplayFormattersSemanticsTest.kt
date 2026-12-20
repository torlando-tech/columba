package network.columba.app.ui.screens

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import network.columba.app.R
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotAllWindows
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Layer A of the UI extraction harness for [localizedCodecProfileLabel]
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1).
 *
 * The helper renders nothing — it returns a String — so its accessibility tree is the
 * tree of a canonical consumer: the call-details profile row
 * (`CallDetailsRecord.kt:111` renders
 * `DetailRow(stringResource(R.string.call_details_profile), localizedCodecProfileLabel(code))`;
 * that `DetailRow` is private, so the host below reproduces its exact shape: label at
 * `weight(0.4f)` in `onSurfaceVariant`, value beside it). The row text is the helper's only
 * observable output, which is what makes a mapping change — a swapped `when` branch, a
 * fallback that stops matching — drift a golden instead of passing silently.
 *
 * States recorded: the guarded fallback (null code), the DEFAULT profile the call stack
 * uses when neither side negotiated (`CodecProfile.DEFAULT == QUALITY_MEDIUM`), and the
 * latency pair recorded in one tree because their protocol codes are inverted relative to
 * their declaration order (`LATENCY_ULTRA_LOW = 0x70` is declared after
 * `LATENCY_LOW = 0x80`'s slot in the when) — a swap of those two branches is the single
 * most plausible edit to this `when`, and it moves the lines in the golden.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class CallHistoryDisplayFormattersSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun profileRow_withNullCode_recordsCallOutcomeUnknownFallback() {
        renderProfileRows(listOf(null))

        val tree = composeRule.snapshotAllWindows()
        assertSemanticsSnapshot(
            name = "CallHistoryDisplayFormatters-nullCodecProfile",
            state = "call-details profile row, codecProfileCode = null (the guarded fallback)",
            tree = tree,
        )
        assertTrue(
            "a null profile code must render the Unknown fallback in the row\n$tree",
            tree.contains("Unknown"),
        )
    }

    @Test
    fun profileRow_withDefaultProfileCode_recordsMediumQualityLabel() {
        renderProfileRows(listOf(CODE_QUALITY_MEDIUM))

        val tree = composeRule.snapshotAllWindows()
        assertSemanticsSnapshot(
            name = "CallHistoryDisplayFormatters-defaultCodecProfile",
            state = "profile row, codecProfileCode = 0x40 (CodecProfile.DEFAULT)",
            tree = tree,
        )
        assertTrue(
            "0x40 must render the Medium Quality label\n$tree",
            tree.contains("Medium Quality"),
        )
    }

    @Test
    fun profileRow_withLatencyProfileCodes_recordsBothLatencyLabelsInOrder() {
        renderProfileRows(listOf(CODE_LATENCY_ULTRA_LOW, CODE_LATENCY_LOW))

        val tree = composeRule.snapshotAllWindows()
        assertSemanticsSnapshot(
            name = "CallHistoryDisplayFormatters-latencyProfilePair",
            state =
                "two profile rows, codes 0x70 then 0x80 — their codes are inverted relative " +
                    "to their when-clause order, so this one golden catches a swap of the " +
                    "two latency labels",
            tree = tree,
        )
        // Match the full node-text form: "Low Latency" is a substring of
        // "Ultra Low Latency", so bare labels would let one row satisfy both lookups
        val ultraLow = tree.indexOf("Text = '[Ultra Low Latency]'")
        val lowLatency = tree.indexOf("Text = '[Low Latency]'")
        assertTrue("0x70 label missing\n$tree", ultraLow >= 0)
        assertTrue("0x80 label missing\n$tree", lowLatency >= 0)
        assertTrue(
            "the first row (0x70) must carry the Ultra Low Latency label — the recorded line " +
                "order is what pins the pairing\n$tree",
            ultraLow < lowLatency,
        )
    }

    private fun renderProfileRows(codes: List<Int?>) {
        composeRule.setContent {
            MaterialTheme {
                Column {
                    codes.forEach { code -> ProfileRow(code) }
                }
            }
        }
        composeRule.waitForIdle()
    }

    /**
     * The consumer shape from `CallDetailsRecord.kt`'s (private) `DetailRow` at the
     * default font scale: label weighted 0.4f in `onSurfaceVariant`, value beside it.
     */
    @Composable
    private fun ProfileRow(code: Int?) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(
                stringResource(R.string.call_details_profile),
                modifier = Modifier.weight(0.4f),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(localizedCodecProfileLabel(code))
        }
    }

    private fun assertSemanticsSnapshot(
        name: String,
        state: String,
        tree: String,
    ) {
        val file = File(semanticsDir(), "$name.txt")
        val rendered = "# $state\n${tree.trim()}\n"
        if (!file.exists()) {
            file.parentFile?.mkdirs()
            file.writeText(rendered)
            throw AssertionError(
                "Recorded new semantics snapshot ${file.path}. Review that it carries the " +
                    "texts, click labels and states you expect, then re-run.",
            )
        }
        assertEquals(
            "Semantics drift in $name (recorded in ${file.path}; re-record only for an " +
                "intentional change):\n$rendered",
            file.readText(),
            rendered,
        )
    }

    private fun semanticsDir(): File {
        var dir = File("").absoluteFile
        while (dir.parentFile != null && !File(dir, "settings.gradle.kts").exists()) {
            dir = dir.parentFile
        }
        return File(dir, "app/src/test/resources/semantics")
    }

    private companion object {
        const val CODE_QUALITY_MEDIUM = 0x40
        const val CODE_LATENCY_ULTRA_LOW = 0x70
        const val CODE_LATENCY_LOW = 0x80
    }
}
