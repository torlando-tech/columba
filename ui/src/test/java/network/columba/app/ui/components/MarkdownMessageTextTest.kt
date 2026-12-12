package network.columba.app.ui.components

import android.app.Application
import android.content.Context
import android.content.Intent
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import network.columba.app.ui.R
import network.columba.app.test.RegisterComponentActivityRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Layer B (interaction contract) for [MarkdownMessageText].
 *
 * The component takes no callbacks: its only user-triggered behavior is what happens
 * when a rendered link is clicked, and that path is a security boundary — the renderer
 * is handed untrusted LXMF content and `SafeMarkdownUriHandler` decides which schemes
 * may leave the app. Nothing covered it before this file (`MessagingTextGoldenTest`
 * dumps the text of one document and never clicks).
 *
 * The remaining tests pin the state branches the text goldens cannot express: a remote
 * image must render the placeholder label rather than a loaded image, and fence content
 * must render literally instead of being parsed as markdown again.
 *
 * Not covered, and not coverable at this layer: `isFromMe` selects only colors, and the
 * `Toast` inside `SafeMarkdownUriHandler`'s catch needs an `ActivityNotFoundException`,
 * which Robolectric does not raise for a `startActivity` call. Both belong to the
 * pixel/instrumentation phase.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class MarkdownMessageTextTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun httpsLinkClick_opensViewIntentForTheLinkTarget() {
        showMarkdown("[Columba site](https://columba.network)")

        clickTheOnlyLink()

        val intent = startedIntent()
        assertEquals(Intent.ACTION_VIEW, intent?.action)
        assertEquals("https://columba.network", intent?.dataString)
    }

    @Test
    fun nomadnetAddressLinkClick_opensViewIntentWithTheNomadnetScheme() {
        val address = "9ce92808be498e9e05590ff27cbfdfe4"
        showMarkdown("[NomadNet page]($address:/page/index.mu)")

        clickTheOnlyLink()

        val intent = startedIntent()
        assertEquals(Intent.ACTION_VIEW, intent?.action)
        assertEquals("nomadnetwork://$address:/page/index.mu", intent?.dataString)
    }

    @Test
    fun javascriptLinkClick_opensNothing() {
        showMarkdown("[Bad link](javascript:alert(1))")

        clickTheOnlyLink()

        assertNull("a javascript: URI must never be handed to Android", startedIntent())
    }

    @Test
    fun fileLinkClick_opensNothing() {
        showMarkdown("[Local file](file:///etc/passwd)")

        clickTheOnlyLink()

        assertNull("a file: URI must never be handed to Android", startedIntent())
    }

    @Test
    fun blockImage_rendersPlaceholderLabel() {
        showMarkdown("![Alt text](https://example.invalid/photo.png)")
        awaitNode(remoteImagePlaceholder())

        composeRule.onNodeWithTag(MARKDOWN_TAG).assertExists()
        assertEquals(
            "a remote image must render exactly one placeholder label",
            1,
            composeRule.onAllNodes(hasText(remoteImagePlaceholder())).fetchSemanticsNodes().size,
        )
    }

    @Test
    fun codeFenceContent_isRenderedLiterallyAndNotParsedAsMarkdown() {
        showMarkdown(
            """
            ```
            **not bold**
            ```
            """.trimIndent(),
        )
        awaitNode("**not bold**")

        assertEquals(
            "fence content must survive verbatim, markers included",
            1,
            composeRule.onAllNodes(hasText("**not bold**", substring = true))
                .fetchSemanticsNodes()
                .size,
        )
    }

    @Test
    fun blankMarkdown_rendersContainerWithoutAnyText() {
        composeRule.setContent {
            MaterialTheme { MarkdownMessageText(markdown = "", isFromMe = false) }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag(MARKDOWN_TAG).assertExists()
        assertTrue(
            "blank markdown must not expose text nodes",
            composeRule.onAllNodes(HAS_TEXT).fetchSemanticsNodes().isEmpty(),
        )
    }

    private fun showMarkdown(markdown: String) {
        composeRule.setContent {
            MaterialTheme { MarkdownMessageText(markdown = markdown, isFromMe = false) }
        }
        composeRule.waitForIdle()
    }

    /**
     * Wait until a node carrying [text] exists. The renderer can finish its parse after
     * the first idle frame (the reason `MessagingTextGoldenTest` waits too), so a
     * content-counting assertion must not run before the content it counts is there.
     */
    private fun awaitNode(text: String) {
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()
        }
    }

    /**
     * Click the link in the rendered document. The renderer exposes each link as its own
     * semantics node carrying `OnClick` (the label text stays on the paragraph node), so
     * the clickable node is the link; waiting on it also covers the renderer finishing
     * its parse after the first idle frame.
     */
    private fun clickTheOnlyLink() {
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodes(hasClickAction()).fetchSemanticsNodes().isNotEmpty()
        }
        val links = composeRule.onAllNodes(hasClickAction())
        assertEquals("document must render exactly one clickable link", 1, links.fetchSemanticsNodes().size)
        // Only an intent caused by the click itself should be observable.
        shadowOf(application()).clearNextStartedActivities()
        links[0].performClick()
    }

    private fun startedIntent(): Intent? = shadowOf(application()).nextStartedActivity

    private fun application(): Application = ApplicationProvider.getApplicationContext()

    private fun remoteImagePlaceholder(): String =
        ApplicationProvider.getApplicationContext<Context>()
            .getString(R.string.markdown_remote_image_not_loaded)

    private companion object {
        const val MARKDOWN_TAG = "markdown-message-content"

        val HAS_TEXT = SemanticsMatcher("HasText") { it.config.contains(SemanticsProperties.Text) }
    }
}
