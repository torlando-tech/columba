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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.roundToInt
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer B for `Modifier.simpleVerticalScrollbar`: the modifier has no callbacks, no
 * semantics and renders nothing on its own (issue note), so the only observable
 * contract is what it paints over its host. These tests render it through a
 * test-file `LazyColumn` host that fills the window, drive the list, and sample the
 * drawn frame.
 *
 * Pinned behavior — all of it produced by the production `derivedStateOf` /
 * `drawWithContent` logic and none of it reproducible from a mock:
 * - nothing is painted when the content fits the viewport (the
 *   `animatedThumbProportion < 1f` guard), even after a scroll request;
 * - after scrolling an overflowing list, a thumb IS painted, and only in the
 *   trailing (right) band — never the leading (left) one;
 * - the thumb travels down the track as the list scrolls further (the scroll
 *   fraction reaches the draw position), and `reverseLayout` mirrors it;
 * - the thumb is the semi-transparent gray the modifier paints, not an opaque bar
 *   and not a transparent no-op.
 *
 * Frame capture draws the activity's Compose host view into a bitmap while the test
 * clock is PAUSED, immediately after the scroll animation ends: the fade-out tween
 * lasts 1500ms, so the thumb is still at (near) full alpha. The paused clock is
 * deliberate — `mainClock` is never idle while an alpha or scroll animation is
 * pending, so the idle-gated `captureToImage()` could only ever observe a frame with
 * the thumb already faded away. `createAndroidComposeRule` allows a single
 * `setContent`, so multi-frame tests re-render by writing to host state.
 *
 * Requires [GraphicsMode.Mode.NATIVE]: Robolectric's legacy renderer records no real
 * draw commands (see `ComposeUiHarness` §2.1 note).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class)
class SimpleScrollbarTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `no thumb is painted when the whole list fits in the viewport`() {
        val host = PixelHostFixture(itemCount = ALL_VISIBLE_ITEMS)
        val frame = host.render().advanceUntilIdleAndCapture()

