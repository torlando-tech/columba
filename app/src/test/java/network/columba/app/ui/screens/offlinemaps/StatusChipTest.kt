package network.columba.app.ui.screens.offlinemaps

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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import network.columba.app.R
import network.columba.app.data.repository.OfflineMapRegion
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
 * Layer B (interaction contract) for [StatusChip], mounted alone rather than in a region row of
 * `OfflineMapsScreen` (issue 165, `plan-harness.md` §1).
 *
 * `OfflineMapsScreenTest` already shows each of the four status words on screen. Two things that
 * test cannot see are the actual contract of this composable: that exactly one word is painted per
 * status (a chip that also leaks a stale label is invisible to a "the expected text is displayed"
 * assertion), and the tint, which is the only way two neighbouring rows in a long region list
 * differ at a glance. The tint is sampled from the drawn frame against a color scheme this test
 * supplies, so the status→role mapping is pinned against values the test owns rather than against
 * the app's palette.
 *
 * Requires [GraphicsMode.Mode.NATIVE]: Robolectric's legacy renderer records no real draw commands
 * (see `ComposeUiHarness` §2.1 note). Frame capture follows `SimpleScrollbarTest`.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class)
class StatusChipTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val statusState = mutableStateOf(OfflineMapRegion.Status.PENDING)

    /** Widely separated roles: the sampled ink can only match one of them. */
    private val scheme =
        lightColorScheme(
            primary = Color(0xFFFF0000),
            secondary = Color(0xFF00C800),
            tertiary = Color(0xFF0000FF),
            error = Color(0xFFFFA500),
        )

    private val statusWords: Map<OfflineMapRegion.Status, Int> =
        mapOf(
            OfflineMapRegion.Status.PENDING to R.string.message_detail_status_pending,
            OfflineMapRegion.Status.DOWNLOADING to R.string.offline_maps_status_downloading,
            OfflineMapRegion.Status.COMPLETE to R.string.flasher_title_complete,
            OfflineMapRegion.Status.ERROR to R.string.iface_error,
        )

    /** The role each status is supposed to take, named in words so a rename of a role shows up. */
    private val statusRoles: Map<OfflineMapRegion.Status, String> =
        mapOf(
            OfflineMapRegion.Status.PENDING to "tertiary",
            OfflineMapRegion.Status.DOWNLOADING to "primary",
            OfflineMapRegion.Status.COMPLETE to "secondary",
            OfflineMapRegion.Status.ERROR to "error",
        )

    private val roleColors: Map<String, Color> =
        mapOf(
            "tertiary" to scheme.tertiary,
            "primary" to scheme.primary,
            "secondary" to scheme.secondary,
            "error" to scheme.error,
        )

    @Before
    fun mountChip() {
        composeRule.setContent {
            MaterialTheme(colorScheme = scheme) {
                Box(modifier = Modifier.fillMaxSize().background(Color.White)) {
                    StatusChip(status = statusState.value)
                }
            }
        }
        composeRule.waitForIdle()
    }

    @Test
    fun everyRegionStatus_paintsExactlyItsOwnWordAndNoOther() {
        val words = statusWords.values.map(::resText)
        statusWords.forEach { (status, wordRes) ->
            setStatus(status)

            val shown = words.filter { composeRule.onAllNodesWithText(it).fetchSemanticsNodes().isNotEmpty() }
            assertEquals(
                "$status must paint exactly one word, the one named for it",
                listOf(resText(wordRes)),
                shown,
            )
        }
    }

    @Test
    fun everyRegionStatus_paintsTheColorRoleAssignedToIt() {
        val sampled = LinkedHashMap<OfflineMapRegion.Status, Int>()
        statusRoles.forEach { (status, role) ->
            setStatus(status)

            val want = roleColors.getValue(role).toArgb()
            val ink = inkOfChip(resText(statusWords.getValue(status)))
            assertTrue(
                "$status must be painted in the scheme's $role role (${want.hex()}), but the glyph " +
                    "cores sampled ${ink.hex()}, off by ${channelDrift(ink, want)} per channel",
                channelDrift(ink, want) <= INK_TOLERANCE,
            )
            sampled[status] = ink
        }

        val collisions =
            sampled
                .flatMap { (left, leftInk) ->
                    sampled
                        .mapNotNull { (right, rightInk) ->
                            if (right.ordinal > left.ordinal && channelDrift(leftInk, rightInk) <= INK_TOLERANCE) {
                                "$left and $right both paint ${leftInk.hex()}"
                            } else {
                                null
                            }
                        }
                }
        assertEquals(
            "statuses whose chips are painted the same color cannot be told apart at a glance",
            emptyList<String>(),
            collisions,
        )
    }

    private fun setStatus(status: OfflineMapRegion.Status) {
        composeRule.runOnIdle { statusState.value = status }
        composeRule.waitForIdle()
    }

    /**
     * The dominant non-white pixel inside the chip's own text bounds: glyph cores carry the text
     * color exactly, while the antialiased fringe is a long tail of one-pixel counts.
     */
    private fun inkOfChip(word: String): Int {
        val bounds = composeRule.onNodeWithText(word).fetchSemanticsNode().boundsInRoot
        val frame = captureWindow()
        val left = (bounds.left - SEARCH_MARGIN_PX).toInt().coerceAtLeast(0)
        val right = (bounds.right + SEARCH_MARGIN_PX).toInt().coerceAtMost(frame.width - 1)
        val top = (bounds.top - SEARCH_MARGIN_PX).toInt().coerceAtLeast(0)
        val bottom = (bounds.bottom + SEARCH_MARGIN_PX).toInt().coerceAtMost(frame.height - 1)

        val counts = LinkedHashMap<Int, Int>()
        for (y in top..bottom) {
            for (x in left..right) {
                val argb = frame.pixels[y * frame.width + x]
                if (!isWhite(argb)) counts[argb] = (counts[argb] ?: 0) + 1
            }
        }
        assertTrue(
            "Nothing was painted inside the '$word' chip's bounds: the frame capture is blank or the " +
                "chip rendered no text at all",
            counts.isNotEmpty(),
        )
        return counts.maxBy { it.value }.key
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

    private class Frame(
        val pixels: IntArray,
        val width: Int,
        val height: Int,
    )

    private companion object {
        /** Slack for where the glyph run lands inside the chip's reported semantics bounds. */
        const val SEARCH_MARGIN_PX = 4

        /** Anti-aliased rendering leaves a few levels per channel off the solid text color. */
        const val INK_TOLERANCE = 24

        fun isWhite(argb: Int): Boolean {
            if ((argb ushr 24) == 0) return true
            val red = (argb shr 16) and 0xFF
            val green = (argb shr 8) and 0xFF
            val blue = argb and 0xFF
            return red >= WHITE_CHANNEL && green >= WHITE_CHANNEL && blue >= WHITE_CHANNEL
        }

        const val WHITE_CHANNEL = 250

        fun channelDrift(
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
