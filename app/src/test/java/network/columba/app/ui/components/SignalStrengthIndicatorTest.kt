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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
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
 * Layer B (interaction contract) for [SignalStrengthIndicator], mounted alone rather than in the
 * corner of a `PeerCard` (issue 165, `plan-harness.md` §1).
 *
 * The indicator's whole job is turning a hop count into a tower of bars, and none of that reaches
 * the accessibility tree — the bars are plain background boxes — so the only prior coverage,
 * `PeerTextGoldenTest`'s card golden, sees the hop-count line and nothing else. The buckets, the
 * tier colors and which bars light up are therefore read off the drawn frame: `hops ≤ 1` lights all
 * three bars, `≤ 3` leaves the tallest unlit, anything further keeps only the shortest, each tier
 * paints its own color, and the lit bars are the *short* ones, because the row lights bars
 * `1..strength` while bar 1 is the shortest. Inverting that comparison or nudging a bucket boundary
 * changes no text at all, which is exactly why the contract has to be a pixel one.
 *
 * Requires [GraphicsMode.Mode.NATIVE]: Robolectric's legacy renderer records no real draw commands
 * (see `ComposeUiHarness` §2.1 note). Frame capture follows `SimpleScrollbarTest`.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class)
class SignalStrengthIndicatorTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val hopsState = mutableStateOf(1)

    private val density: Float
        get() = composeRule.activity.resources.displayMetrics.density

    @Before
    fun mountIndicator() {
        composeRule.setContent {
            MaterialTheme {
                Box(modifier = Modifier.fillMaxSize().background(Color.White)) {
                    SignalStrengthIndicator(hops = hopsState.value)
                }
            }
        }
        composeRule.waitForIdle()
    }

    @Test
    fun theIndicatorPaintsThreeBarsThatGrowLeftToRightFromOneBaseline() {
        val bars = paintedBars(hops = 1)

        assertEquals("the tower is three bars; found ${bars.size} painted bands", 3, bars.size)
        bars.forEachIndexed { index, bar ->
            val widthDp = bar.widthPx / density
            assertTrue(
                "bar ${index + 1} is $widthDp dp wide, not the ${BAR_WIDTH_DP} dp of a signal bar",
                abs(widthDp - BAR_WIDTH_DP) <= BAR_EDGE_TOLERANCE_DP,
            )
        }
        assertTrue(
            "the bars must grow left to right, got heights ${bars.map { it.heightPx }} px",
            bars[0].heightPx < bars[1].heightPx && bars[1].heightPx < bars[2].heightPx,
        )
        val baselineSpread = bars.maxOf { it.bottom } - bars.minOf { it.bottom }
        assertTrue(
            "the bars must hang from one baseline; they spread $baselineSpread px",
            baselineSpread <= BASELINE_TOLERANCE_PX,
        )
    }

    @Test
    fun aPeerAtOneHopOrCloserLightsEveryBarInOneColor() {
        listOf(0, 1).forEach { hops ->
            val bars = paintedBars(hops)

            assertEquals(
                "$hops hops must light all three bars, got ${barSummary(bars)}",
                3,
                bars.count { it.isLit },
            )
            val drifts = bars.map { driftTo(bars.first().color, it.color) }
            assertTrue(
                "a single-tier reading must be one color across the tower; per-bar drift $drifts",
                drifts.all { it <= COLOR_TOLERANCE },
            )
        }
    }

    @Test
    fun twoAndThreeHopsLeaveTheTallestBarUnlit() {
        listOf(2, 3).forEach { hops ->
            val bars = paintedBars(hops)

            assertEquals(
                "$hops hops is the middle tier, so only the two shorter bars may light up: ${barSummary(bars)}",
                listOf(0, 1),
                litBars(bars),
            )
        }
    }

    @Test
    fun beyondThreeHopsOnlyTheShortestBarSurvives() {
        listOf(4, 9).forEach { hops ->
            val bars = paintedBars(hops)

            assertEquals(
                "$hops hops is the weak tier, so only the shortest bar may light up: ${barSummary(bars)}",
                listOf(0),
                litBars(bars),
            )
        }
    }

    @Test
    fun everyHopTierPaintsItsOwnColor() {
        val sampled = TIERS.associateWith { hops -> paintedBars(hops).first { it.isLit }.color }

        val indistinguishable =
            sampled
                .entries
                .mapNotNull { (tier, color) ->
                    sampled.entries
                        .filter { weaker -> weaker.key > tier && driftTo(color, weaker.value) <= COLOR_TOLERANCE }
                        .map { weaker -> "${tier} hops and ${weaker.key} hops both paint ${color.hex()}" }
                }
                .flatten()

        assertEquals(
            "the three strength tiers must be tellable apart by color: " +
                sampled.entries.joinToString { "${it.key} hops = ${it.value.hex()}" },
            emptyList<String>(),
            indistinguishable,
        )
    }

    @Test
    fun theHopCountLineIsThePluralOfTheHopCount() {
        val readings = mapOf(0 to "0 hops", 1 to "1 hop", 2 to "2 hops", 5 to "5 hops")

        readings.forEach { (hops, expected) ->
            setHops(hops)

            composeRule.onNodeWithText(expected).assertExists()
            val wrong = readings.values.filter { it != expected }.filter { hopLineExists(it) }
            assertEquals(
                "$hops must be printed once, in its own plural form, never alongside $wrong",
                emptyList<String>(),
                wrong,
            )
        }
    }

    private fun hopLineExists(word: String): Boolean =
        composeRule.onAllNodesWithText(word).fetchSemanticsNodes().isNotEmpty()

    private fun setHops(hops: Int) {
        composeRule.runOnIdle { hopsState.value = hops }
        composeRule.waitForIdle()
    }

    /** The bars above the hop-count line, left to right, exactly as painted. */
    private fun paintedBars(hops: Int): List<Bar> {
        setHops(hops)
        val hopLineTop =
            composeRule.onNodeWithText(hopText(hops)).fetchSemanticsNode().boundsInRoot.top.toInt().coerceAtLeast(1)
        val frame = captureWindow()
        val bands = contiguousBands(paintedColumns(frame, hopLineTop))

        return bands.mapNotNull { band ->
            val span = verticalSpan(frame, band, hopLineTop) ?: return@mapNotNull null
            val sampleY = (span.second - SAMPLE_INSET_PX).coerceAtLeast(span.first)
            Bar(
                left = band.first,
                right = band.last,
                top = span.first,
                bottom = span.second,
                color = pixel(frame, (band.first + band.last) / 2, sampleY),
            )
        }
    }

    private fun paintedColumns(
        frame: Frame,
        limitY: Int,
    ): List<Int> = (0 until frame.width).filter { x -> (0 until limitY).any { y -> isPainted(pixel(frame, x, y)) } }

    private fun contiguousBands(columns: List<Int>): List<IntRange> {
        val bands = mutableListOf<IntRange>()
        columns.forEach { x ->
            val open = bands.lastOrNull()
            if (open != null && x - open.last <= BAND_JOIN_PX) {
                bands[bands.lastIndex] = open.first..x
            } else {
                bands.add(x..x)
            }
        }
        return bands
    }

    private fun verticalSpan(
        frame: Frame,
        band: IntRange,
        limitY: Int,
    ): Pair<Int, Int>? {
        var top = -1
        var bottom = -1
        for (y in 0 until limitY) {
            if (band.any { x -> isPainted(pixel(frame, x, y)) }) {
                if (top < 0) top = y
                bottom = y
            }
        }
        return if (bottom < 0) null else top to bottom
    }

    private fun litBars(bars: List<Bar>): List<Int> = bars.mapIndexedNotNull { index, bar -> if (bar.isLit) index else null }

    private fun barSummary(bars: List<Bar>): String =
        bars.mapIndexed { index, bar -> "bar ${index + 1}=${if (bar.isLit) "lit" else "unlit"}" }.joinToString()

    private fun hopText(hops: Int): String = if (hops == 1) "1 hop" else "$hops hops"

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

    private data class Bar(
        val left: Int,
        val right: Int,
        val top: Int,
        val bottom: Int,
        val color: Int,
    ) {
        val widthPx: Int get() = right - left + 1
        val heightPx: Int get() = bottom - top + 1

        /** A lit bar is one of the saturated tier colors; the unlit placeholder is a pale wash. */
        val isLit: Boolean get() = minChannel(color) <= LIT_MAX_CHANNEL
    }

    private class Frame(
        val pixels: IntArray,
        val width: Int,
        val height: Int,
    )

    private companion object {
        const val BAR_WIDTH_DP = 6f
        const val BAR_EDGE_TOLERANCE_DP = 1.5f
        const val BASELINE_TOLERANCE_PX = 2

        /** Columns this far apart are still one bar; the gap between bars is 2dp of white. */
        const val BAND_JOIN_PX = 1

        /** How far above a band's bottom edge to sample, clear of its rounded corner. */
        const val SAMPLE_INSET_PX = 3

        /** The unlit placeholder is `LightGray` at 30% over white (≈0xF0); every tier color is below. */
        const val LIT_MAX_CHANNEL = 0xB0

        const val COLOR_TOLERANCE = 12
        const val WHITE_CHANNEL = 250

        /** One hop count from each strength tier. */
        val TIERS = listOf(1, 2, 4)

        fun pixel(
            frame: Frame,
            x: Int,
            y: Int,
        ): Int = frame.pixels[y * frame.width + x]

        fun isPainted(argb: Int): Boolean {
            if ((argb ushr 24) == 0) return false
            val red = (argb shr 16) and 0xFF
            val green = (argb shr 8) and 0xFF
            val blue = argb and 0xFF
            return red < WHITE_CHANNEL || green < WHITE_CHANNEL || blue < WHITE_CHANNEL
        }

        fun minChannel(argb: Int): Int = minOf((argb shr 16) and 0xFF, (argb shr 8) and 0xFF, argb and 0xFF)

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
