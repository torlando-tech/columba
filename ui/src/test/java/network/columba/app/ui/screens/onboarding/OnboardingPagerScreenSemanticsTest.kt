package network.columba.app.ui.screens.onboarding
import android.app.Application
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import network.columba.app.test.OnboardingScreenTestFixtures
import network.columba.app.test.RecompositionChurn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotAllWindows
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
 * Layer A of the UI extraction harness for [OnboardingPagerScreen]
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1): the accessibility tree of the first-run
 * flow as committed text, one golden per state the extraction can put the pager in.
 *
 * `OnboardingPagerScreenTest` asserts individual nodes - this label shows, that button is enabled -
 * but never the tree those assertions live in, and it deliberately stops short of the pages: two
 * of its tests note that "In Robolectric, HorizontalPager may not properly render non-initial
 * pages" and verify a side effect instead of the rendered page (`completionCallback_invokedWith*`).
 * On this screen the unnamed surface is the whole flow: the page list is built from the
 * `crashReportingAvailable` seam parameter, the pager is `userScrollEnabled = false` so buttons are
 * the only way forward, and the Bluetooth LE card does not toggle an interface - it opens a
 * permission sheet. An extraction that drops the top bar, reorders the interface cards, or wires
 * the BLE card straight to the view model keeps every existing assertion green while a screen
 * reader walks a different flow.
 *
 * The goldens are the states the issue names: the welcome page, the connectivity page, the BLE
 * permission sheet summoned from it, and the permissions page.
 *
 * The screen no longer reads `BuildConfig`: the crash-reporting opt-in page is gated by the
 * `crashReportingAvailable` seam parameter, so every state is rendered against BOTH variants and
 * each golden pair (`<name>` and `<name>-sentry`) stays live in this single-flavor module.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class OnboardingPagerScreenSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    /**
     * Both flavor variants: the crash-reporting page present and absent. `setContent` may only
     * run once per test, so the variant flips inside one composition; `key()` forces a fresh
     * subtree (fresh pager) per variant, so each golden matches a from-scratch render.
     */
    private val crashReportingAvailableState = mutableStateOf(false)
    private var currentContent by mutableStateOf<@Composable () -> Unit>({})

    /**
     * Shared across both variants of the `key()` swap so a churn bump recomposes
     * whichever variant is currently composed — the tick is counted per variant
     * because only one variant's subtree is in the composition at a time.
     */
    private val churn = RecompositionChurn()

    private fun bothVariants(body: (crashReportingAvailable: Boolean) -> Unit) {
        crashReportingAvailableState.value = false
        composeTestRule.setContent {
            key(crashReportingAvailableState.value) {
                currentContent()
            }
        }
        composeTestRule.waitForIdle()
        body(false)
        crashReportingAvailableState.value = true
        composeTestRule.waitForIdle()
        body(true)
    }

    /**
     * The crash-reporting opt-in page exists only in the sentry variant, so the page count, the
     * page-indicator dots and the pager's scroll range differ between variants. Each variant keeps
     * its own goldens rather than this class failing in the variant it was not recorded in.
     */
    private fun flavorSuffix(crashReportingAvailable: Boolean) = if (crashReportingAvailable) "-sentry" else ""

    @Test
    fun onboardingPagerScreen_welcomePage_recordsTopBarAndCallToAction() {
        bothVariants { crashReportingAvailable ->
            render(pages(crashReportingAvailable).indexOf(OnboardingPage.WELCOME), crashReportingAvailable)

            val tree = screenTree()
            assertSemanticsSnapshot(
                name = "OnboardingPager-welcome",
                state = "first page of the flow, nothing selected, nothing granted",
                tree = tree,
                crashReportingAvailable = crashReportingAvailable,
            )

            for (label in WELCOME_LABELS) {
                assertTrue(
                    "welcome control missing from the accessibility tree: $label\n$tree",
                    hasTextElement(tree, label),
                )
            }
            assertEquals(
                "the top bar offers Skip exactly once per screen:\n$tree",
                1,
                SKIP.findAll(tree).count(),
            )
        }
    }

    @Test
    fun onboardingPagerScreen_connectivityPage_recordsInterfaceOptions() {
        bothVariants { crashReportingAvailable ->
            render(pages(crashReportingAvailable).indexOf(OnboardingPage.CONNECTIVITY), crashReportingAvailable)

            val tree = screenTree()
            assertSemanticsSnapshot(
                name = "OnboardingPager-connectivity",
                state = "connectivity page, only Local WiFi selected",
                tree = tree,
                crashReportingAvailable = crashReportingAvailable,
            )

            for (label in CONNECTIVITY_LABELS) {
                assertTrue(
                    "interface option missing from the accessibility tree: $label\n$tree",
                    hasTextElement(tree, label),
                )
            }
        }
    }

    @Test
    fun onboardingPagerScreen_bleCardTap_recordsPermissionSheetTree() {
        bothVariants { crashReportingAvailable ->
            render(pages(crashReportingAvailable).indexOf(OnboardingPage.CONNECTIVITY), crashReportingAvailable)

            // The Bluetooth card sits below the fold on the harness's small default window: the page
            // has to scroll it into the viewport before the tap is dispatched to it.
            composeTestRule.onNodeWithText("Bluetooth LE").performScrollTo().performClick()
            composeTestRule.waitForIdle()

            // Churn between the interaction and the assertion: opening the sheet
            // must survive a recomposition (the transparency contract).
            churn.bump()
            composeTestRule.waitForIdle()

            // The sheet lives in its own window, so a single-root snapshot cannot reach it.
            val tree = composeTestRule.snapshotAllWindows()
            assertSemanticsSnapshot(
                name = "OnboardingPager-blePermissionSheet",
                state = "connectivity page with the Bluetooth disclosure sheet open over it",
                tree = tree,
                crashReportingAvailable = crashReportingAvailable,
            )

            for (label in BLE_SHEET_LABELS) {
                assertTrue(
                    "disclosure sheet control missing from the accessibility tree: $label\n$tree",
                    hasTextElement(tree, label),
                )
            }
        }
    }

    @Test
    fun onboardingPagerScreen_permissionsPage_recordsPermissionCards() {
        bothVariants { crashReportingAvailable ->
            render(pages(crashReportingAvailable).indexOf(OnboardingPage.PERMISSIONS), crashReportingAvailable)

            val tree = screenTree()
            assertSemanticsSnapshot(
                name = "OnboardingPager-permissions",
                state = "permissions page, nothing granted yet",
                tree = tree,
                crashReportingAvailable = crashReportingAvailable,
            )

            for (label in PERMISSIONS_LABELS) {
                assertTrue(
                    "permission card missing from the accessibility tree: $label\n$tree",
                    hasTextElement(tree, label),
                )
            }
        }
    }

    // ========== Helpers ==========

    private fun pages(crashReportingAvailable: Boolean) = onboardingPages(crashReportingAvailable)

    private fun render(
        currentPage: Int,
        crashReportingAvailable: Boolean,
    ) {
        val fixture =
            OnboardingScreenTestFixtures(
                crashReportingAvailable = crashReportingAvailable,
                currentPage = currentPage,
                churn = churn,
            )
        currentContent = {
            fixture.Render()
        }
        composeTestRule.waitForIdle()
        // Churn-by-default: the golden tree is captured after a recomposition,
        // so a recomposition that visibly disturbs the accessibility tree fails
        // the snapshot instead of shipping.
        fixture.churn(composeTestRule)
    }

    /** The merged tree - what a screen reader actually walks. */
    private fun screenTree(): String = composeTestRule.onRoot().snapshotTree()

    /**
     * Whether [label] is some node's own text. `printToString` renders a node's
     * `SemanticsProperties.Text` list as `Text = '[first, second]'`, so a component's label is the
     * list's first element: either the whole list (`'[Skip]'`) or its opening element
     * (`'[Local WiFi,' on the merged interface card).
     */
    private fun hasTextElement(
        tree: String,
        label: String,
    ): Boolean = tree.contains("Text = '[$label]'") || tree.contains("Text = '[$label,")

    private fun assertSemanticsSnapshot(
        name: String,
        state: String,
        tree: String,
        crashReportingAvailable: Boolean,
    ) {
        val file = File(semanticsDir(), "$name${flavorSuffix(crashReportingAvailable)}.txt")
        val rendered = "# $state\n${tree.trim()}\n"
        if (!file.exists()) {
            file.parentFile?.mkdirs()
            file.writeText(rendered)
            throw AssertionError(
                "Recorded new semantics snapshot ${file.path}. Review that it carries the " +
                    "texts, click labels and states you expect, then re-run.",
            )
        }
        assertEquals(
            "Semantics drift in $name (recorded in ${file.path}; re-record only for an " +
                "intentional change):\n$rendered",
            file.readText(),
            rendered,
        )
    }

    private fun semanticsDir(): File {
        var dir = File("").absoluteFile
        while (!File(dir, "settings.gradle.kts").exists()) {
            dir = requireNotNull(dir.parentFile) { "no Gradle root above ${dir.path}" }
        }
        return File(dir, "ui/src/test/resources/semantics")
    }

    private companion object {
        /** Title, the page's way forward, and the top bar's way out. */
        val WELCOME_LABELS = listOf("Welcome to Columba", "Get Started", "Skip")

        /** Every interface the flow can enable, in the order the page offers them. */
        val CONNECTIVITY_LABELS = listOf("Local WiFi", "Bluetooth LE", "Internet (TCP)")

        /** The disclosure the Bluetooth card opens instead of toggling the interface. */
        val BLE_SHEET_LABELS = listOf("Bluetooth Permissions Required", "Grant Permissions", "Not Now")

        /** The two cards whose state the screen's ON_RESUME observer refreshes. */
        val PERMISSIONS_LABELS = listOf("Stay Connected", "Notifications", "Unrestricted Battery")

        val SKIP = Regex("Text = '\\[Skip\\]'")
    }
}
