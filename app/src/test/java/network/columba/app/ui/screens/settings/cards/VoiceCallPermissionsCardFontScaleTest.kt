package network.columba.app.ui.screens.settings.cards

import android.app.Application
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import network.columba.app.test.WithFontScale
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C, font-scale variant for [VoiceCallPermissionsCard] (issue 134): the expanded, permission-missing
 * card at 2x font in a real phone-portrait window (411 dp wide — `ComposeUiHarness.withWindowHeightDp`
 * renders 640 dp and would measure the wrapping pressure away).
 *
 * The card's body is three permission rows, each a status line, a wrapped description and an `Open Settings`
 * button (`VoiceCallPermissionsCard.kt:242-279`, `:295-323`). At 2x font every one of those descriptions
 * takes more lines, so the interesting claim here is the strong one: in a 891 dp window — 827 dp once the
 * 64 dp app bar the rig reserves is subtracted — the body must still fit the band outright, with no scroll
 * extent at all, and the header's switch and chevron plus all three actions must lie whole inside it. The
 * axis is read to prove that, so a description that grows by a line either way turns this red instead of
 * quietly converting it into a scroll test.
 *
 * The window is the rule's own: the fixture pins the device shape through the qualifier below and measures
 * against a frame `VoiceCallPermissionsCardReachabilityFixture` certifies equals the composition root — the
 * whole 411x891 dp screen. This rig launches its activity through `createAndroidComposeRule`, whose window
 * carries no status/navigation band, so the claim here is the full screen height rather than the 835 dp a
 * `createComposeRule` rig reports for the same qualifier; the assertion measures what the harness really
 * shows either way, and the 64 dp app bar the band starts below is reserved by the fixture.
 *
 * `@GraphicsMode(GraphicsMode.Mode.NATIVE)` per plan §2.1: without it `Paint.measureText` is stubbed and
 * font scale has no observable effect on layout.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    qualifiers = "w411dp-h891dp-xhdpi",
)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class VoiceCallPermissionsCardFontScaleTest : VoiceCallPermissionsCardReachabilityFixture() {
    override val windowWidthDp = 411.dp
    override val windowHeightDp = 891.dp

    @Test
    fun largeFont_expandedCardKeepsItsSwitchAndChevronInsideTheBand() {
        renderExpandedCard { content -> WithFontScale(2f) { content() } }

        assertHeaderControlsReachableAtRest()
    }

    @Test
    fun largeFont_permissionActionsAllFitTheBandWithoutScrolling() {
        renderExpandedCard { content -> WithFontScale(2f) { content() } }

        assertCardBodyFullyVisibleAtRest()
    }

    @Test
    fun largeFont_enlargesTheLayoutThisVariantClaimsToMeasure() {
        assertLayoutGrewUnder { content: @Composable () -> Unit -> WithFontScale(2f) { content() } }
    }
}
