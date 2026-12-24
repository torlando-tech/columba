package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.core.app.ApplicationProvider
import network.columba.app.data.repository.Announce
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotTree
import network.columba.app.ui.R
import network.columba.app.viewmodel.NewMessageConnectedInterface
import network.columba.app.viewmodel.NewMessageHashKind
import network.columba.app.viewmodel.NewMessageQueryState
import network.columba.app.viewmodel.NewMessageUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class NewMessageScreenSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun idle_matchesSemanticsSnapshot() {
        render(NewMessageUiState())
        val tree = tree()
        assertTreeHasContent(
            tree,
            resText(R.string.new_message_title),
            resText(R.string.new_message_field_placeholder),
            resText(R.string.new_message_field_hint),
        )
        assertTreeLacksContent(
            tree,
            resText(R.string.new_message_start_conversation),
            resText(R.string.new_message_not_found),
            resText(R.string.new_message_no_announces),
            resText(R.string.new_message_reachability_help),
            resText(R.string.new_message_connected_interfaces_unavailable),
        )
        assertSnapshot(
            name = "NewMessageScreen-idle",
            state = "empty field: title, placeholder, hint, QR and back actions",
            tree = tree,
        )
    }

    @Test
    fun nameMatches_matchesSemanticsSnapshot() {
        render(
            NewMessageUiState(
                query = "peer",
                queryState = NewMessageQueryState.NameMatches(listOf(ANNOUNCE, SECOND_ANNOUNCE)),
                connectedInterfaces = CONNECTED_INTERFACES,
            ),
        )
        val tree = tree()
        assertTreeHasContent(
            tree,
            resText(R.string.new_message_announces_matches, 2),
            ANNOUNCE.peerName,
            SECOND_ANNOUNCE.peerName,
            ANNOUNCE.destinationHash.take(8),
        )
        assertTreeLacksContent(
            tree,
            resText(R.string.new_message_field_hint),
            resText(R.string.new_message_start_conversation),
            resText(R.string.new_message_no_announces),
            resText(R.string.new_message_reachability_help),
            resText(R.string.new_message_connected_interfaces, CONNECTED_LABEL),
        )
        assertSnapshot(
            name = "NewMessageScreen-nameMatches",
            state = "name query \"peer\": live preview header and two rows",
            tree = tree,
        )
    }

    @Test
    fun noMatches_matchesSemanticsSnapshot() {
        render(
            NewMessageUiState(
                query = "golden",
                queryState = NewMessageQueryState.NameMatches(emptyList()),
                connectedInterfaces = CONNECTED_INTERFACES,
            ),
        )
        val tree = tree()
        assertTreeHasContent(
            tree,
            resText(R.string.new_message_no_announces),
            resText(R.string.search_no_results_clear),
            "golden",
            resText(R.string.new_message_reachability_help),
            resText(R.string.new_message_connected_interfaces, CONNECTED_LABEL),
        )
        assertTreeLacksContent(
            tree,
            ANNOUNCE.peerName,
            resText(R.string.new_message_field_hint),
            resText(R.string.new_message_start_conversation),
            resText(R.string.new_message_connected_interfaces_unavailable),
            resText(R.string.new_message_no_connected_interfaces),
        )
        assertSnapshot(
            name = "NewMessageScreen-noMatches",
            state = "name query \"golden\" with no matches: no-results state with clear action and reachability helper",
            tree = tree,
        )
    }

    @Test
    fun resolvedIdentity_matchesSemanticsSnapshot() {
        render(
            NewMessageUiState(
                query = IDENTITY_HASH,
                queryState = NewMessageQueryState.HashResolved(NewMessageHashKind.IDENTITY_HASH, ANNOUNCE),
            ),
        )
        val tree = tree()
        assertTreeHasContent(
            tree,
            resText(R.string.new_message_badge_identity),
            ANNOUNCE.peerName,
            ANNOUNCE.destinationHash.take(8),
            resText(R.string.new_message_start_conversation),
        )
        assertTreeLacksContent(
            tree,
            resText(R.string.new_message_badge_destination),
            resText(R.string.new_message_not_found),
            resText(R.string.new_message_reachability_help),
        )
        assertSnapshot(
            name = "NewMessageScreen-resolvedIdentity",
            state = "identity hash resolved to LXMF announce: Identity hash badge, peer row, Start conversation",
            tree = tree,
        )
    }

    @Test
    fun resolvedDestination_matchesSemanticsSnapshot() {
        render(
            NewMessageUiState(
                query = ANNOUNCE.destinationHash,
                queryState = NewMessageQueryState.HashResolved(NewMessageHashKind.DESTINATION_HASH, ANNOUNCE),
            ),
        )
        val tree = tree()
        assertTreeHasContent(
            tree,
            resText(R.string.new_message_badge_destination),
            ANNOUNCE.peerName,
            resText(R.string.new_message_start_conversation),
        )
        assertTreeLacksContent(
            tree,
            resText(R.string.new_message_badge_identity),
            resText(R.string.new_message_not_found),
            resText(R.string.new_message_reachability_help),
        )
        assertSnapshot(
            name = "NewMessageScreen-resolvedDestination",
            state = "destination hash resolved: LXMF destination badge, peer row, Start conversation",
            tree = tree,
        )
    }

    @Test
    fun zeroTimestamp_omitsRelativeAge() {
        val zeroTimestampAnnounce = ANNOUNCE.copy(lastSeenTimestamp = 0L)
        render(
            NewMessageUiState(
                query = IDENTITY_HASH,
                queryState = NewMessageQueryState.HashResolved(NewMessageHashKind.IDENTITY_HASH, zeroTimestampAnnounce),
            ),
        )
        val tree = tree()
        assertTreeHasContent(
            tree,
            zeroTimestampAnnounce.peerName,
            zeroTimestampAnnounce.destinationHash.take(8),
        )
        assertTreeLacksContent(
            tree,
            "just now",
            "ago",
        )
    }

    @Test
    fun notFound_matchesSemanticsSnapshot() {
        render(
            NewMessageUiState(
                query = UNKNOWN_HASH,
                queryState = NewMessageQueryState.HashNotFound(UNKNOWN_HASH, networkSearched = false),
                connectedInterfaces = CONNECTED_INTERFACES,
            ),
        )
        val tree = tree()
        assertTreeHasContent(
            tree,
            resText(R.string.new_message_not_found),
            resText(R.string.new_message_search_network),
            UNKNOWN_HASH,
            resText(R.string.new_message_reachability_help),
            resText(R.string.new_message_connected_interfaces, CONNECTED_LABEL),
        )
        assertTreeLacksContent(
            tree,
            resText(R.string.new_message_not_found_network),
            resText(R.string.new_message_searching_network),
            resText(R.string.new_message_start_conversation),
            resText(R.string.new_message_connected_interfaces_unavailable),
            resText(R.string.new_message_no_connected_interfaces),
        )
        assertSnapshot(
            name = "NewMessageScreen-notFound",
            state = "unknown hash, local lookup missed: not-found card with Search Network and reachability helper",
            tree = tree,
        )
    }

    @Test
    fun notFoundAfterNetwork_matchesSemanticsSnapshot() {
        render(
            NewMessageUiState(
                query = UNKNOWN_HASH,
                queryState = NewMessageQueryState.HashNotFound(UNKNOWN_HASH, networkSearched = true),
                connectedInterfaces = CONNECTED_INTERFACES,
            ),
        )
        val tree = tree()
        assertTreeHasContent(
            tree,
            resText(R.string.new_message_not_found),
            resText(R.string.new_message_not_found_network),
            resText(R.string.new_message_search_network),
            resText(R.string.new_message_reachability_help),
            resText(R.string.new_message_connected_interfaces, CONNECTED_LABEL),
        )
        assertTreeLacksContent(
            tree,
            resText(R.string.new_message_searching_network),
            resText(R.string.new_message_try_again),
            resText(R.string.new_message_start_conversation),
            resText(R.string.new_message_connected_interfaces_unavailable),
            resText(R.string.new_message_no_connected_interfaces),
        )
        assertSnapshot(
            name = "NewMessageScreen-notFoundAfterNetwork",
            state = "unknown hash, network search also missed: not-found card with network note, Search Network and reachability helper",
            tree = tree,
        )
    }

    @Test
    fun networkRequesting_matchesSemanticsSnapshot() {
        render(
            NewMessageUiState(
                query = UNKNOWN_HASH,
                queryState = NewMessageQueryState.NetworkRequesting,
                connectedInterfaces = CONNECTED_INTERFACES,
            ),
        )
        val tree = tree()
        assertTreeHasContent(
            tree,
            resText(R.string.new_message_searching_network),
            "ProgressBarRangeInfo",
        )
        assertTreeLacksContent(
            tree,
            resText(R.string.new_message_not_found),
            resText(R.string.new_message_search_network),
            resText(R.string.new_message_try_again),
            resText(R.string.new_message_reachability_help),
            resText(R.string.new_message_connected_interfaces, CONNECTED_LABEL),
        )
        assertSnapshot(
            name = "NewMessageScreen-networkRequesting",
            state = "bounded path request in flight: progress row and Searching network…",
            tree = tree,
        )
    }

    @Test
    fun networkFailed_matchesSemanticsSnapshot() {
        render(
            NewMessageUiState(
                query = UNKNOWN_HASH,
                queryState = NewMessageQueryState.NetworkRequestFailed(UNKNOWN_HASH, TRANSPORT_MESSAGE),
                connectedInterfaces = CONNECTED_INTERFACES,
            ),
        )
        val tree = tree()
        assertTreeHasContent(
            tree,
            resText(R.string.new_message_network_failed),
            TRANSPORT_MESSAGE,
            resText(R.string.new_message_try_again),
            resText(R.string.new_message_reachability_help),
            resText(R.string.new_message_connected_interfaces, CONNECTED_LABEL),
        )
        assertTreeLacksContent(
            tree,
            resText(R.string.new_message_not_found),
            resText(R.string.new_message_searching_network),
            resText(R.string.new_message_start_conversation),
            resText(R.string.new_message_connected_interfaces_unavailable),
            resText(R.string.new_message_no_connected_interfaces),
        )
        assertSnapshot(
            name = "NewMessageScreen-networkFailed",
            state = "path request failed with transport message: error card, Try Again and reachability helper",
            tree = tree,
        )
    }

    private fun render(uiState: NewMessageUiState) {
        composeRule.setContent {
            MaterialTheme {
                NewMessageScreen(
                    uiState = uiState,
                    onBackClick = { },
                    onQueryChange = { },
                    onPeerSelected = { },
                    onSearchNetwork = { },
                    onScanQrClick = { },
                )
            }
        }
    }

    private fun tree(): String = composeRule.onRoot().snapshotTree()

    private fun resText(
        id: Int,
        vararg args: Any,
    ): String = ApplicationProvider.getApplicationContext<Application>().getString(id, *args)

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

    private fun recordRequested(): Boolean {
        val value = System.getProperty("recordTexts").orEmpty()
        return value.isNotEmpty() && !value.equals("false", ignoreCase = true)
    }

    private fun snapshotFile(name: String): File {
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
        const val UNKNOWN_HASH = "ffffffffffffffffffffffffffffffff"
        const val IDENTITY_HASH = "abababababababababababababababab"
        const val TRANSPORT_MESSAGE = "Path request failed: no route to destination"
        const val CONNECTED_LABEL = "Local (AutoInterface), Pixel (AndroidBLEInterface)"

        val CONNECTED_INTERFACES =
            listOf(
                NewMessageConnectedInterface("Local", "AutoInterface"),
                NewMessageConnectedInterface("Pixel", "AndroidBLEInterface"),
            )

        val ANNOUNCE =
            Announce(
                destinationHash = "00aded1f2e3d4c5b6a79887766554433",
                peerName = "Relay Alpha",
                publicKey = ByteArray(16),
                appData = null,
                hops = 2,
                lastSeenTimestamp = System.currentTimeMillis(),
                nodeType = "node",
                aspect = "lxmf.delivery",
            )

        val SECOND_ANNOUNCE =
            Announce(
                destinationHash = "0f1e2d3c4b5a69788796a5b4c3d2e1f0",
                peerName = "GoldenBbsNode",
                publicKey = ByteArray(16),
                appData = null,
                hops = 3,
                lastSeenTimestamp = System.currentTimeMillis(),
                nodeType = "node",
                aspect = "lxmf.delivery",
            )
    }
}
