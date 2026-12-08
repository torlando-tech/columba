package network.columba.app.ui.screens

import android.app.Application
import android.widget.FrameLayout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.viewinterop.AndroidView
import androidx.test.core.app.ApplicationProvider
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import java.io.File
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.R
import network.columba.app.data.model.MapStylePreference
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.assertHarnessWindowFitsViewport
import network.columba.app.test.assertWithinWindow
import network.columba.app.test.withPhoneWindow
import network.columba.app.viewmodel.MapState
import network.columba.app.viewmodel.MapViewModel
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.rules.RuleChain

/**
 * Shared harness fixture for the real [MapScreen] (issues 082 / 181): renders the
 * production composable over a strictly-stubbed [MapViewModel] seam and injects an
 * inert [FrameLayout] as the map host. MapLibre's native runtime does not exist on
 * the JVM (see `.scratch/ui-extraction-harness/findings/
 * map-screen-maplibre-native-unrenderable.md`), so the default MapLibre host is the
 * one production boundary the harness must replace; everything above the seam —
 * top bar, FABs, sheets, hint card, scale bar — is the real screen.
 */
abstract class MapScreenHarnessFixture {
    protected val registerActivityRule = RegisterComponentActivityRule()
    protected val composeRule: ComposeContentTestRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    protected fun resText(id: Int): String =
        ApplicationProvider.getApplicationContext<Application>().getString(id)

    /**
     * A [MapViewModel] strictly stubbed for every member the real MapScreen touches
     * while composed (state flows + the polling-ownership callback); nothing relaxed.
     */
    protected fun mapViewModel(state: MapState): MapViewModel =
        mockk<MapViewModel>().apply {
            every { this@apply.state } returns MutableStateFlow(state)
            every { contacts } returns MutableStateFlow(emptyList())
            every { locationSharingMessage } returns MutableSharedFlow()
            every { filteredInterfaceMarkers } returns MutableStateFlow(emptyList())
            every { pendingFocusContact } returns MutableStateFlow<String?>(null)
            every { mapStylePreference } returns MutableStateFlow(MapStylePreference.AUTO)
            every { setPollingOwnerResumed(any(), any()) } just Runs
            every { onPermissionResult(any()) } just Runs
        }

    /**
     * Renders the real MapScreen over [state] with the inert map host.
     * [beforeContent] wraps the screen inside the composition (window frames,
     * font scale) without touching the screen under test.
     */
    protected fun renderMapScreen(
        state: MapState,
        permissionCardDismissed: Boolean = false,
        windowWidthDp: Int? = null,
        windowHeightDp: Int? = null,
        beforeContent: @Composable (@Composable () -> Unit) -> Unit = { it() },
    ) {
        check((windowWidthDp == null) == (windowHeightDp == null)) {
            "windowWidthDp and windowHeightDp must be set together"
        }
        composeRule.setContent {
            MaterialTheme {
                val screen: @Composable () -> Unit = {
                    MapScreen(
                        viewModel = mapViewModel(state),
                        onNavigateToConversation = {},
                        onNavigateToOfflineMaps = {},
                        onNavigateToRNodeWizardWithParams = { _, _, _, _ -> },
                        onPermissionSheetDismissed = {},
                        permissionCardDismissed = permissionCardDismissed,
                        onPermissionCardDismissed = {},
                        mapHost = {
                            AndroidView(
                                factory = { ctx -> FrameLayout(ctx) },
                                modifier = Modifier.fillMaxSize(),
                            )
                        },
                    )
                }
                if (windowWidthDp != null && windowHeightDp != null) {
                    withPhoneWindow(windowWidthDp, windowHeightDp) {
                        beforeContent { screen() }
                    }
                } else {
                    beforeContent { screen() }
                }
            }
        }
        composeRule.waitForIdle()
        if (windowWidthDp != null && windowHeightDp != null) {
            // Certify the frame before any containment claim: `requiredSize` draws the
            // window even when the host viewport is smaller, and an oversized frame
            // would make off-screen controls count as inside the window.
            composeRule.assertHarnessWindowFitsViewport(windowWidthDp, windowHeightDp)
        }
    }

    /**
     * Layer-C contract: every primary map action sits inside the visible window —
     * the layers top-bar button and the three bottom-anchored controls.
     */
    protected fun assertPrimaryActionsReachable() {
        assertWithinWindow(composeRule.onNodeWithContentDescription(resText(R.string.map_layers)))
        assertWithinWindow(composeRule.onNodeWithContentDescription(resText(R.string.map_offline_maps)))
        assertWithinWindow(composeRule.onNodeWithContentDescription(resText(R.string.map_my_location)))
        // The ExtendedFAB's label sits in an unmerged semantics node (the icon is
        // its merge boundary), so reach it through the unmerged tree.
        assertWithinWindow(
            composeRule.onNodeWithText(resText(R.string.map_share_location), useUnmergedTree = true),
        )
    }

    protected fun assertSemanticsSnapshot(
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
}
