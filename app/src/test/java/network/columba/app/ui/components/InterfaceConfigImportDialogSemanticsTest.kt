package network.columba.app.ui.components

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import network.columba.app.data.config.InterfaceConfigCodec
import network.columba.app.rns.api.model.InterfaceConfig
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotTree
import network.columba.app.viewmodel.InterfaceImportViewModel
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Layer A (semantics snapshot) for [InterfaceConfigImportDialog] and
 * [InterfaceConfigSuggestionCard].
 *
 * The dialog is stateless: every branch of its preview - clipboard affordance, "checking"
 * row, parse errors and warnings, the found / none-found split, per-item duplicate,
 * renamed and warning lines, and the singular/plural confirm label driven by
 * `selectedCount` - is a function of [InterfaceImportViewModel.State]. That makes it a
 * good characterization target: the snapshot records the branch that rendered, not just
 * the strings the existing `InterfaceConfigImportDialogTest` asserts on.
 *
 * The clipboard is empty under Robolectric, so `canPaste` is false and the
 * "Paste from clipboard" affordance is absent in every snapshot here; that is the
 * deterministic state, and the golden pins it so a change in that behaviour is visible.
 *
 * Re-record with `-PrecordTexts` (see `.scratch/ui-extraction-harness/plan-harness.md`
 * §2.3), review the diff, then re-run without the flag.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class InterfaceConfigImportDialogSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private val tcp =
        InterfaceConfig.TCPClient(
            name = "Central Oklahoma Reticulum Hub",
            enabled = true,
            targetHost = "reticulum.mcswain.dev",
            targetPort = 4242,
        )

    private val server =
        InterfaceConfig.TCPServer(
            name = "Home Listener",
            enabled = true,
            listenIp = "0.0.0.0",
            listenPort = 4242,
        )

    private fun item(
        config: InterfaceConfig,
        originalName: String = config.name,
        duplicate: Boolean = false,
        selected: Boolean = true,
        warnings: List<String> = emptyList(),
    ) = InterfaceImportViewModel.ImportItem(
        config = config,
        originalName = originalName,
        duplicate = duplicate,
        warnings = warnings,
        selected = selected,
    )

    @Test
    fun snapshot_emptyState() {
        showState(InterfaceImportViewModel.State(isOpen = true))

        val tree = dialogTree()
        expects(tree, "Paste interface config", "Interface config", "Add interface")
        assertGolden("InterfaceConfigImportDialog-empty", tree)
    }

    @Test
    fun snapshot_singleSelectedItem() {
        showState(
            InterfaceImportViewModel.State(
                isOpen = true,
                text = "[[x]]",
                items = listOf(item(tcp)),
            ),
        )

        val tree = dialogTree()
        expects(
            tree,
            "1 interface found",
            "Central Oklahoma Reticulum Hub",
            "TCP client · reticulum.mcswain.dev:4242",
            "Add interface",
        )
        assertGolden("InterfaceConfigImportDialog-singleSelectedItem", tree)
    }

    @Test
    fun snapshot_selectedRenamedAndDuplicate() {
        showState(
            InterfaceImportViewModel.State(
                isOpen = true,
                text = "[[x]]",
                items =
                    listOf(
                        item(
                            config = server,
                            originalName = "Home Listener (imported)",
                            warnings = listOf("Ignored unknown key 'flavours'"),
                        ),
                        item(config = tcp, duplicate = true),
                    ),
            ),
        )

        val tree = dialogTree()
        expects(
            tree,
            "2 interfaces found",
            "Add 2 interfaces",
            "Renamed from “Home Listener (imported)” to avoid a duplicate name",
            "Already configured",
            "Ignored unknown key 'flavours'",
            "TCP server · listen 0.0.0.0:4242",
        )
        assertGolden("InterfaceConfigImportDialog-renamedDuplicateAndWarning", tree)
    }

    @Test
    fun snapshot_loadingExisting() {
        showState(
            InterfaceImportViewModel.State(
                isOpen = true,
                text = "[[x]]",
                items = listOf(item(tcp)),
                isLoadingExisting = true,
            ),
        )

        val tree = dialogTree()
        expects(tree, "Checking existing interfaces…")
        assertGolden("InterfaceConfigImportDialog-loadingExisting", tree)
    }

    @Test
    fun snapshot_importing() {
        showState(
            InterfaceImportViewModel.State(
                isOpen = true,
                text = "[[x]]",
                items = listOf(item(tcp)),
                isImporting = true,
            ),
        )

        val tree = dialogTree()
        // While importing the button keeps its plural/singular label but swaps the add
        // icon for a spinner, so the confirm action stays identifiable mid-import.
        expects(tree, "Add interface", "Central Oklahoma Reticulum Hub")
        assertGolden("InterfaceConfigImportDialog-importing", tree)
    }

    @Test
    fun snapshot_noneFound() {
        showState(
            InterfaceImportViewModel.State(
                isOpen = true,
                text = "[[Nothing usable]]",
                errors = listOf("Broken: Unsupported interface type 'ModemInterface'"),
                warnings = listOf("Section 'Notes' ignored: no [[name]] header"),
            ),
        )

        val tree = dialogTree()
        expects(
            tree,
            "No importable interfaces found in this text.",
            "Broken: Unsupported interface type 'ModemInterface'",
            "Section 'Notes' ignored: no [[name]] header",
        )
        assertGolden("InterfaceConfigImportDialog-noneFoundWithErrors", tree)
    }

    @Test
    fun snapshot_suggestionCardSingle() {
        showCard(parsed = parse(1))

        val tree = composeRule.onAllNodes(isRoot())[0].snapshotTree()
        expects(tree, "Reticulum interface", "Interface Node 0", "Add to interfaces")
        assertTrue(
            "a single-interface card must not advertise more: $tree",
            !tree.contains(" · +"),
        )
        assertGolden("InterfaceConfigSuggestionCard-single", tree)
    }

    @Test
    fun snapshot_suggestionCardMultiple() {
        showCard(parsed = parse(3))

        val tree = composeRule.onAllNodes(isRoot())[0].snapshotTree()
        expects(tree, "Reticulum interface", "Interface Node 0", "· +2")
        assertGolden("InterfaceConfigSuggestionCard-three", tree)
    }

    @Test
    fun suggestionCard_rendersNothingWithoutAParsedInterface() {
        showCard(parsed = emptyList())

        composeRule.onNodeWithText("Reticulum interface").assertDoesNotExist()
        assertTrue(
            "the empty card must render no affordance at all",
            composeRule.onAllNodesWithText("Add to interfaces").fetchSemanticsNodes().isEmpty(),
        )
    }

    private fun showState(state: InterfaceImportViewModel.State) {
        composeRule.setContent {
            MaterialTheme {
                InterfaceConfigImportDialog(
                    state = state,
                    onDismiss = {},
                    onTextChange = {},
                    onToggle = {},
                    onImport = {},
                )
            }
        }
        composeRule.waitForIdle()
    }

    private fun showCard(parsed: List<InterfaceConfigCodec.ParsedInterface>) {
        composeRule.setContent {
            MaterialTheme { InterfaceConfigSuggestionCard(parsed = parsed, onAdd = {}) }
        }
        composeRule.waitForIdle()
    }

    /** @param count how many `[[Interface Node n]]` TCP client sections to parse. */
    private fun parse(count: Int): List<InterfaceConfigCodec.ParsedInterface> {
        val snippet =
            (0 until count).joinToString("\n") { index ->
                """
                [[Interface Node $index]]
                  type = TCPClientInterface
                  enabled = yes
                  target_host = node$index.example
                  target_port = 424$index
                """.trimIndent()
            }
        val result = InterfaceConfigCodec.parseSnippet(snippet)
        assertTrue(
            "fixture parse failed: issues=${result.issues}",
            result.interfaces.size == count,
        )
        return result.interfaces
    }

    /**
     * `AlertDialog` content lives in its own window, so the compose test root may be a
     * separate, empty tree. Pick the root that actually hosts the dialog.
     */
    private fun dialogTree(): String {
        val roots = composeRule.onAllNodes(isRoot())
        val trees = roots.fetchSemanticsNodes().indices.map { roots[it].snapshotTree() }
        return checkNotNull(trees.firstOrNull { it.contains("Paste interface config") }) {
            "AlertDialog content never reached the semantics tree (root sizes: " +
                "${trees.map { it.lines().size }})"
        }
    }

    private fun expects(
        tree: String,
        vararg texts: String,
    ) {
        texts.forEach { assertTrue("snapshot lost '$it'", tree.contains(it)) }
    }

    private fun assertGolden(
        name: String,
        tree: String,
    ) {
        val file = goldenFile(name)
        val normalized = tree.normalized()
        if (recording) {
            file.parentFile?.mkdirs()
            file.writeText(normalized)
            return
        }
        assertTrue(
            "Semantics snapshot '$name' is missing - record it with " +
                "./gradlew :app:testNoSentryKotlinBackendDebugUnitTest --tests " +
                "'${javaClass.name}' -PrecordTexts, review the recorded tree, and re-run.",
            file.exists(),
        )
        val expected = file.readText().normalized()
        assertTrue(
            "Semantics tree differs from snapshot '$name'\n" +
                "--- expected (${file.path}) ---\n$expected\n--- actual ---\n$normalized",
            normalized == expected,
        )
    }

    // printToString() renders some property values with Object.toString(), which carries a
    // per-JVM identity hash; fold it so a golden recorded in one test JVM does not drift in
    // the next. Local copy until the central fix lands in ComposeUiHarness
    // (`.scratch/ui-extraction-harness/findings/harness-wave1-006-007-013.md` 1).
    private fun String.normalized(): String = replace(identityHash) { "${it.groupValues[1]}@<id>" }

    private fun goldenFile(name: String): File {
        val workingDir = File(System.getProperty("user.dir"))
        val candidates =
            listOf(
                File(workingDir, "src/test/resources/semantics/$name.txt"),
                File(workingDir, "app/src/test/resources/semantics/$name.txt"),
            )
        return candidates.firstOrNull { it.exists() } ?: candidates.first()
    }

    companion object {
        private val recording: Boolean
            get() =
                System.getProperty("recordTexts")?.toBooleanStrictOrNull()
                    ?: System.getenv("RECORD_TEXTS")?.toBooleanStrictOrNull()
                    ?: false

        private val identityHash = Regex("""([A-Z][A-Za-z0-9_$.]*)@([0-9a-fA-F]{1,8})(?=')""")
    }
}
