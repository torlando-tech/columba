package network.columba.app.ui.screens.settings.cards

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import network.columba.app.R
import network.columba.app.ui.theme.AppTheme
import network.columba.app.ui.theme.CustomTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

/**
 * Layer B (interaction contract) for [ThemeColorPreview], mounted alone rather than at the foot of
 * `ThemeSelectionCard` (issue 165, `plan-harness.md` §1).
 *
 * The preview is the only place a theme's actual colors are shown before the user commits to it, and
 * all three swatches are bare background circles — no semantics, so no text assertion can see them.
 * The chips above it are harnessed elsewhere; what stayed unobserved are the preview's own failure
 * modes: painting one palette whatever is selected, ignoring `isDark` so light swatches sit under a
 * "Dark mode" caption, and a swatch order that no longer reads primary → secondary → tertiary.
 *
 * Both palettes are supplied by this test as [CustomTheme]s, so every expectation is a value the test
 * owns rather than a restatement of the production palette. Requires [GraphicsMode.Mode.NATIVE] —
 * Robolectric's legacy renderer records no real draw commands (see `ComposeUiHarness` §2.1 note).
 * Frame capture follows `SimpleScrollbarTest`.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class)
class ThemeColorPreviewTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val themeState = mutableStateOf<AppTheme>(FIRST)
    private val isDarkState = mutableStateOf(false)

    private val density: Float
        get() = composeRule.activity.resources.displayMetrics.density

    @Before
    fun mountPreview() {
        composeRule.setContent {
            MaterialTheme {
                Box(modifier = Modifier.fillMaxSize().background(Color.White)) {
                    ThemeColorPreview(theme = themeState.value, isDark = isDarkState.value)
                }
            }
        }
        composeRule.waitForIdle()
    }

    @Test
    fun theSwatchesPaintTheSelectedPalettesPrimaryThenSecondaryThenTertiary() {
        setPreview(theme = FIRST, isDark = false)

        val painted = paintedSwatches()
        assertEquals("three swatches are expected; painted ${painted.map { it.color.hex() }}", 3, painted.size)
        assertColors(LIGHT_TRIO, painted.map { it.color })
    }

    @Test
    fun isDarkRepaintsEverySwatchFromTheDarkPalette() {
        setPreview(theme = FIRST, isDark = true)

        val painted = paintedSwatches().map { it.color }
        assertColors(DARK_TRIO, painted)
        val leftovers = painted.filter { candidate -> LIGHT_TRIO.any { driftTo(candidate, it) <= COLOR_TOLERANCE } }
        assertEquals(
            "a dark-mode preview must not keep any light-palette swatch: ${leftovers.map { it.hex() }}",
            emptyList<Int>(),
            leftovers,
        )
    }

    @Test
    fun pickingAnotherThemeRepaintsEverySwatch() {
        setPreview(theme = FIRST, isDark = false)
        assertColors(LIGHT_TRIO, paintedSwatches().map { it.color })

        setPreview(theme = SECOND, isDark = false)

        assertColors(SECOND_LIGHT_TRIO, paintedSwatches().map { it.color })
    }

    @Test
    fun thePreviewIsThreeEqualCirclesOnOneLineAfterItsLabel() {
        setPreview(theme = FIRST, isDark = false)
        val swatches = paintedSwatches()

        assertEquals("three swatches, found ${swatches.size}", 3, swatches.size)
        swatches.forEachIndexed { index, swatch ->
            val widthDp = swatch.widthPx / density
            val heightDp = swatch.heightPx / density
            assertTrue(
                "swatch ${index + 1} measures ${widthDp}x${heightDp} dp, not the ${SWATCH_DP} dp circle",
                abs(widthDp - SWATCH_DP) <= SWATCH_SIZE_TOLERANCE_DP &&
                    abs(heightDp - SWATCH_DP) <= SWATCH_SIZE_TOLERANCE_DP,
            )
            assertTrue(
                "swatch ${index + 1} fills ${swatch.fillRatio} of its bounding box, its center is " +
                    "${if (swatch.centerPainted) "painted" else "bare"} and its corners are " +
                    "${if (swatch.cornersClear) "clear" else "painted"}: a disc inscribed in that box " +
                    "covers π/4 ≈ 0.79 and leaves its four corners white, while a square covers 1.0 " +
                    "with painted corners",
                swatch.fillRatio <= CIRCLE_MAX_FILL && swatch.cornersClear && swatch.centerPainted,
            )
        }
        swatches.drop(1).forEachIndexed { previous, swatch ->
            val gapDp = (swatch.left - swatches[previous].right - 1) / density
            assertTrue(
                "the gap before swatch ${previous + 2} is $gapDp dp, not the spaced-by row it should be",
                abs(gapDp - SWATCH_GAP_DP) <= SWATCH_GAP_TOLERANCE_DP,
            )
        }
        val tops = swatches.map { it.top }
        assertTrue("the swatches must sit on one line, tops $tops", (tops.max() - tops.min()) <= ROW_TOLERANCE_PX)

        val label = composeRule.onNodeWithText(resText(R.string.settings_theme_preview_label)).fetchSemanticsNode()
        assertTrue(
            "the swatches must follow the 'Preview:' caption, not precede it",
            swatches.first().left >= label.boundsInRoot.right.toInt() - ROW_TOLERANCE_PX,
        )
    }

    @Test
    fun theCaptionNamesThePreviewAndTheModeInEffect() {
        setPreview(theme = FIRST, isDark = false)
        composeRule.onNodeWithText(resText(R.string.settings_theme_preview_label)).assertExists()
        composeRule.onNodeWithText(resText(R.string.settings_theme_light_mode)).assertExists()
        composeRule.onNodeWithText(resText(R.string.settings_theme_dark_mode)).assertDoesNotExist()

        setPreview(theme = FIRST, isDark = true)
        composeRule.onNodeWithText(resText(R.string.settings_theme_dark_mode)).assertExists()
        composeRule.onNodeWithText(resText(R.string.settings_theme_light_mode)).assertDoesNotExist()
    }

    private fun assertColors(
        expected: List<Int>,
        painted: List<Int>,
    ) {
        assertEquals(
            "expected ${expected.map { it.hex() }}, painted ${painted.map { it.hex() }}",
            expected.size,
            painted.size,
        )
        expected.zip(painted).forEachIndexed { index, (want, got) ->
            assertTrue(
                "swatch ${index + 1} painted ${got.hex()} instead of ${want.hex()}, off by " +
                    "${driftTo(want, got)} per channel",
                driftTo(want, got) <= COLOR_TOLERANCE,
            )
        }
    }

    private fun setPreview(
        theme: AppTheme,
        isDark: Boolean,
    ) {
        composeRule.runOnIdle {
            themeState.value = theme
            isDarkState.value = isDark
        }
        composeRule.waitForIdle()
    }

    /**
     * The opaque blobs the preview paints, left to right. Pixels are grouped by exact color; a group
     * becomes a swatch when its bounding box is circle-sized, and it carries its own shape
     * measurements (fill ratio, painted center, clear corners) so the roundness claim is measured
     * rather than assumed. The caption's ink is one color spread over a wide, short box, so it never
     * becomes a candidate.
     */
    private fun paintedSwatches(): List<Swatch> {
        val frame = captureWindow()
        val boxes = HashMap<Int, IntArray>()
        for (y in 0 until frame.height) {
            for (x in 0 until frame.width) {
                val argb = pixel(frame, x, y)
                if (isBackground(argb)) continue
                val box = boxes.getOrPut(argb) { intArrayOf(x, y, x, y, 0) }
                if (x < box[0]) box[0] = x
                if (x > box[2]) box[2] = x
                if (y < box[1]) box[1] = y
                if (y > box[3]) box[3] = y
                box[4] += 1
            }
        }
        return boxes.entries.mapNotNull { (color, box) -> swatchOrNull(color, box, frame) }.sortedBy { it.left }
    }

    private fun swatchOrNull(
        color: Int,
        box: IntArray,
        frame: Frame,
    ): Swatch? {
        val widthDp = (box[2] - box[0] + 1) / density
        val heightDp = (box[3] - box[1] + 1) / density
        val circleSized = widthDp in SWATCH_MIN_DP..SWATCH_MAX_DP && heightDp in SWATCH_MIN_DP..SWATCH_MAX_DP
        val fillRatio = box[4].toFloat() / ((box[2] - box[0] + 1) * (box[3] - box[1] + 1))
        val solid = box[4] >= MIN_SWATCH_PIXELS && fillRatio >= MIN_BLOB_FILL
        return if (circleSized && solid) {
            Swatch(
                color = color,
                left = box[0],
                top = box[1],
                right = box[2],
                bottom = box[3],
                pixels = box[4],
                fillRatio = fillRatio,
                centerPainted = !isBackground(pixel(frame, (box[0] + box[2]) / 2, (box[1] + box[3]) / 2)),
                cornersClear = corners(box).all { (x, y) -> isBackground(pixel(frame, x, y)) },
            )
        } else {
            null
        }
    }

    /** The four bounding-box corners, inset past the antialiasing band. */
    private fun corners(box: IntArray): List<Pair<Int, Int>> {
        val left = box[0] + CORNER_INSET_PX
        val right = box[2] - CORNER_INSET_PX
        val top = box[1] + CORNER_INSET_PX
        val bottom = box[3] - CORNER_INSET_PX
        return listOf(left to top, right to top, left to bottom, right to bottom)
    }

    /** Draws the activity's Compose host view into a frame of ARGB pixels. */
    private fun captureWindow(): Frame {
        val content = composeRule.activity.findViewById<FrameLayout>(android.R.id.content)
        val host: View = content.getChildAt(content.childCount - 1)
        assertTrue("No Compose host view was attached to the activity", host.width > 0)
        val bitmap = Bitmap.createBitmap(host.width, host.height, Bitmap.Config.ARGB_8888)
        host.draw(Canvas(bitmap))
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        return Frame(pixels, bitmap.width, bitmap.height)
    }

    private fun resText(id: Int): String = ApplicationProvider.getApplicationContext<Application>().getString(id)

    private data class Swatch(
        val color: Int,
        val left: Int,
        val top: Int,
        val right: Int,
        val bottom: Int,
        val pixels: Int,
        val fillRatio: Float,
        val centerPainted: Boolean,
        val cornersClear: Boolean,
    ) {
        val widthPx: Int get() = right - left + 1
        val heightPx: Int get() = bottom - top + 1
    }

    private class Frame(
        val pixels: IntArray,
        val width: Int,
        val height: Int,
    )

    private companion object {
        val FIRST_PRIMARY = Color(0xFFB00020).toArgb()
        val FIRST_SECONDARY = Color(0xFF107C10).toArgb()
        val FIRST_TERTIARY = Color(0xFF1010B0).toArgb()
        val DARK_PRIMARY = Color(0xFF00A0E0).toArgb()
        val DARK_SECONDARY = Color(0xFFE0A000).toArgb()
        val DARK_TERTIARY = Color(0xFF8020C0).toArgb()
        val SECOND_PRIMARY = Color(0xFF5A2A8A).toArgb()
        val SECOND_SECONDARY = Color(0xFFB35A00).toArgb()
        val SECOND_TERTIARY = Color(0xFF00666E).toArgb()

        val LIGHT_TRIO = listOf(FIRST_PRIMARY, FIRST_SECONDARY, FIRST_TERTIARY)
        val DARK_TRIO = listOf(DARK_PRIMARY, DARK_SECONDARY, DARK_TERTIARY)
        val SECOND_LIGHT_TRIO = listOf(SECOND_PRIMARY, SECOND_SECONDARY, SECOND_TERTIARY)

        val FIRST: AppTheme =
            CustomTheme(
                id = 1L,
                displayName = "Test A",
                description = "swatch contract",
                lightColorScheme = lightColorScheme(primary = Color(FIRST_PRIMARY), secondary = Color(FIRST_SECONDARY), tertiary = Color(FIRST_TERTIARY)),
                darkColorScheme = darkColorScheme(primary = Color(DARK_PRIMARY), secondary = Color(DARK_SECONDARY), tertiary = Color(DARK_TERTIARY)),
            )

        val SECOND: AppTheme =
            CustomTheme(
                id = 2L,
                displayName = "Test B",
                description = "swatch contract",
                lightColorScheme =
                    lightColorScheme(
                        primary = Color(SECOND_PRIMARY),
                        secondary = Color(SECOND_SECONDARY),
                        tertiary = Color(SECOND_TERTIARY),
                    ),
                darkColorScheme = darkColorScheme(primary = Color(DARK_PRIMARY), secondary = Color(DARK_SECONDARY), tertiary = Color(DARK_TERTIARY)),
            )

        const val SWATCH_DP = 32f
        const val SWATCH_MIN_DP = 26f
        const val SWATCH_MAX_DP = 38f
        const val SWATCH_SIZE_TOLERANCE_DP = 4f
        const val SWATCH_GAP_DP = 8f
        const val SWATCH_GAP_TOLERANCE_DP = 4f
        const val ROW_TOLERANCE_PX = 2

        /** A 32dp circle is ~800dp² of ink; no caption glyph run is boxy enough to pass for one. */
        const val MIN_SWATCH_PIXELS = 200

        /** Noise floor for a candidate blob; roundness itself is asserted in the test. */
        const val MIN_BLOB_FILL = 0.5f

        /** A disc inscribed in its box covers π/4 ≈ 0.79 of it; a square covers 1.0. */
        const val CIRCLE_MAX_FILL = 0.88f

        /** How far inside the bounding box to sample a corner, past the antialiasing band. */
        const val CORNER_INSET_PX = 2

        const val COLOR_TOLERANCE = 12
        const val WHITE_CHANNEL = 250

        fun pixel(
            frame: Frame,
            x: Int,
            y: Int,
        ): Int = frame.pixels[y * frame.width + x]

        fun isBackground(argb: Int): Boolean {
            if ((argb ushr 24) == 0) return true
            val red = (argb shr 16) and 0xFF
            val green = (argb shr 8) and 0xFF
            val blue = argb and 0xFF
            return red >= WHITE_CHANNEL && green >= WHITE_CHANNEL && blue >= WHITE_CHANNEL
        }

        fun driftTo(
            a: Int,
            b: Int,
        ): Int =
            maxOf(
                abs(((a shr 16) and 0xFF) - ((b shr 16) and 0xFF)),
                abs(((a shr 8) and 0xFF) - ((b shr 8) and 0xFF)),
                abs((a and 0xFF) - (b and 0xFF)),
            )

        fun Int.hex(): String = "0x%08X".format(this)
    }
}
