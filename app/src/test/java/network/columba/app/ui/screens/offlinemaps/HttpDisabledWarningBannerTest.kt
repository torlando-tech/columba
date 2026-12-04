package network.columba.app.ui.screens.offlinemaps

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertCount
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodes
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import network.columba.app.R
import network.columba.app.test.RegisterComponentActivityRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B (interaction contract) for [HttpDisabledWarningBanner], mounted alone rather than inside
 * the offline-map download wizard (issue 165, `plan-harness.md` §1).
 *
 * `OfflineMapsScreenTest` / `OfflineMapDownloadScreenTest` exercise the wizard around this banner,
 * but nothing pinned the banner's own two promises: that it explains *both* what is missing and
 * what the fix costs (title and body, or a user dismisses it as a generic error), and that its one
 * button calls back with no argument at all — the enable action carries no payload, so the only
 * observable contract is that a tap reaches the caller exactly once per tap and that nothing else
 * in the banner is tappable enough to fire it by accident.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class HttpDisabledWarningBannerTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    /** Recorder lambda in place of a mock: the banner hands back nothing but the fact of a tap. */
    private var enableTaps = 0

    @Test
    fun theBannerNamesTheMissingTransportAndTheFix() {
        mountBanner()

        composeRule.onNodeWithText(resText(R.string.offline_map_download_http_required_title)).assertIsDisplayed()
        composeRule.onNodeWithText(resText(R.string.offline_map_download_http_required_body)).assertIsDisplayed()
        composeRule.onNodeWithText(resText(R.string.offline_map_download_enable)).assertIsDisplayed()
        assertEquals("reading the banner must not enable anything", 0, enableTaps)
    }

    @Test
    fun theEnableButtonIsTheOnlyAffordanceInTheBanner() {
        mountBanner()

        composeRule.onAllNodes(hasClickAction()).assertCount(1)
    }

    @Test
    fun tappingEnable_asksTheCallerToTurnHttpOnOncePerTap() {
        mountBanner()

        composeRule.onNodeWithText(resText(R.string.offline_map_download_enable)).performClick()
        composeRule.waitForIdle()
        assertEquals(1, enableTaps)

        composeRule.onNodeWithText(resText(R.string.offline_map_download_enable)).performClick()
        composeRule.waitForIdle()
        assertEquals(
            "the second tap must re-ask rather than be swallowed, since a failed enable leaves " +
                "the banner on screen",
            2,
            enableTaps,
        )
    }

    @Test
    fun tappingTheWarningTextEnablesNothing() {
        mountBanner()

        composeRule.onNodeWithText(resText(R.string.offline_map_download_http_required_title)).performClick()
        composeRule.waitForIdle()

        assertEquals(
            "only the button enables; the card and its copy must not react to a tap",
            0,
            enableTaps,
        )
    }

    private fun mountBanner() {
        composeRule.setContent {
            MaterialTheme {
                HttpDisabledWarningBanner(onEnableHttp = { enableTaps++ })
            }
        }
        composeRule.waitForIdle()
    }

    private fun resText(id: Int): String = ApplicationProvider.getApplicationContext<Application>().getString(id)
}
