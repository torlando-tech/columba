package network.columba.app.ui.screens.settings.cards

import android.app.Application
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import network.columba.app.R
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.WithFontScale
import network.columba.app.test.snapshotTree
import network.columba.app.ui.theme.ColumbaTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** THROWAWAY probe on the `harness/share-card-probe` branch: prints the measured geometry, never merged. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w411dp-h891dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ShareColumbaCardProbePortraitTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun measurePortrait() {
        val scale = 2f
        composeRule.setContent {
            ColumbaTheme {
                Box(modifier = Modifier.fillMaxSize().testTag("columba-ui-harness-window")) {
                    Column(
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .padding(top = 64.dp)
                                .verticalScroll(rememberScrollState())
                                .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        Box(modifier = Modifier.fillMaxWidth().height(1300.dp))
                        WithFontScale(scale) {
                            ShareColumbaCard(
                                isExpanded = true,
                                onExpandedChange = {},
                                onNavigateToApkSharing = {},
                            )
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()
        val context = ApplicationProvider.getApplicationContext<Application>()
        val window = composeRule.onNodeWithTag("columba-ui-harness-window").getUnclippedBoundsInRoot()
        val column = composeRule.onNode(hasScrollAction())
        val band = column.getUnclippedBoundsInRoot()
        val chevron =
            composeRule
                .onNode(hasContentDescription(context.getString(R.string.collapsible_card_collapse)))
                .getUnclippedBoundsInRoot()
        val action =
            composeRule
                .onNode(
                    hasClickAction() and
                        hasText(context.getString(R.string.settings_share_columba_apk), substring = false),
                ).getUnclippedBoundsInRoot()
        val paragraph =
            composeRule
                .onNode(hasText(context.getString(R.string.settings_share_columba_description), substring = false))
                .getUnclippedBoundsInRoot()
        val title =
            composeRule
                .onNode(hasText(context.getString(R.string.settings_share_columba_title), substring = false))
                .getUnclippedBoundsInRoot()
        val axis = Regex("""VerticalScrollAxisRange = '[^']*""").find(column.snapshotTree())?.value ?: "no axis"
        val density = context.resources.displayMetrics.density
        assertTrue(
            "MEASURE portrait scale=$scale density=$density window=$window band=$band chevron=$chevron " +
                "action=$action paragraph=$paragraph title=$title axis=$axis",
            false,
        )
    }
}
