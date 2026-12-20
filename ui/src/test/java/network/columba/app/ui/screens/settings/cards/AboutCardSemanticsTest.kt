package network.columba.app.ui.screens.settings.cards

import android.app.Application
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import network.columba.app.ui.R
import network.columba.app.service.AppUpdateResult
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotTree
import network.columba.app.test.withWindowHeightDp
import network.columba.app.ui.theme.ColumbaTheme
import network.columba.app.util.SystemInfo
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
 * Layer A for [AboutCard] (`.scratch/ui-extraction-harness/plan-harness.md` §2): the accessibility
 * tree of the real card over its plain-data seam — expansion, the `SystemInfo` value object, the
 * `AppUpdateResult` union and the pre-release flag — for every state the About screen can put it in.
 *
 * The card takes no ViewModel and reads no ambient capability (`AboutCard.kt:42-53`): everything it
 * renders is a parameter, so each golden is produced by pinning parameters and nothing else. That is
 * also what makes this card worth a full tree: the version rows, the four protocol rows and the
 * identity row are the strings a `:ui` extraction could silently reformat, drop, or re-order.
 *
 * The trees are single-window (`onAllNodes(isRoot())[0]`), not [snapshotAllWindows][network.columba.app.test.snapshotAllWindows]:
 * the card hosts no dialog or sheet, and its update result is a row in its own body.
 *
 * Each tree is captured inside [withWindowHeightDp] at [GOLDEN_WINDOW_HEIGHT_DP] so the whole card
 * fits the frame: an overflowing tree prints the same nodes either way, but only a frame this tall
 * lets `assertIsDisplayed`-style follow-ups and a reviewer's eye agree about what the card contains
 * (plan §2.1 item 4).
 *
 * Record mode follows the text-goldens convention: run the unit-test task with `-PrecordTexts` to
 * rewrite the files under `ui/src/test/resources/semantics/` instead of asserting; compare runs must
 * omit the flag entirely.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class AboutCardSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun expandedCardWithFullSystemInfo_matchesSemanticsSnapshot() {
        renderCard()

        val tree = tree()
        assertTreeHasContent(
            tree,
            resText(R.string.about_title),
            resText(R.string.about_logo_cd),
            resText(R.string.about_app_name),
            resText(R.string.about_app_information),
            APP_VERSION,
            BUILD_CODE.toString(),
            TITLECASED_BUILD_TYPE,
            GIT_COMMIT,
            resText(R.string.about_device_information),
            DEVICE_MODEL,
            resText(R.string.about_protocol_versions),
            resText(R.string.about_reticulum),
            RETICULUM_VERSION,
            resText(R.string.about_lxmf),
            LXMF_VERSION,
            resText(R.string.about_ble_reticulum),
            BLE_VERSION,
            resText(R.string.about_lxst),
            LXST_VERSION,
            resText(R.string.about_identity),
            IDENTITY_HASH,
            resText(R.string.about_links_resources),
            resText(R.string.about_github_repository),
            resText(R.string.about_report_issue),
            resText(R.string.about_reticulum_link),
            resText(R.string.about_license),
            resText(R.string.about_view_license),
            resText(R.string.about_built_with),
            resText(R.string.about_attr_reticulum),
            resText(R.string.about_attr_compose),
            resText(R.string.about_updates),
            resText(R.string.about_include_prereleases),
            resText(R.string.about_check_for_updates),
            resText(R.string.about_copy_system_info),
            resText(R.string.about_report_bug),
            resText(R.string.collapsible_card_collapse),
        )
        assertTreeLacksContent(
            tree,
            resText(R.string.collapsible_card_expand),
            resText(R.string.about_up_to_date, APP_VERSION),
            resText(R.string.about_update_available, NEW_TAG),
            resText(R.string.update_no_releases),
        )
        assertSnapshot(
            "AboutCard-expanded",
            "expanded card with a full SystemInfo and an idle updater: every info row, link, legal line, " +
                "the pre-release switch off, and the three action buttons",
            tree,
        )
    }

    @Test
    fun collapsedCard_matchesSemanticsSnapshot() {
        renderCard(isExpanded = false)

        val tree = tree()
        assertTreeHasContent(
            tree,
            resText(R.string.about_title),
            resText(R.string.collapsible_card_expand),
        )
        assertTreeLacksContent(
            tree,
            resText(R.string.collapsible_card_collapse),
            resText(R.string.about_logo_cd),
            resText(R.string.about_app_name),
            APP_VERSION,
            resText(R.string.about_copy_system_info),
            resText(R.string.about_report_bug),
        )
        assertSnapshot(
            "AboutCard-collapsed",
            "collapsed card: header title and the expand chevron only, the animated body absent",
            tree,
        )
    }

    @Test
    fun cardWithoutProtocolVersionsOrIdentity_matchesSemanticsSnapshot() {
        renderCard(systemInfo = sparseSystemInfo)

        val tree = tree()
        assertTreeHasContent(
            tree,
            resText(R.string.about_app_information),
            SPARSE_VERSION,
            resText(R.string.about_device_information),
            resText(R.string.about_protocol_versions),
            resText(R.string.about_links_resources),
            resText(R.string.about_copy_system_info),
        )
        // `Reticulum` and `LXMF` also appear inside the unconditional attribution lines, so those two
        // are required absent as whole semantics nodes; a flat substring would always hit.
        assertTreeLacksExactText(
            tree,
            resText(R.string.about_reticulum),
            resText(R.string.about_lxmf),
        )
        assertTreeLacksContent(
            tree,
            resText(R.string.about_ble_reticulum),
            resText(R.string.about_lxst),
            resText(R.string.about_identity),
            resText(R.string.about_identity_hash),
            IDENTITY_HASH,
            APP_VERSION,
        )
        assertSnapshot(
            "AboutCard-withoutProtocolVersionsOrIdentity",
            "release build with no protocol probes and no identity: app and device rows, empty protocol " +
                "section, no Identity section at all",
            tree,
        )
    }

    @Test
    fun cardWithPrereleaseUpdatesEnabled_matchesSemanticsSnapshot() {
        renderCard(includePrereleaseUpdates = true)

        val tree = tree()
        assertTreeHasContent(
            tree,
            resText(R.string.about_include_prereleases),
            resText(R.string.about_check_for_updates),
        )
        assertSnapshot(
            "AboutCard-prereleaseUpdatesEnabled",
            "pre-release switch engaged: the same updates section with the toggle in its on state",
            tree,
        )
    }

    @Test
    fun cardWhileCheckingForUpdates_matchesSemanticsSnapshot() {
        renderCard(updateCheckResult = AppUpdateResult.Checking, settleToIdle = false)

        val tree = tree()
        assertTreeHasContent(
            tree,
            resText(R.string.about_check_for_updates),
        )
        assertTreeLacksContent(
            tree,
            resText(R.string.about_up_to_date, APP_VERSION),
            resText(R.string.about_update_available, NEW_TAG),
            resText(R.string.about_view_release),
        )
        assertSnapshot(
            "AboutCard-checkingForUpdates",
            "update check in flight: the check button still labelled as such and no result row",
            tree,
        )
    }

    @Test
    fun cardWithUpToDateResult_matchesSemanticsSnapshot() {
        renderCard(updateCheckResult = AppUpdateResult.UpToDate(APP_VERSION))

        val tree = tree()
        assertTreeHasContent(tree, resText(R.string.about_up_to_date, APP_VERSION))
        assertTreeLacksContent(
            tree,
            resText(R.string.about_update_available, NEW_TAG),
            resText(R.string.about_view_release),
            resText(R.string.update_no_releases),
        )
        assertSnapshot(
            "AboutCard-upToDate",
            "updater reports current: the version-stamped up-to-date line under the check button",
            tree,
        )
    }

    @Test
    fun cardWithUpdateAvailable_matchesSemanticsSnapshot() {
        renderCard(
            updateCheckResult =
                AppUpdateResult.UpdateAvailable(
                    currentVersion = APP_VERSION,
                    tagName = NEW_TAG,
                    htmlUrl = RELEASE_URL,
                    isPrerelease = true,
                ),
        )

        val tree = tree()
        assertTreeHasContent(
            tree,
            resText(R.string.about_update_available, NEW_TAG),
            resText(R.string.about_view_release),
        )
        assertTreeLacksContent(tree, resText(R.string.about_up_to_date, APP_VERSION))
        assertSnapshot(
            "AboutCard-updateAvailable",
            "newer release found: the tagged update line beside its View Release action",
            tree,
        )
    }

    @Test
    fun cardWithUpdateError_matchesSemanticsSnapshot() {
        renderCard(updateCheckResult = AppUpdateResult.Error(UiMessage.Text(R.string.update_no_releases)))

        val tree = tree()
        assertTreeHasContent(tree, resText(R.string.update_no_releases))
        assertTreeLacksContent(
            tree,
            resText(R.string.about_up_to_date, APP_VERSION),
            resText(R.string.about_view_release),
        )
        assertSnapshot(
            "AboutCard-updateError",
            "updater failed: the resolved UiMessage text as the result row, with no release action",
            tree,
        )
    }

    private fun tree(): String = composeRule.onAllNodes(isRoot())[0].snapshotTree()

    private fun renderCard(
        isExpanded: Boolean = true,
        systemInfo: SystemInfo = fullSystemInfo,
        updateCheckResult: AppUpdateResult = AppUpdateResult.Idle,
        includePrereleaseUpdates: Boolean = false,
        settleToIdle: Boolean = true,
    ) {
        // The indeterminate `CircularProgressIndicator` of the Checking state never idles, so that
        // one state is settled by hand instead of with waitForIdle (plan §2.1 item 5).
        if (!settleToIdle) {
            composeRule.mainClock.autoAdvance = false
        }
        composeRule.setContent {
            ColumbaTheme {
                withWindowHeightDp(GOLDEN_WINDOW_HEIGHT_DP) {
                    AboutCard(
                        isExpanded = isExpanded,
                        onExpandedChange = {},
                        systemInfo = systemInfo,
                        onCopySystemInfo = {},
                        onReportBug = {},
                        updateCheckResult = updateCheckResult,
                        includePrereleaseUpdates = includePrereleaseUpdates,
                        onCheckForUpdates = {},
                        onSetIncludePrereleaseUpdates = {},
                                copyrightYear = "2026",
                    )
                }
            }
        }
        if (settleToIdle) {
            composeRule.waitForIdle()
        } else {
            repeat(FRAMES_WITHOUT_IDLE) { composeRule.mainClock.advanceTimeByFrame() }
        }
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
     * Absence of a semantics node whose entire `Text` property is this string (`Text = '[Reticulum]'`).
     * [assertTreeLacksContent] reads the tree as one blob, which is right for a value nothing else
     * spells and wrong for a word that also occurs inside a longer, always-present label.
     */
    private fun assertTreeLacksExactText(
        tree: String,
        vararg forbidden: String,
    ) {
        val present = forbidden.filter { tree.contains("Text = '[$it]'") }
        assertTrue(
            "Semantics snapshot must not carry a node whose whole text is $present; the captured tree " +
                "was:\n$tree",
            present.isEmpty(),
        )
    }

    /**
     * Record-or-compare against `ui/src/test/resources/semantics/<name>.txt`, header line included —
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
        var dir = File("").absoluteFile
        while (!File(dir, "settings.gradle.kts").exists() && dir.parentFile != null) {
            dir = dir.parentFile
        }
        // Module-aware: this test lives in :ui, so its goldens live in :ui's test
        // resources; the bare-module spelling covers a test task whose working
        // dir is the module dir, the "ui/" spelling one whose dir is the repo root.
        listOf("src/test/resources/semantics", "ui/src/test/resources/semantics")
            .map { File(dir, it) }
            .firstOrNull { it.isDirectory }
            ?.let { return File(it, "$name.txt") }
        return File(dir, "ui/src/test/resources/semantics/$name.txt")
    }

    private val fullSystemInfo =
        SystemInfo(
            appVersion = APP_VERSION,
            appBuildCode = BUILD_CODE,
            buildType = BUILD_TYPE,
            gitCommitHash = GIT_COMMIT,
            buildDate = BUILD_DATE,
            androidVersion = ANDROID_VERSION,
            apiLevel = API_LEVEL,
            deviceModel = DEVICE_MODEL,
            manufacturer = MANUFACTURER,
            identityHash = IDENTITY_HASH,
            reticulumVersion = RETICULUM_VERSION,
            lxmfVersion = LXMF_VERSION,
            bleReticulumVersion = BLE_VERSION,
            lxstVersion = LXST_VERSION,
        )

    /** A release build whose protocol probes all came back empty and which has no identity yet. */
    private val sparseSystemInfo =
        SystemInfo(
            appVersion = SPARSE_VERSION,
            appBuildCode = BUILD_CODE,
            buildType = "release",
            gitCommitHash = GIT_COMMIT,
            buildDate = BUILD_DATE,
            androidVersion = ANDROID_VERSION,
            apiLevel = API_LEVEL,
            deviceModel = DEVICE_MODEL,
            manufacturer = MANUFACTURER,
            identityHash = null,
            reticulumVersion = null,
            lxmfVersion = null,
            bleReticulumVersion = null,
        )

    companion object {
        private const val APP_VERSION = "3.0.7"
        private const val SPARSE_VERSION = "3.0.1"
        private const val BUILD_CODE = 30007
        private const val BUILD_TYPE = "debug"
        private const val TITLECASED_BUILD_TYPE = "Debug"
        private const val GIT_COMMIT = "abc1234"
        private const val BUILD_DATE = "2025-01-16 10:30"
        private const val ANDROID_VERSION = "14"
        private const val API_LEVEL = 34
        private const val DEVICE_MODEL = "Pixel 7"
        private const val MANUFACTURER = "Google"
        private const val IDENTITY_HASH = "a1b2c3d4e5f6"
        private const val RETICULUM_VERSION = "1.0.4"
        private const val LXMF_VERSION = "0.9.2"
        private const val BLE_VERSION = "0.2.2"
        private const val LXST_VERSION = "0.1.3"
        private const val NEW_TAG = "v3.0.8"
        private const val RELEASE_URL = "https://example.invalid/releases/v3.0.8"

        /** Tall enough that the whole card fits the frame, so the tree is the card, not a viewport slice. */
        private const val GOLDEN_WINDOW_HEIGHT_DP = 2400

        private const val FRAMES_WITHOUT_IDLE = 3
    }
}
