package network.columba.app.ui.screens

import android.app.Application
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C, large-type variant, for the rows of `InterfaceManagementScreen.kt` (issue 182).
 *
 * The name is [InterfaceCard] — the public composable these rows render — and not
 * `InterfaceManagementCard`: the definition-of-done audit resolves a manifest file's layers by
 * `<Name>FontScaleTest.kt` / `<Name>LandscapeTest.kt` for the file stem or any public composable it
 * declares (`capstone/audit_manifest.sh`, naming rule plan §11), and no composable answers to
 * `InterfaceManagementCard`, so the pair issue 079 shipped on #1410 characterises nothing the audit can
 * match. These two classes are that pair with a name that resolves; they are the row the screen repeats
 * (`InterfaceManagementScreen.kt:384-411` is the only production caller), under the same contract.
 *
 * 2x type inflates every line of the card — name, type label, target line, status, plus the restriction
 * chip both measured rows carry — so the enable switch, the row's only primary action, travels further
 * down a card that itself sits in a scrolling list. In a 411x891dp window (a Pixel-class phone's
 * viewport, not the 640dp-wide frame [network.columba.app.test.withWindowHeightDp] forces, where
 * sideways squeeze is
 * invisible) the class asserts the list really overflows the frame, that the first card's switch is
 * inside the window with no scrolling, and that the last card's switch is inside after
 * `performScrollToIndex` and still delivers its callback.
 *
 * The class is qualified `w411dp-h947dp-xhdpi` because Robolectric's fake system bars leave the
 * rendered viewport ~56dp shorter than the qualifier states, and
 * [network.columba.app.test.assertHarnessWindowFitsViewport] fails a frame that does not sit inside that
 * viewport — 947 is what makes the 891dp window real. `@GraphicsMode(NATIVE)` gives true text
 * measurement; Robolectric's legacy renderer stubs glyph widths, so font scale would have no observable
 * effect (plan §2.1 note 1).
 *
 * This is not a screen-level layer-C class: [InterfaceManagementScreen] builds
 * `hiltViewModel<InterfaceImportViewModel>()` in its body (`InterfaceManagementScreen.kt:133`), so it
 * cannot be mounted outside a Hilt component graph and the Scaffold's back action and `+` FAB stay
 * uncharacterized — the limit issue 079 recorded, unchanged here.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    qualifiers = "w411dp-h947dp-xhdpi",
)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class InterfaceCardFontScaleTest : InterfaceCardReachabilityFixture() {
    @Test
    fun largeFont_keepsInterfaceCardSwitchReachable() {
        renderInWindow(PHONE_WIDTH_DP, PHONE_WINDOW_DP, 2f)
        assertRowsReachable()
    }

    companion object {
        private const val PHONE_WIDTH_DP = 411
        private const val PHONE_WINDOW_DP = 891
    }
}
