package network.columba.app.ui.components

import android.app.Application
import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import network.columba.app.ui.R
import network.columba.app.micron.MicronElement
import network.columba.app.nomadnet.PageImageState
import network.columba.app.nomadnet.PageImageStatus
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast
import java.io.File
import java.io.FileOutputStream

/**
 * Layer B (interaction contract) for [MicronImageBlock].
 *
 * `MicronTextGoldenTest` renders the block but never touches it, and
 * [MicronImageBlockSemanticsTest] only reads the tree, so none of the component's three
 * callbacks is pinned anywhere:
 *  - `onImageTapToLoad`: the placeholder - and the `state = null` default a page shows before
 *    it has any state at all - is tappable; the states where a tap cannot do anything
 *    (denied, malformed) must not fire it, because the click is disabled there rather than
 *    merely unhandled.
 *  - `onImageReload`: failed is the one text state that retries.
 *  - `onCopyLink`: fed the element's raw url, only reachable from the long-press sheet.
 * Plus the tap-inert parity rule for a loaded image (upstream: tap does nothing, long press
 * is the only affordance) and the sheet's own dismiss contract.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class MicronImageBlockTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val tapToLoads = mutableListOf<Unit>()
    private val reloads = mutableListOf<Unit>()
    private val copiedLinks = mutableListOf<String>()
    private val imageFile: File by lazy { writeTestImage() }

    @Before
    fun pinLocaleAndClock() {
        TextGoldens.freezeClock()
    }

    @Test
    fun stateIsAbsent_clickFiresTapToLoad() {
        show(status = null)

        composeRule.onNodeWithTag(PLACEHOLDER_TAG).performClick()

        assertEquals("a placeholder must request exactly one load", 1, tapToLoads.size)
    }

    @Test
    fun deniedState_clickFiresNothing() {
        show(status = PageImageStatus.DENIED)

        composeRule.onNodeWithTag(DENIED_TAG).performClick()

        assertEquals("a denied image offers no retry", 0, tapToLoads.size)
        assertEquals("a denied image offers no reload", 0, reloads.size)
    }

    @Test
    fun malformedState_clickFiresNothing() {
        show(status = PageImageStatus.MALFORMED)

        composeRule.onNodeWithTag(MALFORMED_TAG).performClick()

        assertEquals("a malformed URL can never resolve to a fetch", 0, tapToLoads.size)
        assertEquals("a malformed URL must not queue a reload", 0, reloads.size)
    }

    @Test
    fun failedState_clickFiresReload() {
        show(status = PageImageStatus.FAILED)

        composeRule.onNodeWithTag(FAILED_TAG).performClick()

        assertEquals(1, reloads.size)
    }

    @Test
    fun loadedImage_tapStaysInert() {
        show(status = PageImageStatus.LOADED, file = imageFile)

        composeRule.onNodeWithTag(LOADED_TAG).performClick()

        assertEquals("upstream parity: tapping a loaded image does nothing", 0, reloads.size)
        assertEquals(0, tapToLoads.size)
        assertEquals(0, copiedLinks.size)
    }

    @Test
    fun loadedImage_longPressOpensActionSheetNamedByAlt() {
        show(status = PageImageStatus.LOADED, file = imageFile)

        longPressLoaded()

        composeRule.onNodeWithText(appString(R.string.micron_img_save_to_gallery)).assertExists()
        composeRule.onNodeWithText(appString(R.string.micron_img_reload)).assertExists()
        composeRule.onNodeWithText(appString(R.string.micron_img_copy_link)).assertExists()
        composeRule.onNodeWithText(ALT).assertExists()
    }

    @Test
    fun loadedImageWithBlankAlt_longPressTitlesSheetWithDefaultAlt() {
        show(status = PageImageStatus.LOADED, file = imageFile, alt = "")

        longPressLoaded()

        // The sheet title falls back to the generic alt, never to an empty header.
        composeRule.onNodeWithText(appString(R.string.micron_img_default_alt)).assertExists()
    }

    @Test
    fun actionSheetReload_firesReloadAndCloses() {
        show(status = PageImageStatus.LOADED, file = imageFile)
        longPressLoaded()

        composeRule.onNodeWithText(appString(R.string.micron_img_reload)).performClick()
        composeRule.waitForIdle()

        assertEquals(1, reloads.size)
        composeRule.onNodeWithTag(SHEET_TAG).assertDoesNotExist()
    }

    @Test
    fun actionSheetCopyLink_firesWithRawUrlAndCloses() {
        show(status = PageImageStatus.LOADED, file = imageFile)
        longPressLoaded()

        composeRule.onNodeWithText(appString(R.string.micron_img_copy_link)).performClick()
        composeRule.waitForIdle()

        assertEquals(listOf(URL), copiedLinks)
        composeRule.onNodeWithTag(SHEET_TAG).assertDoesNotExist()
    }

    @Test
    fun actionSheetSave_reportsTheGalleryWriteResult() {
        show(status = PageImageStatus.LOADED, file = imageFile)
        longPressLoaded()

        composeRule.onNodeWithText(appString(R.string.micron_img_save_to_gallery)).performClick()
        composeRule.waitForIdle()

        // The click reaches the MediaStore insert path. Robolectric's stub resolver hands back a
        // uri for it, so the success branch is the one that fires (the "could not save" branch
        // needs a resolver that returns null, which the shadow never does). What is pinned: the
        // action runs the gallery write, reports its outcome, and dismisses the sheet.
        assertEquals(appString(R.string.micron_img_saved_to_gallery), ShadowToast.getTextOfLatestToast())
        composeRule.onNodeWithTag(SHEET_TAG).assertDoesNotExist()
    }

    private fun longPressLoaded() {
        // A long press by event time: down, past ViewConfiguration's long-press timeout, up.
        //
        // Determinism guard: after a dialog-heavy test class has run in the same forked
        // JVM, the first composition here can still be sitting on a zero-size layout pass
        // (the loaded node reports empty bounds), and `down(center)` on an empty node is
        // silently a no-op - the sheet never opens and every sheet assertion below fails.
        // Wait for real bounds, and re-inject once if the sheet is still absent; the
        // starvation only ever swallows the first attempt, so a second press is stable.
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule
                .onAllNodesWithTag(LOADED_TAG)
                .fetchSemanticsNodes()
                .firstOrNull()
                ?.boundsInRoot
                ?.let { !it.isEmpty } == true
        }
        performLongPress()
        if (composeRule.onAllNodesWithTag(SHEET_TAG).fetchSemanticsNodes().isEmpty()) {
            performLongPress()
        }
        composeRule.waitForIdle()
    }

    private fun performLongPress() {
        composeRule.onNodeWithTag(LOADED_TAG).performTouchInput {
            down(center)
            advanceEventTime(1_000L)
            up()
        }
        composeRule.waitForIdle()
    }

    private fun show(
        status: PageImageStatus?,
        file: File? = null,
        alt: String = ALT,
    ) {
        composeRule.setContent {
            MaterialTheme {
                MicronImageBlock(
                    element =
                        MicronElement.Image(
                            alt = alt,
                            url = URL,
                            width = "40",
                            height = null,
                            align = null,
                        ),
                    state = status?.let { PageImageState(status = it, file = file) },
                    onImageTapToLoad = { tapToLoads += Unit },
                    onImageReload = { reloads += Unit },
                    onCopyLink = { copiedLinks += it },
                )
            }
        }
        composeRule.waitForIdle()
    }

    private fun appString(id: Int): String = composeRule.activity.getString(id)

    private companion object {
        const val ALT = "Node map"
        const val URL = "https://example.test/photo.png"
        const val PLACEHOLDER_TAG = "micron-image-placeholder"
        const val DENIED_TAG = "micron-image-denied"
        const val MALFORMED_TAG = "micron-image-malformed"
        const val FAILED_TAG = "micron-image-failed"
        const val LOADED_TAG = "micron-image-loaded"
        const val SHEET_TAG = "micron-image-sheet"

        /** A real decodable PNG: the LOADED arm decodes the file itself (`decodePageImageFile`). */
        fun writeTestImage(): File {
            val file = File.createTempFile("columba-micron-image", ".png")
            file.deleteOnExit()
            val bitmap = Bitmap.createBitmap(8, 4, Bitmap.Config.ARGB_8888)
            FileOutputStream(file).use { out -> bitmap.compress(Bitmap.CompressFormat.PNG, 100, out) }
            return file
        }
    }
}
