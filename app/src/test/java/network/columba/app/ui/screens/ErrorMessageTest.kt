package network.columba.app.ui.screens

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
 * Layer B (interaction contract) for [ErrorMessage] — `InterfaceManagementScreen.kt:1183`, issue 175.
 *
 * The banner is the interface list's failure notice: it prints the caller's message, paints itself in
 * the error palette, and walks itself out after a five-second window. The palette half is the reason to
 * mount the real composable rather than read it: [ErrorMessage], [InfoMessage] and `SuccessMessage` are
 * the same `Card` + icon + text differing *only* in the color role and the length of the delay, so a
 * copy-paste between them is invisible to every text assertion available. The container color is
 * therefore read off the drawn frame, and the window is measured against the sibling banner it stacks
 * with ([outlivesTheInfoBannerStackedBesideIt]) — the only way to catch the two quietly sharing one
 * delay constant.
 *
 * The palette is supplied by this file, its error and info roles deliberately far apart, so every
 * expectation is a value the test owns rather than a Material 3 default that could move under a library
 * upgrade; installing a theme into `MaterialTheme` is `ColumbaThemeTest`'s contract, not this one's.
 *
 * Timing follows `SuccessMessageTest`: the clock is parked, so the window is advanced by the test rather
 * than waited on, with ±100ms of slack because the clock advances in frames and the effect arms on the
 * frame that composes it. Requires [GraphicsMode.Mode.NATIVE] — Robolectric's legacy renderer records no
 * draw commands (plan §2.1); capture follows `SignalStrengthIndicatorTest`.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class)
class ErrorMessageTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private var errorDismisses = 0
    private var infoDismisses = 0

    @Test
    fun rendersTheCallersMessage_andDoesNotDismissItselfOnComposition() {
        renderErrorParked()

        composeRule.onNodeWithText(MESSAGE, substring = false).assertIsDisplayed()
        assertEquals("composing the banner must not dismiss it", 0, errorDismisses)
    }

    @Test
    fun staysUpForTheWholeFiveSecondWindow() {
        renderErrorParked()

        composeRule.mainClock.advanceTimeBy(ERROR_WINDOW_MS - MARGIN_MS)

        assertEquals(
            "an error the user has not had five seconds to read must still be up",
            0,
            errorDismisses,
        )
        composeRule.onNodeWithText(MESSAGE, substring = false).assertIsDisplayed()
    }

    @Test
    fun dismissesItselfOnce_whenTheWindowCloses() {
        renderErrorParked()

        composeRule.mainClock.advanceTimeBy(ERROR_WINDOW_MS + MARGIN_MS)

        assertEquals("the banner must dismiss itself when its window closes", 1, errorDismisses)

        composeRule.mainClock.advanceTimeBy(ERROR_WINDOW_MS)
        assertEquals("the auto-dismiss timer must not re-fire", 1, errorDismisses)
    }

    /**
     * The stacked pair, each with its own sink: the error window is longer than the info window by
     * design, so at the info deadline the info sink has fired and the error sink has not.
     */
    @Test
    fun outlivesTheInfoBannerStackedBesideIt() {
        renderBannerPairParked()

        composeRule.mainClock.advanceTimeBy(INFO_WINDOW_MS + MARGIN_MS)

        assertEquals("the info banner's window has closed", 1, infoDismisses)
        assertEquals("the error banner must still be up at ${INFO_WINDOW_MS}ms", 0, errorDismisses)
        composeRule.onNodeWithText(MESSAGE, substring = false).assertIsDisplayed()

        composeRule.mainClock.advanceTimeBy(ERROR_WINDOW_MS - INFO_WINDOW_MS + 2 * MARGIN_MS)

        assertEquals("the error banner must close on its own window", 1, errorDismisses)
    }

    /**
     * "This is the error banner" is a claim about paint, not text: the card's container must be the
     * error role and not the info role, and the glyph must be the error color, not a tone of the
     * container it sits on.
     */
    @Test
    fun paintsTheErrorContainerAndTheErrorGlyph() {
        renderErrorParked()
        val frame = captureWindow()

        val container = frame.dominantPaint()
        assertEquals("the container must be the error role", ERROR_CONTAINER.toArgb().hex(), container.hex())
        assertTrue(
            "the error container must be tellable apart from the info container: ${container.hex()}",
            driftTo(container, TERTIARY_CONTAINER.toArgb()) > DISTINGUISH_TOLERANCE,
        )
        val glyph = frame.countNear(ERROR.toArgb(), INK_TOLERANCE)
        assertTrue(
            "the dismiss glyph must be painted in the error color; found $glyph matching pixels",
            glyph >= MIN_GLYPH_PIXELS,
        )
    }

    private fun renderErrorParked() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            MaterialTheme(colorScheme = HARNESS_SCHEME) {
                Box(modifier = Modifier.fillMaxSize().background(FIELD)) {
                    ErrorMessage(message = MESSAGE, onDismiss = { errorDismisses++ })
                }
            }
        }
        composeRule.mainClock.advanceTimeByFrame()
    }

    private fun renderBannerPairParked() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            MaterialTheme(colorScheme = HARNESS_SCHEME) {
                Box(modifier = Modifier.fillMaxSize().background(FIELD)) {
                    Column {
                        ErrorMessage(message = MESSAGE, onDismiss = { errorDismisses++ })
                        InfoMessage(message = SIBLING_MESSAGE, onDismiss = { infoDismisses++ })
                    }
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

        /** The tone covering most of the field — the card's container color. */
        fun dominantPaint(): Int {
            val counts = HashMap<Int, Int>()
            forEachPainted { x, y ->
                val argb = pixel(x, y)
                counts[argb] = (counts[argb] ?: 0) + 1
            }
            val painted = counts.maxByOrNull { it.value }
            assertTrue(
                "nothing was painted on the field; the banner did not render",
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
        const val MESSAGE = "Failed to restart interface."
        const val SIBLING_MESSAGE = "Configuration saved."

        const val ERROR_WINDOW_MS = 5_000L
        const val INFO_WINDOW_MS = 3_000L

        /** Frame-quantisation slack around a window; see the class note. */
        const val MARGIN_MS = 100L

        const val WHITE_CHANNEL = 250

        /** Per-channel slack for antialiased ink, and the gap two roles must clear. */
        const val INK_TOLERANCE = 24
        const val DISTINGUISH_TOLERANCE = 40

        const val MIN_DOMINANT_PIXELS = 2_000
        const val MIN_GLYPH_PIXELS = 30

        val FIELD = Color.White
        val ERROR = Color(0xFFB00020)
        val ERROR_CONTAINER = Color(0xFFE05A4A)
        val TERTIARY_CONTAINER = Color(0xFF4A6AE0)

        val HARNESS_SCHEME =
            lightColorScheme(
                primary = Color(0xFF303F9F),
                error = ERROR,
                errorContainer = ERROR_CONTAINER,
                tertiary = Color(0xFF00A050),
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
