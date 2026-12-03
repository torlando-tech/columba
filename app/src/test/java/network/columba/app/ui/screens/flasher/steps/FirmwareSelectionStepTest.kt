package network.columba.app.ui.screens.flasher.steps

import android.app.Application
import android.net.Uri
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import network.columba.app.R
import network.columba.app.rns.host.flasher.FirmwarePackage
import network.columba.app.rns.host.flasher.FirmwareSource
import network.columba.app.rns.host.flasher.FrequencyBand
import network.columba.app.rns.host.flasher.RNodeBoard
import network.columba.app.rns.host.flasher.RNodePlatform
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.viewmodel.UiMessage
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Layer B for [FirmwareSelectionStep] (`.scratch/ui-extraction-harness/plan-harness.md` §5): all
 * eight callbacks with their arguments, each asserted against the others staying silent, plus the
 * gates the step renders around them — manual board selection off, a band that was defaulted rather
 * than confirmed, a download in flight, no board picked, and an empty cache — which are this screen's
 * real contract with [network.columba.app.ui.screens.flasher.RNodeFlasherScreen].
 *
 * No prior test rendered this step. Every click is preceded by `performScrollTo`, because the step is
 * one long `verticalScroll` column and a click injected outside the host window is dropped silently
 * rather than reported (finding `robolectric-verticalscroll-scroll-execution.md`); the short-window
 * contract is layer C's job. The state-heavy variants (recap card wording, custom-source layout) are
 * pinned at layer A, where the whole tree is compared, rather than duplicated here.
 *
 * The class pins a phone-portrait screen qualifier so the frame matches a real device rather than the
 * harness default viewport.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    qualifiers = "w411dp-h891dp-xhdpi",
)
class FirmwareSelectionStepTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private val sourceSelections = mutableListOf<FirmwareSource>()
    private val urlChanges = mutableListOf<String>()
    private var pickFileCalls = 0
    private val boardSelections = mutableListOf<RNodeBoard>()
    private val bandSelections = mutableListOf<FrequencyBand>()
    private val firmwareSelections = mutableListOf<FirmwarePackage>()
    private val downloadRequests = mutableListOf<String>()
    private var provisionOnlyCalls = 0

    @Test
    fun sourceChipClick_reportsTheTappedSourceOnly() {
        render()
        clickOn("microReticulum")
        assertEquals(listOf(FirmwareSource.MicroReticulum), sourceSelections)
        assertEquals(emptyList<FrequencyBand>(), bandSelections)
        assertEquals(emptyList<FirmwarePackage>(), firmwareSelections)
        assertEquals(0, provisionOnlyCalls)
    }

    @Test
    fun customSourceChip_swapsTheVersionCardForTheCustomCard() {
        render(selectedFirmwareSource = FirmwareSource.Custom)
        composeRule.onNodeWithText("Firmware Version").assertDoesNotExist()
        composeRule.onNodeWithText("Custom Firmware").assertIsDisplayed()
        composeRule.onNodeWithText("Pick .zip file").performScrollTo().assertIsDisplayed()
        clickOn("Custom")
        assertEquals(listOf(FirmwareSource.Custom), sourceSelections)
    }

    @Test
    fun restrictedSourceListShowsOnlyTheSuppliedChips() {
        render(availableFirmwareSources = listOf(FirmwareSource.Official, FirmwareSource.Custom))
        composeRule.onNodeWithText("RNode Official").assertIsDisplayed()
        composeRule.onNodeWithText("Custom").assertIsDisplayed()
        composeRule.onNodeWithText("microReticulum").assertDoesNotExist()
        composeRule.onNodeWithText("RNode Community Edition").assertDoesNotExist()
    }

    @Test
    fun urlFieldTyping_reportsTheTypedUrlAndNothingElse() {
        render(selectedFirmwareSource = FirmwareSource.Custom)
        composeRule.onNodeWithText("Firmware .zip URL").performScrollTo().performTextInput(URL)
        assertEquals(URL, urlChanges.last())
        assertEquals(0, pickFileCalls)
        assertEquals(0, provisionOnlyCalls)
    }

    @Test
    fun pickFileButton_callsOnlyTheFilePicker() {
        render(selectedFirmwareSource = FirmwareSource.Custom)
        clickOn("Pick .zip file")
        assertEquals(1, pickFileCalls)
        assertEquals(emptyList<String>(), urlChanges)
        assertEquals(emptyList<FirmwareSource>(), sourceSelections)
    }

    @Test
    fun boardDropdownItem_reportsThePickedBoard() {
        render(selectedBoard = null)
        composeRule.onNodeWithText("Select board").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Heltec T114", substring = false).performClick()
        assertEquals(listOf(RNodeBoard.HELTEC_T114), boardSelections)
        assertEquals(emptyList<FrequencyBand>(), bandSelections)
    }

    @Test
    fun boardCardIsAbsentWhenManualSelectionIsOff() {
        render(useManualSelection = false)
        composeRule.onNodeWithText("Board Type").assertDoesNotExist()
        composeRule.onNodeWithText("Select board").assertDoesNotExist()
        composeRule.onNodeWithText("Frequency Band").assertIsDisplayed()
    }

    @Test
    fun bandChipClick_reportsTheTappedBand() {
        render()
        clickOn("433 MHz")
        assertEquals(listOf(FrequencyBand.BAND_433), bandSelections)
        assertEquals(emptyList<FirmwarePackage>(), firmwareSelections)
    }

    @Test
    fun unconfirmedBandLeavesBothChipsUnselectedEvenThoughABandIsSet() {
        render(bandExplicitlySelected = false)
        composeRule.onNodeWithText("868/915 MHz", substring = false).assertIsNotSelected()
        composeRule.onNodeWithText("433 MHz", substring = false).assertIsNotSelected()
        composeRule.onNodeWithText("(Required)").assertIsDisplayed()
    }

    @Test
    fun confirmedBandMarksOnlyTheSelectedChip() {
        render()
        composeRule.onNodeWithText("433 MHz", substring = false).assertIsSelected()
        composeRule.onNodeWithText("868/915 MHz", substring = false).assertIsNotSelected()
        composeRule.onNodeWithText("(Required)").assertDoesNotExist()
    }

    @Test
    fun cachedFirmwareChip_reportsThatPackage() {
        render()
        clickOn("v1.7.0")
        assertEquals(listOf(CACHED_170), firmwareSelections)
        assertEquals(emptyList<String>(), downloadRequests)
    }

    @Test
    fun downloadDropdownItem_reportsTheVersionToFetch() {
        render()
        openVersionDropdown()
        composeRule.onNodeWithText("v1.9.0", substring = false).performClick()
        assertEquals(listOf("1.9.0"), downloadRequests)
        assertEquals(emptyList<FirmwarePackage>(), firmwareSelections)
    }

    @Test
    fun versionFieldIsEnabledWhenNotDownloading() {
        render()
        composeRule.onNodeWithText("Select version", substring = false).performScrollTo().assertIsEnabled()
    }

    @Test
    fun versionFieldIsDisabledWhileDownloading() {
        render(isDownloading = true, downloadProgress = 45, selectedFirmware = null)
        composeRule.onNodeWithText("Downloading firmware...").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("45%").assertIsDisplayed()
        composeRule.onNodeWithText("Select version", substring = false).performScrollTo().assertIsNotEnabled()
        assertEquals(emptyList<String>(), downloadRequests)
    }

    @Test
    fun provisionOnlyButton_callsOnlyTheProvisionCallback() {
        render()
        clickOn(PROVISION_LABEL)
        assertEquals(1, provisionOnlyCalls)
        assertEquals(emptyList<FirmwareSource>(), sourceSelections)
        assertEquals(emptyList<FrequencyBand>(), bandSelections)
    }

    @Test
    fun provisionCardIsAbsentWithoutABoard() {
        render(selectedBoard = null, selectedFirmware = null)
        composeRule.onNodeWithText("Already Flashed?").assertDoesNotExist()
        composeRule.onNodeWithText(PROVISION_LABEL).assertDoesNotExist()
    }

    @Test
    fun downloadErrorCardShowsTheResolvedResourceText() {
        render(downloadError = UiMessage.Text(R.string.flasher_download_from_url))
        composeRule.onNodeWithText("Download from URL:").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Text(id=").assertDoesNotExist()
    }

    @Test
    fun emptyFirmwareAndVersionListsShowTheUnavailableNotice() {
        render(availableFirmware = emptyList(), availableVersions = emptyList(), selectedFirmware = null)
        composeRule
            .onNodeWithText("No firmware available. Connect to the internet to download.")
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithText("Cached firmware:").assertDoesNotExist()
        composeRule.onNodeWithText("Select version").assertDoesNotExist()
    }

    /** Opens the download-version dropdown with room for its popup: the anchor must not sit at the window's foot. */
    private fun openVersionDropdown() {
        composeRule.onNodeWithText("Already Flashed?").performScrollTo()
        composeRule.onNodeWithText("Select version", substring = false).performScrollTo().performClick()
        composeRule.waitForIdle()
    }

    private fun clickOn(text: String) {
        composeRule.onNodeWithText(text, substring = false).performScrollTo().performClick()
    }

    @Suppress("LongParameterList") // Mirrors the composable's own signature so each test overrides only its branch
    private fun render(
        availableFirmwareSources: List<FirmwareSource>? = null,
        selectedFirmwareSource: FirmwareSource = FirmwareSource.Official,
        customFirmwareUri: Uri? = null,
        customFirmwareUrl: String = "",
        selectedBoard: RNodeBoard? = RNodeBoard.TBEAM_S,
        selectedBand: FrequencyBand = FrequencyBand.BAND_433,
        bandExplicitlySelected: Boolean = true,
        availableFirmware: List<FirmwarePackage> = listOf(CACHED_185, CACHED_170),
        selectedFirmware: FirmwarePackage? = CACHED_185,
        availableVersions: List<String> = listOf("1.9.0"),
        selectedVersion: String? = null,
        isDownloading: Boolean = false,
        downloadProgress: Int = 0,
        downloadError: UiMessage? = null,
        useManualSelection: Boolean = true,
    ) {
        composeRule.setContent {
            MaterialTheme {
                FirmwareSelectionStep(
                    availableFirmwareSources = availableFirmwareSources,
                    selectedFirmwareSource = selectedFirmwareSource,
                    customFirmwareUri = customFirmwareUri,
                    customFirmwareUrl = customFirmwareUrl,
                    selectedBoard = selectedBoard,
                    selectedBand = selectedBand,
                    bandExplicitlySelected = bandExplicitlySelected,
                    availableFirmware = availableFirmware,
                    selectedFirmware = selectedFirmware,
                    availableVersions = availableVersions,
                    selectedVersion = selectedVersion,
                    isDownloading = isDownloading,
                    downloadProgress = downloadProgress,
                    downloadError = downloadError,
                    useManualSelection = useManualSelection,
                    onFirmwareSourceSelected = { sourceSelections += it },
                    onCustomUrlChanged = { urlChanges += it },
                    onPickFile = { pickFileCalls++ },
                    onBoardSelected = { boardSelections += it },
                    onBandSelected = { bandSelections += it },
                    onFirmwareSelected = { firmwareSelections += it },
                    onDownloadFirmware = { downloadRequests += it },
                    onProvisionOnly = { provisionOnlyCalls++ },
                )
            }
        }
        composeRule.waitForIdle()
    }

    companion object {
        private const val URL = "https://downloads.example.com/rnode-firmware.zip"
        private const val PROVISION_LABEL = "Provision Only (Skip Flashing)"

        private val CACHED_185 =
            FirmwarePackage(
                board = RNodeBoard.TBEAM_S,
                version = "1.8.5",
                frequencyBand = FrequencyBand.BAND_433,
                platform = RNodePlatform.ESP32,
                zipFile = File("/sdcard/firmware/official/rnode_firmware_tbeam_supreme_1.8.5.zip"),
                sha256 = null,
                releaseDate = null,
            )

        private val CACHED_170 = CACHED_185.copy(version = "1.7.0")
    }
}
