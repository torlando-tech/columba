package network.columba.app.ui.screens.offlinemaps

import android.app.Application
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasProgressBarRangeInfo
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import network.columba.app.R
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.viewmodel.RadiusOption
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B (interaction contract) for [RadiusSelectionStep] (issue 164, `plan-harness.md` §1).
 *
 * The screen-level test for this step already shows that every radius option, the zoom section and
 * the estimate card are on screen, and that Back/Next fire. What it never does is report *which*
 * option was picked, so the whole selection contract — tapping "100 km" must report `HUGE` and move
 * the radio to that row — is open. Same for the two zoom sliders, which are indistinguishable in the
 * accessibility tree: the only thing telling them apart is position, and the only thing telling a
 * swapped call site apart is that the min slider must report the max it was handed (and vice versa).
 * The estimate card's tile count is a plural resource, so its singular/plural split and the "~" the
 * size is quoted with are pinned here as well.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class RadiusSelectionStepTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private val radius = mutableStateOf(RadiusOption.MEDIUM)
    private val minZoom = mutableStateOf(0)
    private val maxZoom = mutableStateOf(14)
    private val tiles = mutableStateOf(1L)
    private val estimatedSize = mutableStateOf("38 MB")

    private val radiusReports = mutableListOf<RadiusOption>()
    private val zoomReports = mutableListOf<Pair<Int, Int>>()
    private var nextCount = 0
    private var backCount = 0

    @Test
    fun tappingAnOptionReportsThatOptionAndMovesTheSelectionToIt() {
        render(initialRadius = RadiusOption.MEDIUM)

        composeRule.onNodeWithText(RadiusOption.HUGE.label).performScrollTo().performClick()

        assertEquals(listOf(RadiusOption.HUGE), radiusReports)
        composeRule
            .onAllNodes(hasText(RadiusOption.HUGE.label).and(SELECTED))
            .assertCountEquals(1)
        RadiusOption.entries
            .filter { it != RadiusOption.HUGE }
            .forEach { other ->
                composeRule.onAllNodes(hasText(other.label).and(SELECTED)).assertCountEquals(0)
            }
    }

    @Test
    fun choosingARadiusTouchesNoOtherCallback() {
        render(initialRadius = RadiusOption.SMALL)

        composeRule.onNodeWithText(RadiusOption.LARGE.label).performScrollTo().performClick()

        assertEquals(0, nextCount)
        assertEquals(0, backCount)
        assertTrue("Choosing a radius must not move the zoom range, got $zoomReports", zoomReports.isEmpty())
    }

    @Test
    fun theZoomLabelsReportTheRangeTheStepWasGivenAndNotItsMirror() {
        render(initialMinZoom = 3, initialMaxZoom = 12)

        composeRule
            .onNodeWithText(resText(R.string.offline_map_download_min_zoom, MIN_ZOOM))
            .performScrollTo()
            .assertIsDisplayed()
        composeRule
            .onNodeWithText(resText(R.string.offline_map_download_max_zoom, MAX_ZOOM))
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithText(resText(R.string.offline_map_download_min_zoom, MAX_ZOOM)).assertDoesNotExist()
        composeRule.onNodeWithText(resText(R.string.offline_map_download_max_zoom, MIN_ZOOM)).assertDoesNotExist()
    }

    @Test
    fun eachSliderMovesItsOwnZoomAndCarriesTheOtherOneThrough() {
        render(initialMinZoom = MIN_ZOOM, initialMaxZoom = MAX_ZOOM)

        assertEquals(
            "The step must carry exactly a min and a max slider",
            2,
            composeRule
                .onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo))
                .fetchSemanticsNodes()
                .size,
        )

        zoomSlider(MIN_ZOOM).performSemanticsAction(SemanticsActions.SetProgress) { it.invoke(MOVED_MIN_ZOOM) }
        composeRule.waitForIdle()
        assertEquals(
            "The min slider must report the max it was given, unchanged",
            MOVED_MIN_ZOOM.toInt() to MAX_ZOOM,
            zoomReports.last(),
        )
        composeRule
            .onNodeWithText(resText(R.string.offline_map_download_min_zoom, MOVED_MIN_ZOOM.toInt()))
            .performScrollTo()
            .assertIsDisplayed()

        zoomSlider(MAX_ZOOM).performSemanticsAction(SemanticsActions.SetProgress) { it.invoke(MOVED_MAX_ZOOM) }
        composeRule.waitForIdle()
        assertEquals(
            "The max slider must report the min as it now stands",
            MOVED_MIN_ZOOM.toInt() to MOVED_MAX_ZOOM.toInt(),
            zoomReports.last(),
        )
        composeRule
            .onNodeWithText(resText(R.string.offline_map_download_max_zoom, MOVED_MAX_ZOOM.toInt()))
            .performScrollTo()
            .assertIsDisplayed()
    }

    /**
     * The two sliders publish no label, and their nodes carry no usable bounds, so each is addressed
     * by the zoom it currently shows — which is also what makes a swapped call site visible.
     */
    private fun zoomSlider(currentZoom: Int): SemanticsNodeInteraction =
        composeRule.onNode(
            hasProgressBarRangeInfo(
                ProgressBarRangeInfo(
                    current = currentZoom.toFloat(),
                    range = ZOOM_SLIDER_RANGE,
                    steps = ZOOM_SLIDER_STEPS,
                ),
            ),
        )

    @Test
    fun theEstimateCardCountsTilesInWordsAndQuotesTheSize() {
        render(tileCount = 1L, sizeText = "38 MB")

        composeRule
            .onNodeWithText(resPlural(R.plurals.offline_map_download_tiles, 1, 1))
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithText("~38 MB").performScrollTo().assertIsDisplayed()

        tiles.value = 1_500L
        estimatedSize.value = "1.2 GB"
        composeRule.waitForIdle()

        composeRule
            .onNodeWithText(resPlural(R.plurals.offline_map_download_tiles, 1_500, 1_500))
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithText("~1.2 GB").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("1 tile").assertDoesNotExist()
    }

    @Test
    fun backAndNextAreSeparateExits() {
        render()

        composeRule.onNodeWithText(resText(R.string.offline_map_download_back)).performScrollTo().performClick()
        assertEquals(1, backCount)
        assertEquals("Walking back must not advance the wizard", 0, nextCount)

        composeRule.onNodeWithText(resText(R.string.offline_map_download_next)).performScrollTo().performClick()
        assertEquals(1, nextCount)
        assertEquals("Advancing must not also walk back", 1, backCount)
    }

    private fun render(
        initialRadius: RadiusOption = RadiusOption.MEDIUM,
        initialMinZoom: Int = 0,
        initialMaxZoom: Int = 14,
        tileCount: Long = 1L,
        sizeText: String = "38 MB",
    ) {
        radius.value = initialRadius
        minZoom.value = initialMinZoom
        maxZoom.value = initialMaxZoom
        tiles.value = tileCount
        estimatedSize.value = sizeText
        composeRule.setContent {
            RadiusSelectionStep(
                radiusOption = radius.value,
                minZoom = minZoom.value,
                maxZoom = maxZoom.value,
                estimatedTileCount = tiles.value,
                estimatedSize = estimatedSize.value,
                onRadiusChange = { option ->
                    radius.value = option
                    radiusReports += option
                },
                onZoomRangeChange = { min, max ->
                    minZoom.value = min
                    maxZoom.value = max
                    zoomReports += min to max
                },
                onNext = { nextCount++ },
                onBack = { backCount++ },
            )
        }
        composeRule.waitForIdle()
    }

    private fun resText(
        id: Int,
        vararg args: Any,
    ): String = ApplicationProvider.getApplicationContext<Application>().getString(id, *args)

    private fun resPlural(
        id: Int,
        quantity: Int,
        vararg args: Any,
    ): String = ApplicationProvider.getApplicationContext<Application>().resources.getQuantityString(id, quantity, *args)

    private companion object {
        val SELECTED = SemanticsMatcher.expectValue(SemanticsProperties.Selected, true)
        const val MIN_ZOOM = 3
        const val MAX_ZOOM = 12
        const val MOVED_MIN_ZOOM = 5f
        const val MOVED_MAX_ZOOM = 9f
        val ZOOM_SLIDER_RANGE = 0f..14f
        const val ZOOM_SLIDER_STEPS = 13
    }
}
