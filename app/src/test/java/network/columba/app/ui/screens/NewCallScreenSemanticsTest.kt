package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.R
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotTree
import network.columba.app.viewmodel.NewCallInputMode
import network.columba.app.viewmodel.NewCallPickerViewModel
import network.columba.app.viewmodel.NewCallRecentDestination
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Layer A for [NewCallScreen] (`.scratch/ui-extraction-harness/plan-harness.md` §1,
 * issue 088): the merged accessibility tree of the real screen over a ViewModel seam
 * pinned to the two states the picker has — no recent destinations (the
 * `recentDestinations.isNotEmpty()` guard hides the whole section) and a list of two
 * chips, one with a fused announce profile icon triple and one without it, so both
 * branches of [network.columba.app.ui.components.ProfileIcon] inside a chip are
 * characterized.
 *
 * The recents are handed to the screen as [NewCallRecentDestination] values directly;
 * `hash` is never rendered (it only seeds the identicon fallback), so nothing in the
 * tree depends on which hash a fixture chose.
 *
 * Record mode follows the text-goldens convention: run the unit-test task with
 * `-PrecordTexts` to rewrite the files under `app/src/test/resources/semantics/`
 * instead of asserting against them.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class NewCallScreenSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun noRecentDestinations_matchesSemanticsSnapshot() {
        render(emptyList())
        val tree = rootTree()
        assertSnapshot(
            name = "NewCallScreen-emptyRecents",
            state =
                "recentDestinations empty: title 'New call', back action, no 'Recent' " +
                    "header and no chips, then the two mode buttons",
            tree = tree,
        )
        assertTreeHasContent(
            tree,
            resText(R.string.new_call_title),
            resText(R.string.back),
            resText(R.string.new_call_find_by_identity_hash),
            resText(R.string.new_call_find_by_lxst_destination_hash),
        )
        assertTreeLacksContent(tree, resText(R.string.new_call_recent))
    }

    @Test
    fun recentDestinations_matchesSemanticsSnapshot() {
        render(
            listOf(
                recentWithIcon,
                recentWithoutIcon,
            ),
        )
        val tree = rootTree()
        assertSnapshot(
            name = "NewCallScreen-twoRecents",
            state =
                "two recent destinations: one with the announce icon triple (MDI " +
                    "'account', white on blue) rendering a 'Profile icon' node, one " +
                    "without it falling back to an identicon; both chips sit between " +
                    "the 'Recent' header and the two mode buttons",
            tree = tree,
        )
        assertTreeHasContent(
            tree,
            resText(R.string.new_call_recent),
            recentWithIcon.label,
            recentWithoutIcon.label,
            PROFILE_ICON_DESCRIPTION,
            resText(R.string.new_call_find_by_identity_hash),
            resText(R.string.new_call_find_by_lxst_destination_hash),
        )
        // The scroll container publishes its rows in ViewModel order: the "Recent" header,
        // one chip per destination, then the two mode buttons. The pinned top bar prints after
        // the body in the merged tree, so it is excluded from this ordering.
        val scrollContainerOrder =
            listOf(
                resText(R.string.new_call_recent),
                recentWithIcon.label,
                recentWithoutIcon.label,
                resText(R.string.new_call_find_by_identity_hash),
                resText(R.string.new_call_find_by_lxst_destination_hash),
            )
        val positions = scrollContainerOrder.map { label -> label to tree.indexOf(label) }
        val outOfOrder = positions.windowed(2).filter { (earlier, later) -> earlier.second < 0 || earlier.second > later.second }
        assertTrue(
            "Semantics tree must present the scrolling column rows as $positions; it was:\n$tree",
            outOfOrder.isEmpty(),
        )
    }

    private fun render(recents: List<NewCallRecentDestination>) {
        val viewModel =
            mockk<NewCallPickerViewModel>().apply {
                every { this@apply.recentDestinations } returns MutableStateFlow(recents)
            }
        composeRule.setContent {
            NewCallScreen(
                onBackClick = {},
                onModeSelected = {},
                onRecentSelected = {},
                viewModel = viewModel,
            )
        }
        composeRule.waitForIdle()
    }

    /** The merged tree of the single rendered composition root. */
    private fun rootTree(): String = composeRule.onAllNodes(isRoot())[0].snapshotTree()

    private fun resText(id: Int): String = ApplicationProvider.getApplicationContext<Application>().getString(id)

    private val recentWithIcon =
        NewCallRecentDestination(
            hash = GOLDEN_HASH_WITH_ICON,
            mode = NewCallInputMode.IDENTITY_HASH,
            label = "RNS-GoldenRepeater",
            iconName = "account",
            iconForegroundColor = "FFFFFF",
            iconBackgroundColor = "1E88E5",
        )

    private val recentWithoutIcon =
        NewCallRecentDestination(
            hash = GOLDEN_HASH_WITHOUT_ICON,
            mode = NewCallInputMode.LXST_DESTINATION_HASH,
            label = "GoldenBbsNode",
        )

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
        val recorded = file.readText(Charsets.UTF_8)
        assertTrue(
            "Semantics tree differs from snapshot '$name' " +
                "(re-record with -PrecordTexts if the change is intentional):\n" +
                differenceReport(recorded, contents),
            recorded.trim() == contents.trim(),
        )
    }

    /** Same record switch as the text goldens: `-PrecordTexts` reaches the test JVM as `-DrecordTexts=true`. */
    private fun recordRequested(): Boolean {
        val value = System.getProperty("recordTexts").orEmpty()
        return value.isNotEmpty() && !value.equals("false", ignoreCase = true)
    }

    /** First differing line pair, so a drift failure points at the node that moved. */
    private fun differenceReport(
        recorded: String,
        actual: String,
    ): String {
        val recordedLines = recorded.trim().lines()
        val actualLines = actual.trim().lines()
        val index =
            (0 until maxOf(recordedLines.size, actualLines.size))
                .firstOrNull { i -> recordedLines.getOrNull(i) != actualLines.getOrNull(i) }
                ?: return "<files equal after trim>"
        return "first difference at line ${index + 1}:\n" +
            "  recorded: ${recordedLines.getOrNull(index) ?: "<eof>"}\n" +
            "  actual:   ${actualLines.getOrNull(index) ?: "<eof>"}"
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
        const val PROFILE_ICON_DESCRIPTION = "Profile icon"

        /** Two 32-hex-char identity hashes: `callHistoryIdenticonBytes` decodes these to raw bytes. */
        const val GOLDEN_HASH_WITH_ICON = "a1b2c3d4e5f60718293a4b5c6d7e8f90"

        const val GOLDEN_HASH_WITHOUT_ICON = "0f1e2d3c4b5a69788796a5b4c3d2e1f0"
    }
}
