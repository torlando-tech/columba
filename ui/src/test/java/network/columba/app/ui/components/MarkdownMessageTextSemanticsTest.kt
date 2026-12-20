package network.columba.app.ui.components

import android.app.Application
import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.core.app.ApplicationProvider
import network.columba.app.ui.R
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotTree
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
 * Layer A (semantics snapshot) for [MarkdownMessageText].
 *
 * The component is a thin configuration of the mikepenz renderer: which renderer
 * slots it overrides (code fence, block image, inline image, error) and what those
 * slots render is the whole contract, and the text goldens in `MessagingTextGoldenTest`
 * cannot show it — they dump the visible strings of one document, so they never reveal
 * that a fence went down the highlighted or the plain path, or that a remote image was
 * replaced by a placeholder label.
 *
 * Every snapshot here is captured with the default light `MaterialTheme`,
 * `isFromMe = false`, `fontScale = 1.0f` (the defaults callers pass) on the pinned
 * Robolectric device. `isFromMe` selects only text colors, which the semantics tree
 * does not carry, so both values of it produce byte-identical trees: it is a color-only
 * axis and belongs to the pixel-golden phase, not here.
 *
 * Re-record with `-PrecordTexts` (see `.scratch/ui-extraction-harness/plan-harness.md`
 * §7 and `findings/harness-wave1-snapshot-recipe.md`), review the diff, then re-run
 * without the flag.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class MarkdownMessageTextSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun snapshot_plainParagraph() {
        showMarkdown("A plain message with no markdown syntax at all.")

        val tree = markdownTree()
        expects(tree, "A plain message with no markdown syntax at all.")
        assertGolden("MarkdownMessageText-plainParagraph", tree)
    }

    @Test
    fun snapshot_richInlineText() {
        showMarkdown("**Bold text** and *italic text* and a [Columba site](https://columba.network) and `inline code`.")

        val tree = markdownTree()
        // Emphasis leaves no trace in the semantics tree (it is a span style), but the
        // link does: the renderer emits a child node whose only properties are the
        // link marker and its OnClick action.
        expects(tree, "Bold text", "italic text", "Columba site", "inline code", "Actions = [OnClick, RequestFocus]")
        assertTrue(
            "markdown syntax markers leaked into the rendered text: $tree",
            !tree.contains("**") && !tree.contains("`"),
        )
        assertGolden("MarkdownMessageText-richInlineText", tree)
    }

    @Test
    fun snapshot_codeFenceWithoutLanguage() {
        showMarkdown(
            """
            ```
            val answer = 42
            ```
            """.trimIndent(),
        )

        val tree = markdownTree()
        // The plain fence path labels the block for accessibility without a language.
        expects(tree, "val answer = 42", "ContentDescription = '[Code block]'")
        assertGolden("MarkdownMessageText-codeFenceWithoutLanguage", tree)
    }

    @Test
    fun snapshot_codeFenceWithSupportedLanguage() {
        showMarkdown(
            """
            ```kotlin
            val answer = 42
            ```
            """.trimIndent(),
        )

        val tree = markdownTree()
        // The highlighted path names the language in the same accessibility label,
        // which is what tells the two code-fence branches apart in the tree.
        expects(tree, "val answer = 42", "ContentDescription = '[Code block, kotlin]'")
        assertGolden("MarkdownMessageText-codeFenceWithSupportedLanguage", tree)
    }

    @Test
    fun snapshot_blockImageRendersPlaceholder() {
        showMarkdown("Before\n\n![Alt text](https://example.invalid/photo.png)\n\nAfter")

        val tree = markdownTree()
        expects(tree, "Before", "After", remoteImagePlaceholder())
        assertEquals(
            "one image block means one placeholder label",
            1,
            composeRule.onAllNodes(hasText(remoteImagePlaceholder())).fetchSemanticsNodes().size,
        )
        assertGolden("MarkdownMessageText-blockImage", tree)
    }

    @Test
    fun snapshot_inlineImageRendersPlaceholder() {
        showMarkdown("Inline ![Alt text](https://example.invalid/photo.png) here")

        val tree = markdownTree()
        expects(tree, "Inline", "here", remoteImagePlaceholder())
        assertEquals(
            "one inline image means one placeholder label",
            1,
            composeRule.onAllNodes(hasText(remoteImagePlaceholder())).fetchSemanticsNodes().size,
        )
        assertGolden("MarkdownMessageText-inlineImage", tree)
    }

    @Test
    fun snapshot_scriptSchemeLinkTarget() {
        showMarkdown("[Bad link](javascript:alert(1))")

        val tree = markdownTree()
        expects(tree, "Bad link")
        assertGolden("MarkdownMessageText-scriptSchemeLink", tree)
    }

    private fun showMarkdown(markdown: String) {
        composeRule.setContent {
            MaterialTheme { MarkdownMessageText(markdown = markdown, isFromMe = false) }
        }
        composeRule.waitForIdle()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodes(HAS_TEXT).fetchSemanticsNodes().isNotEmpty()
        }
    }

    /**
     * The subtree the component itself owns: `MarkdownMessageText` tags its renderer
     * root, so the golden characterizes this component and not the test host window.
     */
    private fun markdownTree(): String = composeRule.onNodeWithTag(MARKDOWN_TAG).snapshotTree()

    private fun remoteImagePlaceholder(): String =
        ApplicationProvider.getApplicationContext<Context>()
            .getString(R.string.markdown_remote_image_not_loaded)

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
        val snapshot = tree
        if (recording) {
            file.parentFile?.mkdirs()
            file.writeText(snapshot)
            return
        }
        assertTrue(
            "Semantics snapshot '$name' is missing - record it with " +
                "./gradlew :app:testNoSentryKotlinBackendDebugUnitTest --tests " +
                "'${javaClass.name}' -PrecordTexts, review the recorded tree, and re-run.",
            file.exists(),
        )
        val expected = file.readText()
        assertTrue(
            "Semantics tree differs from snapshot '$name'\n" +
                "--- expected (${file.path}) ---\n$expected\n--- actual ---\n$snapshot",
            expected == snapshot,
        )
    }

    private fun goldenFile(name: String): File {
        val workingDir = File(System.getProperty("user.dir"))
        val candidates =
            listOf(
                File(workingDir, "src/test/resources/semantics/$name.txt"),
                File(workingDir, "ui/src/test/resources/semantics/$name.txt"),
            )
        return candidates.firstOrNull { it.exists() } ?: candidates.first()
    }

    private companion object {
        /** Test tag `MarkdownMessageText` puts on the renderer root. */
        const val MARKDOWN_TAG = "markdown-message-content"

        val HAS_TEXT = SemanticsMatcher("HasText") { it.config.contains(SemanticsProperties.Text) }

        val recording: Boolean
            get() =
                System.getProperty("recordTexts")?.toBooleanStrictOrNull()
                    ?: System.getenv("RECORD_TEXTS")?.toBooleanStrictOrNull()
                    ?: false
    }
}
