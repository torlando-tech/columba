package network.columba.app.ui.components

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import network.columba.app.ui.theme.MaterialDesignIcons
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B (harness plan §1) for [RNodeBatteryIndicator]: the glyph-selection
 * contract behind the indicator. The visible behaviour callers rely on is *which*
 * MDI glyph accompanies the percentage: alert at or below 15 %, full at or above
 * 95 %, and otherwise the nearest 10 % step with halves rounded up - the single
 * source of truth shared by the interface-list card and the stats card. The
 * text goldens in [SmallChromeTextGoldenTest] record two samples; these tests pin
 * every branch boundary of the mapping.
 *
 * The component has no callbacks; its contract is the glyph/label pairing, so
 * that is what is asserted - via the raw `Text` semantics of the merged tree.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class RNodeBatteryIndicatorTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `battery indicator renders alert glyph at the 15 percent boundary`() {
        show(15)
        assertEquals(listOf(glyph("battery-alert"), "15%"), renderedTexts())
    }

    @Test
    fun `battery indicator renders twenty glyph just above the alert band`() {
        show(16)
        assertEquals(listOf(glyph("battery-20"), "16%"), renderedTexts())
    }

    @Test
    fun `battery indicator rounds down below the half step`() {
        show(24)
        assertEquals(listOf(glyph("battery-20"), "24%"), renderedTexts())
    }

    @Test
    fun `battery indicator rounds up at the half step`() {
        show(25)
        assertEquals(listOf(glyph("battery-30"), "25%"), renderedTexts())
    }

    @Test
    fun `battery indicator rounds a high level down below the half step`() {
        show(94)
        assertEquals(listOf(glyph("battery-90"), "94%"), renderedTexts())
    }

    @Test
    fun `battery indicator switches to the full glyph at 95 percent`() {
        show(95)
        assertEquals(listOf(glyph("battery"), "95%"), renderedTexts())
    }

    @Test
    fun `battery indicator renders mid levels with percentage label`() {
        show(82)
        assertEquals(listOf(glyph("battery-80"), "82%"), renderedTexts())
    }

    private fun show(percent: Int) {
        composeRule.setContent {
            RNodeBatteryIndicator(percent = percent)
        }
    }

    /** Glyph codepoint for an MDI name, failing fast if the name is not in the bundled set. */
    private fun glyph(name: String): String =
        MaterialDesignIcons.getCodepointOrNull(name)
            ?: throw AssertionError("MDI glyph '$name' missing from MaterialDesignIcons")

    private fun renderedTexts(): List<String> =
        composeRule
            .onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text))
            .fetchSemanticsNodes()
            .flatMap { node -> node.config[SemanticsProperties.Text].map { it.text } }
}
