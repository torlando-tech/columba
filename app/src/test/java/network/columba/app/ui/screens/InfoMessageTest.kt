package network.columba.app.ui.screens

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
import androidx.compose.ui.test.onNodeWithText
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
 * Layer B (interaction contract) for [InfoMessage] — `InterfaceManagementScreen.kt:1218`, issue 175.
 *
 * The notice banner: the caller's text, three seconds, then gone. Its sibling [ErrorMessage] is
 * harness by `ErrorMessageTest`, and the two are structurally the same three widgets — same `Card`,
 * same row, same typography — differing only in which color role the card takes, which glyph is
 * dropped in, and how long the timer runs. That makes the interesting failures here the quiet ones: a
 * banner that says "Configuration saved" in alarm red, or an informational notice that lingers as long
 * as a failure. So the window is measured against the clock, and the identity of the banner is read off
 * the drawn frame: tertiary container under, tertiary glyph on top, and far from the error role.
 *
 * The palette belongs to this file, chosen so the info and error roles cannot be confused; installing a
 * theme into `MaterialTheme` is `ColumbaThemeTest`'s contract. The clock is parked following
 * `SuccessMessageTest`, with ±100ms of frame slack around the window. Requires
 * [GraphicsMode.Mode.NATIVE] (plan §2.1); capture follows `SignalStrengthIndicatorTest`.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class)
class InfoMessageTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private var dismisses = 0

    @Test
    fun rendersTheCallersMessage_andDoesNotDismissItselfOnComposition() {
        renderParked()

        composeRule.onNodeWithText(MESSAGE, substring = false).assertIsDisplayed()
        assertEquals("composing the notice must not dismiss it", 0, dismisses)
    }

    @Test
    fun staysUpForTheWholeThreeSecondWindow() {
        renderParked()

        composeRule.mainClock.advanceTimeBy(INFO_WINDOW_MS - MARGIN_MS)

        assertEquals(
            "a notice the user has not had three seconds to read must still be up",
            0,
            dismisses,
        )
        composeRule.onNodeWithText(MESSAGE, substring = false).assertIsDisplayed()
    }

    @Test
    fun dismissesItselfOnce_whenTheWindowCloses() {
        renderParked()

        composeRule.mainClock.advanceTimeBy(INFO_WINDOW_MS + MARGIN_MS)

        assertEquals("the notice must dismiss itself when its window closes", 1, dismisses)

        composeRule.mainClock.advanceTimeBy(INFO_WINDOW_MS)
        assertEquals("the auto-dismiss timer must not re-fire", 1, dismisses)
    }

    /**
     * Which of the two identical-looking banners this is, decided by paint: the card sits on the
     * tertiary (info) container rather than the error container, and the glyph is the tertiary ink
     * rather than the error ink.
     */
    @Test
    fun paintsTheInfoContainerAndTheInfoGlyph() {
        renderParked()
        val frame = captureWindow()

        val container = frame.dominantPaint()
        assertEquals("the notice's container must be the info role", TERTIARY_CONTAINER.toArgb().hex(), container.hex())
        assertTrue(
            "an informational notice must not wear the error container: ${container.hex()}",
            driftTo(container, ERROR_CONTAINER.toArgb()) > DISTINGUISH_TOLERANCE,
        )
        val glyph = frame.countNear(TERTIARY.toArgb(), INK_TOLERANCE)
        assertTrue(
            "the info glyph must be painted in the tertiary color; found $glyph matching pixels",
            glyph >= MIN_GLYPH_PIXELS,
        )
    }

    private fun renderParked() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            MaterialTheme(colorScheme = HARNESS_SCHEME) {
                Box(modifier = Modifier.fillMaxSize().background(FIELD)) {
                    InfoMessage(message = MESSAGE, onDismiss = { dismisses++ })
                }
            }
        }
        composeRule.mainClock.advanceTimeByFrame()
    }

    private fun captureWindow(): Frame {
        val content = composeRule.activity.findViewById<FrameLayout>(android.R.id.content)
        val host: View = content.getChildAt(content.childCount - 1)
        assertTrue("No Compose host view was attached to the activity", host.width > 0)
        val bitmap = Bitmap.createBitmap(host.width, host.height, Bitmap.Config.ARGB_8888)
        host.draw(Canvas(bitmap))
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        return Frame(pixels, bitmap.width)
    }

    private class Frame(
        private val pixels: IntArray,
        private val width: Int,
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

        /** The tone covering the most of the frame: the card's flat container, never glyph antialiasing. */
        fun dominantPaint(): Int {
            val counts = HashMap<Int, Int>()
            forEachPainted { x, y ->
                val argb = pixel(x, y)
                counts[argb] = (counts[argb] ?: 0) + 1
            }
            val painted = counts.maxByOrNull { it.value }
            assertTrue(
                "nothing was painted on the field; the notice did not render",
                painted != null && painted.value >= MIN_DOMINANT_PIXELS,
            )
            return painted?.key ?: 0
        }

        fun countNear(
            argb: Int,
            tolerance: Int,
        ): Int {
            var matches = 0
            forEachPainted { x, y -> if (driftTo(pixel(x, y), argb) <= tolerance) matches++ }
            return matches
        }

        private inline fun forEachPainted(block: (x: Int, y: Int) -> Unit) {
            for (y in 0 until pixels.size / width) {
                for (x in 0 until width) {
                    if (isPainted(x, y)) block(x, y)
                }
            }
        }
    }

    private companion object {
        const val MESSAGE = "Configuration saved."
        const val INFO_WINDOW_MS = 3_000L
        const val MARGIN_MS = 100L

        const val WHITE_CHANNEL = 250
        const val INK_TOLERANCE = 24
        const val DISTINGUISH_TOLERANCE = 40

        const val MIN_DOMINANT_PIXELS = 2_000
        const val MIN_GLYPH_PIXELS = 30

        val FIELD = Color.White
        val ERROR_CONTAINER = Color(0xFFE05A4A)
        val TERTIARY = Color(0xFF00A050)
        val TERTIARY_CONTAINER = Color(0xFF4A6AE0)

        val HARNESS_SCHEME =
            lightColorScheme(
                primary = Color(0xFF303F9F),
                error = Color(0xFFB00020),
                errorContainer = ERROR_CONTAINER,
                tertiary = TERTIARY,
                tertiaryContainer = TERTIARY_CONTAINER,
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
