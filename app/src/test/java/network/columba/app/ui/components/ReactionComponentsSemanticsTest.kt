package network.columba.app.ui.components

import android.app.Application
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotTree
import network.columba.app.ui.model.ReactionUi
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Layer A (harness plan §1) for `ReactionComponents.kt`: the accessibility tree of
 * every public composable in that file, one committed golden each under
 * `app/src/test/resources/semantics/`.
 *
 * The file holds eight unrelated UIs (two bars, two dialogs, a chip row, a
 * full-screen overlay, and the selectable-text pair), so a single snapshot could
 * not characterize them: each test records
 * `ReactionComponents.<Composable>.txt` and only that composable's tree, so a
 * regression names the composable that moved.
 *
 * What is pinned per golden is the shape a screen reader announces: emoji button
 * labels and roles, the "+" button's "More emojis" description, Retry/Reply/Copy/
 * Details/Select text labels, reaction chips with and without counts, and the
 * preview fallback inside the overlay.
 *
 * Device shape follows [ReactionComponentsTest]: the reaction bars are wider than
 * Robolectric's default 320dp screen, so at the default qualifiers they are
 * clipped and the overlay lays out differently.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    qualifiers = "w480dp-h1040dp-xxxhdpi",
)
class ReactionComponentsSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun inlineReactionBar_matchesRecordedSemanticsTree() {
        composeRule.setContent {
            InlineReactionBar(
                onReactionSelected = {},
                onShowFullPicker = {},
            )
        }

