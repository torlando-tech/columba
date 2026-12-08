package network.columba.app.ui.components

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import network.columba.app.micron.MicronParser
import network.columba.app.nomadnet.PageImageState
import network.columba.app.nomadnet.PageImageStatus
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.viewmodel.NomadNetBrowserViewModel.RenderingMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer B (interaction contract) for [MicronPageContent] (issue 169, `plan-harness.md` §1).
 *
 * `MicronComposablesTest` pins the form/link callbacks and `MicronPageContentSelectionTest` the
 * selection container. Two callback and rendering surfaces are still unowned: the inline-image row
 * — whose three callbacks all receive one derived key (`url#width|height`) rather than the URL, so
 * a renderer that passed `image.url` straight through would silently never match the fetcher's
 * state map — and the document-level typography the parser produces (`>Heading` at level 1, `` `c ``
 * centering), which the other files only assert structurally.
 *
 * Every case here builds its document with the real `:micron` parser rather than hand-rolled
 * `MicronDocument`s or markup string equality, so the renderer is characterized against what the
 * parser actually emits for real NomadNet markup.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MicronPageContentTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun imagePlaceholderTapReportsTheKeyTheFetcherStoresStateUnder() {
        val taps = mutableListOf<String>()
        show(IMAGE_MARKUP, onImageTapToLoad = { taps.add(it) })

        composeRule.onNodeWithTag("micron-image-placeholder").assertIsDisplayed()
        composeRule.onNodeWithText(IMAGE_ALT).assertIsDisplayed()
        composeRule.onNodeWithText("Tap to load image").assertIsDisplayed()

        composeRule.onNodeWithTag("micron-image-placeholder").performClick()

        assertEquals(
            "A tap must ask for this exact image, size specs included",
            listOf(IMAGE_KEY),
            taps,
        )
    }

    @Test
    fun failedImageTapRetriesTheSameKeyAndNeverReQueuesAFreshLoad() {
        val taps = mutableListOf<String>()
        val reloads = mutableListOf<String>()
        show(
            markup = IMAGE_MARKUP,
            imageStates = mapOf(IMAGE_KEY to PageImageState(status = PageImageStatus.FAILED)),
            onImageTapToLoad = { taps.add(it) },
            onImageReload = { reloads.add(it) },
        )

        composeRule.onNodeWithTag("micron-image-failed").assertIsDisplayed()
        composeRule.onNodeWithText("Error loading image").assertIsDisplayed()

        composeRule.onNodeWithTag("micron-image-failed").performClick()

        assertEquals(listOf(IMAGE_KEY), reloads)
        assertEquals("A failed fetch is retried, not re-requested as new", 0, taps.size)
    }

    @Test
    fun loadingImageReportsItsPercentAndIgnoresTaps() {
        val taps = mutableListOf<String>()
        val reloads = mutableListOf<String>()
        show(
            markup = IMAGE_MARKUP,
            imageStates =
                mapOf(
                    IMAGE_KEY to
                        PageImageState(
                            status = PageImageStatus.LOADING,
                            progress = 0.4f,
                        ),
                ),
            onImageTapToLoad = { taps.add(it) },
            onImageReload = { reloads.add(it) },
        )

        composeRule.onNodeWithTag("micron-image-loading").assertIsDisplayed()
        composeRule.onNodeWithText("40%").assertIsDisplayed()

        composeRule.onNodeWithTag("micron-image-loading").performTouchInput {
            down(center)
            up()
        }
        composeRule.waitForIdle()

        assertEquals(
            "An in-flight fetch must not be re-tapped into a second fetch",
            0,
            taps.size + reloads.size,
        )
    }

    @Test
    fun headingMarkupRendersWiderThanTheSameWordsAsBodyText() {
        show(HEADING_AND_BODY_MARKUP, renderingMode = RenderingMode.MONOSPACE_SCROLL)

        val rendered = composeRule.onAllNodesWithText(SAME_WORDS)
        assertEquals(
            "The markup must produce one heading line and one body line of the same words",
            2,
            rendered.fetchSemanticsNodes().size,
        )
        val heading = rendered[0].fetchSemanticsNode().boundsInRoot
        val body = rendered[1].fetchSemanticsNode().boundsInRoot

        assertTrue(
            "A level-1 heading ($heading) must render materially larger than body text ($body)",
            heading.width > body.width * HEADING_MIN_RATIO,
        )
    }

    @Test
    fun centeredLineIsBoundedToTheMinLineWidthWhileALeftLineFillsTheViewport() {
        show(
            markup = ALIGNED_MARKUP,
            renderingMode = RenderingMode.PROPORTIONAL_WRAP,
            minLineWidth = MIN_LINE_WIDTH_DP.dp,
        )

        val centered = composeRule.onNodeWithText(CENTERED_LINE).fetchSemanticsNode().boundsInRoot
        val leftAligned = composeRule.onNodeWithText(LEFT_LINE).fetchSemanticsNode().boundsInRoot

        assertTrue(
            "A `c line must wrap inside the viewport ($centered) instead of running past it like a `l line ($leftAligned)",
            centered.width < leftAligned.width,
        )
        assertTrue(
            "The bounded centered line must still honor the requested minimum width: $centered",
            centered.width >= MIN_LINE_WIDTH_DP * density,
        )
    }

    private fun show(
        markup: String,
        renderingMode: RenderingMode = RenderingMode.PROPORTIONAL_WRAP,
        imageStates: Map<String, PageImageState> = emptyMap(),
        onImageTapToLoad: (String) -> Unit = {},
        onImageReload: (String) -> Unit = {},
        minLineWidth: Dp = Dp.Unspecified,
    ) {
        composeRule.setContent {
            MaterialTheme {
                MicronPageContent(
                    document = MicronParser.parse(markup),
                    formFields = emptyMap(),
                    renderingMode = renderingMode,
                    onLinkClick = { _, _ -> },
                    onFieldUpdate = { _, _ -> },
                    imageStates = imageStates,
                    onImageTapToLoad = onImageTapToLoad,
                    onImageReload = onImageReload,
                    minLineWidth = minLineWidth,
                )
            }
        }
        composeRule.waitForIdle()
        // Determinism guard, same failure mode as `MicronImageBlockTest.longPressLoaded`: after a
        // dialog-heavy class has run in this forked JVM, a fresh composition can still be sitting on
        // a zero-size first layout pass, and every bounds or tap assertion below would then fail for
        // the wrong reason. The selection container is rendered by the component under test on every
        // page, so its bounds say whether layout actually ran.
        composeRule.waitUntil(timeoutMillis = LAYOUT_TIMEOUT_MS) {
            composeRule
                .onAllNodes(hasTestTag(SELECTION_TAG))
                .fetchSemanticsNodes()
                .firstOrNull()
                ?.boundsInRoot
                ?.let { !it.isEmpty } == true
        }
    }

    private val density: Float
        get() =
            ApplicationProvider
                .getApplicationContext<Application>()
                .resources.displayMetrics.density

    private companion object {
        const val SELECTION_TAG = "micron-selection-container"
        const val LAYOUT_TIMEOUT_MS = 5_000L
        const val IMAGE_ALT = "Sunset"

        /** Real Micron markup: alt, two size specs, then a same-node image reference. */
        const val IMAGE_MARKUP = "`(Sunset`w=40`h=80`:media/sunset.webp)"

        /** `pageImageKey(url, width, height)` — the key the fetcher's state map is written under. */
        const val IMAGE_KEY = ":media/sunset.webp#40|80"
        const val SAME_WORDS = "Signal strength"
        const val HEADING_AND_BODY_MARKUP = ">$SAME_WORDS\n\n$SAME_WORDS"
        const val HEADING_MIN_RATIO = 1.5f
        const val CENTERED_LINE = "Centered line"
        const val LEFT_LINE = "Left edge line"
        const val MIN_LINE_WIDTH_DP = 100f
        const val ALIGNED_MARKUP = "`c$CENTERED_LINE\n\n`l$LEFT_LINE"
    }
}
