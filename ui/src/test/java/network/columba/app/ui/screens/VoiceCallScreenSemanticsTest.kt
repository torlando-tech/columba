package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import network.columba.app.ui.R
import network.columba.app.rns.api.model.CallAudioRoute
import network.columba.app.rns.api.model.CallState
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotAllWindows
import network.columba.app.test.withWindowHeightDp
import network.columba.app.ui.model.CodecProfile
import org.junit.After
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
 * Layer A for [VoiceCallScreen] (`.scratch/ui-extraction-harness/plan-harness.md` §1): the
 * accessibility tree of the real screen over its seam — a real `CallViewModel` fed by a stubbed
 * `RnsTelephony` (see [VoiceCallScreenHarness]) — for every call state the screen can be opened in,
 * for the two ways its audio labels resolve, and for the two in-call pickers it hosts.
 *
 * The screen has no scrolling container, so a golden captures the whole fixed layout at a tall
 * window rather than a viewport prefix. Both pickers are separate compose windows, which is why the
 * trees come from [snapshotAllWindows]; the taps that open them use
 * `performSemanticsAction(OnClick)` because the 1600 dp frame puts the control row outside the host
 * viewport, where injected touch never lands
 * (`.scratch/ui-extraction-harness/findings/robolectric-verticalscroll-scroll-execution.md`).
 *
 * Record mode follows the text-goldens convention: run the unit-test task with `-PrecordTexts` to
 * rewrite the files under `app/src/test/resources/semantics/` instead of asserting.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class VoiceCallScreenSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private var harness: VoiceCallScreenHarness? = null

    @After
    fun tearDown() {
        harness?.close()
        harness = null
    }

    @Test
    fun activeFullDuplex_matchesSemanticsSnapshot() {
        render(callState = CallState.Active(ID_HASH))

        val tree = composeRule.snapshotAllWindows()
        assertTreeHasContent(
            tree,
            VoiceCallScreenHarness.PEER_NICKNAME,
            ZERO_DURATION,
            resText(R.string.call_mute),
            FULL_DUPLEX_LABEL,
            resText(R.string.call_earpiece),
            CodecProfile.QUALITY_MEDIUM.abbreviation,
            resText(R.string.call_end_call),
        )
        assertTreeLacksContent(
            tree,
            resText(R.string.call_unmute),
            resText(R.string.call_status_transmitting),
            resText(R.string.call_hold_to_talk),
            VoiceCallScreenHarness.FORMATTED_HASH,
        )
        assertSnapshot(
            "VoiceCallScreen-activeFullDuplex",
            "active full-duplex call with a named peer, the built-in earpiece active and the medium codec: four enabled controls above End call",
            tree,
        )
    }

    @Test
    fun activeFullDuplexMuted_matchesSemanticsSnapshot() {
        render(
            callState = CallState.Active(ID_HASH),
            isMuted = true,
        )

        val tree = composeRule.snapshotAllWindows()
        assertTreeHasContent(
            tree,
            resText(R.string.call_unmute),
            VoiceCallScreenHarness.PEER_NICKNAME,
        )
        assertSnapshot(
            "VoiceCallScreen-activeFullDuplexMuted",
            "active full-duplex call with the microphone muted: the mute control reads Unmute",
            tree,
        )
    }

    @Test
    fun activeHalfDuplexListening_matchesSemanticsSnapshot() {
        render(
            callState = CallState.Active(ID_HASH),
            callMode = "HDX",
        )

        val tree = composeRule.snapshotAllWindows()
        assertTreeHasContent(
            tree,
            resText(R.string.call_status_listening),
            resText(R.string.call_hold_to_talk),
            HALF_DUPLEX_LABEL,
            ZERO_DURATION,
        )
        assertTreeLacksContent(
            tree,
            resText(R.string.call_status_transmitting),
            resText(R.string.call_talking),
        )
        assertSnapshot(
            "VoiceCallScreen-activeHalfDuplexListening",
            "active half-duplex call, PTT released: Listening status, the hold-to-talk button, and a mute control withheld because PTT owns transmit",
            tree,
        )
    }

    @Test
    fun activeHalfDuplexTransmitting_matchesSemanticsSnapshot() {
        render(
            callState = CallState.Active(ID_HASH),
            callMode = "HDX",
            isPttActive = true,
        )

        val tree = composeRule.snapshotAllWindows()
        assertTreeHasContent(
            tree,
            resText(R.string.call_status_transmitting),
            resText(R.string.call_talking),
        )
        assertTreeLacksContent(
            tree,
            resText(R.string.call_status_listening),
            resText(R.string.call_hold_to_talk),
        )
        assertSnapshot(
            "VoiceCallScreen-activeHalfDuplexTransmitting",
            "active half-duplex call with PTT held: Transmitting status and the Talking button",
            tree,
        )
    }

    @Test
    fun connecting_matchesSemanticsSnapshot() {
        render(callState = CallState.Connecting(ID_HASH))

        val tree = composeRule.snapshotAllWindows()
        assertTreeHasContent(tree, VoiceCallScreenHarness.PEER_NICKNAME, resText(R.string.call_status_connecting_long))
        assertTreeLacksContent(tree, ZERO_DURATION, resText(R.string.call_hold_to_talk))
        assertSnapshot(
            "VoiceCallScreen-connecting",
            "outgoing call still connecting: status line only, every control still withheld",
            tree,
        )
    }

    @Test
    fun ringing_matchesSemanticsSnapshot() {
        render(callState = CallState.Ringing(ID_HASH))

        val tree = composeRule.snapshotAllWindows()
        assertTreeHasContent(tree, resText(R.string.call_status_ringing_long))
        assertTreeLacksContent(tree, ZERO_DURATION)
        assertSnapshot(
            "VoiceCallScreen-ringing",
            "outgoing call ringing on the remote side: the peer is named and the call is not yet timed",
            tree,
        )
    }

    @Test
    fun lineBusy_matchesSemanticsSnapshot() {
        render(callState = CallState.Busy)

        val tree = composeRule.snapshotAllWindows()
        assertTreeHasContent(tree, resText(R.string.call_status_line_busy))
        assertTreeLacksContent(tree, resText(R.string.call_status_call_ended), ZERO_DURATION)
        assertSnapshot(
            "VoiceCallScreen-lineBusy",
            "terminal line-busy result held for the navigate-back delay: the reason replaces the status line",
            tree,
        )
    }

    @Test
    fun callEnded_matchesSemanticsSnapshot() {
        render(callState = CallState.Ended)

        val tree = composeRule.snapshotAllWindows()
        assertTreeHasContent(tree, resText(R.string.call_status_call_ended))
        assertTreeLacksContent(tree, resText(R.string.call_status_line_busy))
        assertSnapshot(
            "VoiceCallScreen-callEnded",
            "call ended: the post-call status held for the navigate-back delay",
            tree,
        )
    }

    @Test
    fun unknownPeer_matchesSemanticsSnapshot() {
        render(
            callState = CallState.Active(ID_HASH),
            peerNickname = null,
        )

        val tree = composeRule.snapshotAllWindows()
        assertTreeHasContent(tree, VoiceCallScreenHarness.FORMATTED_HASH)
        assertTreeLacksContent(tree, VoiceCallScreenHarness.PEER_NICKNAME)
        assertSnapshot(
            "VoiceCallScreen-unknownPeer",
            "active call with no contact or announce naming the peer: the formatted identity hash as title",
            tree,
        )
    }

    @Test
    fun bluetoothRouteActive_matchesSemanticsSnapshot() {
        render(
            callState = CallState.Active(ID_HASH),
            routes = listOf(earpieceInactive, bluetoothActive),
        )

        val tree = composeRule.snapshotAllWindows()
        assertTreeHasContent(tree, resText(R.string.call_audio_bluetooth))
        // The generic fallback label is not asserted absent: "Audio" is a substring of the profile
        // control's own "Audio profile" description, so a text-substring check could not express it;
        // the golden pins the audio control's label exactly.
        assertSnapshot(
            "VoiceCallScreen-bluetoothRouteActive",
            "active call routed to a Bluetooth headset: the audio control labels the active route, not the generic fallback",
            tree,
        )
    }

    @Test
    fun noActiveRoute_matchesSemanticsSnapshot() {
        render(
            callState = CallState.Active(ID_HASH),
            routes = listOf(earpieceInactive),
        )

        val tree = composeRule.snapshotAllWindows()
        assertTreeHasContent(tree, resText(R.string.call_audio_control))
        assertSnapshot(
            "VoiceCallScreen-noActiveRoute",
            "active call whose reported routes are all inactive: the audio control falls back to its generic label",
            tree,
        )
    }

    @Test
    fun audioRouteSheet_matchesSemanticsSnapshot() {
        render(
            callState = CallState.Active(ID_HASH),
            routes = listOf(earpieceInactive, bluetoothActive),
        )

        composeRule.onNodeWithTag("audioRouteButton").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        val tree = composeRule.snapshotAllWindows()
        // The sheet names the device ("Galaxy Buds Pro") while the control behind it keeps the
        // short type label ("Bluetooth"), the split Android's own dialers make; a golden that only
        // saw one of the two could not tell the two apart.
        assertTreeHasContent(
            tree,
            resText(R.string.call_audio_title),
            resText(R.string.call_earpiece),
            VoiceCallScreenHarness.bluetoothRoute.name,
            resText(R.string.call_audio_bluetooth),
        )
        assertSnapshot(
            "VoiceCallScreen-audioRouteSheet",
            "audio-output picker opened from the call screen: both selectable routes in the sheet window",
            tree,
        )
    }

    @Test
    fun profileSheet_matchesSemanticsSnapshot() {
        render(callState = CallState.Active(ID_HASH))

        composeRule.onNodeWithTag("profileButton").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        val tree = composeRule.snapshotAllWindows()
        assertTreeHasContent(
            tree,
            resText(R.string.call_profile_title),
            resText(CodecProfile.QUALITY_MEDIUM.labelRes),
            CodecProfile.QUALITY_MEDIUM.abbreviation,
        )
        assertSnapshot(
            "VoiceCallScreen-profileSheet",
            "codec picker opened from the call screen: the profile list with the active codec marked",
            tree,
        )
    }

    private fun render(
        callState: CallState,
        callMode: String? = null,
        isPttActive: Boolean = false,
        isMuted: Boolean = false,
        peerNickname: String? = VoiceCallScreenHarness.PEER_NICKNAME,
        routes: List<CallAudioRoute> = listOf(VoiceCallScreenHarness.earpieceRoute),
    ) {
        val harness =
            VoiceCallScreenHarness(
                initialCallState = callState,
                initialAudioRoutes = routes,
                peerNickname = peerNickname,
                initialCallMode = callMode,
                initialIsPttActive = isPttActive,
                initialIsMuted = isMuted,
            )
        harness.grantMicrophonePermission()
        this.harness = harness
        composeRule.setContent {
            MaterialTheme {
                withWindowHeightDp(GOLDEN_WINDOW_HEIGHT_DP) {
                    harness.Screen()
                }
            }
        }
        composeRule.waitForIdle()
    }

    private fun resText(id: Int): String =
        ApplicationProvider
            .getApplicationContext<Application>()
            .getString(id)

    /**
     * Guards against a snapshot that captured the wrong root: the tree must still name the
     * [expected] strings the state is supposed to expose, not just an empty scaffold.
     */
    private fun assertTreeHasContent(
        tree: String,
        vararg expected: String,
    ) {
        val missing = expected.filterNot { tree.contains(it) }
        assertTrue(
            "Semantics snapshot is missing $missing; the captured tree was:\n$tree",
            missing.isEmpty(),
        )
    }

    private fun assertTreeLacksContent(
        tree: String,
        vararg forbidden: String,
    ) {
        val present = forbidden.filter { tree.contains(it) }
        assertTrue(
            "Semantics snapshot must not contain $present; the captured tree was:\n$tree",
            present.isEmpty(),
        )
    }

    private fun assertSnapshot(
        name: String,
        state: String,
        tree: String,
    ) {
        val file = snapshotFile(name)
        val contents = "# $state\n${tree.trimEnd()}\n"
        if (recordRequested()) {
            file.parentFile?.mkdirs()
            file.writeText(contents, Charsets.UTF_8)
            return
        }
        assertTrue(
            "Semantics snapshot '${file.path}' is missing. Re-run with -PrecordTexts to record it.",
            file.exists(),
        )
        assertEquals(
            "Semantics tree differs from snapshot '$name' " +
                "(re-record with -PrecordTexts if the change is intentional)",
            file.readText(Charsets.UTF_8).trim(),
            contents.trim(),
        )
    }

    /** Same record switch as the text goldens: `-PrecordTexts` reaches the test JVM as `-DrecordTexts=true`. */
    private fun recordRequested(): Boolean {
        val value = System.getProperty("recordTexts").orEmpty()
        return value.isNotEmpty() && !value.equals("false", ignoreCase = true)
    }

    /** Resolves the snapshot dir from the repo root, whatever the test task's working dir is. */
    private fun snapshotFile(name: String): File {
        // Module-aware, mirroring AddContactConfirmationDialogSemanticsTest: the
        // task's working dir is the module when run from :ui, the repo root otherwise.
        val cwd = File("").absoluteFile
        listOf("src/test/resources/semantics", "ui/src/test/resources/semantics")
            .map { File(cwd, it) }
            .firstOrNull { it.isDirectory }
            ?.let { return File(it, "$name.txt") }
        var dir = cwd
        while (!File(dir, "settings.gradle.kts").exists() && dir.parentFile != null) {
            dir = dir.parentFile
        }
        return File(dir, "ui/src/test/resources/semantics/$name.txt")
    }

    private companion object {
        const val ID_HASH = VoiceCallScreenHarness.IDENTITY_HASH

        /** Tall enough that the whole fixed layout lays out, so the golden is not a clipped column. */
        const val GOLDEN_WINDOW_HEIGHT_DP = 1600

        /** An established call shows this timer value on the first frame; the duration timer has not ticked. */
        const val ZERO_DURATION = "00:00"

        /** The control label is the duplex mode upper-cased, with the null default read as FDX. */
        const val FULL_DUPLEX_LABEL = "FDX"
        const val HALF_DUPLEX_LABEL = "HDX"

        val bluetoothActive: CallAudioRoute = VoiceCallScreenHarness.bluetoothRoute.copy(isActive = true)

        val earpieceInactive: CallAudioRoute = VoiceCallScreenHarness.earpieceRoute.copy(isActive = false)
    }
}
