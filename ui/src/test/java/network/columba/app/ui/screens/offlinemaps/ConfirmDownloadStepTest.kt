package network.columba.app.ui.screens.offlinemaps

import android.app.Application
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import network.columba.app.ui.R
import network.columba.app.test.RegisterComponentActivityRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.abs

/**
 * Layer B (interaction contract) for [ConfirmDownloadStep] (issue 164, `plan-harness.md` §1).
 *
 * The wizard's last screen is where the user signs off on a download, so two contracts there are
 * worth pinning separately. The summary is five positional `SummaryRow(label, value)` calls: a
 * value that lands on the wrong row still *looks* plausible, and no text-only assertion can see it,
 * so the pairs below are checked geometrically — a value must sit on its own label's line and to the
 * right of it. The action is guarded by `name.isNotBlank() && httpEnabled`, which the screen-level
 * test only ever mounts rather than exercises as a pair: a blank-but-not-empty name must keep it
 * disabled, and a perfect name must still not start a download while the HTTP source is off.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ConfirmDownloadStepTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private val name = mutableStateOf("")
    private val httpEnabled = mutableStateOf(true)

    private val nameReports = mutableListOf<String>()
    private var enableHttpCount = 0
    private var startCount = 0
    private var backCount = 0

    @Test
    fun everySummaryRowPairsItsOwnLabelWithValue() {
        render(initialName = "Home map")

        assertPair(
            resText(R.string.offline_map_download_summary_location),
            "60.1235, -11.6543",
        )
        assertPair(resText(R.string.offline_map_download_summary_radius), "25 km")
        assertPair(resText(R.string.offline_map_download_summary_zoom_range), "3 - 12")
        assertPair(resText(R.string.offline_map_download_summary_tiles), "1500")
        assertPair(resText(R.string.offline_map_download_summary_estimated_size), "~1.2 GB")
    }

    @Test
    fun theDownloadWaitsForANameAndThenStartsExactlyOnce() {
        render(initialName = "")

        composeRule.onNodeWithText(DOWNLOAD_LABEL).assertIsNotEnabled()

        composeRule
            .onNodeWithText(resText(R.string.offline_map_download_region_name_label))
            .performTextInput("Trail")

        composeRule.onNodeWithText(DOWNLOAD_LABEL).assertIsEnabled()
        composeRule.onNodeWithText(DOWNLOAD_LABEL).performScrollTo().performClick()

        assertEquals(listOf("Trail"), nameReports)
        assertEquals(1, startCount)
        assertEquals("Starting a download must not also walk back", 0, backCount)
    }

    @Test
    fun aNameAloneCannotStartADownloadWhileTheHttpSourceIsOff() {
        render(initialName = "Trail", http = false)

        composeRule.onNodeWithText(DOWNLOAD_LABEL).assertIsNotEnabled()
        composeRule
            .onNodeWithText(resText(R.string.offline_map_download_http_required_title))
            .assertIsDisplayed()

        composeRule
            .onNodeWithText(resText(R.string.offline_map_download_enable))
            .performScrollTo()
            .performClick()
        assertEquals(1, enableHttpCount)

        httpEnabled.value = true
        composeRule.waitForIdle()

        composeRule.onNodeWithText(DOWNLOAD_LABEL).assertIsEnabled()
        composeRule.onNodeWithText(DOWNLOAD_LABEL).performScrollTo().performClick()
        assertEquals(1, startCount)
    }

    @Test
    fun aNameOfNothingButSpacesIsNotAName() {
        render(initialName = "   ")

        composeRule.onNodeWithText(DOWNLOAD_LABEL).assertIsNotEnabled()
        composeRule.onNodeWithText(DOWNLOAD_LABEL).performScrollTo().performClick()
        assertEquals(0, startCount)
    }

    @Test
    fun backWalksAwayWithoutStartingTheDownload() {
        render(initialName = "Home map")

        composeRule.onNodeWithText(resText(R.string.offline_map_download_back)).performScrollTo().performClick()

        assertEquals(1, backCount)
        assertEquals("Walking away must never start a download", 0, startCount)
        assertEquals(0, enableHttpCount)
    }

    /**
     * The summary is five positional `(label, value)` calls, so a value printed on someone else's
     * line — or on the wrong side of its own label — is the failure this catches.
     */
    private fun assertPair(
        label: String,
        value: String,
    ) {
        composeRule.onNodeWithText(label).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(value).assertIsDisplayed()
        val labelBounds = bounds(composeRule.onNodeWithText(label))
        val valueBounds = bounds(composeRule.onNodeWithText(value))

        assertTrue(
            "'$value' must share '$label' the line; centres were ${valueBounds.center.y} and ${labelBounds.center.y}",
            abs(valueBounds.center.y - labelBounds.center.y) <= ROW_TOLERANCE_PX,
        )
        assertTrue(
            "'$value' must sit right of its label '$label' ($labelBounds); got $valueBounds",
            valueBounds.left >= labelBounds.right - ROW_TOLERANCE_PX,
        )
    }

    private fun bounds(node: SemanticsNodeInteraction): Rect = node.fetchSemanticsNode().boundsInRoot

    private fun render(
        initialName: String = "",
        http: Boolean = true,
    ) {
        name.value = initialName
        httpEnabled.value = http
        composeRule.setContent {
            ConfirmDownloadStep(
                latitude = LATITUDE,
                longitude = LONGITUDE,
                radiusKm = RADIUS_KM,
                minZoom = MIN_ZOOM,
                maxZoom = MAX_ZOOM,
                estimatedTileCount = TILE_COUNT,
                estimatedSize = ESTIMATED_SIZE,
                name = name.value,
                httpEnabled = httpEnabled.value,
                onNameChange = {
                    name.value = it
                    nameReports += it
                },
                onEnableHttp = { enableHttpCount++ },
                onStartDownload = { startCount++ },
                onBack = { backCount++ },
            )
        }
        composeRule.waitForIdle()
    }

    private fun resText(
        id: Int,
        vararg args: Any,
    ): String = ApplicationProvider.getApplicationContext<Application>().getString(id, *args)

    private companion object {
        const val LATITUDE = 60.12345678
        const val LONGITUDE = -11.65432
        const val RADIUS_KM = 25
        const val MIN_ZOOM = 3
        const val MAX_ZOOM = 12
        const val TILE_COUNT = 1_500L
        const val ESTIMATED_SIZE = "1.2 GB"
        const val DOWNLOAD_LABEL = "Download"
        const val ROW_TOLERANCE_PX = 4f
    }
}
