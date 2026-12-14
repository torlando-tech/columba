package network.columba.app.ui.screens.settings.dialogs

import android.app.Application
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import network.columba.app.test.WithFontScale
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C, large-font variant for [IdentityQrCodeDialog] (issue 136): the dialog body is a display
 * name, a fixed 280 dp QR image, a scan hint and then this issue's slot — Share button, two hash rows
 * with their copy actions — inside one `verticalScroll` (`IdentityQrCodeDialogContent.kt:104-140`).
 * Doubling the font scale grows every one of those rows except the QR image, so the tail of the body
 * moves down by more than the QR cannot compensate, and the claim this class has to make is that the
 * controls still come to the user: Close at first paint, Share and both copy actions and both hash
 * rows after a scroll, each wholly inside the band the body has, and nothing left hiding below the
 * last row at the end of the scroll.
 *
 * `@GraphicsMode(GraphicsMode.Mode.NATIVE)` is required (plan §2.1 item 1): Robolectric's legacy
 * renderer stubs `Paint.measureText`, so without it the dialog would lay out at 1x while every
 * containment claim below kept passing. [largeFont_dialogTextGrewAgainstUnscaledReference] is the
 * companion proof: the text measured here really is the enlarged text, which for a dialog-hosted body
 * means the scale has to reach the window the dialog is composed in, not only the caller's composition
 * (see [setHostWindowFontScale]).
 *
 * The rig, its window certification, and why `ComposeUiHarness.withWindowHeightDp` cannot be used for
 * a dialog-hosted body are in [IdentityQrCodeDialogReachabilityFixture]. The window here is the
 * portrait phone at 411x891 dp, which is the shape the dialog is opened on from Settings, Chats and
 * onboarding.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    qualifiers = "w411dp-h891dp-xhdpi",
)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class IdentityQrCodeDialogFontScaleTest : IdentityQrCodeDialogReachabilityFixture() {
    override val windowWidthDp: Dp = 411.dp
    override val windowHeightDp: Dp = 891.dp

    /**
     * The rendering condition of every test in this class. [WithFontScale] wraps the dialog the way the
     * plan prescribes, and [setHostWindowFontScale] puts the same scale on the host window's resources,
     * which is where the dialog's own composition reads its density from.
     */
    @Before
    fun setWindowFontScale() {
        setHostWindowFontScale(FONT_SCALE)
    }

    @Test
    fun largeFont_closeActionStaysInsideWindowWithoutScrolling() {
        renderDialog { content -> WithFontScale(FONT_SCALE) { content() } }

        assertCloseActionStaysInsideWindow()
    }

    @Test
    fun largeFont_shareActionStaysReachable() {
        renderDialog { content -> WithFontScale(FONT_SCALE) { content() } }

        assertShareActionReachable()
    }

    @Test
    fun largeFont_copyActionsStayReachable() {
        renderDialog { content -> WithFontScale(FONT_SCALE) { content() } }

        assertCopyActionsReachable()
    }

    @Test
    fun largeFont_hashRowsStayInsideTheBand() {
        renderDialog { content -> WithFontScale(FONT_SCALE) { content() } }

        assertHashRowsReachable()
    }

    @Test
    fun largeFont_deepestActionIsTheTailAtTheEndOfTheScroll() {
        renderDialog { content -> WithFontScale(FONT_SCALE) { content() } }

        assertDeepestActionIsTheTailAtTheEndOfTheScroll()
    }

    /**
     * Non-vacuity: the display-name line inside the dialog must measure taller than the same
     * `headlineMedium` line rendered inline, in the same window, at a pinned 1x density. Were the scale
     * not reaching the dialog's own window, or the graphics mode not measuring text, the two heights
     * would be equal and this would fail — which is what makes the containment checks above mean
     * something other than that the test ran.
     */
    @Test
    fun largeFont_dialogTextGrewAgainstUnscaledReference() {
        assertDialogTextGrewAgainstUnscaledReference { content -> WithFontScale(FONT_SCALE) { content() } }
    }

    private companion object {
        /** Plan §1/§4.6's large-font condition; ~1.7x once Android's font-scale table is applied. */
        const val FONT_SCALE = 2f
    }
}
