package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import io.mockk.clearAllMocks
import network.columba.app.R
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.assertWithinWindow
import network.columba.app.test.snapshotTree
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.rules.RuleChain

/**
 * Shared layer-C fixture for [SettingsScreen] (issue 094). The screen is a Scaffold with a pinned top
 * bar above one long `Column(Modifier.verticalScroll(...))` holding eighteen collapsed cards and a
 * bottom spacer, so the reachability contract pinned here is:
 *
 *  - the top bar and the first card header — the two things a user meets without touching anything —
 *    sit inside the harness window as rendered,
 *  - the column publishes a non-zero `VerticalScrollAxisRange.maxValue`, i.e. this window really does
 *    not fit the settings list and the column can scroll it (dropping `.verticalScroll(...)` reddens
 *    both variants),
 *  - the last content row (the About card header) can be scrolled into the window, and the scroll
 *    really moved the axis,
 *  - once that row is in view the column still holds at least the screen's reserved navigation-bar
 *    band below it, so the row rests clear of the strip the app draws over the bottom of the tab host.
 *
 * The band is measured as scrollable extent below the last row, not from `WindowInsets`: under
 * Robolectric a published root-window inset never reaches Compose's `WindowInsets.systemBars`, so the
 * inset term of a bottom reservation is unobservable here (see
 * `.scratch/ui-extraction-harness/findings/robolectric-compose-windowinsets-not-publishable.md`). What
 * *is* observable — and what the reservation actually is on this screen, a `Spacer(100.dp)` inside the
 * scrolling column — is pinned directly.
 *
 * The runners live in `SettingsScreenFontScaleTest` / `SettingsScreenLandscapeTest`, one class per
 * file so CI's filename-based shard discovery selects them.
 */
abstract class SettingsScreenReachabilityFixture {
    protected val registerActivityRule = RegisterComponentActivityRule()
    protected val composeRule: ComposeContentTestRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @After
    fun clearHarnessMocks() {
        clearAllMocks()
    }

    protected fun resText(id: Int): String = ApplicationProvider.getApplicationContext<Application>().getString(id)

    protected fun assertReachability() {
        assertWithinWindow(composeRule.onNodeWithText(resText(R.string.settings_title)))
        assertWithinWindow(composeRule.onNodeWithText(resText(R.string.settings_network_title)))

        val atRest = scrollAxis()
        assertTrue(
            "the settings column must overflow this window so the cards below the fold are " +
                "scroll-reachable; published VerticalScrollAxisRange maxValue = ${atRest.maxValue}",
            atRest.maxValue > 0f,
        )

        val lastRow = composeRule.onNodeWithText(resText(R.string.about_title))
        lastRow.performScrollTo()
        assertWithinWindow(lastRow)

        val afterLastRow = scrollAxis()
        assertTrue(
            "performScrollTo should have moved the settings axis (value ${atRest.value} -> " +
                "${afterLastRow.value}); the last row was never scrolled to",
            afterLastRow.value > atRest.value,
        )

        val reservedPx = RESERVED_BOTTOM_CLEARANCE_DP * density()
        val belowLastRow = afterLastRow.maxValue - afterLastRow.value
        assertTrue(
            "after the last card is in view the column must still hold the reserved navigation-bar " +
                "band beneath it (>= $reservedPx px, measured $belowLastRow px)",
            belowLastRow >= reservedPx,
        )
    }

    /** `ScrollAxisRange` published by the scrolling column; the column is the first node to publish one. */
    private fun scrollAxis(): ScrollAxis {
        val tree = composeRule.onAllNodes(isRoot())[0].snapshotTree()
        val match =
            SCROLL_AXIS.find(tree)
                ?: error("the settings column publishes no VerticalScrollAxisRange:\n$tree")
        return ScrollAxis(match.groupValues[1].toFloat(), match.groupValues[2].toFloat())
    }

    private fun density(): Float =
        ApplicationProvider
            .getApplicationContext<Application>()
            .resources.displayMetrics.density

    private data class ScrollAxis(
        val value: Float,
        val maxValue: Float,
    )

    private companion object {
        /** The `Spacer` height `SettingsScreen` reserves for the app's bottom navigation strip. */
        const val RESERVED_BOTTOM_CLEARANCE_DP = 100f

        val SCROLL_AXIS =
            Regex("""VerticalScrollAxisRange = 'ScrollAxisRange\(value=([0-9.Ee+-]+), maxValue=([0-9.Ee+-]+)""")
    }
}
