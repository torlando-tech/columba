package network.columba.app.ui.components

import android.app.Application
import android.location.Location
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.ui.test.junit4.v2.createComposeRule
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotAllWindows
import network.columba.app.viewmodel.ContactMarker
import network.columba.app.viewmodel.MarkerState
import network.columba.app.viewmodel.UiMessage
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
 * Layer A of the UI extraction harness for [ContactLocationBottomSheet]
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1): the accessibility tree of
 * the sheet as committed text.
 *
 * [ContactLocationBottomSheetTest] checks that each label is on screen and that the
 * callbacks fire. What it cannot see is the sheet going anonymous: the Directions and
 * Message buttons carry their meaning only in the `Text` inside them, and the whole
 * freshness story - "Stale" / "Last known" badge, the relative-time line, the
 * Remove-from-map affordance - is plain text too, with no role and no
 * `contentDescription` anywhere. A lost string resource therefore leaves a
 * screen-reader user with two silent buttons and no hint that the position is days
 * old, while every assertion in the other file still passes.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@OptIn(ExperimentalMaterial3Api::class)
class ContactLocationBottomSheetSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    @Test
    fun freshMarkerWithKnownUserLocation_recordsSheetTree() {
        composeTestRule.setContent {
            ContactLocationBottomSheet(
                marker = marker("Alice", MarkerState.FRESH),
                userLocation = location(37.7749, -122.4244),
                onDismiss = {},
                onSendMessage = {},
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            )
        }
        composeTestRule.waitForIdle()
        val tree = composeTestRule.snapshotAllWindows()

        assertSemanticsSnapshot(
            name = "ContactLocationBottomSheet",
            state = "fresh marker five minutes old, user location five blocks west of it",
            tree = tree,
        )

        // Review gate: the sheet explains itself through text alone, so each part of
        // that explanation has to still be in the tree - who, how old, how far and
        // which way, and both actions named.
        assertTrue("contact name missing:\n$tree", tree.contains("Text = '[Alice]'"))
        assertTrue("relative update time missing:\n$tree", tree.contains("Updated 5m ago"))
        assertTrue(
            "distance and direction line missing:\n$tree",
            tree.contains("Text = '[$DISTANCE_AND_DIRECTION]'"),
        )
        assertTrue("directions button unnamed:\n$tree", tree.contains("Text = '[Directions]'"))
        assertTrue("message button unnamed:\n$tree", tree.contains("Text = '[Message]'"))
        assertTrue(
            "a fresh location must not be described as stale:\n$tree",
            !tree.contains("Stale") && !tree.contains("Last known"),
        )
        assertTrue(
            "a fresh location must not offer removal:\n$tree",
            !tree.contains("Remove from map"),
        )
        assertEquals(
            "two actions on a fresh sheet (directions, message):\n$tree",
            FRESH_SHEET_ACTIONS,
            occurrences(tree, CLICK_ACTION),
        )
    }

    @Test
    fun staleMarker_recordsBadgeAndRemoveAffordance() {
        composeTestRule.setContent {
            ContactLocationBottomSheet(
                marker = marker("Bob", MarkerState.STALE, ageMillis = 3L * 3_600_000L),
                userLocation = location(37.7749, -122.4244),
                onDismiss = {},
                onSendMessage = {},
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            )
        }
        composeTestRule.waitForIdle()
        val tree = composeTestRule.snapshotAllWindows()

        assertSemanticsSnapshot(
            name = "ContactLocationBottomSheet-stale",
            state = "stale marker three hours old, user location five blocks west of it",
            tree = tree,
        )

        assertTrue("stale badge missing:\n$tree", tree.contains("Text = '[Stale]'"))
        assertTrue("hours-old update time missing:\n$tree", tree.contains("Updated 3h ago"))
        assertTrue(
            "remove-from-map affordance missing for a stale location:\n$tree",
            tree.contains("Text = '[Remove from map]'"),
        )
        assertEquals(
            "directions, message and removal on a stale sheet:\n$tree",
            FRESH_SHEET_ACTIONS + 1,
            occurrences(tree, CLICK_ACTION),
        )
    }

    @Test
    fun expiredMarkerWithoutUserLocation_recordsLastKnownAndUnknownDistance() {
        composeTestRule.setContent {
            ContactLocationBottomSheet(
                marker =
                    marker(
                        "Carol",
                        MarkerState.EXPIRED_GRACE_PERIOD,
                        ageMillis = 2L * 86_400_000L,
                    ),
                userLocation = null,
                onDismiss = {},
                onSendMessage = {},
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            )
        }
        composeTestRule.waitForIdle()
        val tree = composeTestRule.snapshotAllWindows()

        assertSemanticsSnapshot(
            name = "ContactLocationBottomSheet-expired-unknown-location",
            state = "expired marker two days old, user location unavailable",
            tree = tree,
        )

        assertTrue("last-known badge missing:\n$tree", tree.contains("Text = '[Last known]'"))
        assertTrue("days-old update time missing:\n$tree", tree.contains("Updated 2d ago"))
        assertTrue(
            "unknown distance must be stated, not left blank:\n$tree",
            tree.contains("Text = '[Location unknown]'"),
        )
        assertTrue(
            "remove-from-map affordance missing for an expired location:\n$tree",
            tree.contains("Text = '[Remove from map]'"),
        )
    }

    // --- fixtures

    private fun marker(
        name: String,
        state: MarkerState,
        ageMillis: Long = 5L * 60_000L,
    ): ContactMarker =
        ContactMarker(
            destinationHash = "aabbccddeeff0011",
            displayName = UiMessage.Raw(name),
            latitude = 37.7749,
            longitude = -122.4194,
            timestamp = System.currentTimeMillis() - ageMillis,
            state = state,
            approximateRadius = 0,
        )

    private fun location(
        lat: Double,
        lng: Double,
    ): Location =
        Location("harness").apply {
            latitude = lat
            longitude = lng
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
        val expected = "# $state\n${tree.trim()}\n"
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

        /**
         * Click actions a fresh sheet shows: Directions + Message plus the sheet's own
         * chrome (the scrim's `Close sheet` node and the drag handle). A stale sheet
         * adds the removal affordance on top.
         */
        const val FRESH_SHEET_ACTIONS = 4

        /** Recorded output for the fixture pair above: about 440 m due east. */
        const val DISTANCE_AND_DIRECTION = "440m east"
    }
}
