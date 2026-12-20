package network.columba.app.ui.components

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
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.test.core.app.ApplicationProvider
import network.columba.app.ui.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

/**
 * Layer B (interaction contract) for [ExperimentalChip] — `QualitySelectionDialog.kt:372`, issue 175.
 *
 * The counterpart of `RecommendedChipTest`, and the more consequential of the two: this chip marks a
 * transfer-quality option as one that "may not work well", so a user who picks it having seen a star
 * instead has been told the opposite of what the dialog knows. Like its sibling it takes no parameters,
 * which leaves four observable promises — the accessibility label, the 18dp height the option row is
 * laid out around, the warning tint, and the triangle. Only the first two reach the accessibility tree;
 * glyph and tint exist only as pixels, and they are exactly the two things a copy-paste from the
 * recommended chip would get wrong while leaving every semantics query intact.
 *
 * The triangle is identified by silhouette the other way round: its widest painted row is its base, at
 * the very bottom of the glyph, where a star's widest row is its two side points well above the middle.
 * The palette is this file's own. Requires [GraphicsMode.Mode.NATIVE] for real draw commands (plan §2.1);
 * capture follows `SignalStrengthIndicatorTest`.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class)
class ExperimentalChipTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val label: String
        get() = ApplicationProvider.getApplicationContext<Application>().getString(R.string.quality_experimental)

    @Test
    fun isLabeledWithTheExperimentalAccessibilityString() {
        mountChip()

        composeRule.onNodeWithContentDescription(label, substring = false).assertIsDisplayed()
        composeRule
            .onNodeWithContentDescription(
                ApplicationProvider.getApplicationContext<Application>().getString(R.string.quality_recommended),
                substring = false,
            ).assertDoesNotExist()
    }

    @Test
    fun isEighteenDpTall() {
        mountChip()

        val bounds = composeRule.onNodeWithContentDescription(label, substring = false).fetchSemanticsNode().boundsInRoot
        val density = composeRule.activity.resources.displayMetrics.density
        val heightDp = bounds.height / density
        assertTrue(
            "the chip is ${heightDp}dp tall, not the ${CHIP_HEIGHT_DP}dp its option row is laid out around",
            abs(heightDp - CHIP_HEIGHT_DP) <= SIZE_TOLERANCE_DP,
        )
    }

    @Test
    fun paintsTheWarningTintNotTheRecommendedColor() {
        mountChip()

        val ink = inkOfChip()
        assertEquals(
            "an experimental mark must be painted in the warning role, not the recommended one",
            EXPERIMENTAL.toArgb().hex(),
            ink.dominantColor.hex(),
        )
        assertTrue(
            "the experimental color must be tellable apart from the recommended one: ${ink.dominantColor.hex()}",
            driftTo(ink.dominantColor, RECOMMENDED.toArgb()) > DISTINGUISH_TOLERANCE,
        )
    }

    /**
     * The warning triangle is widest at its base. A star puts its widest row near the side points, which
     * is what the recommended chip is asserted to do in `RecommendedChipTest`.
     */
    @Test
    fun theGlyphIsAWarningTriangleWidestAtItsBase() {
        mountChip()

        val ink = inkOfChip()
        assertTrue(
            "the chip is only ${ink.pixels}px of ink; the capture caught no glyph to measure",
            ink.pixels >= MIN_INK_PIXELS,
        )
        assertTrue(
            "the chip's widest ink row sits ${(ink.widestRowRatio * 100).toInt()}% down the glyph; " +
                "a warning triangle puts it at the base, a star at its side points",
            ink.widestRowRatio > TRIANGLE_WIDEST_ROW_MIN_RATIO,
        )
    }

    private fun mountChip() {
        composeRule.setContent {
            MaterialTheme(colorScheme = HARNESS_SCHEME) {
                Box(modifier = Modifier.fillMaxSize().background(FIELD)) {
                    ExperimentalChip()
                }
            }
        }
        composeRule.waitForIdle()
    }

    private fun inkOfChip(): Ink {
        val bounds = composeRule.onNodeWithContentDescription(label, substring = false).fetchSemanticsNode().boundsInRoot
        val frame = captureWindow()
        return frame.ink(
            left = bounds.left.toInt().coerceAtLeast(0),
            top = bounds.top.toInt().coerceAtLeast(0),
            right = bounds.right.toInt().coerceAtMost(frame.width - 1),
            bottom = bounds.bottom.toInt().coerceAtMost(frame.height - 1),
        )
    }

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

    /** What one glyph looks like: the tone it paints in and the silhouette that tone draws. */
    private class Ink(
        val dominantColor: Int,
        val pixels: Int,
        val widestRowRatio: Float,
    )

    private class Frame(
        private val pixels: IntArray,
        val width: Int,
        val height: Int,
    ) {
        private fun pixel(
            x: Int,
            y: Int,
        ): Int = pixels[y * width + x]

        private fun isPainted(
            x: Int,
            y: Int,
        ): Boolean {
            val argb = pixel(x, y)
            if ((argb ushr 24) == 0) return false
            return ((argb shr 16) and 0xFF) < WHITE_CHANNEL ||
                ((argb shr 8) and 0xFF) < WHITE_CHANNEL ||
                (argb and 0xFF) < WHITE_CHANNEL
        }

        fun ink(
            left: Int,
            top: Int,
            right: Int,
            bottom: Int,
        ): Ink {
            val counts = HashMap<Int, Int>()
            val rowWidths = HashMap<Int, Int>()
            var minY = Int.MAX_VALUE
            var maxY = -1
            for (y in top..bottom) {
                for (x in left..right) {
                    if (!isPainted(x, y)) continue
                    counts[pixel(x, y)] = (counts[pixel(x, y)] ?: 0) + 1
                    rowWidths[y] = (rowWidths[y] ?: 0) + 1
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }
            }
            assertTrue("the chip painted nothing inside its own bounds", counts.isNotEmpty())
            val widestRow = rowWidths.maxByOrNull { it.value }!!.key
            val span = (maxY - minY).coerceAtLeast(1)
            return Ink(
                dominantColor = counts.maxByOrNull { it.value }!!.key,
                pixels = counts.values.sum(),
                widestRowRatio = (widestRow - minY).toFloat() / span,
            )
        }
    }

    private companion object {
        const val CHIP_HEIGHT_DP = 18f
        const val SIZE_TOLERANCE_DP = 1f

        /** Below this the "widest row" would be a guess about a handful of antialiased pixels. */
        const val MIN_INK_PIXELS = 60

        /** A triangle's base is the widest row; a star's is ~40% down. This sits between, far from both. */
        const val TRIANGLE_WIDEST_ROW_MIN_RATIO = 0.85f

        const val WHITE_CHANNEL = 250
        const val DISTINGUISH_TOLERANCE = 40

        val FIELD = Color.White
        val RECOMMENDED = Color(0xFF303F9F)
        val EXPERIMENTAL = Color(0xFF00A050)

        val HARNESS_SCHEME =
            lightColorScheme(
                primary = RECOMMENDED,
                tertiary = EXPERIMENTAL,
            )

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
