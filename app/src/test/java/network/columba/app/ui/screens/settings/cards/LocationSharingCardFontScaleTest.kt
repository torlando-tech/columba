package network.columba.app.ui.screens.settings.cards

import android.app.Application
import androidx.compose.ui.unit.dp
import network.columba.app.test.WithFontScale
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C, font-scale variant for [LocationSharingCard] (issue 124): the expanded card at 2x font in a
 * real phone-portrait window (411 dp wide — `ComposeUiHarness.withWindowHeightDp` renders 640 dp and
 * would measure the wrapping pressure away).
 *
 * This is the card's worst case by construction. Its body stacks the description, the background-location
 * row, one line per open session plus a full-width button, two picker rows and the whole group-tracker
 * block — a toggle row, the host row, two `FlowRow`s of chips, two buttons with their status lines, two
 * dividers, the host toggle and the allowed-requesters section — and every one of those grows with the
 * font. At 2x the card is far taller than the band, so nothing below the header is reachable except by
 * scrolling, and each enlarged control still has to arrive whole inside it.
 *
 * The window is the rule's own: the fixture pins the device shape through the qualifier below and
 * measures against a frame [LocationSharingCardReachabilityFixture.assertFrameIsWindow] certifies equals
 * the composition root — the whole 411x891 dp screen. This rig launches its activity through
 * `createAndroidComposeRule`, whose window carries no status/navigation band, so the claim here is the
 * full screen height rather than the 835 dp a `createComposeRule` rig reports for the same qualifier; the
 * assertion measures what the harness really shows either way, and the 64 dp app bar the band starts
 * below is reserved by the fixture.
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
class LocationSharingCardFontScaleTest : LocationSharingCardReachabilityFixture() {
    override val windowWidthDp = 411.dp
    override val windowHeightDp = 891.dp

    /** Measured in this window by the tail-bound probe: 140.0dp below the deepest clickable. */
    override val maxTailBelowDeepestActionDp = 140.dp + 8.dp

    private fun renderAtLargeFont() =
        renderFullestCard { content ->
            WithFontScale(2f) { content() }
        }

    @Test
    fun largeFont_headerAndPermissionRowStayReachable() {
        renderAtLargeFont()

        assertCardOverflowsTheBand()
        assertHeaderControlsStayInsideWindow()
        assertPermissionRowReachable()
        assertPickerRowsReachable()
    }

    @Test
    fun largeFont_openSessionsKeepTheirStopActionsReachable() {
        renderAtLargeFont()

        assertSessionActionsReachable()
    }

    @Test
    fun largeFont_groupTrackerKeepsItsRowsChipsAndButtonsReachable() {
        renderAtLargeFont()

        assertGroupTrackerToggleRowsReachable()
        assertGroupHostRowReachable()
        assertIntervalChipsReachable()
        assertGroupTrackerButtonsReachable()
    }

    @Test
    fun largeFont_allowedRequestersActionLiesInsideTheBandAtTheEndOfTheScroll() {
        renderAtLargeFont()

        assertDeepestActionInsideBandAtTheEndOfTheScroll()
    }
}