        assertFrameCapturedInk(frame)
        val painted = paintedRows(frame, Band.RIGHT)
        assertTrue(
            "A thumb was painted although all $ALL_VISIBLE_ITEMS rows fit the viewport; " +
                "painted rows: ${painted.summary()}",
            painted.isEmpty(),
        )
    }

    @Test
    fun `thumb is painted on the trailing edge after scrolling an overflowing list`() {
        val host = PixelHostFixture(itemCount = OVERFLOWING_ITEMS)
        val frame = host.render().advanceUntilIdleAndCapture()

        assertFrameCapturedInk(frame)
        val right = paintedRows(frame, Band.RIGHT)
        val left = paintedRows(frame, Band.LEFT)

        assertTrue(
            "No scrollbar thumb was painted in the trailing band after scrolling to item " +
                "$SCROLL_TARGET.",
            right.isNotEmpty(),
        )
        assertTrue(
            "The scrollbar was painted in the leading band too: ${left.summary()}; the thumb " +
                "must sit at the trailing edge.",
            left.isEmpty(),
        )

        val thumbPixel = frame.firstInk(Band.RIGHT, right[right.size / 2]) ?: WHITE_ARGB
        val alpha = (thumbPixel ushr 24) and 0xFF
        val channels =
            listOf((thumbPixel shr 16) and 0xFF, (thumbPixel shr 8) and 0xFF, thumbPixel and 0xFF)
        val expected = host.thumbChannels
        assertTrue(
            "Thumb pixel ${thumbPixel.hex()} (alpha $alpha, channels $channels) is not the color " +
                "the modifier paints: the live theme's onSurface at the modifier's 30% alpha over " +
                "the white host composites to $expected (+-$COLOR_TOLERANCE per channel), so an " +
                "opaque bar, a white no-op or a differently tinted bar all fail here.",
            alpha == FULL_ALPHA &&
                channels.zip(expected).all { (actual, want) -> abs(actual - want) <= COLOR_TOLERANCE },
        )
    }

    @Test
    fun `thumb travels down the track as the list scrolls further`() {
        val host = PixelHostFixture(itemCount = OVERFLOWING_ITEMS)
        val nearTop = host.render().advanceUntilIdleAndCapture().firstPaintedTop()

        host.scrollTarget.value = SCROLL_TARGET * 4
        val further = host.advanceUntilIdleAndCapture().firstPaintedTop()

        assertTrue(
            "Thumb top after item $SCROLL_TARGET ($nearTop) and after item ${SCROLL_TARGET * 4} " +
                "($further): the thumb did not travel down the track, so the scroll fraction " +
                "never reaches the draw position.",
            nearTop != null && further != null && further > nearTop,
        )
    }

    @Test
    fun `thumb reaches the bottom of the track when the forward list is scrolled to its last row`() {
        val host = PixelHostFixture(itemCount = OVERFLOWING_ITEMS)
        host.scrollTarget.value = LAST_ITEM
        val frame = host.render().advanceUntilIdleAndCapture()
        val bottom = frame.lastPaintedBottom()

        assertTrue(
            "Thumb bottom after scrolling to the last row: $bottom of a ${frame.height}px track; " +
                "the thumb must sit flush with the far end of the track.",
            bottom != null && bottom >= frame.height - END_TOLERANCE_PX,
        )
    }

    @Test
    fun `reverseLayout keeps the thumb at the top of the track for a list scrolled to its last row`() {
        val host = PixelHostFixture(itemCount = OVERFLOWING_ITEMS, reverseLayoutStart = true)
        host.scrollTarget.value = LAST_ITEM
        val frame = host.render().advanceUntilIdleAndCapture()
        val top = frame.firstPaintedTop()

        assertTrue(
            "Thumb top after scrolling a reversed list to its last row: $top of a " +
                "${frame.height}px track; reverseLayout mirrors the scroll fraction, so the " +
                "thumb belongs flush with the top of the track here.",
            top != null && top <= END_TOLERANCE_PX,
        )
    }

    /** Draws the activity's Compose host view into a bitmap without waiting for idle. */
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

    /**
     * The test-side host handle: the production `LazyListState` plus the state the
     * composable reads, so a second frame can be produced without a second
     * `setContent`.
     */
    private inner class PixelHostFixture(
        private val itemCount: Int,
        reverseLayoutStart: Boolean = false,
    ) {
        val listState = LazyListState()
        val scrollTarget = mutableIntStateOf(SCROLL_TARGET)
        val reverseLayout = mutableStateOf(reverseLayoutStart)

        /**
         * The color the production modifier should paint, derived from the live theme
         * while the host composes, so the expectation follows the theme rather than a
         * pixel constant picked by hand.
         */
        var thumbChannels: List<Int> = emptyList()

        fun render(): PixelHostFixture {
            composeRule.mainClock.autoAdvance = false
            composeRule.setContent {
                MaterialTheme {
                    val onSurface = MaterialTheme.colorScheme.onSurface
                    val rgb = listOf(onSurface.red, onSurface.green, onSurface.blue)
                    thumbChannels = rgb.map { blendOverWhite(it, THUMB_ALPHA_FRACTION) }
                    PixelScrollbarHost(
                        state = listState,
                        itemCount = itemCount,
                        scrollTarget = scrollTarget.intValue,
                        reverseLayout = reverseLayout.value,
                    )
                }
            }
            return this
        }

        fun advanceUntilIdleAndCapture(): Frame {
            composeRule.mainClock.advanceTimeBy(50)
            var frames = 0
            while (listState.isScrollInProgress && frames < MAX_SCROLL_FRAMES) {
                composeRule.mainClock.advanceTimeBy(50)
                frames++
            }
            // Let the 100ms position tween settle; the 1500ms fade keeps the thumb near
            // full alpha at this point.
            composeRule.mainClock.advanceTimeBy(150)
            return captureWindow()
        }
    }

    /** Row indices whose sampled band contains non-background pixels. */
    private fun paintedRows(
        frame: Frame,
        band: Band,
    ): List<Int> {
        val rows = mutableListOf<Int>()
        for (y in 0 until frame.height) {
            if (frame.hasInk(band, y)) rows += y
        }
        return rows
    }

    private fun Frame.firstPaintedTop(): Int? = paintedRows(this, Band.RIGHT).firstOrNull()

    private fun Frame.lastPaintedBottom(): Int? = paintedRows(this, Band.RIGHT).lastOrNull()

    /**
     * Sanity check on the capture itself: every host row carries a marker inset clear
     * of both sampled bands, so a correctly captured frame must contain ink between
     * them. Without this, an all-white capture would make the negative assertions pass
     * vacuously.
     */
    private fun assertFrameCapturedInk(frame: Frame) {
        val inkRows = (0 until frame.height).count { frame.hasInk(Band.MIDDLE, it) }
        assertTrue(
            "The captured frame contains no row markers at all; the frame capture pipeline is " +
                "not producing pixels.",
            inkRows > 0,
        )
    }

    private enum class Band { LEFT, RIGHT, MIDDLE }

    /** ARGB pixels of one captured window frame. */
    private class Frame(
        val pixels: IntArray,
        val width: Int,
        val height: Int,
    ) {
        fun hasInk(
            band: Band,
            y: Int,
        ): Boolean = firstInk(band, y) != null

        /** First ink pixel of row [y] inside [band], as ARGB. */
        fun firstInk(
            band: Band,
            y: Int,
        ): Int? =
            bandXs(band)
                .asSequence()
                .map { x -> pixels[y * width + x] }
                .firstOrNull { argb -> isInk(argb) }

        private fun bandXs(band: Band): IntRange {
            val span = (width * BAND_FRACTION).toInt().coerceAtLeast(1)
            return when (band) {
                Band.LEFT -> 0 until span
                Band.RIGHT -> (width - span) until width
                Band.MIDDLE -> span until (width - span)
            }
        }

        companion object {
            /** Sampled edge band as a fraction of window width. */
            const val BAND_FRACTION = 0.05f

            private val WHITE_ARGB: Int = Color.White.toArgb()

            /** Background is white or fully transparent; ink is the thumb or a row marker. */
            fun isInk(argb: Int): Boolean = (argb ushr 24) != 0 && argb != WHITE_ARGB
        }
    }

    private companion object {
        const val ALL_VISIBLE_ITEMS = 3

        const val OVERFLOWING_ITEMS = 400
        const val LAST_ITEM = OVERFLOWING_ITEMS - 1

        const val SCROLL_TARGET = 10

        const val MAX_SCROLL_FRAMES = 200

        /** Composited pixels are fully opaque over the white host. */
        const val FULL_ALPHA = 0xFF

        /** The modifier paints `onSurface` at 30% alpha; mirrored to derive the expectation. */
        const val THUMB_ALPHA_FRACTION = 0.3f

        /** Anti-aliasing and the tail of the fade tween leave a few levels per channel. */
        const val COLOR_TOLERANCE = 12

        /** The thumb's end face must land within this many pixels of the track's end. */
        const val END_TOLERANCE_PX = 8

        val WHITE_ARGB: Int = Color.White.toArgb()

        fun List<Int>.summary(): String =
            when {
                isEmpty() -> "[]"
                size <= 8 -> toString()
                else -> "[${this[0]}..${this[size - 1]}, $size rows]"
            }

        fun Int.hex(): String = "0x%08X".format(this)
    }
}

