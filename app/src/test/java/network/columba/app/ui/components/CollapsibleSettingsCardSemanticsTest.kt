package network.columba.app.ui.components

import android.app.Application
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotTree
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Layer A of the UI extraction harness for [CollapsibleSettingsCard]
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1): the accessibility tree of
 * the card in each of its shapes, as committed text.
 *
 * [CollapsibleSettingsCardTest] clicks the chevron and the title and asserts
 * `onExpandedChange` fires. The accessibility contract that drives Settings
 * navigation is a different thing: the chevron must announce Expand/Collapse to
 * match the state it is about to cause, and an optional header toggle must stay
 * addressable next to it. Those are pinned here.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class CollapsibleSettingsCardSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    @Test
    fun collapsedCard_announcesExpandAndHidesContent() {
        composeTestRule.setContent {
            CollapsibleSettingsCard(
                title = "Notifications",
                icon = Icons.Default.Notifications,
                isExpanded = false,
                onExpandedChange = {},
            ) {
                Text("Quiet hours")
            }
        }
        composeTestRule.waitForIdle()
        val tree = composeTestRule.onRoot().snapshotTree()

        assertSemanticsSnapshot(
            name = "CollapsibleSettingsCard_collapsed",
            state = "collapsed card, no header action",
            tree = tree,
        )

        assertTrue("card title missing:\n$tree", tree.contains(text("Notifications")))
        assertTrue(
            "the chevron must announce expand while collapsed:\n$tree",
            tree.contains(contentDescription("Expand")),
        )
        assertFalse("collapsed card must not expose its content:\n$tree", tree.contains(text("Quiet hours")))
        assertEquals(
            "the header row and the chevron are the only touch targets:\n$tree",
            2,
            occurrences(tree, CLICK_ACTION),
        )
    }

    @Test
    fun expandedCard_announcesCollapseAndExposesContent() {
        composeTestRule.setContent {
            CollapsibleSettingsCard(
                title = "Notifications",
                icon = Icons.Default.Notifications,
                isExpanded = true,
                onExpandedChange = {},
            ) {
                Text("Quiet hours")
            }
        }
        composeTestRule.waitForIdle()
        val tree = composeTestRule.onRoot().snapshotTree()

        assertSemanticsSnapshot(
            name = "CollapsibleSettingsCard_expanded",
            state = "expanded card, no header action",
            tree = tree,
        )

        assertTrue("expanded content missing:\n$tree", tree.contains(text("Quiet hours")))
        assertTrue(
            "the chevron must announce collapse while expanded:\n$tree",
            tree.contains(contentDescription("Collapse")),
        )
        assertFalse(
            "an expanded chevron must not still offer expand:\n$tree",
            tree.contains(contentDescription("Expand")),
        )
    }

    @Test
    fun expandedCardWithHeaderAction_keepsToggleReachable() {
        composeTestRule.setContent {
            CollapsibleSettingsCard(
                title = "Notifications",
                icon = Icons.Default.Notifications,
                isExpanded = true,
                onExpandedChange = {},
                headerAction = { Switch(checked = true, onCheckedChange = {}) },
            ) {
                Text("Quiet hours")
            }
        }
        composeTestRule.waitForIdle()
        val tree = composeTestRule.onRoot().snapshotTree()

        assertSemanticsSnapshot(
            name = "CollapsibleSettingsCard_expanded_with_header_action",
            state = "expanded card, header action = checked Switch",
            tree = tree,
        )

        // Settings cards pair a card-level disclosure with a control that has its
        // own state; both must survive in the tree or a screen reader can no
        // longer tell what the row does.
        assertTrue("header toggle missing from the tree:\n$tree", tree.contains(ROLE_SWITCH))
        assertTrue("header toggle state missing:\n$tree", tree.contains(TOGGLE_ON))
        assertTrue("card title missing:\n$tree", tree.contains(text("Notifications")))
        assertTrue("chevron action missing:\n$tree", tree.contains(contentDescription("Collapse")))
    }

    // --- snapshot plumbing (plan-harness §3)

    /**
     * Compares [tree] with the recorded snapshot [name], recording it when absent.
     * A missing file is recorded and then failed rather than silently accepted, so
     * a snapshot can never reach review unread and CI cannot "pass" by
     * regenerating goldens.
     */
    private fun assertSemanticsSnapshot(
        name: String,
        state: String,
        tree: String,
    ) {
        val file = File(semanticsDir(), "$name.txt")
        val expected = "# $state\n${tree.stableForSnapshot()}\n"
        if (!file.exists()) {
            file.parentFile?.mkdirs()
            file.writeText(expected)
            throw AssertionError(
                "Recorded new semantics snapshot ${file.path}. Review that it carries the " +
                    "texts, click labels and states you expect, then re-run.",
            )
        }
        val actual = file.readText()
        if (actual != expected) throw AssertionError(driftMessage(name, actual, expected))
    }

    /**
     * Pins down the one part of [snapshotTree] that is not content: a few semantics
     * values are a live object's default `toString()` — the rounded `Shape` of the
     * chevron button and a `Switch`'s `FillableData` do this — and that identity
     * hash differs per JVM for an unchanged screen. Matched only when a whole
     * quoted value has that form, so no rendered text can be rewritten, and
     * without a length floor because Java does not pad identity hashes.
     */
    private fun String.stableForSnapshot(): String = OBJECT_TO_STRING.replace(this) { "'${it.groupValues[1]}@<id>'" }

    private fun driftMessage(
        name: String,
        actual: String,
        expected: String,
    ): String {
        val recorded = actual.lines()
        val current = expected.lines()
        val firstDiff =
            (0 until maxOf(recorded.size, current.size)).firstOrNull {
                recorded.getOrElse(it) { null } != current.getOrElse(it) { null }
            } ?: 0
        return "Semantics drift in $name (line ${firstDiff + 1}):\n" +
            "  recorded: ${recorded.getOrElse(firstDiff) { "<eof>" }}\n" +
            "  current:  ${current.getOrElse(firstDiff) { "<eof>" }}\n" +
            "Full current tree:\n$current"
    }

    private fun text(value: String): String = "Text = '[$value]'"

    private fun contentDescription(value: String): String = "ContentDescription = '[$value]'"

    private fun occurrences(
        haystack: String,
        needle: String,
    ): Int {
        var count = 0
        var index = haystack.indexOf(needle)
        while (index >= 0) {
            count++
            index = haystack.indexOf(needle, index + needle.length)
        }
        return count
    }

    private fun semanticsDir(): File {
        var dir = File("").absoluteFile
        while (dir.parentFile != null && !File(dir, "settings.gradle.kts").exists()) {
            dir = dir.parentFile
        }
        return File(dir, "app/src/test/resources/semantics")
    }

    private companion object {
        /** `printToString` marks a click action inside a node's `Actions` list. */
        const val CLICK_ACTION = "OnClick"

        const val ROLE_SWITCH = "Role = 'Switch'"

        const val TOGGLE_ON = "ToggleableState = 'On'"

        /** A semantics value that is entirely a Java `toString()`: `com.foo.Bar@1f2e3`. */
        val OBJECT_TO_STRING =
            Regex("'([A-Za-z_$][A-Za-z0-9_$]*(?:\\.[A-Za-z_$][A-Za-z0-9_$]*)*)@[0-9a-fA-F]+'")
    }
}
