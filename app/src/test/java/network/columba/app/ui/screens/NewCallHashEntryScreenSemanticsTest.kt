package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.core.app.ApplicationProvider
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.unmockkAll
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.R
import network.columba.app.data.repository.Announce
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotTree
import network.columba.app.viewmodel.NewCallInputMode
import network.columba.app.viewmodel.NewCallInvalidReason
import network.columba.app.viewmodel.NewCallLookupState
import network.columba.app.viewmodel.NewCallViewModel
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
 * Layer A for [NewCallHashEntryScreen]
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1).
 *
 * The screen is a text field, one submit action and a state-driven body, so each
 * snapshot pins which body the lookup state produces: the empty idle screen, the
 * invalid-input error rendered as field supporting text, the found-announce card
 * (peer name, destination hash, node-details hint, Start call), the no-announce
 * card with its Search Network action, and the failed network request with the
 * transport message verbatim.
 *
 * The view model is mocked strictly — every stub is explicit, per the repo's
 * no-relaxed-mocks rule — so a golden characterizes this file's rendering of a
 * state rather than the view model's coroutine choreography.
 *
 * Record mode follows the text-goldens convention: run the unit-test task with
 * `-PrecordTexts` to rewrite the files under `app/src/test/resources/semantics/`
 * instead of asserting against them.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class NewCallHashEntryScreenSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private val lookupState = MutableStateFlow<NewCallLookupState>(NewCallLookupState.Idle)
    private val viewModel = mockk<NewCallViewModel>()

    @Before
    fun stubViewModel() {
        every { viewModel.state } returns lookupState
        every { viewModel.submit(any(), any()) } just Runs
        every { viewModel.searchNetwork(any()) } just Runs
    }

    @After
    fun releaseMocks() {
        unmockkAll()
    }

    @Test
    fun idleState_matchesSemanticsSnapshot() {
        render(NewCallLookupState.Idle)
        assertTreeHasContent(
            tree(),
            resText(R.string.new_call_title),
            resText(R.string.new_call_identity_hash_placeholder),
            resText(R.string.new_call_derive_and_lookup),
        )
        assertTreeLacksContent(
            tree(),
            resText(R.string.new_call_announce_found_hint),
            resText(R.string.new_call_announce_not_found),
        )
        assertSnapshot(
            name = "NewCallHashEntryScreen-idle",
            state = "identity-hash mode, empty field: title, field, disabled Derive & look up, nothing else",
            tree = tree(),
        )
    }

    @Test
    fun invalidInput_matchesSemanticsSnapshot() {
        render(NewCallLookupState.InvalidInput(NewCallInvalidReason.INVALID_IDENTITY_HASH))
        assertTreeHasContent(
            tree(),
            resText(R.string.new_call_invalid_identity_hash),
            PEER_HASH,
        )
        assertTreeLacksContent(
            tree(),
            resText(R.string.new_call_invalid_destination_hash),
            resText(R.string.new_call_search_network),
        )
        assertSnapshot(
            name = "NewCallHashEntryScreen-invalidInput",
            state = "invalid identity hash: the field keeps the typed value and shows the reason as supporting text",
            tree = tree(),
        )
    }

    @Test
    fun resolvedWithAnnounce_matchesSemanticsSnapshot() {
        render(NewCallLookupState.Resolved(TELEPHONY_HASH, ANNOUNCE))
        assertTreeHasContent(
            tree(),
            ANNOUNCE.peerName,
            TELEPHONY_HASH,
            resText(R.string.new_call_announce_found_hint),
            resText(R.string.new_call_start_call),
        )
        assertTreeLacksContent(
            tree(),
            resText(R.string.new_call_announce_not_found),
            resText(R.string.new_call_search_network),
        )
        assertSnapshot(
            name = "NewCallHashEntryScreen-resolvedWithAnnounce",
            state = "lookup found a local announce: peer name, destination hash, details hint, Start call",
            tree = tree(),
        )
    }

    @Test
    fun resolvedWithoutAnnounce_matchesSemanticsSnapshot() {
        render(NewCallLookupState.Resolved(TELEPHONY_HASH, null))
        assertTreeHasContent(
            tree(),
            resText(R.string.new_call_announce_not_found),
            resText(R.string.new_call_search_network_explainer),
            resText(R.string.new_call_search_network),
            TELEPHONY_HASH,
        )
        assertTreeLacksContent(
            tree(),
            resText(R.string.new_call_start_call),
            resText(R.string.new_call_searching_network),
        )
        assertSnapshot(
            name = "NewCallHashEntryScreen-resolvedWithoutAnnounce",
            state = "no local announce: not-found card with the destination hash and an enabled Search Network",
            tree = tree(),
        )
    }

    @Test
    fun networkRequestFailed_matchesSemanticsSnapshot() {
        render(NewCallLookupState.NetworkRequestFailed(TELEPHONY_HASH, TRANSPORT_MESSAGE))
        assertTreeHasContent(
            tree(),
            TRANSPORT_MESSAGE,
            resText(R.string.new_call_search_network),
        )
        assertTreeLacksContent(
            tree(),
            resText(R.string.new_call_searching_network),
            resText(R.string.new_call_start_call),
        )
        assertSnapshot(
            name = "NewCallHashEntryScreen-networkRequestFailed",
            state = "path request failed with a message: the transport text verbatim above a retryable Search Network",
            tree = tree(),
        )
    }

    private fun render(state: NewCallLookupState) {
        lookupState.value = state
        composeRule.setContent {
            MaterialTheme {
                NewCallHashEntryScreen(
                    mode = NewCallInputMode.IDENTITY_HASH,
                    initialHash = if (state is NewCallLookupState.InvalidInput) PEER_HASH else null,
                    onBackClick = { },
                    onViewNodeDetails = { },
                    onStartCall = { },
                    viewModel = viewModel,
                )
            }
        }
    }

    private fun tree(): String = composeRule.onRoot().snapshotTree()

    private fun resText(id: Int): String = ApplicationProvider.getApplicationContext<Application>().getString(id)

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
        val found = forbidden.filter { tree.contains(it) }
        assertTrue(
            "Semantics snapshot carries $found, which this state must not show; the tree was:\n$tree",
            found.isEmpty(),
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
        val recorded = file.readText(Charsets.UTF_8)
        assertTrue(
            "Semantics snapshot '$name' is blank; it characterizes nothing.",
            recorded.isNotBlank(),
        )
        assertEquals(
            "Semantics tree differs from snapshot '$name' " +
                "(re-record with -PrecordTexts if the change is intentional)",
            recorded.trim(),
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
        var dir = File("").absoluteFile
        while (!File(dir, "settings.gradle.kts").exists() && dir.parentFile != null) {
            dir = dir.parentFile
        }
        return File(dir, "app/src/test/resources/semantics/$name.txt")
    }

    private companion object {
        const val PEER_HASH = "a1b2c3d4e5f60718293a4b5c6d7e8f90"
        const val TELEPHONY_HASH = "00aded1f2e3d4c5b6a79887766554433"
        const val TRANSPORT_MESSAGE = "Path request failed: no route to destination"

        val ANNOUNCE =
            Announce(
                destinationHash = TELEPHONY_HASH,
                peerName = "Relay Alpha",
                publicKey = ByteArray(16),
                appData = null,
                hops = 2,
                lastSeenTimestamp = 1_700_000_000_000L,
                nodeType = "node",
                aspect = "lxst.telephony",
            )
    }
}
