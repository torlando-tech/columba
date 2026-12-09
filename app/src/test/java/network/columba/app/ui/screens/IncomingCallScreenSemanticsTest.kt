package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.audio.CallMicrophoneAdmissionCoordinator
import network.columba.app.audio.MicrophoneAdmissionArbiter
import network.columba.app.data.db.entity.ContactEntity
import network.columba.app.data.repository.AnnounceRepository
import network.columba.app.data.repository.ContactRepository
import network.columba.app.rns.api.RnsTelephony
import network.columba.app.rns.api.model.CallState
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotTree
import network.columba.app.viewmodel.CallViewModel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Layer A for [IncomingCallScreen]
 * (`.scratch/ui-extraction-harness/plan-harness.md` §2): the merged accessibility
 * tree of the real screen (real [CallViewModel] over a stubbed `RnsTelephony`,
 * the wiring precedent being `VoiceCallScreenProfilePickerTest`) for the two
 * caller-label shapes — a resolved contact nickname and the formatted-hash
 * fallback for an unknown identity — so the extraction to `:ui` can be shown to
 * expose the same caller label, action buttons and content descriptions.
 *
 * The pre-existing `IncomingCallScreenTest` exercises a test-local mirror
 * composable, not this screen; these goldens are the screen's first direct
 * characterization (`findings/incoming-call-screen.md`).
 *
 * Record mode follows the text-goldens convention ([TextGoldens]): run the
 * unit-test task with `-PrecordTexts` to rewrite the files under
 * `app/src/test/resources/semantics/` instead of asserting against them.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class IncomingCallScreenSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private lateinit var telephony: RnsTelephony
    private lateinit var contactRepository: ContactRepository
    private lateinit var announceRepository: AnnounceRepository
    private lateinit var scope: CoroutineScope

    @Before
    fun setup() {
        telephony = mockk()
        scope = CoroutineScope(Dispatchers.Unconfined)

        every { telephony.callState } returns MutableStateFlow<CallState>(CallState.Idle)
        every { telephony.isMuted } returns MutableStateFlow(false)
        every { telephony.isSpeakerOn } returns MutableStateFlow(false)
        every { telephony.isPttMode } returns MutableStateFlow(false)
        every { telephony.isPttActive } returns MutableStateFlow(false)
        every { telephony.remoteIdentity } returns MutableStateFlow<String?>(null)
        every { telephony.activeProfileCode } returns MutableStateFlow(null)
        every { telephony.callMode } returns MutableStateFlow(null)
        every { telephony.hasActiveCall() } returns false

        contactRepository = mockk()
        announceRepository = mockk()
        coEvery { contactRepository.getContact(any()) } returns null
        coEvery { announceRepository.getAnnounce(any()) } returns null
        coEvery { announceRepository.findByIdentityHash(any()) } returns null
    }

    @After
    fun tearDown() {
        scope.cancel()
    }

    @Test
    fun unknownCaller_matchesSemanticsSnapshot() {
        render(newViewModel())
        val tree = rootTree()
        assertSnapshot(
            name = "IncomingCallScreen-unknownCaller",
            state = "incoming call from an unknown identity: formatted-hash label, 'Incoming Voice Call', Decline + Answer buttons",
            tree = tree,
        )
        assertTreeHasContent(
            tree,
            "010203...0e0f10",
            "Incoming Voice Call",
            "Decline call",
            "Answer call",
            "Decline",
            "Answer",
        )
    }

    @Test
    fun knownCaller_matchesSemanticsSnapshot() {
        val contact = mockk<ContactEntity>()
        every { contact.customNickname } returns "Alice"
        coEvery { contactRepository.getContact(any()) } returns contact
        render(newViewModel(remoteIdentityHash = IDENTITY_HASH))
        val tree = rootTree()
        assertSnapshot(
            name = "IncomingCallScreen-knownCaller",
            state = "incoming call whose identity resolves to contact nickname 'Alice': nickname label replaces the formatted hash",
            tree = tree,
        )
        assertTreeHasContent(tree, "Alice", "Incoming Voice Call", "Decline call", "Answer call")
        assertTreeLacksContent(tree, "010203...0e0f10")
    }

    /** Real ViewModel over the stubbed telephony seam, as `VoiceCallScreenProfilePickerTest` wires it. */
    private fun newViewModel(remoteIdentityHash: String? = null): CallViewModel {
        every { telephony.remoteIdentity } returns MutableStateFlow<String?>(remoteIdentityHash)
        return CallViewModel(
            contactRepository = contactRepository,
            announceRepository = announceRepository,
            telephony = telephony,
            callMicrophoneCoordinator =
                CallMicrophoneAdmissionCoordinator(MicrophoneAdmissionArbiter(), telephony, scope),
        )
    }

    private fun render(viewModel: CallViewModel) {
        composeRule.setContent {
            MaterialTheme {
                IncomingCallScreen(
                    identityHash = IDENTITY_HASH,
                    onCallAnswered = {},
                    onCallDeclined = {},
                    viewModel = viewModel,
                )
            }
        }
        composeRule.waitForIdle()
    }

    /** The merged tree of the single rendered composition root. */
    private fun rootTree(): String = composeRule.onAllNodes(isRoot())[0].snapshotTree()

    /**
     * Guards against a snapshot that captured the wrong root: the tree must still
     * name the [expected] strings the state is supposed to expose, not just an
     * empty scaffold.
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

    /** Same record switch as [TextGoldens]: `-PrecordTexts` reaches the test JVM as `-DrecordTexts=true`. */
    private fun recordRequested(): Boolean {
        val value = System.getProperty("recordTexts").orEmpty()
        return value.isNotEmpty() && !value.equals("false", ignoreCase = true)
    }

    /** Resolves the snapshot dir from the repo root, whatever the test task's working dir is. */
    private fun snapshotFile(name: String): File {
        var dir = File("").absoluteFile
        while (!File(dir, "settings.gradle.kts").exists() && dir.parentFile != null) {
            dir = dir.parentFile
        }
        return File(dir, "app/src/test/resources/semantics/$name.txt")
    }

    private companion object {
        const val IDENTITY_HASH = "0102030405060708090a0b0c0d0e0f10"
    }
}
