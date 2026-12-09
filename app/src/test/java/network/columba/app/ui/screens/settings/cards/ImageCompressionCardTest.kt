package network.columba.app.ui.screens.settings.cards

import android.app.Application
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import network.columba.app.data.model.ImageCompressionPreset
import network.columba.app.test.RegisterComponentActivityRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Unit tests for ImageCompressionCard.
 *
 * Tests:
 * - UI display for all presets
 * - Preset selection callbacks
 * - Auto mode detected preset display
 * - Slow interface warning visibility
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ImageCompressionCardTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    // ========== UI Display Tests ==========

    @Test
    fun `card displays title`() {
        composeTestRule.setContent {
            ImageCompressionCard(
                isExpanded = true,
                onExpandedChange = {},
                selectedPreset = ImageCompressionPreset.AUTO,
                detectedPreset = null,
                hasSlowInterface = false,
                onPresetChange = {},
            )
        }

        composeTestRule.onNodeWithText("Image Compression").assertIsDisplayed()
    }

    @Test
    fun `card displays description text`() {
        composeTestRule.setContent {
            ImageCompressionCard(
                isExpanded = true,
                onExpandedChange = {},
                selectedPreset = ImageCompressionPreset.AUTO,
                detectedPreset = null,
                hasSlowInterface = false,
                onPresetChange = {},
            )
        }

        composeTestRule.onNodeWithText(
            "Select compression level for image attachments. " +
                "Auto mode detects your network type and selects the optimal preset.",
        ).assertIsDisplayed()
    }

    @Test
    fun `card displays all preset chips`() {
        composeTestRule.setContent {
            ImageCompressionCard(
                isExpanded = true,
                onExpandedChange = {},
                selectedPreset = ImageCompressionPreset.HIGH,
                detectedPreset = null,
                hasSlowInterface = false,
                onPresetChange = {},
            )
        }

        composeTestRule.onNodeWithText("Auto").assertIsDisplayed()
        composeTestRule.onNodeWithText("Low").assertIsDisplayed()
        composeTestRule.onNodeWithText("Medium").assertIsDisplayed()
        composeTestRule.onNodeWithText("High").assertIsDisplayed()
        composeTestRule.onNodeWithText("Original").assertIsDisplayed()
    }

    @Test
    fun `LOW preset shows correct description`() {
        composeTestRule.setContent {
            ImageCompressionCard(
                isExpanded = true,
                onExpandedChange = {},
                selectedPreset = ImageCompressionPreset.LOW,
                detectedPreset = null,
                hasSlowInterface = false,
                onPresetChange = {},
            )
        }

        composeTestRule.onNodeWithText("32KB max - optimized for LoRa and BLE").assertIsDisplayed()
    }

    @Test
    fun `MEDIUM preset shows correct description`() {
        composeTestRule.setContent {
            ImageCompressionCard(
                isExpanded = true,
                onExpandedChange = {},
                selectedPreset = ImageCompressionPreset.MEDIUM,
                detectedPreset = null,
                hasSlowInterface = false,
                onPresetChange = {},
            )
        }

        composeTestRule.onNodeWithText("128KB max - balanced for mixed networks").assertIsDisplayed()
    }

    @Test
    fun `HIGH preset shows correct description`() {
        composeTestRule.setContent {
            ImageCompressionCard(
                isExpanded = true,
                onExpandedChange = {},
                selectedPreset = ImageCompressionPreset.HIGH,
                detectedPreset = null,
                hasSlowInterface = false,
                onPresetChange = {},
            )
        }

        composeTestRule.onNodeWithText("512KB max - good quality for general use").assertIsDisplayed()
    }

    @Test
    fun `ORIGINAL preset shows correct description`() {
        composeTestRule.setContent {
            ImageCompressionCard(
                isExpanded = true,
                onExpandedChange = {},
                selectedPreset = ImageCompressionPreset.ORIGINAL,
                detectedPreset = null,
                hasSlowInterface = false,
                onPresetChange = {},
            )
        }

        composeTestRule.onNodeWithText("25MB max - minimal compression for fast networks").assertIsDisplayed()
    }

    // ========== Auto Mode Tests ==========

    @Test
    fun `AUTO preset with detected LOW shows Auto Low chip`() {
        composeTestRule.setContent {
            ImageCompressionCard(
                isExpanded = true,
                onExpandedChange = {},
                selectedPreset = ImageCompressionPreset.AUTO,
                detectedPreset = ImageCompressionPreset.LOW,
                hasSlowInterface = true,
                onPresetChange = {},
            )
        }

        composeTestRule.onNodeWithText("Auto (Low)").assertIsDisplayed()
    }

    @Test
    fun `AUTO preset with detected MEDIUM shows Auto Medium chip`() {
        composeTestRule.setContent {
            ImageCompressionCard(
                isExpanded = true,
                onExpandedChange = {},
                selectedPreset = ImageCompressionPreset.AUTO,
                detectedPreset = ImageCompressionPreset.MEDIUM,
                hasSlowInterface = true,
                onPresetChange = {},
            )
        }

        composeTestRule.onNodeWithText("Auto (Medium)").assertIsDisplayed()
    }

    @Test
    fun `AUTO preset with detected HIGH shows Auto High chip`() {
        composeTestRule.setContent {
            ImageCompressionCard(
                isExpanded = true,
                onExpandedChange = {},
                selectedPreset = ImageCompressionPreset.AUTO,
                detectedPreset = ImageCompressionPreset.HIGH,
                hasSlowInterface = false,
                onPresetChange = {},
            )
        }

        composeTestRule.onNodeWithText("Auto (High)").assertIsDisplayed()
    }

    @Test
    fun `AUTO preset shows detected preset description`() {
        composeTestRule.setContent {
            ImageCompressionCard(
                isExpanded = true,
                onExpandedChange = {},
                selectedPreset = ImageCompressionPreset.AUTO,
                detectedPreset = ImageCompressionPreset.LOW,
                hasSlowInterface = true,
                onPresetChange = {},
            )
        }

        // Should show LOW preset description, not AUTO
        composeTestRule.onNodeWithText("32KB max - optimized for LoRa and BLE").assertIsDisplayed()
    }

    // ========== Slow Interface Warning Tests ==========

    @Test
    fun `warning shown when ORIGINAL selected with slow interface`() {
        composeTestRule.setContent {
            ImageCompressionCard(
                isExpanded = true,
                onExpandedChange = {},
                selectedPreset = ImageCompressionPreset.ORIGINAL,
                detectedPreset = null,
                hasSlowInterface = true,
                onPresetChange = {},
            )
        }

        composeTestRule.onNodeWithText(
            "Slow interfaces (LoRa/BLE) are enabled. " +
                "Sending large images may take a very long time or fail.",
        ).assertIsDisplayed()
    }

    @Test
    fun `warning not shown when ORIGINAL selected without slow interface`() {
        composeTestRule.setContent {
            ImageCompressionCard(
                isExpanded = true,
                onExpandedChange = {},
                selectedPreset = ImageCompressionPreset.ORIGINAL,
                detectedPreset = null,
                hasSlowInterface = false,
                onPresetChange = {},
            )
        }

        composeTestRule.onNodeWithText(
            "Slow interfaces (LoRa/BLE) are enabled. " +
                "Sending large images may take a very long time or fail.",
        ).assertDoesNotExist()
    }

    @Test
    fun `warning not shown for LOW preset with slow interface`() {
        composeTestRule.setContent {
            ImageCompressionCard(
                isExpanded = true,
                onExpandedChange = {},
                selectedPreset = ImageCompressionPreset.LOW,
                detectedPreset = null,
                hasSlowInterface = true,
                onPresetChange = {},
            )
        }

        composeTestRule.onNodeWithText(
            "Slow interfaces (LoRa/BLE) are enabled. " +
                "Sending large images may take a very long time or fail.",
        ).assertDoesNotExist()
    }

    // ========== Click Callback Tests ==========

    @Test
    fun `clicking Low chip triggers callback with LOW preset`() {
        var selectedPreset: ImageCompressionPreset? = null

        composeTestRule.setContent {
            ImageCompressionCard(
                isExpanded = true,
                onExpandedChange = {},
                selectedPreset = ImageCompressionPreset.AUTO,
                detectedPreset = null,
                hasSlowInterface = false,
                onPresetChange = { selectedPreset = it },
            )
        }

        composeTestRule.onNodeWithText("Low").performClick()

        assertEquals(ImageCompressionPreset.LOW, selectedPreset)
    }

    @Test
    fun `clicking Medium chip triggers callback with MEDIUM preset`() {
        var selectedPreset: ImageCompressionPreset? = null

        composeTestRule.setContent {
            ImageCompressionCard(
                isExpanded = true,
                onExpandedChange = {},
                selectedPreset = ImageCompressionPreset.AUTO,
                detectedPreset = null,
                hasSlowInterface = false,
                onPresetChange = { selectedPreset = it },
            )
        }

        composeTestRule.onNodeWithText("Medium").performClick()

        assertEquals(ImageCompressionPreset.MEDIUM, selectedPreset)
    }

    @Test
    fun `clicking High chip triggers callback with HIGH preset`() {
        var selectedPreset: ImageCompressionPreset? = null

        composeTestRule.setContent {
            ImageCompressionCard(
                isExpanded = true,
                onExpandedChange = {},
                selectedPreset = ImageCompressionPreset.AUTO,
                detectedPreset = null,
                hasSlowInterface = false,
                onPresetChange = { selectedPreset = it },
            )
        }

        composeTestRule.onNodeWithText("High").performClick()

        assertEquals(ImageCompressionPreset.HIGH, selectedPreset)
    }

    @Test
    fun `clicking Original chip triggers callback with ORIGINAL preset`() {
        var selectedPreset: ImageCompressionPreset? = null

        composeTestRule.setContent {
            ImageCompressionCard(
                isExpanded = true,
                onExpandedChange = {},
                selectedPreset = ImageCompressionPreset.AUTO,
                detectedPreset = null,
                hasSlowInterface = false,
                onPresetChange = { selectedPreset = it },
            )
        }

        composeTestRule.onNodeWithText("Original").performClick()

        assertEquals(ImageCompressionPreset.ORIGINAL, selectedPreset)
    }

    @Test
    fun `clicking Auto chip triggers callback with AUTO preset`() {
        var selectedPreset: ImageCompressionPreset? = null

        composeTestRule.setContent {
            ImageCompressionCard(
                isExpanded = true,
                onExpandedChange = {},
                selectedPreset = ImageCompressionPreset.HIGH,
                detectedPreset = null,
                hasSlowInterface = false,
                onPresetChange = { selectedPreset = it },
            )
        }

        composeTestRule.onNodeWithText("Auto").performClick()

        assertEquals(ImageCompressionPreset.AUTO, selectedPreset)
    }

    // ========== Dimension and Size Display Tests ==========

    @Test
    fun `LOW preset shows max dimensions`() {
        composeTestRule.setContent {
            ImageCompressionCard(
                isExpanded = true,
                onExpandedChange = {},
                selectedPreset = ImageCompressionPreset.LOW,
                detectedPreset = null,
                hasSlowInterface = false,
                onPresetChange = {},
            )
        }

        composeTestRule.onNodeWithText("Max: 320px, 32 KB").assertIsDisplayed()
    }

    @Test
    fun `MEDIUM preset shows max dimensions`() {
        composeTestRule.setContent {
            ImageCompressionCard(
                isExpanded = true,
                onExpandedChange = {},
                selectedPreset = ImageCompressionPreset.MEDIUM,
                detectedPreset = null,
                hasSlowInterface = false,
                onPresetChange = {},
            )
        }

        composeTestRule.onNodeWithText("Max: 800px, 128 KB").assertIsDisplayed()
    }

    @Test
    fun `HIGH preset shows max dimensions`() {
        composeTestRule.setContent {
            ImageCompressionCard(
                isExpanded = true,
                onExpandedChange = {},
                selectedPreset = ImageCompressionPreset.HIGH,
                detectedPreset = null,
                hasSlowInterface = false,
                onPresetChange = {},
            )
        }

        composeTestRule.onNodeWithText("Max: 2048px, 512 KB").assertIsDisplayed()
    }

    @Test
    fun `ORIGINAL preset shows 8K max dimensions`() {
        composeTestRule.setContent {
            ImageCompressionCard(
                isExpanded = true,
                onExpandedChange = {},
                selectedPreset = ImageCompressionPreset.ORIGINAL,
                detectedPreset = null,
                hasSlowInterface = false,
                onPresetChange = {},
            )
        }

        composeTestRule.onNodeWithText("Max: 8192px, 25 MB").assertIsDisplayed()
    }

    // ========== Expansion seam ==========

    /**
     * The card owns no expansion state: `SettingsScreen` keeps it in `state.cardExpansionStates` and hands
     * the card a setter (`SettingsScreen.kt:603-604`). Both of the header's hit targets — the chevron
     * `IconButton` (`CollapsibleSettingsCard.kt:115-129`) and the icon+title row (`:82-101`) — must report
     * the INVERTED state, so a card that started reporting its own state, or stopped reporting at all, would
     * leave the Settings page's persisted expansion out of sync instead of visibly broken.
     */
    @Test
    fun `tapping the collapse chevron reports the collapsed state`() {
        val reports = mutableListOf<Boolean>()

        composeTestRule.setContent {
            ImageCompressionCard(
                isExpanded = true,
                onExpandedChange = { reports.add(it) },
                selectedPreset = ImageCompressionPreset.AUTO,
                detectedPreset = null,
                hasSlowInterface = false,
                onPresetChange = {},
            )
        }

        composeTestRule.onNodeWithContentDescription("Collapse").performClick()

        assertEquals(listOf(false), reports)
    }

    /** The other half of that seam: tapping the collapsed header reports expansion, exactly once. */
    @Test
    fun `tapping the collapsed header reports the expanded state`() {
        val reports = mutableListOf<Boolean>()

        composeTestRule.setContent {
            ImageCompressionCard(
                isExpanded = false,
                onExpandedChange = { reports.add(it) },
                selectedPreset = ImageCompressionPreset.AUTO,
                detectedPreset = null,
                hasSlowInterface = false,
                onPresetChange = {},
            )
        }

        composeTestRule.onNodeWithText("Image Compression").performClick()

        assertEquals(listOf(true), reports)
    }

    // ========== Choice state ==========

    /**
     * A `FilterChip`'s `selected` argument is what the user reads as "this is my setting"; the card derives
     * it from `selectedPreset == preset` (`ImageCompressionCard.kt:71`), so exactly one chip may carry it
     * and it must be the chip of the preset that was passed in. Rendering the right labels proves the label
     * list, not the selection.
     */
    @Test
    fun `the selected preset is the only chip reporting a selected state`() {
        composeTestRule.setContent {
            ImageCompressionCard(
                isExpanded = true,
                onExpandedChange = {},
                selectedPreset = ImageCompressionPreset.MEDIUM,
                detectedPreset = null,
                hasSlowInterface = false,
                onPresetChange = {},
            )
        }

        composeTestRule.onNodeWithText("Medium").assertIsSelected()
        listOf("Low", "High", "Original", "Auto").forEach { label ->
            composeTestRule.onNodeWithText(label).assertIsNotSelected()
        }
    }

    /**
     * Tapping the chip that is already selected still reports that preset: the card has no "no-op if
     * unchanged" guard (`ImageCompressionCard.kt:76`), and the host's setter is idempotent. An extraction
     * that added the plausible guard would silently drop the write the caller expects on every re-tap.
     */
    @Test
    fun `tapping the already selected chip still reports its preset`() {
        val reports = mutableListOf<ImageCompressionPreset>()

        composeTestRule.setContent {
            ImageCompressionCard(
                isExpanded = true,
                onExpandedChange = {},
                selectedPreset = ImageCompressionPreset.MEDIUM,
                detectedPreset = null,
                hasSlowInterface = false,
                onPresetChange = { reports.add(it) },
            )
        }

        composeTestRule.onNodeWithText("Medium").performClick()

        assertEquals(listOf(ImageCompressionPreset.MEDIUM), reports)
    }

    // ========== Guarded branches ==========

    /**
     * The limit line exists only for a concrete display preset (`ImageCompressionCard.kt:150-159`): with
     * AUTO selected and nothing detected yet, `displayPreset` stays AUTO and the card must show no `Max:`
     * row at all — AUTO has no dimension to promise, and inventing one from AUTO's placeholder fields
     * (`ImageCompressionPreset.kt:68-75`) would be a lie the user acts on.
     */
    @Test
    fun `AUTO preset without detection renders no max dimension line`() {
        composeTestRule.setContent {
            ImageCompressionCard(
                isExpanded = true,
                onExpandedChange = {},
                selectedPreset = ImageCompressionPreset.AUTO,
                detectedPreset = null,
                hasSlowInterface = false,
                onPresetChange = {},
            )
        }

        composeTestRule.onNodeWithText("Automatically select based on enabled interfaces").assertIsDisplayed()
        composeTestRule.onAllNodesWithText("Max:", substring = true).assertCountEquals(0)
    }

    /**
     * The warning's `Icon` carries an accessibility label (`ImageCompressionCard.kt:183`) so the error
     * surface is announced as a warning rather than as decoration; the existing warning tests read the text
     * beside it, which would still pass if the label were dropped.
     */
    @Test
    fun `slow interface warning icon carries its accessibility label`() {
        composeTestRule.setContent {
            ImageCompressionCard(
                isExpanded = true,
                onExpandedChange = {},
                selectedPreset = ImageCompressionPreset.ORIGINAL,
                detectedPreset = null,
                hasSlowInterface = true,
                onPresetChange = {},
            )
        }

        composeTestRule.onNodeWithContentDescription("Warning").assertIsDisplayed()
    }
}
