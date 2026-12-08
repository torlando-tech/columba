package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import network.columba.app.nomadnet.NomadNetSavedSite
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotTree
import network.columba.app.test.withWindowHeightDp
import network.columba.app.viewmodel.NomadNetNodeSummary
import network.columba.app.viewmodel.NomadNetSitesViewModel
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
 * Layer A for [NomadNetHomeScreen] (`.scratch/ui-extraction-harness/plan-harness.md` §1,
 * issue 090): the merged accessibility tree of the real tab home over a strict-mocked
 * [NomadNetSitesViewModel] (the screen's only seam; `viewModel` is a default
 * `hiltViewModel()` parameter, so the production composable is rendered untouched).
 *
 * Three states, chosen to cover the branches the home is made of:
 *  - empty tab: no last page, no saved pages → the address field with its placeholder and
 *    the empty-saved-sites sentence, and no `Continue` row or row `Menu` action at all;
 *  - Continue plus two saved pages → one row per saved page with `label · path` and its
 *    overflow `Menu`, the section count, and the Continue row named by its hash because
 *    nothing announced a name for that node;
 *  - an announced node → the announce display name plus its node-type badge *replace* the
 *    hash, which is the naming precedence the row exists to implement.
 *
 * Recorded inside `withWindowHeightDp(1600)` per plan §2.1(4): a `LazyColumn` composes only
 * its viewport, so an unwrapped golden would characterize the visible prefix only and report
 * a bogus `rowCount`/`ScrollAxisRange`.
 *
 * Record mode follows the text-goldens convention: run the unit-test task with `-PrecordTexts`
 * to rewrite the files under `app/src/test/resources/semantics/` instead of asserting.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class NomadNetHomeScreenSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun emptyTab_recordsAddressFieldAndEmptySavedList() {
        render(lastPageNodeHash = null, lastPagePath = null, savedSites = emptyList())
        val tree = rootTree()

        assertSnapshot(
            name = "NomadNetHomeScreen-empty",
            state =
                "no last page and no saved sites: 'NomadNet' title, '<hash>:/page/index.mu' " +
                    "placeholder, Go action, 'Saved sites' with the empty sentence, " +
                    "no Continue row, no row menu",
            tree = tree,
        )
        assertTreeHasContent(
            tree,
            "NomadNet",
            "<hash>:/page/index.mu",
            "Go",
            "Saved sites",
            "No saved sites yet",
        )
        assertTreeLacksContent(tree, "Continue", "Menu")
    }

    @Test
    fun continueAndSavedPages_recordOneRowPerPageWithMenuAction() {
        render(
            lastPageNodeHash = NODE_CONTINUE,
            lastPagePath = "/page/forum/index.mu",
            savedSites = listOf(SITE_THREAD, SITE_HOME),
        )
        val tree = rootTree()

        assertSnapshot(
            name = "NomadNetHomeScreen-continueAndSavedSites",
            state =
                "Continue row for the last page (named by its short hash, nothing announced) " +
                    "plus two saved rows with 'label · path' and the overflow Menu action; " +
                    "hash-named rows prove the no-summary fallback",
            tree = tree,
        )
        assertTreeHasContent(
            tree,
            "Continue",
            SHORT_CONTINUE,
            "/page/forum/index.mu",
            "Saved sites",
            SHORT_THREAD,
            "Thread One · /page/forum/thread.mu",
            SHORT_HOME,
            "Home Page · /page/index.mu",
            "Menu",
        )
    }

    @Test
    fun announcedNode_recordsDisplayNameAndNodeTypeBadge() {
        val hubSummary =
            NomadNetNodeSummary(
                displayName = "Nomad Hub",
                nodeType = "Hub",
                iconName = null,
                iconForegroundColor = null,
                iconBackgroundColor = null,
            )
        render(
            lastPageNodeHash = null,
            lastPagePath = null,
            savedSites = listOf(SITE_HUB),
            summaries = mapOf(NODE_HUB to hubSummary),
        )
        val tree = rootTree()

        assertSnapshot(
            name = "NomadNetHomeScreen-namedNodeWithBadge",
            state =
                "one saved page whose node has announced: headline is the announce display name " +
                    "with the node-type badge next to it, the short hash is gone",
            tree = tree,
        )
        assertTreeHasContent(tree, "Nomad Hub", "Hub", "Lab Index · /page/index.mu", "Menu")
        assertTreeLacksContent(tree, SHORT_HUB, "Continue")
    }

    private fun render(
        lastPageNodeHash: String?,
        lastPagePath: String?,
        savedSites: List<NomadNetSavedSite>,
        summaries: Map<String, NomadNetNodeSummary?> = emptyMap(),
    ) {
        val viewModel = mockk<NomadNetSitesViewModel>()
        every { viewModel.savedSites } returns MutableStateFlow(savedSites)
        every { viewModel.nodeSummary(any()) } answers { flowOf(summaries[firstArg()]) }
        composeRule.setContent {
            MaterialTheme {
                withWindowHeightDp(GOLDEN_WINDOW_HEIGHT_DP) {
                    NomadNetHomeScreen(
                        lastPageNodeHash = lastPageNodeHash,
                        lastPagePath = lastPagePath,
                        onOpenPage = { _, _, _ -> },
                        onContinuePage = { _, _ -> },
                        onOpenConversation = {},
                        viewModel = viewModel,
                    )
                }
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
        /** Tall enough that the `LazyColumn` composes every row of these fixtures. */
        const val GOLDEN_WINDOW_HEIGHT_DP = 1600

        const val NODE_CONTINUE = "a1b2c3d4e5f60718293a4b5c6d7e8f90"
        const val NODE_THREAD = "0fedcab9876543210fedcab987654321"
        const val NODE_HOME = "9e8d7c6b5a4938271605f4e3d2c1b0af"
        const val NODE_HUB = "5142f3e4d5c6b7a8091a2b3c4d5e6f70"

        /** `NodeRow`'s fallback headline: first 8 characters of the hash. */
        const val SHORT_CONTINUE = "a1b2c3d4"
        const val SHORT_THREAD = "0fedcab9"
        const val SHORT_HOME = "9e8d7c6b"
        const val SHORT_HUB = "5142f3e4"

        val SITE_THREAD =
            NomadNetSavedSite(
                nodeHash = NODE_THREAD,
                persistPath = "/page/forum/thread.mu",
                label = "Thread One",
                savedAt = 1_700_000_000_000,
            )
        val SITE_HOME =
            NomadNetSavedSite(
                nodeHash = NODE_HOME,
                persistPath = "/page/index.mu",
                label = "Home Page",
                savedAt = 1_700_000_001_000,
                requestData = "{\"q\":\"columba\"}",
            )
        val SITE_HUB =
            NomadNetSavedSite(
                nodeHash = NODE_HUB,
                persistPath = "/page/index.mu",
                label = "Lab Index",
                savedAt = 1_700_000_002_000,
            )
    }
}
