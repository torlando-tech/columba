package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import network.columba.app.R
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotAllWindows
import network.columba.app.viewmodel.ApkSharingState
import network.columba.app.viewmodel.ApkSharingViewModel
import network.columba.app.viewmodel.SharingMode
import network.columba.app.viewmodel.UiMessage
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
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
 * Layer A of the UI extraction harness for [ApkSharingScreen]
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1): the accessibility tree of the whole
 * screen as committed text, one golden per top-level state the screen can be in.
 *
 * [ApkSharingScreenTest] asserts individual nodes exist ("the URL is displayed", "the hotspot
 * title is shown"). None of it can see a semantics regression: this screen's meaning lives
 * almost entirely in plain `Text` — the status icon passes `contentDescription = null`, so a
 * user with a screen reader learns WiFi vs. hotspot only from the header line, the two-step
 * hotspot flow only from its numbered `Text`s, and the credentials fallback only because it is
 * text at all. Renaming a header, dropping a numbered step, or letting the hotspot credentials
 * become a non-text element keeps every existing assertion green while making the feature
 * unusable without sight.
 *
 * The four goldens are the mutually exclusive `when` branches of `SharingSection`: starting,
 * error (with the hotspot fallback that the error state alone offers), WiFi running, hotspot
 * running. The alternative-sharing row (`Share via…`) surrounds all four and is pinned in each.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ApkSharingScreenSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    // The v1 `createComposeRule()` builds the composition context around an
    // UnconfinedTestDispatcher (isDispatchNeeded == false), so when `QrCodeImage` finishes
    // generating its bitmap on `Dispatchers.Default`, the coroutine that writes the bitmap
    // into snapshot state — and the recomposition that swap triggers, down to
    // `ViewRootImpl.requestLayout` — resume *inline on the Default worker thread*. Under
    // Robolectric that throws `ViewRootImpl$CalledFromWrongThreadException`, which CI hit
    // deterministically on `hotspotRunning_recordsTwoStepsWithCredentialsNotWifiSteps`
    // (three consecutive merge-to-main runs, 2026-12-08). Supplying a dispatch-needed
    // StandardTestDispatcher as the rule's effect context makes every resumption queue on
    // the test scheduler and drain on the main thread instead, matching production, where
    // the composition runs on AndroidUiDispatcher.Main and off-main resumptions dispatch.
    private val composeRule = createComposeRule(StandardTestDispatcher())

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    private fun resText(id: Int, vararg args: Any): String =
        ApplicationProvider.getApplicationContext<Application>().getString(id, *args)

    private fun render(state: ApkSharingState, qrCount: Int = 0) {
        val viewModel =
            mockk<ApkSharingViewModel>().apply {
                every { this@apply.state } returns MutableStateFlow(state)
                every { createShareIntent() } returns null
            }
        composeTestRule.setContent {
            ApkSharingScreen(
                onNavigateBack = {},
                viewModel = viewModel,
            )
        }
        composeTestRule.waitForIdle()
        // QrCodeImage generates its bitmaps on Dispatchers.Default, outside the Compose test
        // clock: waitForIdle reports "idle" while the spinners still run, so a loaded machine
        // snapshot would capture the not-yet-generated frames (Disabled card +
        // ProgressBarRangeInfo child) and drift against the golden. Wait for the real QRs.
        if (qrCount > 0) {
            composeTestRule.waitUntil(timeoutMillis = 10_000) {
                composeTestRule
                    .onAllNodes(
                        hasContentDescription(resText(R.string.qr_composables_qr_code)),
                        useUnmergedTree = true,
                    )
                    .fetchSemanticsNodes()
                    .size >= qrCount
            }
        }
    }

    @Test
    fun starting_recordsLoadingTreeWithoutQrOrCredentials() {
        render(ApkSharingState())

        val tree = screenTree()
        assertSemanticsSnapshot(
            name = "ApkSharingScreen-starting",
            state = "server not running, no error: 'starting server' wait text, WiFi header, alt-share row",
            tree = tree,
        )
        for (expected in STARTING_STRINGS) {
            assertTrue("screen node missing from the accessibility tree: $expected\n$tree", tree.contains(expected))
        }
        assertTrue(
            "the starting state must not advertise a QR code the user cannot scan yet:\n$tree",
            !tree.contains(resText(R.string.apk_sharing_scan_qr)),
        )
    }

    @Test
    fun error_recordsErrorCardAndHotspotFallback() {
        render(ApkSharingState(errorMessage = UiMessage.Raw("No WiFi connection detected.")))

        val tree = screenTree()
        assertSemanticsSnapshot(
            name = "ApkSharingScreen-error",
            state = "error with no shared mode: error card text plus the hotspot fallback action",
            tree = tree,
        )
        for (expected in ERROR_STRINGS) {
            assertTrue("screen node missing from the accessibility tree: $expected\n$tree", tree.contains(expected))
        }
    }

    @Test
    fun wifiRunning_recordsSingleQrWithUrlSizeAndFourSteps() {
        render(
            ApkSharingState(
                isServerRunning = true,
                downloadUrl = "http://192.168.1.100:8080",
                apkSizeBytes = 15_728_640,
                sharingMode = SharingMode.WIFI,
            ),
            qrCount = 1,
        )

        val tree = screenTree()
        assertSemanticsSnapshot(
            name = "ApkSharingScreen-wifiRunning",
            state = "WiFi server running: scan hint, download URL, APK size, four WiFi instruction steps",
            tree = tree,
        )
        for (expected in WIFI_RUNNING_STRINGS) {
            assertTrue("screen node missing from the accessibility tree: $expected\n$tree", tree.contains(expected))
        }
    }

    @Test
    fun hotspotRunning_recordsTwoStepsWithCredentialsNotWifiSteps() {
        render(
            ApkSharingState(
                isServerRunning = true,
                downloadUrl = "http://192.168.43.1:8080",
                sharingMode = SharingMode.HOTSPOT,
                hotspotSsid = "ColumbaShare",
                hotspotPassword = "hunter2hunter2",
            ),
            qrCount = 2,
        )

        val tree = screenTree()
        assertSemanticsSnapshot(
            name = "ApkSharingScreen-hotspotRunning",
            state = "hotspot running: two numbered steps, credentials fallback, three hotspot instructions",
            tree = tree,
        )
        for (expected in HOTSPOT_RUNNING_STRINGS) {
            assertTrue("screen node missing from the accessibility tree: $expected\n$tree", tree.contains(expected))
        }
        // The hotspot list is three steps; the WiFi-only "join the network" step must not appear
        // in it, or the user is told to join a network they are already on.
        assertTrue(
            "hotspot instructions must not carry the WiFi-only step:\n$tree",
            !tree.contains(resText(R.string.apk_sharing_instr_wifi_3)),
        )
    }

    /** The merged tree — what a screen reader actually walks. */
    private fun screenTree(): String = composeTestRule.snapshotAllWindows()

    private fun assertSemanticsSnapshot(
        name: String,
        state: String,
        tree: String,
    ) {
        val file = File(semanticsDir(), "$name.txt")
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
        while (dir.parentFile != null && !File(dir, "settings.gradle.kts").exists()) {
            dir = dir.parentFile
        }
        return File(dir, "app/src/test/resources/semantics")
    }

    private companion object {
        /** Screen title, the WiFi header naming the mode, the wait text, the alt-share row. */
        val STARTING_STRINGS =
            listOf(
                resTextStatic(R.string.settings_share_columba_title),
                resTextStatic(R.string.apk_sharing_via_wifi),
                resTextStatic(R.string.apk_sharing_starting_server),
                resTextStatic(R.string.apk_sharing_or_share),
                resTextStatic(R.string.apk_sharing_share_via),
            )

        /** Error text as rendered, plus the fallback action that rescues the whole feature. */
        val ERROR_STRINGS =
            listOf(
                "No WiFi connection detected.",
                resTextStatic(R.string.apk_sharing_no_wifi_hint),
                resTextStatic(R.string.apk_sharing_start_hotspot),
                resTextStatic(R.string.apk_sharing_share_via),
            )

        val WIFI_RUNNING_STRINGS =
            listOf(
                resTextStatic(R.string.apk_sharing_scan_qr),
                "http://192.168.1.100:8080",
                resTextStatic(R.string.apk_sharing_apk_size, 15.0),
                resTextStatic(R.string.apk_sharing_instructions),
                resTextStatic(R.string.apk_sharing_share_via),
            )

        val HOTSPOT_RUNNING_STRINGS =
            listOf(
                resTextStatic(R.string.apk_sharing_via_hotspot),
                "http://192.168.43.1:8080",
                resTextStatic(R.string.apk_sharing_step_connect_hotspot),
                resTextStatic(R.string.apk_sharing_step_download),
                resTextStatic(R.string.apk_sharing_instr_hotspot_1),
            )

        /**
         * Companion objects are initialized before the rule provides an activity, so these
         * labels are resolved from the application Robolectric builds for the class.
         */
        fun resTextStatic(id: Int, vararg args: Any): String =
            androidx.test.core.app.ApplicationProvider
                .getApplicationContext<Application>()
                .getString(id, *args)
    }
}
