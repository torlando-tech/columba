package network.columba.app.ui.components

import android.app.Application
import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.test.core.app.ApplicationProvider
import network.columba.app.R
import network.columba.app.micron.MicronDocument
import network.columba.app.micron.MicronElement
import network.columba.app.micron.MicronLine
import network.columba.app.micron.MicronStyle
import network.columba.app.nomadnet.PartialManager
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotTree
import network.columba.app.viewmodel.NomadNetBrowserViewModel.RenderingMode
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
 * Layer A (semantics snapshot) for [MicronPageContent].
 *
 * `MicronTextGoldenTest` already dumps the visible strings of a fixed markup document in
 * all three rendering modes, so this file does not re-prove the text. What it pins is the
 * node shape behind that text, which a text dump cannot express: the state values of the
 * form controls (which checkbox is on, which radio is selected, what the fields show),
 * the fact that a "Send" link inside a form line becomes its own clickable node while a
 * link on a plain text line does not, and which of the three partial branches rendered
 * (spinner, error label, or the nested document).
 *
 * Snapshots are captured with the default light `MaterialTheme`,
 * `renderingMode = PROPORTIONAL_WRAP` (the mode a phone uses for the wrap-on-screen path)
 * on the pinned Robolectric device; `minLineWidth` and `lineIndexOffset` stay at their
 * defaults, which is what every caller outside the MONOSPACE_SCROLL browser passes.
 *
 * Re-record with `-PrecordTexts` (see `.scratch/ui-extraction-harness/plan-harness.md` §7
 * and `findings/harness-wave1-snapshot-recipe.md`), review the diff, then re-run without
 * the flag.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class MicronComposablesSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun snapshot_headingAndTextLines() {
        show(
            MicronDocument(
                lines =
                    listOf(
                        heading("Nightly Digest", 1),
                        textLine("Digest of the last 24 hours of the mesh."),
                    ),
            ),
        )

        val tree = contentTree()
        expects(tree, "Nightly Digest", "Digest of the last 24 hours of the mesh.")
        assertGolden("MicronPageContent-headingAndTextLines", tree)
    }

    @Test
    fun snapshot_formLineWithSubmitLink() {
        show(submitLinkDocument(), formFields = mapOf("color" to "green"))

        val tree = contentTree()
        expects(
            tree,
            "username",
            "alice",
            "Subscribe to digest",
            "Also by SMS",
            "Blue",
            "Green",
            "Send",
        )
        // A link that shares a line with form fields is rendered by its own branch as a
        // clickable Text; when that branch was missing, real pages lost their "Send
        // Message" affordance silently. Per-control checked/selected state is asserted in
        // MicronComposablesTest, where it can be read off the control rather than a tree.
        assertEquals(
            "the submit affordance must be a clickable node",
            1,
            composeRule.onAllNodes(hasText("Send") and hasClickAction()).fetchSemanticsNodes().size,
        )
        assertGolden("MicronPageContent-formLineWithSubmitLink", tree)
    }

    @Test
    fun snapshot_partialLoading() {
        show(documentWithPartial(partialId = "promo"), settleToIdle = false)

        val tree = contentTree()
        assertTrue(
            "a partial with no state must not claim the load failed: $tree",
            !tree.contains(partialLoadFailed()),
        )
        assertGolden("MicronPageContent-partialLoading", tree)
    }

    @Test
    fun snapshot_partialLoadedRendersNestedDocument() {
        show(
            documentWithPartial(partialId = "promo"),
            partialStates = mapOf("pid:promo" to partialState(PartialManager.PartialState.Status.LOADED)),
        )

        val tree = contentTree()
        expects(tree, NESTED_MARKER)
        assertTrue("a loaded partial must not show the failure label: $tree", !tree.contains(partialLoadFailed()))
        assertGolden("MicronPageContent-partialLoaded", tree)
    }

    @Test
    fun snapshot_partialError() {
        show(
            documentWithPartial(partialId = "promo"),
            partialStates = mapOf("pid:promo" to partialState(PartialManager.PartialState.Status.ERROR)),
        )

        val tree = contentTree()
        expects(tree, partialLoadFailed())
        assertTrue("a failed partial must not render nested content: $tree", !tree.contains(NESTED_MARKER))
        assertGolden("MicronPageContent-partialError", tree)
    }

    private fun show(
        document: MicronDocument,
        formFields: Map<String, String> = emptyMap(),
        partialStates: Map<String, PartialManager.PartialState> = emptyMap(),
        settleToIdle: Boolean = true,
    ) {
        if (!settleToIdle) {
            // A partial with no state renders an indeterminate progress bar, whose
            // infinite animation means the idle wait used by the other snapshots would
            // never settle; drive exactly one frame and record that instead.
            composeRule.mainClock.autoAdvance = false
        }
        composeRule.setContent {
            MaterialTheme {
                MicronPageContent(
                    document = document,
                    formFields = formFields,
                    renderingMode = RenderingMode.PROPORTIONAL_WRAP,
                    onLinkClick = { _, _ -> },
                    onFieldUpdate = { _, _ -> },
                    partialStates = partialStates,
                )
            }
        }
        if (settleToIdle) composeRule.waitForIdle() else composeRule.mainClock.advanceTimeByFrame()
    }

    private fun heading(
        content: String,
        level: Int,
    ) = MicronLine(
        elements = listOf(MicronElement.Text(content, MicronStyle())),
        isHeading = true,
        headingLevel = level,
    )

    private fun textLine(content: String) = MicronLine(elements = listOf(MicronElement.Text(content, MicronStyle())))

    private fun documentWithPartial(partialId: String?) =
        MicronDocument(
            lines =
                listOf(
                    textLine("Page above the partial"),
                    MicronLine(
                        elements =
                            listOf(
                                MicronElement.Partial(
                                    url = ":/page/promo.mu",
                                    refreshInterval = null,
                                    fieldNames = emptyList(),
                                    partialId = partialId,
                                ),
                            ),
                    ),
                ),
        )

    private fun partialState(status: PartialManager.PartialState.Status) =
        PartialManager.PartialState(
            url = ":/page/promo.mu",
            partialId = "promo",
            status = status,
            document =
                MicronDocument(
                    lines = listOf(textLine(NESTED_MARKER)),
                ),
            refreshInterval = null,
        )

    /**
     * The subtree the component itself owns: `MicronPageContent` tags its
     * `SelectionContainer`, so the golden characterizes this component and not the test
     * host window. A loaded partial renders a nested page with a container of its own, so
     * the outermost one (index 0) is what gets snapshotted, nested body included.
     */
    private fun contentTree(): String = composeRule.onAllNodesWithTag(SELECTION_TAG)[0].snapshotTree()

    private fun partialLoadFailed(): String = appString(R.string.micron_partial_load_failed)

    private fun appString(id: Int): String = ApplicationProvider.getApplicationContext<Context>().getString(id)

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
            expected == normalized,
        )
    }

    // REMOVE-AFTER-#1332 — local copy of the central sanitizer, same shape as the copies
    // in the earlier wave-1 layer-A tests (findings/harness-wave1-snapshot-recipe.md §1).
    // printToString() renders some property values with Object.toString(), which carries a
    // per-JVM identity hash; folding it keeps a golden recorded in one test JVM from
    // drifting in the next.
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

    /**
     * One form line carrying every control kind the branch has to lay out beside a link:
     * a text field, a masked field, two checkboxes sharing one field name, two radios
     * sharing another, and the submit link that names all four fields.
     */
    private fun submitLinkDocument(): MicronDocument =
        MicronDocument(
            lines =
                listOf(
                    MicronLine(
                        elements =
                            listOf(
                                MicronElement.Field(
                                    name = "username",
                                    defaultValue = "alice",
                                    width = 20,
                                    masked = false,
                                    style = MicronStyle(),
                                ),
                                MicronElement.Field(
                                    name = "pin",
                                    defaultValue = "4242",
                                    width = 6,
                                    masked = true,
                                    style = MicronStyle(),
                                ),
                                MicronElement.Checkbox(
                                    name = "subscribe",
                                    value = "yes",
                                    label = "Subscribe to digest",
                                    prechecked = false,
                                    style = MicronStyle(),
                                ),
                                MicronElement.Checkbox(
                                    name = "subscribe",
                                    value = "sms",
                                    label = "Also by SMS",
                                    prechecked = true,
                                    style = MicronStyle(),
                                ),
                                MicronElement.Radio(
                                    name = "color",
                                    value = "blue",
                                    label = "Blue",
                                    prechecked = true,
                                    style = MicronStyle(),
                                ),
                                MicronElement.Radio(
                                    name = "color",
                                    value = "green",
                                    label = "Green",
                                    prechecked = false,
                                    style = MicronStyle(),
                                ),
                                MicronElement.Link(
                                    label = "Send",
                                    destination = "/page/submit",
                                    fieldNames = listOf("username", "pin", "subscribe", "color"),
                                    style = MicronStyle(),
                                ),
                            ),
                    ),
                ),
        )

    private companion object {
        const val SELECTION_TAG = "micron-selection-container"
        const val NESTED_MARKER = "Injected partial body"

        val identityHash = Regex("""([A-Z][A-Za-z0-9_$.]*)@([0-9a-fA-F]{1,8})(?=')""")

        val recording: Boolean
            get() =
                System.getProperty("recordTexts")?.toBooleanStrictOrNull()
                    ?: System.getenv("RECORD_TEXTS")?.toBooleanStrictOrNull()
                    ?: false
    }
}
