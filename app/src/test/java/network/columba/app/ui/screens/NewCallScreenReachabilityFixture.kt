package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.R
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.assertWithinWindow
import network.columba.app.test.snapshotTree
import network.columba.app.viewmodel.NewCallInputMode
import network.columba.app.viewmodel.NewCallPickerViewModel
import network.columba.app.viewmodel.NewCallRecentDestination
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.rules.RuleChain

/**
 * Shared layer-C fixture for [NewCallScreen] (issue 088). The screen is a Scaffold with a pinned
 * top bar above one `Column(Modifier.verticalScroll(...))` that holds the recent-destination chips
 * followed by the two mode buttons, so the reachability contract this pins is:
 *  - the back action — the only primary action outside the scroll container — sits inside the
 *    window as rendered,
 *  - the column publishes a non-zero `ScrollAxisRange.maxValue`, i.e. the content really does
 *    overflow this window and can be scrolled,
 *  - the first mode button and then the last content row (the LXST destination button) are
 *    reachable by scrolling and land inside the window.
 *
 * The worst case is rendered: four recents, the cap `NewCallPickerViewModel` publishes, with a
 * profile icon on every other chip. `hash` is never rendered (it only seeds the identicon), so the
 * rows share one hash and differ only by label, which is what the tree shows.
 *
 * Scrolling is driven through the semantics `ScrollBy` action (`performScrollTo`), which works for
 * direct children of a `verticalScroll` column; injected swipe gestures do not move that axis under
 * Robolectric 4.16.1 — see
 * `.scratch/ui-extraction-harness/findings/robolectric-verticalscroll-scroll-execution.md`.
 */
abstract class NewCallScreenReachabilityFixture {
    protected val registerActivityRule = RegisterComponentActivityRule()
    protected val composeRule: ComposeContentTestRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    protected fun resText(id: Int): String = ApplicationProvider.getApplicationContext<Application>().getString(id)

    protected fun stackedRecentsViewModel(): NewCallPickerViewModel {
        val recents =
            (0 until STACKED_RECENTS).map { index ->
                val withIcon = index % 2 == 0
                NewCallRecentDestination(
                    hash = STACKED_HASH,
                    mode = if (withIcon) NewCallInputMode.IDENTITY_HASH else NewCallInputMode.LXST_DESTINATION_HASH,
                    label = "Reach Peer $index",
                    iconName = if (withIcon) "account" else null,
                    iconForegroundColor = if (withIcon) "FFFFFF" else null,
                    iconBackgroundColor = if (withIcon) "1E88E5" else null,
                )
            }
        return mockk<NewCallPickerViewModel>().apply {
            every { this@apply.recentDestinations } returns MutableStateFlow(recents)
        }
    }

    protected fun assertReachability() {
        assertWithinWindow(composeRule.onNodeWithContentDescription(resText(R.string.back)))

        val range = publishedScrollRange()
        assertTrue(
            "the recent-destination column must overflow the window, so the mode buttons below it " +
                "are scroll-reachable; published VerticalScrollAxisRange maxValue = $range",
            (range ?: 0f) > 0f,
        )

        val identityButton = composeRule.onNodeWithText(resText(R.string.new_call_find_by_identity_hash))
        identityButton.performScrollTo()
        assertWithinWindow(identityButton)

        val lastRow = composeRule.onNodeWithText(resText(R.string.new_call_find_by_lxst_destination_hash))
        lastRow.performScrollTo()
        assertWithinWindow(lastRow)
    }

    /** `ScrollAxisRange.maxValue` published by the scrolling column, or null when it publishes none. */
    private fun publishedScrollRange(): Float? =
        SCROLL_RANGE
            .find(composeRule.onAllNodes(isRoot())[0].snapshotTree())
            ?.groupValues
            ?.get(1)
            ?.toFloatOrNull()

    private companion object {
        const val STACKED_RECENTS = 4

        const val STACKED_HASH = "0123456789abcdef0123456789abcdef"

        val SCROLL_RANGE = Regex("""VerticalScrollAxisRange = 'ScrollAxisRange\(value=[0-9.]+, maxValue=([0-9.]+)""")
    }
}