        assertMatchesRecordedSnapshot("InlineReactionBar", snapshotAllWindows())
    }

    @Test
    fun messageActionBar_withDetailsButNoRetry_matchesRecordedSemanticsTree() {
        composeRule.setContent {
            MessageActionBar(
                onReactionSelected = {},
                onShowFullPicker = {},
                onReply = {},
                onCopy = {},
                onViewDetails = {},
                onRetry = null,
            )
        }

        assertMatchesRecordedSnapshot("MessageActionBar", snapshotAllWindows())
    }

    @Test
    fun reactionPickerDialog_matchesRecordedSemanticsTree() {
        composeRule.setContent {
            ReactionPickerDialog(
                onReactionSelected = {},
                onDismiss = {},
            )
        }

        assertMatchesRecordedSnapshot("ReactionPickerDialog", snapshotAllWindows())
    }

    @Test
    fun fullEmojiPickerDialog_matchesRecordedSemanticsTree() {
        composeRule.setContent {
            FullEmojiPickerDialog(
                onEmojiSelected = {},
                onDismiss = {},
            )
        }

        assertMatchesRecordedSnapshot("FullEmojiPickerDialog", snapshotAllWindows())
    }

    @Test
    fun reactionDisplayRow_withOwnAndOthersReactions_matchesRecordedSemanticsTree() {
        composeRule.setContent {
            ReactionDisplayRow(
                reactions =
                    listOf(
                        ReactionUi(emoji = "👍", senderHashes = listOf("me")),
                        ReactionUi(emoji = "❤️", senderHashes = listOf("peer-a", "peer-b")),
                        ReactionUi(emoji = "😂", senderHashes = listOf("me", "peer-a")),
                    ),
                isFromMe = false,
                myIdentityHash = "me",
            )
        }

        assertMatchesRecordedSnapshot("ReactionDisplayRow", snapshotAllWindows())
    }

    @Test
    fun reactionModeOverlay_withTextFallbackPreview_matchesRecordedSemanticsTree() {
        composeRule.setContent {
            ReactionModeOverlay(
                messageId = "msg-1",
                isFromMe = false,
                isFailed = false,
                messageBitmap = null,
                messageX = 40f,
                messageY = 300f,
                messageWidth = 600,
                messageHeight = 200,
                messageContent = "Standing by at the relay node.",
                onReactionSelected = {},
                onShowFullPicker = {},
                onReply = {},
                onCopy = {},
                onSelectText = {},
                onViewDetails = {},
                onRetry = null,
                onDelete = {},
                onDismiss = {},
            )
        }

        awaitEntranceAnimation()
        assertMatchesRecordedSnapshot("ReactionModeOverlay", snapshotAllWindows())
    }

    @Test
    fun selectableMessageText_matchesRecordedSemanticsTree() {
        composeRule.setContent {
            SelectableMessageText(text = "Standing by at the relay node.")
        }

        assertMatchesRecordedSnapshot("SelectableMessageText", snapshotAllWindows())
    }

    @Test
    fun selectableTextDialog_matchesRecordedSemanticsTree() {
        composeRule.setContent {
            SelectableTextDialog(
                text = "Standing by at the relay node.",
                onDismiss = {},
            )
        }

        assertMatchesRecordedSnapshot("SelectableTextDialog", snapshotAllWindows())
    }

    /**
     * The overlay fades and slides in (`LaunchedEffect` + `Animatable`), so a
     * snapshot taken straight after `setContent` would capture an arbitrary point
     * of the entrance. Advancing the test clock past the animation and idling
     * leaves the settled tree, which is what a user sees.
     */
    private fun awaitEntranceAnimation() {
        composeRule.waitForIdle()
        composeRule.mainClock.advanceTimeBy(ENTRANCE_SETTLE_MS)
        composeRule.waitForIdle()
    }

    /**
     * The merged (what TalkBack sees) semantics tree of every window.
     *
     * Dialogs and popups are their own compose roots, so `onRoot()` is not usable
     * — it resolves exactly one root. Root dumps are sorted so a golden does not
     * depend on the order the windows happened to register in.
     */
    private fun snapshotAllWindows(): String {
        val roots = composeRule.onAllNodes(isRoot())
        val windowCount = roots.fetchSemanticsNodes().size
        return (0 until windowCount)
            .map { roots[it].snapshotTree() }
            .map(::withoutVolatileIdentity)
            .sorted()
            .joinToString("\n\n")
    }

    /**
     * Removes the per-composition volatile fragments from a tree dump:
     * - the `FillableData` line, because Compose attaches an autofill payload to
     *   text fields and `printToString` renders it by object identity
     *   (`AndroidFillableData@2cade027`);
     * - the identity suffix of `ScrollableClipShape` (e.g.
     *   `VerticalScrollableClipShape@3823a816`), which Compose 1.11 emits for
     *   scrollable containers and which changes with every composition. The
     *   property name itself is kept: it is what marks the node as scrollable.
     */
    private fun withoutVolatileIdentity(dump: String): String =
        dump.lines()
            .filterNot { it.contains("FillableData = ") }
            .joinToString("\n")
            .replace(Regex("(ScrollableClipShape)@\\p{XDigit}+"), "$1")

    /**
     * Compares [actual] with `app/src/test/resources/semantics/ReactionComponents.[composable].txt`.
     * A missing golden is recorded and the test fails, so a first run can never
     * pass vacuously: the recorded tree has to be reviewed and committed. Header
     * lines — any line starting with `#` at column 0 — document the captured state
     * and are excluded from the comparison; no tree line starts there.
     */
    private fun assertMatchesRecordedSnapshot(composable: String, actual: String) {
        val file = snapshotFile(composable)
        if (!file.exists()) {
            file.parentFile?.mkdirs()
            file.writeText(header(composable) + actual, Charsets.UTF_8)
            fail("Recorded new semantics snapshot at ${file.path}. Review it, then re-run to compare.")
        }
        val recorded = file.readText(Charsets.UTF_8)
            .lines()
            .filterNot { it.startsWith(SNAPSHOT_COMMENT_PREFIX) }
            .joinToString("\n")
            .trim()
        assertEquals(
            "Semantics tree drifted from ${file.path}; re-record only if the change is intentional.",
            recorded,
            actual.trim(),
        )
    }

    private fun header(composable: String): String =
        """
        # Layer A semantics snapshot for $composable (harness issue 036).
        # State: ${STATES.getValue(composable)}
        # Rendering: merged semantics tree of every window, device qualifiers
        #   w480dp-h1040dp-xxxhdpi (same shape as ReactionComponentsTest); node ids,
        #   bounds and the autofill payload's identity hash stripped.
        #

        """.trimIndent() + "\n"

    private fun snapshotFile(composable: String): File {
        val path = "$SNAPSHOT_DIR/ReactionComponents.$composable.txt"
        val cwd = File("").absoluteFile
        if (File(cwd, "settings.gradle.kts").exists()) return File(cwd, "app/$path")
        if (File(cwd, "src/test/resources").isDirectory) return File(cwd, path)
        var dir: File = cwd
        while (!File(dir, "settings.gradle.kts").exists() && dir.parentFile != null) {
            dir = dir.parentFile
        }
        return File(dir, "app/$path")
    }

    private companion object {
        const val SNAPSHOT_DIR = "src/test/resources/semantics"

        const val SNAPSHOT_COMMENT_PREFIX = "#"

        /** How long to advance the clock so entrance animations settle. */
        const val ENTRANCE_SETTLE_MS = 1_500L

        val STATES =
            mapOf(
                "InlineReactionBar" to
                    "fresh bar: the six quick reactions and the \"More emojis\" button, untouched",
                "MessageActionBar" to
                    "actions for a delivered message: onViewDetails provided, onRetry null (no Retry button)",
                "ReactionPickerDialog" to
                    "picker open on its first page: six reactions plus \"More emojis\", nothing tapped",
                "FullEmojiPickerDialog" to
                    "\"Choose a reaction\" grid at scroll position 0 (300dp grid, 7 columns)",
                "ReactionDisplayRow" to
                    "three chips on a received message with myIdentityHash = \"me\": 👍 (mine, count 1, no count text), " +
                        "❤️ (others, count 2), 😂 (mine + one other, count 2)",
                "ReactionModeOverlay" to
                    "reaction mode for a received text message with no snapshot bitmap, so the text fallback " +
                        "(\"Standing by at the relay node.\") is the preview; Select text and Details shown, " +
                        "Retry/voice/threading actions hidden; entrance animation settled",
                "SelectableMessageText" to
                    "single message body inside the SelectionContainer, nothing selected",
                "SelectableTextDialog" to
                    "\"Select text\" dialog showing the body with its Done button",
            )
    }
}
