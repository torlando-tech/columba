package network.columba.app.ui.screens.settings.cards

import android.app.Application
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C, short-landscape variant for [VoiceCallPermissionsCard] (issue 134): a phone turned sideways
 * leaves 320 dp, and the band `SettingsScreen` gives a card inside it measures 256 dp once the 64 dp app bar
 * the rig reserves is subtracted — barely half of this card's permission-missing body.
 *
 * So the claim here is the overflow one, and it is made of three parts that each fail for their own reason:
 * the column must publish a positive scroll extent (otherwise "reachable by scrolling" would prove
 * nothing), every one of the three `Open Settings` actions must be bringable whole into the band, and the
 * deepest of them must sit at the end of the scrollable content rather than still below it. The last check
 * measures from the control's lower edge — visible-below inside the band plus the extent still hidden under
 * the viewport — so it says the same thing at any scroll position, and its two terms are printed
 * separately: a large in-band term means the rig's reveal stopped short, a large hidden term means content
 * grew under the tail (finding `tail-check-must-measure-from-control-edge-not-viewport.md`).
 *
 * The header controls are checked at rest, where the user meets them: the master switch stays operable
 * whether or not the body is open, so a band this short must still hold it whole.
 *
 * No `WithFontScale` here: this variant's stress is the window, not the text size — the 2x case is
 * [VoiceCallPermissionsCardFontScaleTest]'s.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    qualifiers = "w640dp-h320dp-xhdpi",
)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class VoiceCallPermissionsCardLandscapeTest : VoiceCallPermissionsCardReachabilityFixture() {
    override val windowWidthDp: Dp = 640.dp
    override val windowHeightDp: Dp = 320.dp

    @Test
    fun shortLandscape_expandedCardKeepsItsSwitchAndChevronInsideTheBand() {
        renderExpandedCard()

        assertHeaderControlsReachableAtRest()
    }

    @Test
    fun shortLandscape_everyPermissionActionIsReachableByScrolling() {
        renderExpandedCard()

        assertEveryActionReachableByScrolling()
    }

    @Test
    fun shortLandscape_deepestActionRestsAtTheScrollEnd() {
        renderExpandedCard()

        assertDeepestActionRestsAtTheScrollEnd()
    }
}
