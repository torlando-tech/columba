package network.columba.app.ui.components

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import network.columba.app.test.assertWithinWindow
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C (harness plan §1/§4.6) for [IconPickerDialog]: at the accessibility
 * font-scale condition the picker's three decisions — Save, Clear, Cancel — stay
 * inside the dialog window with something to press. A decision button squeezed out
 * of the window at large type is what this class turns into a build failure.
 *
 * **How the scale is applied, and why not with `WithFontScale`.** A `Dialog` composes
 * its content in a window of its own, and that window's `AndroidComposeView`
 * re-publishes `LocalDensity`/`LocalConfiguration` from *its* `Resources`, so
 * `WithFontScale` around an `AlertDialog` is inert and would quietly characterize a
 * 1x dialog (`findings/dialog-hosted-content-ignores-composition-local-font-scale.md`,
 * `findings/withfontscale-does-not-reach-dialog-windows.md`). The lever that does move
 * a dialog window is the host window's `Resources` font scale, set before the dialog is
 * composed ([raiseHostWindowFontScale]) — and [fontScale2_dialogTextIsActuallyLargerThanTheUnscaledRuler]
 * is what proves the lever landed before any reachability claim is trusted.
 *
 * **Window.** Robolectric's default display (~320x470dp at density 1), which is shorter
 * than the picker wants. Larger shapes were measured and are unusable for this component:
 * at `w411dp-h550dp`, `w411dp-h750dp` and `w411dp-h891dp` the composition never reports
 * idle and every test in the class dies in espresso's 60s cap — with
 * `mainClock.autoAdvance = false` too, so it is not a test-clock artifact. The default
 * display settles, so the claims below are the ones this dialog can be characterized
 * against, and the parts of the body the window cannot show are pinned as clipped, with
 * the production remedy in `.scratch/ui-extraction-harness/findings/icon-picker-dialog.md`.
 */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class IconPickerDialogFontScaleTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    /**
     * The guard against a vacuous large-font claim: the dialog's own `Preview` label —
     * `labelMedium`, the same style and the same string as the ruler rendered inline at
     * a pinned 1x density in the same composition — must measure larger on both axes.
     * Ordering only: the framework's font-scale table is non-linear, so `2f` is an
     * effective ~1.7x (plan §2.1 item 2).
     */
    @Test
    fun fontScale2_dialogTextIsActuallyLargerThanTheUnscaledRuler() {
        raiseHostWindowFontScale(ENLARGED_FONT_SCALE)
        composeRule.setContent {
            unscaledRulerLabel()
            IconPickerDialog(SELECTED_ICON, FOREGROUND_HEX, BACKGROUND_HEX, { _, _, _ -> }, {})
        }

        val ruler = rulerBounds()
        val dialog = dialogPreviewLabelBounds()
        assertTrue(
            "the dialog's '$RULER_TEXT' label measured ${heightOf(dialog).value}dp x " +
                "${widthOf(dialog).value}dp while the same label rendered inline at a pinned 1x density " +
                "measured ${heightOf(ruler).value}dp x ${widthOf(ruler).value}dp: the reachability " +
                "assertions in this class would then be characterizing a 1x dialog, not the large-font one",
            heightOf(dialog) > heightOf(ruler) && widthOf(dialog) > widthOf(ruler),
        )
    }

    /**
     * The primary actions at large type: wholly inside the dialog window, and with a
     * real extent. `assertWithinWindow` (the plan's assertion) runs too; it accepts any
     * overlap, so the four-edge containment and the height floor below carry the claim
     * (`findings/assert-within-window-only-requires-overlap.md`).
     */
    @Test
    fun fontScale2_keepsEveryDecisionInsideTheDialogWindow() {
        raiseHostWindowFontScale(ENLARGED_FONT_SCALE)
        composeRule.setContent {
            IconPickerDialog(SELECTED_ICON, FOREGROUND_HEX, BACKGROUND_HEX, { _, _, _ -> }, {})
        }

        val window = dialogWindowBounds()
        DECISION_LABELS.forEach { label ->
            val node = composeRule.onNode(hasText(label, substring = false))
            node.assertExists("'$label' must still be composed at font scale $ENLARGED_FONT_SCALE")
            assertWithinWindow(node)
            val bounds = dialogBoundsOf(label)
            val height = heightOf(bounds)
            assertTrue(
                "'$label' measures ${height.value}dp tall at $bounds, which is not wholly inside the " +
                    "dialog window $window at font scale $ENLARGED_FONT_SCALE: the decision cannot be " +
                    "operated whole at large type",
                bounds.left >= window.left - CONTAINMENT_TOLERANCE &&
                    bounds.top >= window.top - CONTAINMENT_TOLERANCE &&
                    bounds.right <= window.right + CONTAINMENT_TOLERANCE &&
                    bounds.bottom <= window.bottom + CONTAINMENT_TOLERANCE,
            )
            assertTrue(
                "'$label' measures ${height.value}dp tall at $bounds at font scale " +
                    "$ENLARGED_FONT_SCALE: below ${MIN_OPERABLE_HEIGHT_DP} there is nothing to press, even " +
                    "though a squeezed button still lies inside the window",
                height >= MIN_OPERABLE_HEIGHT_DP,
            )
        }
    }

    /**
     * What the window cannot show at large type: the search field and the curated browsing
     * rows are published to accessibility services but paint nothing inside the window, so
     * a sighted user at font scale 2 cannot search the library or browse it at all — while
     * the layer-A golden shows the first category row composed at font scale 1.
     *
     * Pinned as the current shape, not as desired behavior: bounding the body is the fix
     * `.scratch/ui-extraction-harness/findings/icon-picker-dialog.md` suggests, and this
     * test reddening is how that fix gets noticed. Same failure mode as
     * `findings/alertdialog-crash-dialog-body-collapses-in-short-landscape.md`.
     */
    @Test
    fun fontScale2_searchFieldAndBrowsingRowsArePublishedWithoutBeingPainted() {
        raiseHostWindowFontScale(ENLARGED_FONT_SCALE)
        composeRule.setContent {
            IconPickerDialog(SELECTED_ICON, FOREGROUND_HEX, BACKGROUND_HEX, { _, _, _ -> }, {})
        }

        val searchField = composeRule.onNode(hasSetTextAction())
        searchField.assertExists("the search field must stay announced at font scale $ENLARGED_FONT_SCALE")
        val paintedField = searchField.getBoundsInRoot()
        assertTrue(
            "the search field is announced but paints at $paintedField — inside the window at font " +
                "scale $ENLARGED_FONT_SCALE, where a user who cannot see it cannot search the library",
            paintedField.bottom - paintedField.top <= 0.dp,
        )

        val headers = composeRule.onAllNodes(hasContentDescription("Expand")).fetchSemanticsNodes()
        assertTrue(
            "the curated browsing list published ${headers.size} category row(s) at font scale " +
                "$ENLARGED_FONT_SCALE, where the layer-A golden shows one at font scale 1: with none " +
                "composed the claim below would be vacuous, so this class has to state the loss " +
                "instead of measuring nothing",
            headers.isNotEmpty(),
        )
        val paintedHeaderHeights = headers.map { it.boundsInRoot.height }
        assertTrue(
            "a curated category row reaches the window at font scale $ENLARGED_FONT_SCALE (painted " +
                "heights $paintedHeaderHeights, $headers): this runner pins that nothing below the color " +
                "section is visible there, so a body that got bounded must update this test and the " +
                "finding together",
            paintedHeaderHeights.all { it <= 0f },
        )
    }

    // ---------------------------------------------------------------- rig

    /**
     * Publish [scale] on the host window's `Resources` — the resource set every window
     * the activity opens afterwards inherits, the dialog's included. Robolectric exposes
     * no font-scale qualifier, so this is the only window-level handle. Each test gets a
     * fresh activity and therefore fresh resources, so nothing needs restoring.
     */
    private fun raiseHostWindowFontScale(scale: Float) {
        val resources = composeRule.activity.resources
        resources.configuration.fontScale = scale
        val updated = android.content.res.Configuration(resources.configuration).apply { fontScale = scale }
        @Suppress("DEPRECATION")
        resources.updateConfiguration(updated, resources.displayMetrics)
    }

    /** The ruler: [RULER_TEXT] at the dialog's `labelMedium` style, pinned to 1x density. */
    @Composable
    private fun unscaledRulerLabel() {
        val host = LocalDensity.current
        CompositionLocalProvider(
            LocalDensity provides Density(density = host.density, fontScale = 1f),
            content = { Text(text = RULER_TEXT, style = MaterialTheme.typography.labelMedium) },
        )
    }

    /** The ruler's box: the [RULER_TEXT] node that is not the dialog's own label. */
    private fun rulerBounds(): DpRect {
        val dialog = dialogNode()
        val dialogPreview = descendantWithText(dialog, RULER_TEXT)
        val ruler =
            composeRule.onAllNodes(hasText(RULER_TEXT, substring = false))
                .fetchSemanticsNodes()
                .first { it.id != dialogPreview.id }
        return ruler.boundsInRoot.toDpRect()
    }

    private fun dialogPreviewLabelBounds(): DpRect = descendantWithText(dialogNode(), RULER_TEXT).boundsInRoot.toDpRect()

    /** The box of the one node in the dialog publishing exactly [text]. */
    private fun dialogBoundsOf(text: String): DpRect = descendantWithText(dialogNode(), text).boundsInRoot.toDpRect()

    /** The dialog window's own box. */
    private fun dialogWindowBounds(): DpRect = dialogNode().boundsInRoot.toDpRect()

    /** The root of the window that hosts the dialog title. */
    private fun dialogNode(): SemanticsNode {
        val title = composeRule.onNode(hasText(DIALOG_TITLE)).fetchSemanticsNode("dialog title")
        var node = title
        while (!node.isRoot) {
            node = node.parent ?: error("the dialog title is not hosted in a window")
        }
        return node
    }

    /** The one node in [root]'s subtree whose published text is exactly [text]. */
    private fun descendantWithText(
        root: SemanticsNode,
        text: String,
    ): SemanticsNode {
        val matches =
            generateSequence(listOf(root)) { level -> level.flatMap { it.children }.ifEmpty { null } }
                .flatten()
                .filter { it.publishedText() == text }
                .toList()
        assertTrue(
            "expected exactly one node publishing '$text' in the dialog, found ${matches.size}",
            matches.size == 1,
        )
        return matches.first()
    }

    /** The one node publishing exactly [text], or null. Text lists merge with ", ". */
    private fun SemanticsNode.publishedText(): String? =
        if (config.contains(SemanticsProperties.Text)) config[SemanticsProperties.Text].joinToString(", ") else null

    private fun Rect.toDpRect(): DpRect =
        DpRect(left.toDpFromPx(), top.toDpFromPx(), right.toDpFromPx(), bottom.toDpFromPx())

    private fun Float.toDpFromPx(): Dp = (this / density()).dp

    private fun density(): Float = composeRule.activity.resources.displayMetrics.density

    private fun heightOf(rect: DpRect): Dp = rect.bottom - rect.top

    private fun widthOf(rect: DpRect): Dp = rect.right - rect.left

    private companion object {
        const val SELECTED_ICON = "heart"

        const val FOREGROUND_HEX = "FFFFFF"

        const val BACKGROUND_HEX = "1E88E5"

        const val DIALOG_TITLE = "Choose Profile Icon"

        const val RULER_TEXT = "Preview"

        /** The accessibility condition: Android's largest user-facing font scale. */
        const val ENLARGED_FONT_SCALE = 2f

        /** Edge slack mirroring compose-ui-test's own bounds assertions. */
        val CONTAINMENT_TOLERANCE = 0.5.dp

        /**
         * Far below a `TextButton`'s own height (52 dp at 1x, more at large type) and far
         * above the 0 that a decision squeezed out of the dialog's remaining space lays out
         * at, so a button the user cannot tap reddens here.
         */
        val MIN_OPERABLE_HEIGHT_DP = 20.dp

        val DECISION_LABELS = listOf("Save", "Clear", "Cancel")
    }
}