/**
 * Test-only host for the pixel contract: fills the window with a white canvas so the
 * sampled bands are the window edges and any non-white pixel in a band can only be
 * the thumb, and gives every row a marker clear of both bands, which is what proves
 * the capture pipeline produced pixels at all.
 */
@Composable
private fun PixelScrollbarHost(
    state: LazyListState,
    itemCount: Int,
    scrollTarget: Int,
    reverseLayout: Boolean,
) {
    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            state = state,
            reverseLayout = reverseLayout,
            modifier =
                Modifier
                    .fillMaxSize()
                    .background(Color.White)
                    .simpleVerticalScrollbar(state = state, reverseLayout = reverseLayout),
        ) {
            items(itemCount) {
                Box(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .height(ROW_HEIGHT_DP.dp)
                            .background(Color.White),
                ) {
                    Box(
                        modifier =
                            Modifier
                                .padding(start = MARKER_START_DP.dp, top = MARKER_TOP_DP.dp)
                                .size(MARKER_DP.dp)
                                .background(Color.Black),
                    )
                }
            }
        }
        LaunchedEffect(scrollTarget, reverseLayout) { state.animateScrollToItem(scrollTarget) }
    }
}

private const val ROW_HEIGHT_DP = 60
private const val MARKER_DP = 10
private const val MARKER_START_DP = 40
private const val MARKER_TOP_DP = 20

/** [channel] (0..1) at [fraction] alpha composited over the white host canvas, as 8-bit. */
private fun blendOverWhite(
    channel: Float,
    fraction: Float,
): Int = (channel * 255f * fraction + 255f * (1f - fraction)).roundToInt()
