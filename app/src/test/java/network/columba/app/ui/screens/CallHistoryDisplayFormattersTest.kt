package network.columba.app.ui.screens

import android.app.Application
import android.content.Context
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import network.columba.app.R
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.ui.model.CodecProfile
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B of the UI extraction harness for `CallHistoryDisplayFormatters.kt`
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1). No prior tests existed for this
 * file; the issue's "Existing tests: none" makes this the full contract pin.
 *
 * Two public helpers:
 *  - [localizedCodecProfileLabel]: maps an LXST profile code to its label, with a guarded
 *    fallback (null code OR a code `CodecProfile.fromCode` cannot resolve) to
 *    `call_outcome_unknown`. Its `when` re-states the enum's own `labelRes` mapping — a
 *    second source of truth that can silently diverge — so the pin asserts equality
 *    against `entry.labelRes` per entry, plus pairwise distinctness, plus the latency
 *    pair whose protocol codes (0x70/0x80) are inverted relative to the clause order.
 *  - [callHistoryIdenticonBytes]: hex identity seeds decode to raw bytes (32 hex chars,
 *    any case); everything else, including other lengths of hex, decodes to UTF-8. All
 *    three consumers (`CallDetailsRecord`, `NewCallScreen`, `VoiceHistoryContent`) feed
 *    it stored identity hashes, so both directions must stay stable or identicons change.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class CallHistoryDisplayFormattersTest {
    private val registerActivityRule = RegisterComponentActivityRule()

    val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private val context: Context by lazy { ApplicationProvider.getApplicationContext() }

    /**
     * Resolves several labels in ONE composition (a Compose test rule allows exactly one
     * `setContent` per test): the composition writes the resolved strings into `captured`
     * after reading them from `stringResource`, which is what `stringResource` needs.
     */
    private fun labelsFor(codes: List<Int?>): List<String> {
        var captured: List<String> = emptyList()
        composeRule.setContent { captured = codes.map { localizedCodecProfileLabel(it) } }
        composeRule.waitForIdle()
        return captured
    }

    @Test
    fun codecProfileLabel_nullCode_fallsBackToCallOutcomeUnknown() {
        val unknown = context.getString(R.string.call_outcome_unknown)
        assertEquals(listOf(unknown), labelsFor(listOf(null)))
    }

    @Test
    fun codecProfileLabel_codesFromCodeCannotResolve_fallBackToCallOutcomeUnknown() {
        val codes = listOf(0, 0x99, -1, Int.MAX_VALUE)
        val unknown = context.getString(R.string.call_outcome_unknown)
        assertEquals(
            "codes with no CodecProfile entry must all render the fallback",
            codes.map { unknown },
            labelsFor(codes),
        )
    }

    @Test
    fun codecProfileLabel_everyProtocolCode_rendersThatProfilesOwnLabel() {
        val profiles = CodecProfile.entries.toList()
        assertEquals(
            "every when-clause must agree with the enum's own labelRes — the formatter " +
                "duplicates that mapping and the two can silently diverge",
            profiles.map { context.getString(it.labelRes) },
            labelsFor(profiles.map { it.code }),
        )
    }

    @Test
    fun codecProfileLabel_allProfileCodes_renderPairwiseDistinctLabels() {
        val labels = labelsFor(CodecProfile.entries.map { it.code })
        assertEquals(
            "two profile codes sharing a label means a copy-pasted when-clause",
            labels.distinct().size,
            labels.size,
        )
    }

    @Test
    fun codecProfileLabel_latencyCodes_keepTheirInvertedMapping() {
        assertEquals(
            // 0x70 is LATENCY_ULTRA_LOW although the when lists LATENCY_LOW (0x80) first
            listOf(
                context.getString(R.string.codec_profile_latency_ultra_low),
                context.getString(R.string.codec_profile_latency_low),
            ),
            labelsFor(listOf(0x70, 0x80)),
        )
    }

    @Test
    fun identiconBytes_lowercase32CharHex_decodesToRawBytes() {
        val half = byteArrayOf(0x01, 0x23, 0x45, 0x67, 0x89.toByte(), 0xab.toByte(), 0xcd.toByte(), 0xef.toByte())
        assertArrayEquals(half + half, "0123456789abcdef0123456789abcdef".callHistoryIdenticonBytes())
    }

    @Test
    fun identiconBytes_uppercaseHex_decodesIdenticallyToLowercase() {
        assertArrayEquals(
            "0123456789abcdef0123456789abcdef".callHistoryIdenticonBytes(),
            "0123456789ABCDEF0123456789ABCDEF".callHistoryIdenticonBytes(),
        )
    }

    @Test
    fun identiconBytes_nonMatchingStrings_fallBackToUtf8() {
        for (seed in listOf("", "nothex!!", "0123456789abcdef", "ff".repeat(33), "z".repeat(32))) {
            assertArrayEquals(
                "seed [$seed] is not ^[0-9a-fA-F]{32}$ and must fall back to UTF-8",
                seed.encodeToByteArray(),
                seed.callHistoryIdenticonBytes(),
            )
        }
    }

    @Test
    fun identiconBytes_40HexCharacters_isNotDecodedAsHex() {
        val seed = "ff".repeat(20)
        assertEquals(40, seed.length)
        assertArrayEquals(seed.encodeToByteArray(), seed.callHistoryIdenticonBytes())
    }

    @Test
    fun identiconBytes_decimalOnly32Chars_decodesAsHex() {
        // A digits-only 32-char string satisfies the hex regex and decodes as bytes, not
        // UTF-8. Harmless for identicon seeding (any 16 bytes seed fine) but pinned: the
        // consumers store real RNS identity hashes, and a future regex tightening to
        // require [a-f] would silently reshuffle their identicons.
        val seed = "10000000000000000000000000000001"
        val bytes = seed.callHistoryIdenticonBytes()
        assertEquals(16, bytes.size)
        assertEquals(0x10.toByte(), bytes[0])
        assertEquals(0x01.toByte(), bytes[15])
    }
}
