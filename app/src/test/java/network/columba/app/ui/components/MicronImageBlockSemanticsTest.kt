package network.columba.app.ui.components

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import network.columba.app.R
import network.columba.app.micron.MicronElement
import network.columba.app.nomadnet.PageImageState
import network.columba.app.nomadnet.PageImageStatus
import network.columba.app.test.snapshotTree
import network.columba.app.viewmodel.UiMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileOutputStream

/**
 * Layer A (semantics snapshot) for [MicronImageBlock].
 *
 * `MicronTextGoldenTest` already dumps the strings of the two states a page shows before
 * any fetch decision lands (null-state placeholder, mid-download loading), so those are
 * not re-recorded here. What is unpinned is the rest of the `when (status)` arms - the
 * decoded image and the denied / failed / malformed boxes - and the structure the string
 * dump cannot see: which block offers a tap affordance and which does not.
 *
 * Each state puts its own `testTag` on the block, so every golden is scoped to the
 * component instead of the test host window.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class MicronImageBlockSemanticsTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val imageFile: File by lazy { writeTestImage() }

    @Before
    fun pinLocaleAndClock() {
        TextGoldens.freezeClock()
    }

    @Test
    fun snapshot_loadedStateRendersBareImageWithAltAsDescription() {
        show(PageImageStatus.LOADED, file = imageFile)
        // The LOADED branch decodes the cached file on Dispatchers.IO, so Compose can already
        // be idle while the row still holds the same-width blank that stands in during the
        // decode. Wait for the image node itself rather than racing it for the golden.
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithContentDescription(ALT).fetchSemanticsNodes().isNotEmpty()
        }

        val tree = blockTree("micron-image-loaded")
        // Upstream parity: the image itself, no card, no scrim, alt as the only text.
        expects(tree, ALT)
        assertTrue(
            "the LOADED block must not grow placeholder chrome text",
            !tree.contains(tapToLoad()) && !tree.contains(accessDenied()),
        )
        assertGolden("MicronImageBlock-loaded", tree)
    }

    @Test
    fun snapshot_deniedStateShowsDenialTextWithoutRetryAffordance() {
        show(PageImageStatus.DENIED)

        val tree = blockTree("micron-image-denied")
        expects(tree, ALT, accessDenied())
        assertEquals(
            "a denied image must not offer a tap that cannot succeed",
            -1,
            tree.indexOf(tapToLoad()),
        )
        assertGolden("MicronImageBlock-denied", tree)
    }

    @Test
    fun snapshot_failedStateShowsTheStatesOwnErrorAndRetry() {
        val error = "Media timeout after 60s"
        show(PageImageStatus.FAILED, error = UiMessage.Raw(error))

        val tree = blockTree("micron-image-failed")
        expects(tree, ALT, error, tapToLoad())
        // The generic string must not shadow a state-supplied error.
        assertEquals(-1, tree.indexOf(appString(R.string.page_image_error_loading)))
        assertGolden("MicronImageBlock-failed", tree)
    }

    @Test
    fun snapshot_malformedStateShowsInvalidUrlWithoutRetry() {
        show(PageImageStatus.MALFORMED)

        val tree = blockTree("micron-image-malformed")
        expects(tree, ALT, appString(R.string.page_image_invalid_url))
        assertEquals(
            "a malformed URL can never resolve to a fetch, so no retry is offered",
            -1,
            tree.indexOf(tapToLoad()),
        )
        assertGolden("MicronImageBlock-malformed", tree)
    }

    @Test
    fun snapshot_longPressActionSheetOfLoadedImage() {
        show(PageImageStatus.LOADED, file = imageFile)
        // A long press by event time: down, past ViewConfiguration's long-press timeout, up.
        composeRule.onNodeWithTag(LOADED_TAG).performTouchInput {
            down(center)
            advanceEventTime(1_000L)
            up()
        }
        composeRule.waitForIdle()

        val tree = composeRule.onAllNodesWithTag(SHEET_TAG)[0].snapshotTree()
        expects(tree, ALT, saveToGallery(), reloadImage(), copyImageLink())
        assertGolden("MicronImageBlock-actionSheet", tree)
    }

    private fun show(
        status: PageImageStatus,
        file: File? = null,
        error: UiMessage? = null,
    ) {
        composeRule.setContent {
            MaterialTheme {
                MicronImageBlock(
                    element =
                        MicronElement.Image(
                            alt = ALT,
                            url = "https://example.test/photo.png",
                            width = "40",
                            height = null,
                            align = null,
                        ),
                    state = PageImageState(status = status, file = file, error = error),
                )
            }
        }
        composeRule.waitForIdle()
    }

    private fun blockTree(tag: String): String = composeRule.onNodeWithTag(tag).snapshotTree()

    private fun tapToLoad(): String = appString(R.string.micron_img_tap_to_load)

    private fun accessDenied(): String = appString(R.string.micron_img_access_denied)

    private fun saveToGallery(): String = appString(R.string.micron_img_save_to_gallery)

    private fun reloadImage(): String = appString(R.string.micron_img_reload)

    private fun copyImageLink(): String = appString(R.string.micron_img_copy_link)

    private fun appString(id: Int): String = ApplicationProvider.getApplicationContext<Context>().getString(id)

    private fun expects(
        tree: String,
        vararg texts: String,
    ) {
        texts.forEach { assertTrue("snapshot lost '$it'", tree.contains(it)) }
    }

    private fun assertGolden(
        name: String,
        tree: String,
    ) {
        val file = goldenFile(name)
        val normalized = tree.normalized()
        if (recording) {
            file.parentFile?.mkdirs()
            file.writeText(normalized)
            return
        }
        assertTrue(
            "Semantics snapshot '$name' is missing - record it with " +
                "./gradlew :app:testNoSentryKotlinBackendDebugUnitTest --tests " +
                "'${javaClass.name}' -PrecordTexts, review the recorded tree, and re-run.",
            file.exists(),
        )
        val expected = file.readText().normalized()
        assertTrue(
            "Semantics tree differs from snapshot '$name'\n" +
                "--- expected (${file.path}) ---\n$expected\n--- actual ---\n$normalized",
            expected == normalized,
        )
    }

    // REMOVE-AFTER-#1332 - local copy of the central sanitizer, same shape as the copies
    // in the earlier wave-1 layer-A tests (findings/harness-wave1-snapshot-recipe.md §1).
    // printToString() renders some property values with Object.toString(), which carries a
    // per-JVM identity hash; folding it keeps a golden recorded in one test JVM from
    // drifting in the next.
    private fun String.normalized(): String = replace(identityHash) { "${it.groupValues[1]}@<id>" }

    private fun goldenFile(name: String): File {
        val workingDir = File(System.getProperty("user.dir"))
        val candidates =
            listOf(
                File(workingDir, "src/test/resources/semantics/$name.txt"),
                File(workingDir, "app/src/test/resources/semantics/$name.txt"),
            )
        return candidates.firstOrNull { it.exists() } ?: candidates.first()
    }

    private companion object {
        const val ALT = "Node map"
        const val LOADED_TAG = "micron-image-loaded"
        const val SHEET_TAG = "micron-image-sheet"

        val identityHash = Regex("""([A-Z][A-Za-z0-9_$.]*)@([0-9a-fA-F]{1,8})(?=')""")

        val recording: Boolean
            get() =
                System.getProperty("recordTexts")?.toBooleanStrictOrNull()
                    ?: System.getenv("RECORD_TEXTS")?.toBooleanStrictOrNull()
                    ?: false

        /**
         * A real, decodable PNG: the LOADED branch decodes the cached file itself
         * (`decodePageImageFile`), so an empty or truncated file would keep it in the
         * "decode in flight" placeholder Box instead of rendering the image.
         */
        fun writeTestImage(): File {
            val file = File.createTempFile("columba-micron-image", ".png")
            file.deleteOnExit()
            val bitmap = Bitmap.createBitmap(8, 4, Bitmap.Config.ARGB_8888)
            FileOutputStream(file).use { out -> bitmap.compress(Bitmap.CompressFormat.PNG, 100, out) }
            return file
        }
    }
}
