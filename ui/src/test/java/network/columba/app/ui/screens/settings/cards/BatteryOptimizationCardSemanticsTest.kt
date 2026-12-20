package network.columba.app.ui.screens.settings.cards

import android.app.Application
import android.content.Context
import android.os.PowerManager
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.core.app.ApplicationProvider
import network.columba.app.ui.R
import network.columba.app.rns.api.BackendCapabilities
import network.columba.app.rns.api.model.BatteryProfile
import network.columba.app.test.snapshotTree
import network.columba.app.test.withWindowHeightDp
import network.columba.app.ui.components.LocalCapabilities
import network.columba.app.ui.theme.ColumbaTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import network.columba.app.rns.api.R as RnsApiR

/**
 * Layer A for [BatteryOptimizationCard] (`.scratch/ui-extraction-harness/plan-harness.md` §2): the
 * accessibility tree of the real card over every seam it reads.
 *
 * The card has three seams and no ViewModel (`BatteryOptimizationCard.kt:60-79`): the four parameters
 * (`isExpanded`, `batteryProfile`, and the two callbacks), the ambient `LocalCapabilities` flag that
 * decides whether the in-app battery-profile picker exists at all, and the OS battery-optimization
 * exemption read through `BatteryOptimizationManager.isIgnoringBatteryOptimizations`. That exemption is
 * driven here through Robolectric's `PowerManager` shadow rather than a mock, so the production
 * `context.getSystemService(POWER_SERVICE)` lookup, the package-name argument and the
 * `Build.VERSION.SDK_INT >= M` gate are all really executed — which is also why the rule is
 * `createAndroidComposeRule<ComponentActivity>`: the shadow has to be set on the very `PowerManager`
 * instance `LocalContext.current` will hand the card, and that is the host activity's own.
 *
 * Every state pair matters separately because the card's colour, its leading icon, its body copy and
 * its whole set of touch targets change with them: exempted/restricted picks `secondaryContainer` vs
 * `errorContainer`, `CheckCircle` vs `Info`, and swaps one button pair for another; capability
 * `UNSUPPORTED` deletes the picker and its divider entirely (the python backend's layout). Those swaps
 * are exactly what a `:ui` extraction can regress silently, and no other layer pins the copy.
 *
 * Trees are captured inside [withWindowHeightDp] at [GOLDEN_WINDOW_HEIGHT_DP] so the whole card fits
 * the frame (plan §2.1 item 4): the card is a non-lazy `Column`, and only a frame this tall lets a
 * reviewer see that the recorded body is the card and not a viewport slice.
 *
 * Record mode follows the text-goldens convention: run the unit-test task with `-PrecordTexts` to
 * rewrite the files under `app/src/test/resources/semantics/`; compare runs must omit the flag
 * entirely (plan §7.0, vacuous-compare hazard).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class BatteryOptimizationCardSemanticsTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun collapsedCard_matchesSemanticsSnapshot() {
        renderCard(isExpanded = false)

        val tree = tree()
        assertTreeHasContent(
            tree,
            resText(R.string.settings_battery_title),
            resText(RnsApiR.string.battery_profile_balanced_name),
            resText(R.string.collapsible_card_expand),
        )
        assertTreeLacksContent(
            tree,
            resText(R.string.collapsible_card_collapse),
            resText(R.string.settings_battery_profile_hint),
            resText(RnsApiR.string.battery_profile_maximum_name),
            resText(RnsApiR.string.battery_profile_performance_name),
            resText(R.string.settings_battery_not_exempted_hint),
            resText(R.string.settings_battery_request_exemption),
            resText(R.string.settings_battery_open_manual),
        )
        assertSnapshot(
            "BatteryOptimizationCard-collapsed",
            "collapsed card at Balanced on a tuning-capable backend, OS-restricted: title, profile " +
                "subtitle and the expand chevron only, the animated body absent",
            tree,
        )
    }

    @Test
    fun expandedCardWhileRestricted_matchesSemanticsSnapshot() {
        renderCard()

        val tree = tree()
        assertTreeHasContent(
            tree,
            resText(R.string.settings_battery_title),
            resText(R.string.collapsible_card_collapse),
            resText(R.string.settings_battery_profile_hint),
            resText(RnsApiR.string.battery_profile_maximum_name),
            resText(RnsApiR.string.battery_profile_maximum_description),
            resText(RnsApiR.string.battery_profile_balanced_name),
            resText(RnsApiR.string.battery_profile_balanced_description),
            resText(RnsApiR.string.battery_profile_performance_name),
            resText(RnsApiR.string.battery_profile_performance_description),
            resText(R.string.settings_battery_not_exempted_hint),
            resText(R.string.settings_battery_request_exemption),
            resText(R.string.settings_battery_open_manual),
        )
        assertTreeLacksContent(
            tree,
            resText(R.string.collapsible_card_expand),
            resText(R.string.settings_battery_exempted_hint),
            resText(R.string.settings_battery_view_settings),
        )
        assertSnapshot(
            "BatteryOptimizationCard-expandedRestricted",
            "expanded card at Balanced on a tuning-capable backend while Android still optimizes the " +
                "app: picker hint, all three profile rows, and the request-exemption pair",
            tree,
        )
    }

    @Test
    fun expandedCardWhileExempted_matchesSemanticsSnapshot() {
        renderCard(exempted = true)

        val tree = tree()
        assertTreeHasContent(
            tree,
            resText(R.string.settings_battery_title),
            resText(R.string.collapsible_card_collapse),
            resText(R.string.settings_battery_profile_hint),
            resText(RnsApiR.string.battery_profile_balanced_name),
            resText(R.string.settings_battery_exempted_hint),
            resText(R.string.settings_battery_view_settings),
        )
        assertTreeLacksContent(
            tree,
            resText(R.string.settings_battery_not_exempted_hint),
            resText(R.string.settings_battery_request_exemption),
            resText(R.string.settings_battery_open_manual),
        )
        assertSnapshot(
            "BatteryOptimizationCard-expandedExempted",
            "expanded card at Balanced with the OS exemption already granted: the granted-status hint " +
                "and its single View Battery Settings action, no request-exemption pair",
            tree,
        )
    }

    @Test
    fun expandedCardOnBackendWithoutProfileTuning_matchesSemanticsSnapshot() {
        renderCard(caps = PYTHON_CAPS)

        val tree = tree()
        assertTreeHasContent(
            tree,
            resText(R.string.settings_battery_title),
            resText(RnsApiR.string.battery_profile_balanced_name),
            resText(R.string.collapsible_card_collapse),
            resText(R.string.settings_battery_not_exempted_hint),
            resText(R.string.settings_battery_request_exemption),
            resText(R.string.settings_battery_open_manual),
        )
        assertTreeLacksContent(
            tree,
            resText(R.string.settings_battery_profile_hint),
            resText(RnsApiR.string.battery_profile_maximum_name),
            resText(RnsApiR.string.battery_profile_maximum_description),
            resText(RnsApiR.string.battery_profile_balanced_description),
            resText(RnsApiR.string.battery_profile_performance_name),
            resText(RnsApiR.string.battery_profile_performance_description),
        )
        assertSnapshot(
            "BatteryOptimizationCard-withoutProfileTuning",
            "expanded card on a backend reporting batteryProfileTuning UNSUPPORTED: the header subtitle " +
                "survives but the picker, its hint and its divider are gone, the OS exemption " +
                "section unchanged",
            tree,
        )
    }

    @Test
    fun expandedCardAtPerformanceProfile_matchesSemanticsSnapshot() {
        renderCard(profile = BatteryProfile.PERFORMANCE)

        val tree = tree()
        assertTreeHasContent(
            tree,
            resText(R.string.settings_battery_title),
            resText(RnsApiR.string.battery_profile_performance_name),
            resText(RnsApiR.string.battery_profile_performance_description),
            resText(R.string.settings_battery_request_exemption),
        )
        assertSnapshot(
            "BatteryOptimizationCard-atPerformanceProfile",
            "expanded card with batteryProfile = PERFORMANCE on a tuning-capable backend, restricted: " +
                "the subtitle and the picker's selected row both track the parameter, marked selected " +
                "in the tree",
            tree,
        )
    }

    private fun tree(): String = composeRule.onAllNodes(isRoot())[0].snapshotTree()

    /**
     * Render the real card with [caps] republished over `LocalCapabilities` — the seam
     * `ColumbaNavigation` provides above the NavHost in production (`LocalCapabilities.kt:12-19`).
     *
     * [exempted] is installed before composition: the card's `LaunchedEffect` reads the exemption once
     * on first composition, so a shadow flipped afterwards would not be reflected.
     */
    private fun renderCard(
        isExpanded: Boolean = true,
        profile: BatteryProfile = BatteryProfile.BALANCED,
        caps: BackendCapabilities = KOTLIN_CAPS,
        exempted: Boolean = false,
    ) {
        setExemption(exempted)
        composeRule.setContent {
            ColumbaTheme {
                CompositionLocalProvider(LocalCapabilities provides caps) {
                    withWindowHeightDp(GOLDEN_WINDOW_HEIGHT_DP) {
                        BatteryOptimizationCard(
                            isExpanded = isExpanded,
                            onExpandedChange = {},
                            batteryProfile = profile,
                            onBatteryProfileChange = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
    }

    /**
     * The exemption flag as the card will read it: the host activity's own `PowerManager`, keyed by the
     * package name the production `isIgnoringBatteryOptimizations` passes.
     */
    private fun setExemption(exempted: Boolean) {
        val powerManager = composeRule.activity.getSystemService(Context.POWER_SERVICE) as PowerManager
        shadowOf(powerManager).setIgnoringBatteryOptimizations(composeRule.activity.packageName, exempted)
    }

    private fun resText(
        id: Int,
        vararg args: Any,
    ): String =
        ApplicationProvider
            .getApplicationContext<Application>()
            .getString(id, *args)

    /**
     * Guards against a snapshot that captured the wrong root: the tree must still name the [expected]
     * strings the state is supposed to expose, not just an empty scaffold.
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

    /**
     * Record-or-compare against `app/src/test/resources/semantics/<name>.txt`, header line included —
     * the `# <state>` line is part of the golden, so a re-record that changes the described state
     * changes the file byte-for-byte and shows up in review.
     */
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
        assertTrue(
            "Semantics snapshot '${file.path}' is ${file.length()} bytes: an empty golden compares " +
                "against nothing and passes vacuously. Delete the file and re-record.",
            file.length() > 0L,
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
        val cwd = File("").absoluteFile
        listOf("src/test/resources/semantics", "ui/src/test/resources/semantics")
            .map { File(cwd, it) }
            .firstOrNull { it.isDirectory }
            ?.let { return File(it, "$name.txt") }
        var dir = cwd
        while (!File(dir, "settings.gradle.kts").exists() && dir.parentFile != null) {
            dir = dir.parentFile
        }
        return File(dir, "ui/src/test/resources/semantics/$name.txt")
    }

    companion object {
        /** A kotlin-backend capability snapshot: the in-app battery profile knob exists. */
        private val KOTLIN_CAPS: BackendCapabilities =
            BackendCapabilities.UNKNOWN.copy(
                performance =
                    BackendCapabilities.UNKNOWN.performance.copy(
                        batteryProfileTuning = BackendCapabilities.Support.FULL,
                    ),
            )

        /** The python backend's snapshot: `batteryProfileTuning` UNSUPPORTED, as `PYTHON_CAPABILITIES` reports. */
        private val PYTHON_CAPS: BackendCapabilities = BackendCapabilities.UNKNOWN

        /** Tall enough that the whole card fits the frame, so the tree is the card, not a viewport slice. */
        private const val GOLDEN_WINDOW_HEIGHT_DP = 2400
    }
}
