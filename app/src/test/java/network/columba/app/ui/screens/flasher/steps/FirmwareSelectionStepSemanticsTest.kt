package network.columba.app.ui.screens.flasher.steps

import android.app.Application
import android.net.Uri
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import network.columba.app.rns.host.flasher.FirmwarePackage
import network.columba.app.rns.host.flasher.FirmwareSource
import network.columba.app.rns.host.flasher.FrequencyBand
import network.columba.app.rns.host.flasher.RNodeBoard
import network.columba.app.rns.host.flasher.RNodePlatform
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotTree
import network.columba.app.viewmodel.UiMessage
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
 * Layer A for [FirmwareSelectionStep] (`.scratch/ui-extraction-harness/plan-harness.md` §2): the
 * merged accessibility tree of the real step over the states its twenty parameters actually branch
 * on — the rich official-source state (board card, both frequency chips, cached versions plus a
 * downloadable one, the selected-firmware recap and the provision-only card), the no-board state,
 * the microReticulum source note, the custom source with both a URL and a picked file, the
 * unconfirmed frequency band, and a download in flight with an error above it.
 *
 * Nothing here composes a dialog or a popup — both `ExposedDropdownMenu`s start collapsed — so the
 * single-root [snapshotTree] is the whole screen. The step is a plain `verticalScroll` `Column`, not
 * a lazy list, so every row is composed and lands in the tree even where the viewport clips it; each
 * golden below is checked to contain the row that sits at the very bottom of the step, which is what
 * proves the recorded tree is the whole screen and not a viewport prefix (plan §2.1 note 4).
 *
 * Record mode follows the text-goldens convention: run the unit-test task with `-PrecordTexts` to
 * rewrite the files under `app/src/test/resources/semantics/` instead of asserting. Compare runs must
 * omit the flag entirely (plan §7.0 vacuous-compare hazard).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class FirmwareSelectionStepSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun officialSourceWithBoardAndCachedFirmware_matchesSemanticsSnapshot() {
        render()
        assertState(
            name = "FirmwareSelectionStep-officialSourceWithBoardAndCachedFirmware",
            state =
                "the fully populated official-source state: title and subtitle, the firmware-source " +
                    "card with its four chips (RNode Official selected), the manual board dropdown " +
                    "showing LilyGO T-Beam Supreme, the frequency-band card with 433 MHz selected and " +
                    "no Required marker, the firmware-version card listing two cached packages and a " +
                    "downloadable version, the recap card naming board/version/band/platform, and the " +
                    "provision-only card with its button",
            content =
                listOf(
                    "Firmware Selection",
                    "Choose the firmware to flash",
                    "Firmware Source",
                    "RNode Official",
                    "microReticulum",
                    "RNode Community Edition",
                    "Custom",
                    "Board Type",
                    "LilyGO T-Beam Supreme",
                    "Frequency Band",
                    "868/915 MHz",
                    "433 MHz",
                    "Firmware Version",
                    "Cached firmware:",
                    "v1.8.5",
                    "v1.7.0",
                    "Available for download:",
                    "Select version",
                    "Selected: LilyGO T-Beam Supreme v1.8.5",
                    "Band: 433 MHz | Platform: ESP32",
                    "Already Flashed?",
                    "Provision Only (Skip Flashing)",
                ),
            forbidden =
                listOf(
                    "Select a board type first",
                    "No firmware available",
                    "About microReticulum",
                    "Custom Firmware",
                    "Select a firmware version above to continue",
                    "(Required)",
                    "Downloading firmware...",
                ),
        )
    }

    @Test
    fun noBoardSelected_matchesSemanticsSnapshot() {
        render(selectedBoard = null, selectedFirmware = null, useManualSelection = false)
        assertState(
            name = "FirmwareSelectionStep-noBoardSelected",
            state =
                "manual selection off and no board known (the wizard's automatic path before a board " +
                    "was detected): no board card at all, the version card replaced by the " +
                    "'select a board type first' line, no cached/download list, and no provision-only " +
                    "card because provisioning needs a board",
            content =
                listOf(
                    "Firmware Source",
                    "Frequency Band",
                    "Firmware Version",
                    "Select a board type first",
                ),
            forbidden =
                listOf(
                    "Board Type",
                    "Select board",
                    "Cached firmware:",
                    "Available for download:",
                    "Already Flashed?",
                    "Provision Only (Skip Flashing)",
                ),
        )
    }

    @Test
    fun microReticulumSourceSelected_matchesSemanticsSnapshot() {
        render(selectedFirmwareSource = FirmwareSource.MicroReticulum)
        assertState(
            name = "FirmwareSelectionStep-microReticulumSourceSelected",
            state =
                "the microReticulum source selected: the source card plus the tertiary info card " +
                    "explaining that the image runs an embedded Reticulum stack and will not pair " +
                    "with Columba, above the unchanged board/band/version stack",
            content =
                listOf(
                    "About microReticulum",
                    "microReticulum runs an embedded Reticulum transport stack",
                    "Firmware Version",
                    "Provision Only (Skip Flashing)",
                ),
            forbidden = listOf("Custom Firmware", "Download from URL:"),
        )
    }

    @Test
    fun customSourceWithUrlAndFile_matchesSemanticsSnapshot() {
        render(
            selectedFirmwareSource = FirmwareSource.Custom,
            customFirmwareUri = Uri.parse("content://downloads/my_custom_rnode.zip"),
            customFirmwareUrl = "https://downloads.example.com/rnode-firmware.zip",
        )
        assertState(
            name = "FirmwareSelectionStep-customSourceWithUrlAndFile",
            state =
                "the custom source with both inputs filled: the version card is gone, replaced by the " +
                    "custom card's URL field holding the typed address, the 'will download when " +
                    "flashing starts' note, the local-file divider with the Pick .zip file button, and " +
                    "the picked-file card naming the URI's last path segment",
            content =
                listOf(
                    "Custom Firmware",
                    "Download from URL:",
                    "Firmware .zip URL",
                    "https://downloads.example.com/rnode-firmware.zip",
                    "Will download when flashing starts",
                    "Or pick a local file:",
                    "Pick .zip file",
                    "File selected: my_custom_rnode.zip",
                    "Provision Only (Skip Flashing)",
                ),
            forbidden =
                listOf(
                    "Firmware Version",
                    "Cached firmware:",
                    "Available for download:",
                    "Select a board type first",
                ),
        )
    }

    @Test
    fun bandNotExplicitlyConfirmed_matchesSemanticsSnapshot() {
        render(bandExplicitlySelected = false, selectedFirmware = null)
        assertState(
            name = "FirmwareSelectionStep-bandNotExplicitlyConfirmed",
            state =
                "a band the wizard defaulted rather than the user confirmed: the band card carries the " +
                    "red (Required) marker and the 'click a frequency band to confirm' warning instead " +
                    "of the regulatory hint, and with nothing selected the version card adds the " +
                    "'select a firmware version above to continue' error line",
            content =
                listOf(
                    "(Required)",
                    "Click a frequency band to confirm your selection",
                    "868/915 MHz",
                    "433 MHz",
                    "Select a firmware version above to continue",
                ),
            forbidden =
                listOf(
                    "Select the frequency band that matches your regional regulations",
                    "Selected: LilyGO T-Beam Supreme v1.8.5",
                    "Will download: v1.9.0",
                ),
        )
    }

    @Test
    fun downloadInProgressWithError_matchesSemanticsSnapshot() {
        render(
            selectedFirmware = null,
            selectedVersion = "1.9.0",
            isDownloading = true,
            downloadProgress = 45,
            downloadError = UiMessage.Raw("HTTP 403 Forbidden fetching the release list"),
        )
        assertState(
            name = "FirmwareSelectionStep-downloadInProgressWithError",
            state =
                "a download in flight that already surfaced an error: the error card above the progress " +
                    "card carrying the raw HTTP text and '45%' next to the spinner, and the tertiary " +
                    "recap naming the version being downloaded instead of the cached-package recap",
            content =
                listOf(
                    "HTTP 403 Forbidden fetching the release list",
                    "Downloading firmware...",
                    "45%",
                    "Will download: v1.9.0",
                    "Firmware will be downloaded when you proceed",
                ),
            forbidden =
                listOf(
                    "Selected: LilyGO T-Beam Supreme v1.8.5",
                    "Select a firmware version above to continue",
                    "Custom Firmware",
                ),
        )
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
        val noOp: () -> Unit = {}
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
                    onFirmwareSourceSelected = { noOp() },
                    onCustomUrlChanged = { noOp() },
                    onPickFile = noOp,
                    onBoardSelected = { noOp() },
                    onBandSelected = { noOp() },
                    onFirmwareSelected = { noOp() },
                    onDownloadFirmware = { noOp() },
                    onProvisionOnly = noOp,
                )
            }
        }
        composeRule.waitForIdle()
    }

    private fun assertState(
        name: String,
        state: String,
        content: List<String>,
        forbidden: List<String>,
    ) {
        val tree = composeRule.onRoot().snapshotTree()
        for (needle in content) {
            assertTrue("Semantics tree is missing '$needle':\n$tree", tree.contains(needle))
        }
        for (needle in forbidden) {
            assertTrue("Semantics tree must not contain '$needle':\n$tree", !tree.contains(needle))
        }
        assertSnapshot(name = name, state = state, tree = tree)
    }

    private fun assertSnapshot(
        name: String,
        state: String,
        tree: String,
    ) {
        val file = snapshotFile(name)
        val contents = "# $state\n${tree.trimEnd()}\n"
        if (recordRequested()) {
            file.parentFile?.mkdirs()
            file.writeText(contents, Charsets.UTF_8)
            return
        }
        assertTrue(
            "Semantics snapshot '${file.path}' is missing. Re-run with -PrecordTexts to record it.",
            file.exists(),
        )
        assertEquals(
            "Semantics tree differs from snapshot '$name' " +
                "(re-record with -PrecordTexts if the change is intentional)",
            file.readText(Charsets.UTF_8).trim(),
            contents.trim(),
        )
    }

    /** Same record switch as the text goldens: `-PrecordTexts` reaches the test JVM as `-DrecordTexts=true`. */
    private fun recordRequested(): Boolean {
        val value = System.getProperty("recordTexts").orEmpty()
        return value.isNotEmpty() && !value.equals("false", ignoreCase = true)
    }

    /** Resolves the snapshot dir from the repo root, whatever the test task's working dir is. */
    private fun snapshotFile(name: String): File {
        var dir = File("").absoluteFile
        while (!File(dir, "settings.gradle.kts").exists() && dir.parentFile != null) {
            dir = dir.parentFile
        }
        return File(dir, "app/src/test/resources/semantics/$name.txt")
    }

    companion object {
        /** A cached package on disk; the step only reads `board`, `version`, `frequencyBand` and `platform`. */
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

        /** A second cached package, so the cached row set is not a single chip. */
        private val CACHED_170 = CACHED_185.copy(version = "1.7.0")
    }
}
