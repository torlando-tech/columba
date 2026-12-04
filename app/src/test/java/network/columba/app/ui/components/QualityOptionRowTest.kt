package network.columba.app.ui.components

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodes
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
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
 * Layer B (interaction contract) for [QualityOptionRow] (issue 174, `plan-harness.md` §1).
 *
 * `QualitySelectionDialog` and the image/voice dialogs that host it render these rows, and the
 * dialog's own harness snapshots a whole sheet — but the row's own contract was never pinned: that a
 * click on row A reports A and not B, that the selected radio is the one the accessibility tree marks
 * selected, which badge wins when an option is both recommended and experimental, and that an absent
 * transfer-time estimate is genuinely absent rather than a blank line.
 *
 * The badge guard is the interesting one: `isExperimental && !isRecommended` in the production body
 * means a recommended option never also wears the experimental warning, because "recommended" and
 * "may not work well" cannot both be the app's message about the same choice.
 *
 * The row's background tint (primary container when selected, secondary when merely recommended) is
 * paint only and reaches no semantics node, so this layer pins the radio's selected state instead —
 * the same fact, in the one channel a screen reader sees.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class QualityOptionRowTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private val clicks = mutableListOf<String>()

    @Test
    fun clickingOneRow_reportsThatRowAndLeavesTheOtherAlone() {
        mountTwoRows()

        rows()[0].performClick()

        assertEquals(
            "the tap reached the wrong row's callback",
            listOf(COMPACT),
            clicks,
        )

        rows()[1].performClick()

        assertEquals(
            "each row must report its own click exactly once",
            listOf(COMPACT, ORIGINAL),
            clicks,
        )
    }

    @Test
    fun theRowExposesItselfAsOneRadioButtonAndCarriesTheSelectionState() {
        mountTwoRows(selectedIndex = 1)

        val radios = rows()
        assertEquals(
            "one radio semantics node per row — the inner M3 radio is deliberately click-less " +
                "(onClick = null) so the row itself owns the role",
            2,
            radios.fetchSemanticsNodes().size,
        )
        radios[0].assertIsNotSelected()
        radios[1].assertIsSelected()
    }

    @Test
    fun aRecommendedRow_showsTheRecommendedBadgeAndSuppressesTheExperimentalOne() {
        mountTwoRows(secondRowExperimental = true, recommendedIndex = 1)

        assertEquals(
            "a recommended option is the one the app trusts, so the experimental warning must not " +
                "contradict it — production guards that badge with `isExperimental && !isRecommended`",
            0,
            countContentDescription(resText(R.string.quality_experimental)),
        )
        assertEquals(1, countContentDescription(resText(R.string.quality_recommended)))
    }

    @Test
    fun anUnrecommendedExperimentalOption_showsTheExperimentalBadgeWhileTheRecommendedRowKeepsTheStar() {
        mountTwoRows(secondRowExperimental = true, recommendedIndex = 0)

        assertEquals(1, countContentDescription(resText(R.string.quality_experimental)))
        assertEquals(
            "the star belongs to the recommended row only",
            1,
            countContentDescription(resText(R.string.quality_recommended)),
        )
    }

    @Test
    fun anOptionWithoutAnEstimate_printsNoEstimateWhileItsSiblingStillPrintsItsOwn() {
        mountTwoRows()

        assertEquals(1, countText(ESTIMATE_COMPACT))
        assertEquals(
            "an absent estimate must be absent, not a blank line and not the neighbour's number",
            0,
            countText(ESTIMATE_ORIGINAL),
        )
    }

    @Test
    fun everyOptionWithAnEstimate_printsItsOwnBesideItsDescription() {
        mountTwoRows(secondEstimate = ESTIMATE_ORIGINAL)

        assertEquals(1, countText(ESTIMATE_COMPACT))
        assertEquals(1, countText(ESTIMATE_ORIGINAL))
        assertEquals(1, countText(DESCRIPTION_ORIGINAL))
    }

    @Test
    fun everyRowPrintsItsOwnNameAndDescriptionOnce() {
        mountTwoRows()

        listOf(NAME_COMPACT, NAME_ORIGINAL, DESCRIPTION_COMPACT, DESCRIPTION_ORIGINAL).forEach { expected ->
            assertEquals(
                "$expected should be rendered exactly once",
                1,
                countText(expected),
            )
        }
    }

    private fun countText(value: String): Int = composeRule.onAllNodesWithText(value).fetchSemanticsNodes().size

    private fun countContentDescription(description: String): Int =
        composeRule
            .onAllNodesWithContentDescription(description)
            .fetchSemanticsNodes()
            .size

    private fun rows() =
        composeRule.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))

    private fun mountTwoRows(
        selectedIndex: Int = 0,
        secondRowExperimental: Boolean = false,
        recommendedIndex: Int = 0,
        secondEstimate: String? = null,
    ) {
        clicks.clear()
        composeRule.setContent {
            MaterialTheme {
                Column(modifier = Modifier.fillMaxWidth()) {
                    QualityOptionRow(
                        displayName = NAME_COMPACT,
                        description = DESCRIPTION_COMPACT,
                        isSelected = selectedIndex == 0,
                        isRecommended = recommendedIndex == 0,
                        transferTime = ESTIMATE_COMPACT,
                        onClick = { clicks += COMPACT },
                    )
                    QualityOptionRow(
                        displayName = NAME_ORIGINAL,
                        description = DESCRIPTION_ORIGINAL,
                        isSelected = selectedIndex == 1,
                        isRecommended = recommendedIndex == 1,
                        isExperimental = secondRowExperimental,
                        transferTime = secondEstimate,
                        onClick = { clicks += ORIGINAL },
                    )
                }
            }
        }
        composeRule.waitForIdle()
    }

    private fun resText(id: Int): String =
        ApplicationProvider
            .getApplicationContext<Application>()
            .getString(id)

    private companion object {
        const val COMPACT = "compact"
        const val ORIGINAL = "original"
        const val NAME_COMPACT = "Compact"
        const val NAME_ORIGINAL = "Original"
        const val DESCRIPTION_COMPACT = "Smaller file, slower to read back"
        const val DESCRIPTION_ORIGINAL = "Full resolution as captured"
        const val ESTIMATE_COMPACT = "40 s over this link"
        const val ESTIMATE_ORIGINAL = "6 min over this link"
    }
}
